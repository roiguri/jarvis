"""One-brain Jarvis Live engine (`VAD -> STT -> ask_jarvis -> TTS`).

Implements `LiveEngine` over any `LiveTransport` (`0x01` 16 kHz mic PCM up,
`0x02` 24 kHz voice PCM down, JSON control events), sending transcribed
utterances directly through Jarvis's LangGraph brain via
`LiveCallbacks.run_pipeline_turn` and streaming the reply through `TTSProvider`
using the requested prebuilt voice (e.g. `Charon`).

Gateway boundary rule: never imports `agent.py`, `episodes`, `live_session.py`,
`main.py`, or any concrete channel under `gateway/channels/`. Domain hooks arrive
via `LiveCallbacks`, socket I/O via `LiveTransport`, and optional chat-timeline
or attachment hooks via `on_timeline` / `fetch_attachment`.
"""

from __future__ import annotations

import asyncio
import contextlib
import json
import logging
import time
from collections import deque
from dataclasses import dataclass, field
from typing import Any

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
from voice.stt import STTProvider
from voice.tts import TTSProvider, split_sentences, strip_markdown_for_speech
from voice.vad import FRAME_BYTES, UtteranceDetector, frame_rms

logger = logging.getLogger(__name__)

_FINISH_TURN_TIMEOUT_S = 15.0
_PCM24K_BYTES_PER_SEC = 48_000
_PLAYBACK_PREBUFFER_S = 0.35
DEFAULT_MIN_UTTERANCE_RMS = 0.015


def _utterance_rms_stats(pcm16k: bytes) -> tuple[float, float]:
    """Return `(mean_rms, peak_rms)` across 20 ms frames of 16 kHz mono PCM16."""
    if not pcm16k:
        return 0.0, 0.0
    frame_values = [
        frame_rms(pcm16k[offset : offset + FRAME_BYTES])
        for offset in range(0, len(pcm16k), FRAME_BYTES)
    ]
    return sum(frame_values) / len(frame_values), max(frame_values)


@dataclass
class _PendingTurn:
    seq: int
    text: str
    attachment_ids: list[str] = field(default_factory=list)
    file_ids: list[str] = field(default_factory=list)
    typed: bool = False
    proactive: bool = False
    quoted: str | None = None


@dataclass
class _SttSlot:
    """Ordered slot preserving utterance chronology when concurrent STT calls finish out of order."""

    done: bool = False
    text: str = ""


class PipelineLiveCall:
    """One Live WebSocket session driven by `VAD -> STT -> ask_jarvis -> TTS`."""

    def __init__(
        self,
        *,
        transport: LiveTransport,
        callbacks: LiveCallbacks,
        voice: str,
        vad: UtteranceDetector,
        stt: STTProvider,
        tts: TTSProvider,
        on_timeline: TimelinePoster | None = None,
        fetch_attachment: AttachmentFetcher | None = None,
        genai_client: Any | None = None,
        ready_model: str = "pipeline",
        pace_playback: bool = True,
        min_utterance_rms: float | None = None,
    ) -> None:
        self._transport = transport
        self._callbacks = callbacks
        self._voice = voice
        self._vad = vad
        self._stt = stt
        self._tts = tts
        self._on_timeline = on_timeline
        self._fetch_attachment = fetch_attachment
        self._ready_model = ready_model
        self._pace_playback = pace_playback
        resolved_min_rms = (
            float(getattr(vad, "speech_rms", DEFAULT_MIN_UTTERANCE_RMS))
            if min_utterance_rms is None
            else float(min_utterance_rms)
        )
        if resolved_min_rms < 0:
            raise ValueError("min_utterance_rms must be >= 0")
        self._min_utterance_rms = resolved_min_rms
        self.closed = asyncio.Event()

        self._mood = MoodReader(genai_client, self._send_mood) if genai_client is not None else None
        self._turn_queue: asyncio.Queue[_PendingTurn | None] = asyncio.Queue()
        self._deferred_turn: _PendingTurn | None = None
        self._stt_tasks: set[asyncio.Task[None]] = set()
        self._stt_slots: deque[_SttSlot] = deque()
        self._stt_thinking = False
        self._bg_tasks: set[asyncio.Task[None]] = set()
        self._tts_task: asyncio.Task[None] | None = None
        self._active_turn_task: asyncio.Task[None] | None = None

        self._turn_seq = 0
        self._is_speaking = False
        self._pending_interrupt_note: str | None = None
        self._pending_spoken_parts: list[str] = []
        self._pending_attachments: list[str] = []
        self._pending_file_ids: list[str] = []

    # -- LiveEngine lifecycle ----------------------------------------------------------

    async def run(self) -> None:
        await self._send_json({"type": "ready", "voice": self._voice, "model": self._ready_model})
        reader_task = asyncio.create_task(self._transport_reader())
        worker_task = asyncio.create_task(self._turn_worker())
        try:
            await asyncio.wait({reader_task, worker_task}, return_when=asyncio.FIRST_COMPLETED)
        finally:
            self.closed.set()
            reader_task.cancel()
            with contextlib.suppress(asyncio.CancelledError, Exception):
                await reader_task
            await self._finish(worker_task)

    async def _finish(self, worker_task: asyncio.Task[None]) -> None:
        self._cancel_tts()
        for task in list(self._stt_tasks):
            if not task.done():
                task.cancel()
        if self._stt_tasks:
            await asyncio.gather(*list(self._stt_tasks), return_exceptions=True)
        for task in list(self._bg_tasks):
            if not task.done():
                task.cancel()
        if self._bg_tasks:
            await asyncio.gather(*list(self._bg_tasks), return_exceptions=True)

        # Signal `_turn_worker` to stop once any in-flight `ask_jarvis` turn or mid-TTS
        # cancellation finishes posting its outcome to the timeline. Shield the worker instead
        # of cancelling an active `run_owner_turn` coroutine so the per-thread lock is never
        # released while a worker thread is still running.
        self._turn_queue.put_nowait(None)
        if not worker_task.done():
            try:
                await asyncio.wait_for(asyncio.shield(worker_task), timeout=_FINISH_TURN_TIMEOUT_S)
            except TimeoutError:
                logger.warning(
                    "pipeline live shutdown timed out after %.1fs waiting for active turn",
                    _FINISH_TURN_TIMEOUT_S,
                )
                if self._active_turn_task is None or self._active_turn_task.done():
                    worker_task.cancel()
                    with contextlib.suppress(asyncio.CancelledError, Exception):
                        await worker_task

        if self._mood is not None:
            await self._mood.close()

    # -- Inbound WS pump ---------------------------------------------------------------

    async def _transport_reader(self) -> None:
        async for raw in self._transport.receive():
            if self.closed.is_set():
                return
            if isinstance(raw, (bytes, bytearray)):
                if len(raw) > 1 and raw[0] == FRAME_MIC_PCM_16K:
                    self._on_mic_pcm(bytes(raw[1:]))
            elif isinstance(raw, str):
                await self._on_client_json(raw)

    def _is_busy(self) -> bool:
        """True while Jarvis is thinking/running tools or actively speaking TTS."""
        return self._is_speaking or (
            self._active_turn_task is not None and not self._active_turn_task.done()
        )

    def _on_mic_pcm(self, pcm16k: bytes) -> None:
        events = self._vad.feed(pcm16k, speaking=self._is_busy())
        spawned_utterance = False
        for ev in events:
            if ev.kind == "barge_in":
                if self._cancel_tts():
                    logger.info("pipeline barge-in cancelled active TTS")
            elif ev.kind == "utterance" and ev.pcm:
                rms_mean, rms_peak = _utterance_rms_stats(ev.pcm)
                active_rms = ev.active_rms_mean if ev.active_rms_mean is not None else rms_mean
                if self._min_utterance_rms > 0 and active_rms < self._min_utterance_rms:
                    logger.info(
                        "pipeline dropped low-energy utterance "
                        "(audio %.2fs, active_rms=%.4f < %.4f, rms_mean=%.4f, rms_peak=%.4f)",
                        len(ev.pcm) / 32_000.0,
                        active_rms,
                        self._min_utterance_rms,
                        rms_mean,
                        rms_peak,
                    )
                    continue
                spawned_utterance = True
                slot = _SttSlot()
                self._stt_slots.append(slot)
                self._stt_thinking = True
                task = asyncio.create_task(
                    self._transcribe_and_enqueue(
                        ev.pcm,
                        slot,
                        active_rms=active_rms,
                        rms_mean=rms_mean,
                        rms_peak=rms_peak,
                    )
                )
                self._stt_tasks.add(task)
                task.add_done_callback(self._stt_tasks.discard)
        # If VAD stopped recording after a sub-threshold click (dropped without an utterance)
        # while a prior clause or STT thinking cue was held, flush or clear thinking now.
        if not spawned_utterance and not self._vad.is_recording and not self._stt_slots:
            if self._pending_spoken_parts:
                self._flush_pending_spoken()
                self._stt_thinking = False
            elif self._stt_thinking and self._active_turn_task is None:
                self._stt_thinking = False
                bg = asyncio.create_task(
                    self._send_json({"type": "tool_status", "state": "done", "name": "stt"})
                )
                self._bg_tasks.add(bg)
                bg.add_done_callback(self._bg_tasks.discard)

    async def _on_client_json(self, raw: str) -> None:
        try:
            msg = json.loads(raw)
        except json.JSONDecodeError:
            return
        msg_type = msg.get("type")
        if msg_type == "image_attachment":
            att_id = str(msg.get("attachment_id", "")).strip()
            if not ATT_ID_RE.match(att_id):
                logger.warning(
                    "ignoring invalid pipeline live image attachment_id: %r", att_id[:40]
                )
                return
            saved = await self._persist_attachment(att_id)
            if saved is not None:
                self._pending_attachments.append(att_id)
                self._pending_file_ids.append(saved[0])
        elif msg_type == "clear_pending_photos":
            self._take_pending_photos()
        elif msg_type == "send_pending_photos":
            if not self._pending_attachments:
                return
            attachments, file_ids = self._take_pending_photos()
            self._turn_seq += 1
            self._turn_queue.put_nowait(
                _PendingTurn(
                    seq=self._turn_seq,
                    text=(
                        "[Roi just shared this photo with you. Briefly acknowledge in one "
                        "short sentence what you see so he knows you got it.]"
                    ),
                    attachment_ids=attachments,
                    file_ids=file_ids,
                )
            )

    async def _persist_attachment(self, att_id: str) -> tuple[str, str] | None:
        if not ATT_ID_RE.match(att_id):
            return None
        if self._fetch_attachment is None or self._callbacks.save_attachment is None:
            return None
        try:
            raw_bytes = await self._fetch_attachment(att_id)
        except Exception:
            logger.exception("failed to download live image %s", att_id)
            return None
        if not raw_bytes:
            return None
        try:
            return await self._callbacks.save_attachment(raw_bytes, "image/jpeg", att_id)
        except Exception:
            logger.exception("failed to save live image %s to file store", att_id)
            return None

    def _take_pending_photos(self) -> tuple[list[str], list[str]]:
        attachments = list(self._pending_attachments)
        file_ids = list(self._pending_file_ids)
        self._pending_attachments.clear()
        self._pending_file_ids.clear()
        return attachments, file_ids

    # -- STT -> turn queue -------------------------------------------------------------

    def _flush_pending_spoken(self) -> bool:
        if not self._pending_spoken_parts or self.closed.is_set():
            return False
        parts = list(self._pending_spoken_parts)
        self._pending_spoken_parts.clear()
        combined = " ".join(parts).strip()
        if not combined:
            return False
        if len(parts) > 1:
            logger.info("pipeline coalesced %d spoken fragments into one turn", len(parts))
        # If a previous reply started TTS while this STT was in flight, stop stale playback.
        self._cancel_tts()
        attachments, file_ids = self._take_pending_photos()
        self._turn_seq += 1
        self._turn_queue.put_nowait(
            _PendingTurn(
                seq=self._turn_seq,
                text=combined,
                attachment_ids=attachments,
                file_ids=file_ids,
            )
        )
        return True

    async def _drain_stt_slots(self) -> None:
        while self._stt_slots and self._stt_slots[0].done:
            ready = self._stt_slots.popleft()
            if self.closed.is_set():
                continue
            if ready.text:
                caption_chunk = f" {ready.text}" if self._pending_spoken_parts else ready.text
                await self._send_json({"type": "transcript", "role": "user", "text": caption_chunk})
                if self._mood is not None:
                    self._mood.heard(ready.text)
                self._pending_spoken_parts.append(ready.text)

        if self.closed.is_set():
            return
        # If the user is already speaking a continuation clause (or an earlier STT slot is still
        # running), hold completed clauses so all fragments merge in utterance order.
        if self._vad.is_recording or self._stt_slots:
            return

        enqueued = self._flush_pending_spoken()
        if enqueued:
            self._stt_thinking = False
        elif self._stt_thinking and self._active_turn_task is None:
            self._stt_thinking = False
            await self._send_json({"type": "tool_status", "state": "done", "name": "stt"})

    async def _transcribe_and_enqueue(
        self,
        pcm16k: bytes,
        slot: _SttSlot,
        *,
        active_rms: float | None = None,
        rms_mean: float | None = None,
        rms_peak: float | None = None,
    ) -> None:
        # Show thinking right as VAD closes the utterance so there is no dead gap during STT.
        await self._send_json({"type": "tool_status", "state": "running", "name": "stt"})
        t0 = time.monotonic()
        audio_s = len(pcm16k) / 32_000.0
        text = ""
        try:
            text = (await self._stt.transcribe(pcm16k)).strip()
        except asyncio.CancelledError:
            slot.done = True
            raise
        except Exception:
            logger.exception("pipeline STT failed")
        else:
            if rms_mean is None or rms_peak is None:
                rms_mean, rms_peak = _utterance_rms_stats(pcm16k)
            if active_rms is None:
                active_rms = rms_mean
            logger.info(
                "pipeline STT %.2fs (%d chars, audio %.2fs, "
                "active_rms=%.4f rms_mean=%.4f rms_peak=%.4f)",
                time.monotonic() - t0,
                len(text),
                audio_s,
                active_rms,
                rms_mean,
                rms_peak,
            )
        slot.text = text
        slot.done = True
        await self._drain_stt_slots()

    # -- LiveEngine injections ---------------------------------------------------------

    async def inject_typed(self, text: str, image_ids: list[str], quoted: str | None) -> bool:
        if self.closed.is_set():
            return False
        cleaned = text.strip()
        saved_ids: list[str] = []
        for att_id in image_ids:
            saved = await self._persist_attachment(att_id)
            if saved is not None:
                saved_ids.append(saved[0])
        if not cleaned and not saved_ids:
            return False
        if cleaned and self._mood is not None:
            self._mood.heard(cleaned)
        self._turn_seq += 1
        self._turn_queue.put_nowait(
            _PendingTurn(
                seq=self._turn_seq,
                text=cleaned or "[Photo shared in chat]",
                file_ids=saved_ids,
                typed=True,
                quoted=quoted,
            )
        )
        return True

    async def inject_proactive(self, text: str, *, event: str | None = None) -> bool:
        cleaned = (text or "").strip()
        if not cleaned or self.closed.is_set():
            return False
        # Proactive sends are already on the timeline and in the thread; voice them directly.
        self._turn_queue.put_nowait(_PendingTurn(seq=self._turn_seq, text=cleaned, proactive=True))
        return True

    # -- Turn execution & TTS playback -------------------------------------------------

    async def _turn_worker(self) -> None:
        while not self.closed.is_set():
            if self._deferred_turn is not None:
                item: _PendingTurn | None = self._deferred_turn
                self._deferred_turn = None
                from_queue = False
            else:
                item = await self._turn_queue.get()
                from_queue = True
            try:
                if item is None:
                    return
                if not item.proactive and not item.typed:
                    item = self._coalesce_queued_spoken(item)
                if item.proactive:
                    await self._run_proactive(item.text)
                else:
                    await self._run_turn(item)
            except asyncio.CancelledError:
                raise
            except Exception:
                logger.exception("pipeline live turn failed")
            finally:
                if from_queue:
                    self._turn_queue.task_done()

    def _coalesce_queued_spoken(self, first: _PendingTurn) -> _PendingTurn:
        """Merge consecutive queued spoken user turns so a split pause stays one turn."""
        merged_texts = [first.text]
        merged_atts = list(first.attachment_ids)
        merged_files = list(first.file_ids)
        latest_seq = first.seq
        while True:
            try:
                nxt = self._turn_queue.get_nowait()
            except asyncio.QueueEmpty:
                break
            self._turn_queue.task_done()
            if nxt is None:
                self._turn_queue.put_nowait(None)
                break
            if nxt.proactive or nxt.typed:
                self._deferred_turn = nxt
                break
            merged_texts.append(nxt.text)
            merged_atts.extend(nxt.attachment_ids)
            merged_files.extend(nxt.file_ids)
            latest_seq = nxt.seq
        if len(merged_texts) == 1:
            return first
        logger.info("pipeline merged %d queued spoken turns", len(merged_texts))
        return _PendingTurn(
            seq=latest_seq,
            text=" ".join(merged_texts),
            attachment_ids=merged_atts,
            file_ids=merged_files,
        )

    async def _run_proactive(self, text: str) -> None:
        if self.closed.is_set():
            return
        self._tts_task = asyncio.create_task(self._speak(text, post_timeline=False))
        with contextlib.suppress(asyncio.CancelledError):
            await self._tts_task

    async def _run_turn(self, item: _PendingTurn) -> None:
        if not item.typed:
            is_silent_photo = bool(item.attachment_ids) and item.text.startswith(
                "[Roi just shared this photo"
            )
            await self._post_timeline(
                "user",
                None if is_silent_photo else item.text,
                item.attachment_ids or None,
            )

        prompt_input = self._compose_turn_input(item)
        await self._send_json({"type": "tool_status", "state": "running", "name": "ask_jarvis"})

        async def _invoke_brain() -> str:
            if self._callbacks.run_pipeline_turn is not None:
                return await self._callbacks.run_pipeline_turn(prompt_input, item.file_ids)
            return await self._callbacks.run_turn(prompt_input, item.text, item.file_ids)

        self._active_turn_task = asyncio.create_task(_invoke_brain())
        try:
            answer = await self._active_turn_task
        except asyncio.CancelledError:
            raise
        except Exception:
            logger.exception("pipeline ask_jarvis turn failed")
            answer = TOOL_FAILURE_ANSWER
        finally:
            self._active_turn_task = None
            await self._send_json({"type": "tool_status", "state": "done", "name": "ask_jarvis"})

        answer = (answer or "").strip()
        if not answer:
            return

        # If the caller spoke again while `ask_jarvis` was running, this turn is already committed
        # to `threads.sqlite` and `episodes.sqlite`. Post its authoritative answer to the timeline
        # so nothing is lost, skip stale TTS, and let the superseding turn run immediately.
        if self.closed.is_set() or self._turn_seq > item.seq:
            await self._post_timeline("assistant", answer)
            return

        self._tts_task = asyncio.create_task(self._speak(answer, post_timeline=True))
        with contextlib.suppress(asyncio.CancelledError):
            await self._tts_task

    def _compose_turn_input(self, item: _PendingTurn) -> str:
        parts: list[str] = []
        if self._pending_interrupt_note:
            parts.append(self._pending_interrupt_note)
            self._pending_interrupt_note = None
        if item.quoted:
            parts.append(f'[Replying to: "{item.quoted.strip()[:300]}"]')
        parts.append(item.text)
        return "\n\n".join(parts)

    async def _speak(self, text: str, *, post_timeline: bool) -> None:
        spoken_clean = strip_markdown_for_speech(text)
        sentences = split_sentences(spoken_clean)
        if not sentences:
            if post_timeline and text.strip():
                await self._post_timeline("assistant", text)
            return

        async def _synth_chunks(sentence: str) -> list[bytes]:
            return [chunk async for chunk in self._tts.synthesize(sentence, voice=self._voice)]

        self._is_speaking = True
        spoken_so_far: list[str] = []
        interrupted = False
        playhead_end = 0.0
        sent_audio_s = 0.0
        loop = asyncio.get_running_loop()
        current_task: asyncio.Task[list[bytes]] | None = None
        next_task: asyncio.Task[list[bytes]] | None = asyncio.create_task(
            _synth_chunks(sentences[0])
        )
        try:
            for idx, sentence in enumerate(sentences):
                current_task = next_task
                assert current_task is not None
                if idx + 1 < len(sentences):
                    next_task = asyncio.create_task(_synth_chunks(sentences[idx + 1]))
                else:
                    next_task = None

                chunks = await current_task
                if not chunks:
                    continue
                spoken_so_far.append(sentence)
                await self._send_json({"type": "transcript", "role": "assistant", "text": sentence})
                if self._mood is not None:
                    self._mood.spoke(sentence)
                for pcm_chunk in chunks:
                    now = loop.time()
                    chunk_s = len(pcm_chunk) / _PCM24K_BYTES_PER_SEC
                    await self._send_bytes(bytes([FRAME_VOICE_PCM_24K]) + pcm_chunk)
                    sent_audio_s += chunk_s
                    playhead_end = max(now, playhead_end) + chunk_s
                    if self._pace_playback:
                        wait_s = playhead_end - _PLAYBACK_PREBUFFER_S - loop.time()
                        if wait_s > 0:
                            await asyncio.sleep(wait_s)
                        else:
                            await asyncio.sleep(0)
                    else:
                        await asyncio.sleep(0)
            # Keep `_is_speaking = True` until the client's buffered tail finishes playing so
            # barge-in stays responsive and speaker echo remains gated behind `barge_in_rms`.
            if self._pace_playback and playhead_end > 0.0:
                tail_s = playhead_end - loop.time()
                if tail_s > 0:
                    await asyncio.sleep(tail_s)
        except asyncio.CancelledError:
            interrupted = True
            raise
        except Exception:
            logger.exception("pipeline TTS failed")
        finally:
            for task in (current_task, next_task):
                if task is None:
                    continue
                if not task.done():
                    task.cancel()
                with contextlib.suppress(asyncio.CancelledError, Exception):
                    await task
            self._is_speaking = False
            logger.info(
                "pipeline TTS done (%.2fs audio, interrupted=%s)", sent_audio_s, interrupted
            )
            if self._mood is not None:
                self._mood.end_reply()
            if interrupted:
                prefix = " ".join(spoken_so_far).strip()
                if prefix:
                    self._pending_interrupt_note = f'[Interrupted after speaking: "{prefix}…"]'
                await self._send_json({"type": "interrupted"})
                if post_timeline:
                    await self._post_timeline("assistant", f"{prefix}…" if prefix else text)
            else:
                await self._send_json({"type": "turn_complete"})
                if post_timeline:
                    await self._post_timeline("assistant", text)

    def _cancel_tts(self) -> bool:
        if self._tts_task is not None and not self._tts_task.done():
            self._tts_task.cancel()
            return True
        return False

    # -- Transport & optional timeline helpers -----------------------------------------

    async def _post_timeline(
        self, role: str, text: str | None, attachment_ids: list[str] | None = None
    ) -> None:
        if self._on_timeline is None or (not text and not attachment_ids):
            return
        try:
            await self._on_timeline(role, text, attachment_ids)
        except Exception:
            logger.warning("failed to post pipeline live message (role=%s)", role, exc_info=True)

    async def _send_mood(self, mood: str) -> None:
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
