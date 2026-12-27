"""Two-brain Gemini Live engine (`GeminiLiveCall`, `TurnRecorder`, `CallMemory`).

Bridges any `LiveTransport` (`0x01` 16 kHz mic PCM up, `0x02` 24 kHz voice PCM down,
JSON control events) to a Gemini Live session, delegating domain requests to Jarvis's
LangGraph brain via the NON_BLOCKING `ask_jarvis` tool and recording finished voice
turns through `LiveCallbacks.record_turns` (and optional `on_timeline` mirroring).

Gateway boundary rule: never imports `agent.py`, `episodes`, `main.py`, or any
concrete channel under `gateway/channels/`.
"""

from __future__ import annotations

import asyncio
import contextlib
import io
import json
import logging
import math
import re
import time
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from typing import Any

from google.genai import types

try:
    from PIL import Image
except ImportError:
    Image = None

from gateway.base import LiveCallbacks
from gateway.live.mood import MoodReader
from gateway.live.transport import (
    ATT_ID_RE,
    FRAME_MIC_PCM_16K,
    FRAME_VOICE_PCM_24K,
    TOOL_FAILURE_ANSWER,
    AttachmentFetcher,
    LiveTransport,
    TimelinePoster,
)

logger = logging.getLogger(__name__)

DEFAULT_LIVE_MODEL = "gemini-4-live"
DEFAULT_LIVE_VOICE = "Charon"
MODE_GEMINI_LIVE = "gemini_live"
MODE_PIPELINE = "pipeline"
DEFAULT_LIVE_MODE = MODE_GEMINI_LIVE

# Noise filter: skip posting/recording empty or 1-char accidental transcripts.
_MIN_TRANSCRIPT_CHARS = 2

# Gemini connections a call may open in a row without one becoming usable, before giving up.
_MAX_GEMINI_RECONNECTS = 3

# Test seam: when set (staging only), each Gemini connection is swapped after this many
# seconds through the same resume path a GoAway takes, so resumption can be proven in a minute
# instead of waiting out Gemini's ~10 min connection limit. Unset everywhere else.
ROTATE_AFTER_ENV = "JARVIS_LIVE_ROTATE_AFTER_S"

# Non-target scripts (CJK, Japanese kana, Hangul, Cyrillic, Arabic) that unconstrained multilingual
# ASR occasionally hallucinates on room hiss or short Hebrew/English utterances.
_UNEXPECTED_SCRIPT_RE = re.compile(
    r"[\u0400-\u04ff\u0600-\u06ff\u3040-\u30ff\u4e00-\u9fff\uac00-\ud7af]"
)

# Max time `_finish()` waits for in-flight `ask_jarvis` tasks so shutdown never hangs indefinitely.
_FINISH_TOOLS_TIMEOUT_S = 15.0

# Minimum connection uptime (seconds) before a silent connection counts as healthy for reconnect backoff.
_HEALTHY_CONN_MIN_S = 5.0


@dataclass
class CallMemory:
    """What one call keeps across sockets, so a reconnect resumes the same
    Gemini conversation rather than starting a new one."""

    system_prompt: str
    voice: str
    mode: str = DEFAULT_LIVE_MODE
    resume_handle: str | None = None
    last_seen: float = 0.0
    # Tool answers that could not go back as a tool response, spoken on the next connection.
    undelivered: list[str] = field(default_factory=list)


def _prepare_live_jpeg(raw: bytes, max_edge: int = 1024) -> tuple[bytes, str]:
    """Normalize any uploaded photo (PNG/WebP/high-res camera JPEG) into a <=1024px RGB JPEG."""
    if not raw:
        raise ValueError("empty image payload")
    if Image is not None:
        try:
            with Image.open(io.BytesIO(raw)) as im:
                im.load()
                if im.mode != "RGB":
                    im = im.convert("RGB")
                im.thumbnail((max_edge, max_edge))
                buf = io.BytesIO()
                im.save(buf, format="JPEG", quality=85)
                return buf.getvalue(), "image/jpeg"
        except Exception:
            pass
    if raw[:3] == b"\xff\xd8\xff":
        return raw, "image/jpeg"
    if raw[:8] == b"\x89PNG\r\n\x1a\n":
        return raw, "image/png"
    if raw[:4] == b"RIFF" and raw[8:12] == b"WEBP":
        return raw, "image/webp"
    raise ValueError("unsupported or corrupt image payload")


def _is_meaningful(text: str | None) -> bool:
    return bool(text and len(text.strip()) >= _MIN_TRANSCRIPT_CHARS)


def _has_text(text: str | None) -> bool:
    return bool(text and text.strip())


def _has_unexpected_script(text: str | None) -> bool:
    """True when text contains CJK/Hangul/Cyrillic/Arabic characters that indicate ASR
    hallucination rather than English/Hebrew/Spanish speech."""
    return bool(text and _UNEXPECTED_SCRIPT_RE.search(text))


def _parse_rotate_after(raw: str) -> float | None:
    if not raw:
        return None
    try:
        val = float(raw)
    except ValueError:
        logger.warning("Ignoring invalid %s=%r (must be a positive float)", ROTATE_AFTER_ENV, raw)
        return None
    if not math.isfinite(val) or val <= 0:
        logger.warning("Ignoring non-positive %s=%r", ROTATE_AFTER_ENV, raw)
        return None
    return val


def _ask_jarvis_tool() -> types.Tool:
    return types.Tool(
        function_declarations=[
            types.FunctionDeclaration(
                name="ask_jarvis",
                description=(
                    "Delegate a request to Jarvis's full brain, memory, skills, "
                    "and tools. Always pass a self-contained request describing "
                    "what Roi asked for."
                ),
                behavior=types.Behavior.NON_BLOCKING,
                parameters=types.Schema(
                    type=types.Type.OBJECT,
                    properties={
                        "request": types.Schema(
                            type=types.Type.STRING,
                            description="Self-contained user request for Jarvis to execute.",
                        )
                    },
                    required=["request"],
                ),
            )
        ]
    )


def _build_live_config(
    system_prompt: str, voice: str, resume_handle: str | None = None
) -> types.LiveConnectConfig:
    return types.LiveConnectConfig(
        response_modalities=[types.Modality.AUDIO],
        speech_config=types.SpeechConfig(
            voice_config=types.VoiceConfig(
                prebuilt_voice_config=types.PrebuiltVoiceConfig(voice_name=voice)
            )
        ),
        system_instruction=types.Content(parts=[types.Part.from_text(text=system_prompt)]),
        input_audio_transcription=types.AudioTranscriptionConfig(),
        output_audio_transcription=types.AudioTranscriptionConfig(),
        realtime_input_config=types.RealtimeInputConfig(
            automatic_activity_detection=types.AutomaticActivityDetection(
                start_of_speech_sensitivity=types.StartSensitivity.START_SENSITIVITY_LOW,
                prefix_padding_ms=300,
            )
        ),
        # Without both, Gemini ends a connection after ~10 min and an audio session after
        # 15. Compression trims the oldest in-call context (the system prompt is kept), which
        # is safe because every turn is already in Jarvis's thread (TurnRecorder).
        context_window_compression=types.ContextWindowCompressionConfig(
            sliding_window=types.SlidingWindow()
        ),
        session_resumption=types.SessionResumptionConfig(handle=resume_handle),
        tools=[_ask_jarvis_tool()],
    )


class TurnRecorder:
    """Writes finished turns once, in order, to the optional timeline and Jarvis's thread.

    A worker drains a queue so Gemini's receive loop never waits on HTTP or SQLite; `drain`
    lets an `ask_jarvis` run wait until everything said before it is in the thread.
    """

    def __init__(
        self,
        record_turns: Callable[[list[tuple[str, str]]], Awaitable[int]],
        on_timeline: TimelinePoster | None = None,
    ) -> None:
        self._on_timeline = on_timeline
        self._record_turns = record_turns
        self._queue: asyncio.Queue[Callable[[], Awaitable[None]] | None] = asyncio.Queue()
        self._worker = asyncio.create_task(self._run())

    def voice_turn(
        self,
        user: str,
        assistant: str,
        attachment_ids: list[str] | None = None,
        file_markers: list[str] | None = None,
        *,
        typed: bool = False,
    ) -> None:
        """A finished voice-only exchange: timeline first, then the thread.

        Speech nothing the caller said or shared prompted is Gemini voicing something already on
        the timeline (a tool answer, a reminder), so it is not posted a second time. A `typed`
        turn's words are the chat message, already on the timeline.
        """

        async def _write() -> None:
            if not typed and _has_unexpected_script(user):
                logger.info("dropping hallucinated non-target script live transcript")
                return
            prompted = _is_meaningful(user) or bool(attachment_ids) or bool(file_markers) or typed
            if prompted and not typed:
                await self.post("user", user if _is_meaningful(user) else None, attachment_ids)
            if prompted and _has_text(assistant):
                await self.post("assistant", assistant)
            user_for_thread = "\n".join(
                part
                for part in (
                    user.strip() if _is_meaningful(user) else "",
                    *(file_markers or ()),
                )
                if part
            )
            assistant_for_thread = (
                assistant if _has_text(assistant) else ("[Photo received]" if file_markers else "")
            )
            if user_for_thread and assistant_for_thread:
                try:
                    await self._record_turns([(user_for_thread, assistant_for_thread)])
                except Exception:
                    logger.exception("failed to record live voice turn")

        self._queue.put_nowait(_write)

    def timeline(
        self, role: str, text: str | None, attachment_ids: list[str] | None = None
    ) -> None:
        """A timeline-only post, ordered with the turns around it."""
        self._queue.put_nowait(lambda: self.post(role, text, attachment_ids))

    async def drain(self) -> None:
        await self._queue.join()

    async def close(self) -> None:
        await self.drain()
        self._queue.put_nowait(None)
        with contextlib.suppress(asyncio.CancelledError, Exception):
            await self._worker

    async def post(
        self, role: str, text: str | None, attachment_ids: list[str] | None = None
    ) -> None:
        if self._on_timeline is None or (not text and not attachment_ids):
            return
        try:
            await self._on_timeline(role, text, attachment_ids)
        except Exception:
            logger.warning("failed to post live timeline message (role=%s)", role, exc_info=True)

    async def _run(self) -> None:
        while True:
            job = await self._queue.get()
            try:
                if job is None:
                    return
                await job()
            except Exception:
                logger.exception("live recorder job failed")
            finally:
                self._queue.task_done()


@dataclass
class _Turn:
    """The exchange being assembled between two `turn_complete`s."""

    user: str = ""
    assistant: str = ""
    used_tool: bool = False
    attachments: list[str] = field(default_factory=list)
    file_ids: list[str] = field(default_factory=list)
    file_markers: list[str] = field(default_factory=list)
    # Typed in the chat: words are already on the timeline.
    typed: bool = False

    def take(self) -> _Turn:
        done = _Turn(
            self.user.strip(),
            self.assistant.strip(),
            self.used_tool,
            list(self.attachments),
            list(self.file_ids),
            list(self.file_markers),
            self.typed,
        )
        self.user, self.assistant, self.used_tool, self.typed = "", "", False, False
        self.attachments.clear()
        self.file_ids.clear()
        self.file_markers.clear()
        return done


class GeminiLiveCall:
    """One Live transport bridged to Gemini Live, across however many Gemini connections it takes."""

    def __init__(
        self,
        *,
        transport: LiveTransport,
        callbacks: LiveCallbacks,
        genai_client: Any,
        model: str,
        memory: CallMemory,
        on_timeline: TimelinePoster | None = None,
        fetch_attachment: AttachmentFetcher | None = None,
        clock: Callable[[], float] = time.monotonic,
        rotate_after_s: float | None = None,
    ) -> None:
        self._clock = clock
        self._rotate_after_s = rotate_after_s
        self._transport = transport
        self._callbacks = callbacks
        self._genai = genai_client
        self._model = model
        self._fetch_attachment = fetch_attachment
        self.memory = memory
        self.closed = asyncio.Event()
        # Set once the first Gemini connection is up: until then client frames stay
        # queued in the socket instead of being read and dropped.
        self._first_connection = asyncio.Event()
        self.recorder = TurnRecorder(callbacks.record_turns, on_timeline=on_timeline)
        self._gemini: Any | None = None
        # Which Gemini connection this is (1, 2, ...) and how many client messages it has
        # carried, so a log line can be matched against a resumption update's
        # `last_consumed_client_message_index`.
        self._connection_no = 0
        self._sent = 0
        self._turn = _Turn()
        self._mood = MoodReader(genai_client, self._send_mood)
        self._tools: set[asyncio.Task[None]] = set()
        self._running_tools = 0
        self._deliver_lock = asyncio.Lock()
        self._conn_healthy = False
        # Unprompted model turns expected from Gemini (FIFO): ("tool", fallback_answer)
        # posts what Gemini actually speaks to the timeline (falling back to fallback_answer if
        # the call closes unvoiced); ("proactive", "") is already on the timeline so it is never
        # reposted.
        self._unprompted: list[tuple[str, str]] = []

    # -- lifecycle ---------------------------------------------------------------------

    async def run(self) -> None:
        transport_task = asyncio.create_task(self._transport_to_gemini())
        gemini_task = asyncio.create_task(self._gemini_connections())
        try:
            await asyncio.wait({transport_task, gemini_task}, return_when=asyncio.FIRST_COMPLETED)
        finally:
            self.closed.set()
            for task in (transport_task, gemini_task):
                task.cancel()
                with contextlib.suppress(asyncio.CancelledError, Exception):
                    await task
            await self._finish()

    async def _finish(self) -> None:
        await self._mood.close()
        # A hang-up mid-sentence (before `turn_complete`) still keeps what was said.
        partial = self._turn.take()
        if not partial.used_tool:
            self._commit_voice_turn(partial, partial=True)
        # In-flight `ask_jarvis` runs finish and post their answers even though the socket
        # is gone, bounded so shutdown cannot hang indefinitely.
        if self._tools:
            pending = list(self._tools)
            try:
                await asyncio.wait_for(
                    asyncio.gather(*pending, return_exceptions=True),
                    timeout=_FINISH_TOOLS_TIMEOUT_S,
                )
            except TimeoutError:
                for task in pending:
                    if not task.done():
                        task.cancel()
                await asyncio.gather(*pending, return_exceptions=True)
        # Any tool answer delivered to Gemini that was never voiced before hang-up still lands
        # on the timeline so the caller never loses an answer.
        for kind, fallback in self._unprompted:
            if kind == "tool" and _has_text(fallback):
                self.recorder.timeline("assistant", fallback)
        self._unprompted.clear()
        await self.recorder.close()
        self.memory.last_seen = self._clock()

    async def _gemini_connections(self) -> None:
        """Keep one Gemini connection open for the life of the Live socket.

        Gemini closes every connection after ~10 min (announced by GoAway) and can drop one
        at any time; each replacement resumes the same session with the newest handle, so
        the conversation carries on and the client only hears a short pause.
        """
        failures = 0
        announced = False
        while not self.closed.is_set():
            config = _build_live_config(
                self.memory.system_prompt, self.memory.voice, self.memory.resume_handle
            )
            self._conn_healthy = False
            opened = self._clock()
            try:
                async with self._genai.aio.live.connect(
                    model=self._model, config=config
                ) as session:
                    self._gemini = session
                    self._connection_no += 1
                    self._sent = 0
                    logger.info(
                        "live gemini connection %d open (resumed=%s)",
                        self._connection_no,
                        config.session_resumption.handle is not None,
                    )
                    self._first_connection.set()
                    if not announced:
                        announced = True
                        await self._send_json(
                            {"type": "ready", "voice": self.memory.voice, "model": self._model}
                        )
                    await self._deliver_undelivered()
                    await self._receive(session, opened)
                    if self._conn_healthy or (self._clock() - opened) >= _HEALTHY_CONN_MIN_S:
                        failures = 0
            except asyncio.CancelledError:
                raise
            except Exception:
                if self._conn_healthy or (self._clock() - opened) >= _HEALTHY_CONN_MIN_S:
                    failures = 1
                else:
                    failures += 1
                logger.warning("gemini live connection ended (failure %d)", failures, exc_info=True)
                if self.memory.resume_handle is None or failures >= _MAX_GEMINI_RECONNECTS:
                    return
                await asyncio.sleep(0.5 * failures)
            finally:
                self._gemini = None

    async def _receive(self, session: Any, opened: float) -> None:
        """Pump one Gemini connection; return when it announces GoAway (or the rotation test
        seam says this connection has run long enough)."""
        while not self.closed.is_set():
            async for response in session.receive():
                if self.closed.is_set():
                    return
                self._conn_healthy = True
                update = getattr(response, "session_resumption_update", None)
                if update is not None:
                    logger.info(
                        "live gemini connection %d resumption update: resumable=%s "
                        "consumed_index=%s sent=%d",
                        self._connection_no,
                        getattr(update, "resumable", None),
                        getattr(update, "last_consumed_client_message_index", None),
                        self._sent,
                    )
                if update is not None and getattr(update, "resumable", False) and update.new_handle:
                    self.memory.resume_handle = update.new_handle
                    self.memory.last_seen = self._clock()
                server_content = getattr(response, "server_content", None)
                if server_content is not None:
                    await self._on_server_content(server_content)
                tool_call = getattr(response, "tool_call", None)
                if tool_call is not None:
                    self._on_tool_call(tool_call)
                if getattr(response, "go_away", None) is not None:
                    logger.info("gemini live GoAway; resuming on a new connection")
                    return
                if (
                    self._rotate_after_s is not None
                    and self.memory.resume_handle is not None
                    and self._clock() - opened >= self._rotate_after_s
                ):
                    logger.info("gemini live rotation test seam; resuming on a new connection")
                    return
            # `receive()` ends after each model turn; keep reading the same connection.

    # -- client -> Gemini --------------------------------------------------------------

    async def _transport_to_gemini(self) -> None:
        await self._first_connection.wait()
        async for raw in self._transport.receive():
            if isinstance(raw, (bytes, bytearray)):
                gemini = self._gemini
                # Mic audio during a connection swap is dropped: a ~1 s gap beats a
                # buffer that would replay stale speech into the resumed session.
                if gemini is not None and len(raw) > 1 and raw[0] == FRAME_MIC_PCM_16K:
                    with contextlib.suppress(Exception):
                        self._sent += 1
                        await gemini.send_realtime_input(
                            audio=types.Blob(data=bytes(raw[1:]), mime_type="audio/pcm;rate=16000")
                        )
            elif isinstance(raw, str):
                await self._on_client_json(raw)

    async def _on_client_json(self, raw: str) -> None:
        try:
            msg = json.loads(raw)
        except json.JSONDecodeError:
            return
        msg_type = msg.get("type")
        if msg_type == "image_attachment":
            att_id = str(msg.get("attachment_id", "")).strip()
            if not ATT_ID_RE.match(att_id):
                logger.warning("ignoring invalid live image attachment_id: %r", att_id[:40])
                return
            image, saved = await self._image_part(att_id)
            if image is not None:
                self._turn.attachments.append(att_id)
                if saved is not None:
                    self._turn.file_ids.append(saved[0])
                    self._turn.file_markers.append(saved[1])
                file_hint = f" (saved as {saved[0]})" if saved is not None else ""
                sent = await self.send_content(
                    [
                        image,
                        types.Part.from_text(
                            text=(
                                f"[Roi just shared this photo with you{file_hint}. Briefly "
                                "acknowledge in one short sentence what you see so he knows "
                                "you got it.]"
                            )
                        ),
                    ]
                )
                if not sent:
                    with contextlib.suppress(ValueError):
                        self._turn.attachments.remove(att_id)
                    if saved is not None:
                        with contextlib.suppress(ValueError):
                            self._turn.file_ids.remove(saved[0])
                        with contextlib.suppress(ValueError):
                            self._turn.file_markers.remove(saved[1])

    async def _image_part(self, att_id: str) -> tuple[types.Part | None, tuple[str, str] | None]:
        """Download a shared photo, persist it into the canonical file store (single ingress),
        and return `(vision_part, (file_id, marker))`."""
        if not ATT_ID_RE.match(att_id) or self._fetch_attachment is None:
            return None, None
        try:
            raw_bytes = await self._fetch_attachment(att_id)
            if not raw_bytes:
                return None, None
            img_bytes, mime_type = await asyncio.to_thread(_prepare_live_jpeg, raw_bytes)
        except Exception:
            logger.exception("failed to load live image %s", att_id)
            return None, None
        saved: tuple[str, str] | None = None
        if self._callbacks.save_attachment is not None:
            try:
                saved = await self._callbacks.save_attachment(raw_bytes, mime_type, att_id)
            except Exception:
                logger.exception("failed to save live image %s to file store", att_id)
        logger.info(
            "live image %s loaded (%d bytes, %s, file_id=%s)",
            att_id,
            len(img_bytes),
            mime_type,
            saved[0] if saved is not None else None,
        )
        # `gemini-4-live` ignores static images on `send_realtime_input(media/video=...)`;
        # `send_client_content` with `Part.from_bytes` reliably delivers vision context.
        return types.Part.from_bytes(data=img_bytes, mime_type=mime_type), saved

    async def inject_typed(self, text: str, image_ids: list[str], quoted: str | None) -> bool:
        """A message typed in the chat during the call, answered in the call like anything
        spoken. False (and nothing changed) when no Gemini connection can take it."""
        if self._gemini is None or self.closed.is_set():
            return False
        cleaned = text.strip()
        parts: list[types.Part] = []
        saved_ids: list[str] = []
        saved_markers: list[str] = []
        for att_id in image_ids:
            part, saved = await self._image_part(att_id)
            if part is not None:
                parts.append(part)
                if saved is not None:
                    saved_ids.append(saved[0])
                    saved_markers.append(saved[1])
        if not cleaned and not parts:
            return False
        reply = f', replying to "{quoted.strip()[:300]}"' if quoted else ""
        if saved_ids:
            shared = f" (with photo(s): {', '.join(saved_ids)})"
        elif parts:
            shared = " (with a photo)"
        else:
            shared = ""
        parts.append(
            types.Part.from_text(
                text=(
                    f"[Roi typed this in the chat during the call{reply}{shared}. Answer it "
                    f"like anything he says.] {cleaned}"
                )
            )
        )
        had_prior_user = bool(self._turn.user.strip())
        self._turn.used_tool = False
        if cleaned:
            self._turn.user = f"{self._turn.user} {cleaned}".strip()
            self._mood.heard(f" {cleaned}")
        self._turn.file_ids.extend(saved_ids)
        self._turn.file_markers.extend(saved_markers)
        if not had_prior_user:
            self._turn.typed = True
        if not await self.send_content(parts):
            if cleaned and self._turn.user.endswith(cleaned):
                self._turn.user = self._turn.user[: -len(cleaned)].strip()
            for fid in saved_ids:
                with contextlib.suppress(ValueError):
                    self._turn.file_ids.remove(fid)
            for marker in saved_markers:
                with contextlib.suppress(ValueError):
                    self._turn.file_markers.remove(marker)
            if not had_prior_user:
                self._turn.typed = False
            return False
        return True

    async def send_content(self, parts: list[types.Part]) -> bool:
        """A user turn to Gemini on whichever connection is current; False if none is."""
        gemini = self._gemini
        if gemini is None or self.closed.is_set():
            return False
        try:
            self._sent += 1
            await gemini.send_client_content(
                turns=[types.Content(role="user", parts=parts)], turn_complete=True
            )
            logger.info(
                "live client content sent on connection %d (index %d)",
                self._connection_no,
                self._sent - 1,
            )
            return True
        except Exception:
            logger.debug("live client content not delivered", exc_info=True)
            return False

    # -- Gemini -> client --------------------------------------------------------------

    async def _on_server_content(self, sc: Any) -> None:
        model_turn = getattr(sc, "model_turn", None)
        if model_turn is not None:
            for part in getattr(model_turn, "parts", None) or []:
                inline = getattr(part, "inline_data", None)
                if inline is not None and getattr(inline, "data", None):
                    await self._send_bytes(bytes([FRAME_VOICE_PCM_24K]) + bytes(inline.data))

        in_tx = getattr(sc, "input_transcription", None)
        if in_tx is not None and getattr(in_tx, "text", None):
            if not _has_unexpected_script(in_tx.text):
                self._turn.user += in_tx.text
                self._mood.heard(in_tx.text)
                await self._send_json({"type": "transcript", "role": "user", "text": in_tx.text})

        out_tx = getattr(sc, "output_transcription", None)
        if out_tx is not None and getattr(out_tx, "text", None):
            self._turn.assistant += out_tx.text
            await self._send_json({"type": "transcript", "role": "assistant", "text": out_tx.text})
            self._mood.spoke(out_tx.text)

        if getattr(sc, "interrupted", False):
            self._mood.end_reply()
            await self._send_json({"type": "interrupted"})

        if getattr(sc, "turn_complete", False):
            self._mood.end_reply()
            await self._send_json({"type": "turn_complete"})
            done = self._turn.take()
            # A preamble emitted on the tool-call turn itself is skipped; the spoken answer
            # arrives as a follow-up turn once `ask_jarvis` returns its FunctionResponse.
            if not done.used_tool:
                self._commit_voice_turn(done)

    def _commit_voice_turn(self, done: _Turn, *, partial: bool = False) -> None:
        assistant = (
            f"{done.assistant}…" if (partial and _has_text(done.assistant)) else done.assistant
        )
        prompted = (
            _is_meaningful(done.user)
            or bool(done.attachments)
            or bool(done.file_markers)
            or done.typed
        )
        if prompted:
            self.recorder.voice_turn(
                done.user,
                assistant,
                done.attachments or None,
                done.file_markers or None,
                typed=done.typed,
            )
            if _has_text(assistant):
                # A proactive reminder merged into the spoken turn is already accounted for.
                self._unprompted = [item for item in self._unprompted if item[0] != "proactive"]
            return
        if not _has_text(assistant) or not self._unprompted:
            return
        kind, _ = self._unprompted.pop(0)
        if kind == "tool":
            # `ask_jarvis` already wrote the authoritative turn to threads.sqlite/episodes.sqlite;
            # post what Gemini actually spoke to the timeline so Chat mirrors the live call.
            self.recorder.timeline("assistant", assistant)

    def _on_tool_call(self, tool_call: Any) -> None:
        for call in getattr(tool_call, "function_calls", None) or []:
            if call.name != "ask_jarvis":
                continue
            self._turn.used_tool = True
            args = call.args or {}
            request = str(args.get("request", "")).strip() or self._turn.user.strip()
            words = self._turn.user.strip()
            attachments = list(self._turn.attachments)
            file_ids = list(self._turn.file_ids)
            typed = self._turn.typed
            self._turn.user = ""
            self._turn.typed = False
            self._turn.attachments.clear()
            self._turn.file_ids.clear()
            self._turn.file_markers.clear()
            logger.info(
                "live ask_jarvis call %s received on connection %d", call.id, self._connection_no
            )
            task = asyncio.create_task(
                self._ask_jarvis(
                    call.id,
                    self._connection_no,
                    request,
                    words,
                    attachments,
                    file_ids,
                    typed=typed,
                )
            )
            self._tools.add(task)
            task.add_done_callback(self._tools.discard)

    async def _ask_jarvis(
        self,
        call_id: str | None,
        connection_no: int,
        request: str,
        words: str,
        attachment_ids: list[str],
        file_ids: list[str],
        *,
        typed: bool = False,
    ) -> None:
        self._running_tools += 1
        try:
            await self._send_json({"type": "tool_status", "state": "running", "name": "ask_jarvis"})
            # The caller's words go to the timeline before the run, so confirm/form blocks the run
            # posts appear below what was asked; and everything said earlier must already be in
            # the thread the run reads.
            if not typed and (_is_meaningful(words) or attachment_ids):
                self.recorder.timeline(
                    "user", words if _is_meaningful(words) else None, attachment_ids or None
                )
            await self.recorder.drain()
            try:
                answer = await self._callbacks.run_turn(request, words, file_ids)
            except Exception:
                logger.exception("live ask_jarvis tool failed")
                answer = TOOL_FAILURE_ANSWER

            delivered = False
            gemini = self._gemini
            # A resumed connection does not know a call id from the one before it, so only the
            # connection that made the call gets a tool response.
            if (
                gemini is not None
                and not self.closed.is_set()
                and connection_no == self._connection_no
            ):
                entry = ("tool", answer) if _has_text(answer) else None
                if entry is not None:
                    self._unprompted.append(entry)
                if self._turn.used_tool and not _has_text(self._turn.assistant):
                    # Silent tool call (no preamble emitted): let the upcoming voiced answer commit.
                    self._turn.used_tool = False
                try:
                    self._sent += 1
                    logger.info(
                        "live ask_jarvis call %s answered on connection %d (index %d)",
                        call_id,
                        self._connection_no,
                        self._sent - 1,
                    )
                    await gemini.send_tool_response(
                        function_responses=[
                            types.FunctionResponse(
                                id=call_id,
                                name="ask_jarvis",
                                response={"result": answer},
                                # Spoken once Jarvis finishes its current sentence, not over it.
                                scheduling=types.FunctionResponseScheduling.WHEN_IDLE,
                            )
                        ]
                    )
                    delivered = True
                except Exception:
                    if entry is not None:
                        with contextlib.suppress(ValueError):
                            self._unprompted.remove(entry)
                    logger.debug("could not deliver tool response to the gemini live session")
            if not delivered:
                if self.closed.is_set():
                    # Call already ended before Gemini could speak it: post the fallback directly
                    # so the caller never loses an in-flight answer.
                    if _has_text(answer):
                        self.recorder.timeline("assistant", answer)
                        await self.recorder.drain()
                    self.memory.undelivered.append(answer)
                else:
                    logger.info("live ask_jarvis call %s answered after a connection swap", call_id)
                    if _has_text(answer):
                        self._unprompted.append(("tool", answer))
                    if self._turn.used_tool and not _has_text(self._turn.assistant):
                        self._turn.used_tool = False
                    self.memory.undelivered.append(answer)
                    await self._deliver_undelivered()
        finally:
            self._running_tools = max(0, self._running_tools - 1)
            if self._running_tools == 0:
                await self._send_json(
                    {"type": "tool_status", "state": "done", "name": "ask_jarvis"}
                )

    async def _deliver_undelivered(self) -> None:
        """Speak tool answers whose call belonged to an earlier connection, as plain content on
        the current one; whatever cannot be sent yet waits for the next connection."""
        async with self._deliver_lock:
            while self.memory.undelivered:
                answer = self.memory.undelivered[0]
                sent = await self.send_content(
                    [
                        types.Part.from_text(
                            text=(
                                f"[Jarvis's answer to Roi's earlier request, which you were "
                                f"waiting on: {answer}. Tell Roi now, without calling "
                                f"ask_jarvis again.]"
                            )
                        )
                    ]
                )
                if not sent:
                    return
                self.memory.undelivered.pop(0)

    async def inject_proactive(self, text: str, *, event: str | None = None) -> bool:
        """Speak a notification that is already on the timeline. It produces no user
        words, so the turn it creates is neither posted nor recorded a second time."""
        tag = event or "update"
        entry = ("proactive", "")
        self._unprompted.append(entry)
        sent = await self.send_content(
            [
                types.Part.from_text(
                    text=(
                        f"[Proactive {tag} already delivered to Roi's timeline: {text}. "
                        "Mention it briefly and naturally in voice without calling ask_jarvis.]"
                    )
                )
            ]
        )
        if not sent:
            with contextlib.suppress(ValueError):
                self._unprompted.remove(entry)
        return sent

    async def _send_mood(self, mood: str) -> None:
        """The client plays frames in order, so the face changes with the words around it, and
        returns to neutral on its own at `turn_complete` or `interrupted`."""
        await self._send_json({"type": "mood", "mood": mood})

    async def _send_json(self, payload: dict[str, Any]) -> None:
        if self.closed.is_set():
            return
        try:
            await self._transport.send_json(payload)
        except Exception:
            self.closed.set()

    async def _send_bytes(self, data: bytes) -> None:
        if self.closed.is_set():
            return
        try:
            await self._transport.send_bytes(data)
        except Exception:
            self.closed.set()
