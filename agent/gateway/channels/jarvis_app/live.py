"""JarvisLiveBridge — thin-shell Gemini 4 Live bridge over Hub's dumb WS relay.

Gateway boundary rule: this module NEVER imports `agent.py`, `episodes`, or
`main.py`. Host callbacks (`LiveCallbacks`) are injected from `agent/main.py`
via `gateway.factory.build_stack()`.
"""

from __future__ import annotations

import asyncio
import contextlib
import io
import json
import logging
import os
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from typing import Any

from google import genai
from google.genai import types
from websockets.asyncio.client import connect as ws_connect
from websockets.exceptions import ConnectionClosed

try:
    from PIL import Image
except ImportError:
    Image = None

from gateway.channels.jarvis_app.client import HubClient

logger = logging.getLogger(__name__)

DEFAULT_LIVE_MODEL = "gemini-4-live"
DEFAULT_LIVE_VOICE = "Charon"
DEFAULT_LIVE_LANGUAGES = ("en-US", "he-IL", "es-ES")

FRAME_MIC_PCM_16K = 0x01
FRAME_VOICE_PCM_24K = 0x02

WS_CLOSE_UNKNOWN_SESSION = 4404

# Noise filter: skip posting/flushing empty or 1-char accidental transcripts.
_MIN_TRANSCRIPT_CHARS = 2


@dataclass(frozen=True)
class LiveCallbacks:
    """Host-injected domain hooks keeping `gateway/` decoupled from `agent.py`."""

    build_prompt: Callable[[], Awaitable[str]]
    run_turn: Callable[[str, list[tuple[str, str]]], Awaitable[str]]
    flush_turns: Callable[[list[tuple[str, str]]], Awaitable[int]]


def _prepare_live_jpeg(raw: bytes, max_edge: int = 1024) -> tuple[bytes, str]:
    """Normalize any uploaded photo (PNG/WebP/high-res camera JPEG) into a <=1024px RGB JPEG."""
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
    if raw[:8] == b"\x89PNG\r\n\x1a\n":
        return raw, "image/png"
    if raw[:4] == b"RIFF" and raw[8:12] == b"WEBP":
        return raw, "image/webp"
    return raw, "image/jpeg"


def _is_meaningful(text: str | None) -> bool:
    return bool(text and len(text.strip()) >= _MIN_TRANSCRIPT_CHARS)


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


def _live_language_codes() -> list[str]:
    raw = os.getenv("JARVIS_LIVE_LANGUAGES", "")
    codes = [c.strip() for c in raw.split(",") if c.strip()]
    return codes or list(DEFAULT_LIVE_LANGUAGES)


def _build_live_config(system_prompt: str, voice: str) -> types.LiveConnectConfig:
    lang_codes = _live_language_codes()
    return types.LiveConnectConfig(
        response_modalities=[types.Modality.AUDIO],
        speech_config=types.SpeechConfig(
            voice_config=types.VoiceConfig(
                prebuilt_voice_config=types.PrebuiltVoiceConfig(voice_name=voice)
            )
        ),
        system_instruction=types.Content(parts=[types.Part.from_text(text=system_prompt)]),
        input_audio_transcription=types.AudioTranscriptionConfig(language_codes=lang_codes),
        output_audio_transcription=types.AudioTranscriptionConfig(language_codes=lang_codes),
        realtime_input_config=types.RealtimeInputConfig(
            automatic_activity_detection=types.AutomaticActivityDetection(
                start_of_speech_sensitivity=types.StartSensitivity.START_SENSITIVITY_LOW,
                prefix_padding_ms=300,
            )
        ),
        tools=[_ask_jarvis_tool()],
    )


class JarvisLiveBridge:
    """Bridges one Hub Live WebSocket session to one Gemini 4 Live session."""

    def __init__(
        self,
        hub_client: HubClient,
        callbacks: LiveCallbacks,
        *,
        model: str | None = None,
        api_key: str | None = None,
        ws_connector: Callable[..., Any] = ws_connect,
        genai_client_factory: Callable[[str], Any] | None = None,
    ) -> None:
        self._hub = hub_client
        self._callbacks = callbacks
        self._model = model or os.getenv("JARVIS_LIVE_MODEL", DEFAULT_LIVE_MODEL)
        self._api_key = api_key or os.getenv("GOOGLE_API_KEY", "")
        self._ws_connector = ws_connector
        self._genai_client_factory = genai_client_factory or self._default_genai_client
        self._active_gemini: Any | None = None
        self._active_ws_closed: asyncio.Event | None = None
        self._active_state: dict[str, Any] | None = None

    @property
    def is_active(self) -> bool:
        return (
            self._active_gemini is not None
            and self._active_ws_closed is not None
            and not self._active_ws_closed.is_set()
        )

    async def inject_proactive(self, text: str, *, event: str | None = None) -> bool:
        """Speak a proactive notification (reminder/heartbeat) on the active Live session.

        Fire-and-forget safe: swallows transport errors and marks the injected turn so
        `turn_complete` does NOT double-post to Hub or double-flush into `pending_voice_turns`
        (the caller already persisted the message to Hub).
        """
        gemini = self._active_gemini
        ws_closed = self._active_ws_closed
        state = self._active_state
        cleaned = (text or "").strip()
        if not cleaned or gemini is None or ws_closed is None or ws_closed.is_set():
            return False
        tag = event or "update"
        prompt = (
            f"[Proactive {tag} already delivered to Roi's timeline: {cleaned}. "
            "Mention it briefly and naturally in voice without calling ask_jarvis.]"
        )
        try:
            if state is not None:
                state["proactive_turn"] = True
            await gemini.send_client_content(
                turns=[types.Content(role="user", parts=[types.Part.from_text(text=prompt)])],
                turn_complete=True,
            )
            return True
        except Exception:
            logger.debug("proactive voice injection skipped (live session unavailable)")
            return False

    @staticmethod
    def _default_genai_client(api_key: str) -> genai.Client:
        return genai.Client(api_key=api_key, http_options={"api_version": "v1beta"})

    async def run_session(self, session_id: str, voice: str | None = None) -> None:
        """Attach outbound to Hub `/bot/v1/live/{session_id}` and bridge to Gemini Live."""
        chosen_voice = (voice or DEFAULT_LIVE_VOICE).strip() or DEFAULT_LIVE_VOICE
        ws_url = self._hub.live_ws_url(session_id)
        headers = self._hub.ws_auth_headers()

        if not self._api_key:
            logger.error("live session %s aborted: GOOGLE_API_KEY not configured", session_id)
            return

        pending_voice_turns: list[tuple[str, str]] = []
        pending_attachments: list[str] = []
        turn_state: dict[str, Any] = {
            "user_buf": "",
            "assistant_buf": "",
            "used_tool": False,
            "proactive_turn": False,
        }
        in_flight_tools: set[asyncio.Task[None]] = set()
        ws_closed = asyncio.Event()

        try:
            async with self._ws_connector(ws_url, additional_headers=headers) as hub_ws:
                system_prompt = await self._callbacks.build_prompt()
                genai_client = self._genai_client_factory(self._api_key)
                live_cfg = _build_live_config(system_prompt, chosen_voice)

                async with genai_client.aio.live.connect(
                    model=self._model, config=live_cfg
                ) as gemini:
                    self._active_gemini = gemini
                    self._active_ws_closed = ws_closed
                    self._active_state = turn_state
                    await self._safe_ws_send_json(
                        hub_ws,
                        ws_closed,
                        {"type": "ready", "voice": chosen_voice, "model": self._model},
                    )
                    await self._bridge_loops(
                        hub_ws=hub_ws,
                        gemini=gemini,
                        ws_closed=ws_closed,
                        state=turn_state,
                        pending_voice_turns=pending_voice_turns,
                        pending_attachments=pending_attachments,
                        in_flight_tools=in_flight_tools,
                    )
        except ConnectionClosed as exc:
            close_code = exc.rcvd.code if exc.rcvd is not None else None
            if close_code == WS_CLOSE_UNKNOWN_SESSION:
                logger.info("live session %s expired before agent attached (4404)", session_id)
            else:
                logger.info("live session %s closed (code=%s)", session_id, close_code)
        except asyncio.CancelledError:
            ws_closed.set()
            raise
        except Exception:
            logger.exception("live session %s failed", session_id)
        finally:
            ws_closed.set()
            if self._active_ws_closed is ws_closed:
                self._active_gemini = None
                self._active_ws_closed = None
                self._active_state = None
            # If the user closed Live mid-sentence (before `turn_complete`),
            # preserve any meaningful partial transcript in the timeline & brain.
            if not turn_state["used_tool"] and not turn_state["proactive_turn"]:
                partial_user = str(turn_state["user_buf"]).strip()
                partial_ai = str(turn_state["assistant_buf"]).strip()
                if _is_meaningful(partial_user) or _is_meaningful(partial_ai):
                    atts = list(pending_attachments)
                    pending_attachments.clear()
                    if _is_meaningful(partial_user):
                        await self._post_live_timeline("user", partial_user, atts or None)
                    if _is_meaningful(partial_ai):
                        await self._post_live_timeline("assistant", f"{partial_ai}…")
                    if _is_meaningful(partial_user) and _is_meaningful(partial_ai):
                        pending_voice_turns.append((partial_user, f"{partial_ai}…"))
            if pending_voice_turns:
                try:
                    await self._callbacks.flush_turns(list(pending_voice_turns))
                    pending_voice_turns.clear()
                except Exception:
                    logger.exception("failed to flush remaining live voice turns")
            # Do NOT cancel in-flight `ask_jarvis` tasks on WS drop: let them
            # finish and fallback-POST their result to Hub so nothing is lost.
            if in_flight_tools:
                await asyncio.gather(*list(in_flight_tools), return_exceptions=True)

    async def _bridge_loops(
        self,
        *,
        hub_ws: Any,
        gemini: Any,
        ws_closed: asyncio.Event,
        state: dict[str, Any],
        pending_voice_turns: list[tuple[str, str]],
        pending_attachments: list[str],
        in_flight_tools: set[asyncio.Task[None]],
    ) -> None:

        async def _hub_to_gemini() -> None:
            try:
                async for raw in hub_ws:
                    if isinstance(raw, (bytes, bytearray)):
                        if len(raw) > 1 and raw[0] == FRAME_MIC_PCM_16K:
                            await gemini.send_realtime_input(
                                audio=types.Blob(
                                    data=bytes(raw[1:]), mime_type="audio/pcm;rate=16000"
                                )
                            )
                    elif isinstance(raw, str):
                        await self._handle_client_json(raw, gemini, pending_attachments)
            except ConnectionClosed:
                return
            finally:
                ws_closed.set()

        async def _gemini_to_hub() -> None:
            while not ws_closed.is_set():
                async for response in gemini.receive():
                    if ws_closed.is_set():
                        return
                    server_content = getattr(response, "server_content", None)
                    if server_content is not None:
                        await self._handle_server_content(
                            server_content,
                            hub_ws,
                            ws_closed,
                            state,
                            pending_voice_turns,
                            pending_attachments,
                        )
                    tool_call = getattr(response, "tool_call", None)
                    if tool_call is not None:
                        for call in getattr(tool_call, "function_calls", None) or []:
                            if call.name != "ask_jarvis":
                                continue
                            state["used_tool"] = True
                            args = call.args or {}
                            req_text = str(args.get("request", "")).strip()
                            if not req_text:
                                req_text = state["user_buf"].strip()
                            user_utterance = state["user_buf"].strip() or req_text
                            state["user_buf"] = ""
                            prior = list(pending_voice_turns)
                            pending_voice_turns.clear()
                            atts = list(pending_attachments)
                            pending_attachments.clear()
                            task = asyncio.create_task(
                                self._run_ask_jarvis_tool(
                                    call_id=call.id,
                                    request_text=req_text,
                                    user_utterance=user_utterance,
                                    prior_turns=prior,
                                    attachment_ids=atts,
                                    hub_ws=hub_ws,
                                    gemini=gemini,
                                    ws_closed=ws_closed,
                                )
                            )
                            in_flight_tools.add(task)
                            task.add_done_callback(in_flight_tools.discard)
                # `gemini.receive()` ends per turn on some SDK versions; loop until closed.

        t_in = asyncio.create_task(_hub_to_gemini())
        t_out = asyncio.create_task(_gemini_to_hub())
        done, pending = await asyncio.wait({t_in, t_out}, return_when=asyncio.FIRST_COMPLETED)
        ws_closed.set()
        for task in pending:
            task.cancel()
            with contextlib.suppress(asyncio.CancelledError, Exception):
                await task
        for task in done:
            with contextlib.suppress(asyncio.CancelledError, Exception):
                await task

    async def _handle_client_json(
        self, raw: str, gemini: Any, pending_attachments: list[str]
    ) -> None:
        try:
            msg = json.loads(raw)
        except json.JSONDecodeError:
            return
        msg_type = msg.get("type")
        if msg_type == "image_attachment":
            att_id = str(msg.get("attachment_id", "")).strip()
            if not att_id:
                return
            try:
                raw_data = await self._hub.download_attachment(att_id)
                raw_bytes = raw_data[0] if isinstance(raw_data, tuple) else raw_data
                img_bytes, mime_type = await asyncio.to_thread(_prepare_live_jpeg, raw_bytes)
                # `gemini-4-live` ignores static images on `send_realtime_input(media/video=...)`;
                # `send_client_content` with `Part.from_bytes` reliably delivers vision context.
                await gemini.send_client_content(
                    turns=[
                        types.Content(
                            role="user",
                            parts=[
                                types.Part.from_bytes(data=img_bytes, mime_type=mime_type),
                                types.Part.from_text(
                                    text=(
                                        "[Roi just shared this photo with you. Briefly acknowledge "
                                        "in one short sentence what you see so he knows you got it.]"
                                    )
                                ),
                            ],
                        )
                    ],
                    turn_complete=True,
                )
                pending_attachments.append(att_id)
                logger.info(
                    "live image_attachment %s sent via client_content (%d bytes, %s)",
                    att_id,
                    len(img_bytes),
                    mime_type,
                )
            except Exception:
                logger.exception("failed to load live image_attachment %s", att_id)
        elif msg_type == "text":
            text = str(msg.get("text", "")).strip()
            if text:
                await gemini.send_client_content(
                    turns=[types.Content(role="user", parts=[types.Part.from_text(text=text)])],
                    turn_complete=True,
                )

    async def _handle_server_content(
        self,
        sc: Any,
        hub_ws: Any,
        ws_closed: asyncio.Event,
        state: dict[str, Any],
        pending_voice_turns: list[tuple[str, str]],
        pending_attachments: list[str],
    ) -> None:
        model_turn = getattr(sc, "model_turn", None)
        if model_turn is not None:
            for part in getattr(model_turn, "parts", None) or []:
                inline = getattr(part, "inline_data", None)
                if inline is not None and getattr(inline, "data", None):
                    await self._safe_ws_send_bytes(
                        hub_ws, ws_closed, bytes([FRAME_VOICE_PCM_24K]) + bytes(inline.data)
                    )

        in_tx = getattr(sc, "input_transcription", None)
        if in_tx is not None and getattr(in_tx, "text", None):
            state["user_buf"] += in_tx.text
            await self._safe_ws_send_json(
                hub_ws, ws_closed, {"type": "transcript", "role": "user", "text": in_tx.text}
            )

        out_tx = getattr(sc, "output_transcription", None)
        if out_tx is not None and getattr(out_tx, "text", None):
            state["assistant_buf"] += out_tx.text
            await self._safe_ws_send_json(
                hub_ws,
                ws_closed,
                {"type": "transcript", "role": "assistant", "text": out_tx.text},
            )

        if getattr(sc, "interrupted", False):
            await self._safe_ws_send_json(hub_ws, ws_closed, {"type": "interrupted"})

        if getattr(sc, "turn_complete", False):
            await self._safe_ws_send_json(hub_ws, ws_closed, {"type": "turn_complete"})
            user_text = state["user_buf"].strip()
            assistant_text = state["assistant_buf"].strip()
            used_tool = state["used_tool"]
            proactive_turn = state.get("proactive_turn", False)
            state["user_buf"] = ""
            state["assistant_buf"] = ""
            state["used_tool"] = False
            state["proactive_turn"] = False
            if (
                not used_tool
                and not proactive_turn
                and _is_meaningful(user_text)
                and _is_meaningful(assistant_text)
            ):
                pending_voice_turns.append((user_text, assistant_text))
                atts = list(pending_attachments)
                pending_attachments.clear()
                await self._post_live_timeline("user", user_text, atts or None)
                await self._post_live_timeline("assistant", assistant_text)

    async def _run_ask_jarvis_tool(
        self,
        *,
        call_id: str | None,
        request_text: str,
        user_utterance: str,
        prior_turns: list[tuple[str, str]],
        attachment_ids: list[str],
        hub_ws: Any,
        gemini: Any,
        ws_closed: asyncio.Event,
    ) -> None:
        await self._safe_ws_send_json(
            hub_ws, ws_closed, {"type": "tool_status", "state": "running", "name": "ask_jarvis"}
        )
        # Post the user's spoken request BEFORE `ask_jarvis()` runs so any
        # mid-turn confirm/form blocks appear below what Roi asked.
        if _is_meaningful(user_utterance) or attachment_ids:
            await self._post_live_timeline(
                "user",
                user_utterance if _is_meaningful(user_utterance) else None,
                attachment_ids or None,
            )
        try:
            answer = await self._callbacks.run_turn(request_text, prior_turns)
        except Exception as exc:
            logger.exception("live ask_jarvis tool failed")
            answer = f"I hit an error running that: {exc}"

        # Always post the assistant's result to the unified Hub timeline — this
        # also acts as the disconnect fallback if the WS closed mid-turn.
        if _is_meaningful(answer):
            await self._post_live_timeline("assistant", answer)

        if not ws_closed.is_set():
            try:
                await gemini.send_tool_response(
                    function_responses=[
                        types.FunctionResponse(
                            id=call_id,
                            name="ask_jarvis",
                            response={"result": answer},
                        )
                    ]
                )
            except Exception:
                logger.debug("could not send tool response to closed gemini live session")
            await self._safe_ws_send_json(
                hub_ws, ws_closed, {"type": "tool_status", "state": "done", "name": "ask_jarvis"}
            )

    async def _post_live_timeline(
        self, role: str, text: str | None, attachment_ids: list[str] | None = None
    ) -> None:
        payload: dict[str, Any] = {"role": role, "meta": {"source": "live"}}
        if text:
            payload["text"] = text
        if attachment_ids:
            payload["attachment_ids"] = attachment_ids
        try:
            await self._hub.send_message(payload)
        except Exception:
            logger.warning("failed to post live timeline message (role=%s)", role, exc_info=True)

    @staticmethod
    async def _safe_ws_send_json(
        hub_ws: Any, ws_closed: asyncio.Event, payload: dict[str, Any]
    ) -> None:
        if ws_closed.is_set():
            return
        try:
            await hub_ws.send(json.dumps(payload))
        except Exception:
            ws_closed.set()

    @staticmethod
    async def _safe_ws_send_bytes(hub_ws: Any, ws_closed: asyncio.Event, data: bytes) -> None:
        if ws_closed.is_set():
            return
        try:
            await hub_ws.send(data)
        except Exception:
            ws_closed.set()
