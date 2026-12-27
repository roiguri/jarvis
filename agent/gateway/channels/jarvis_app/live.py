"""Hub adapter for Jarvis Live voice calls (`JarvisLiveBridge` + `HubLiveTransport`).

Connects outbound to Hub's `/bot/v1/live/{session_id}` WebSocket, wraps it in the
channel-agnostic `LiveTransport` + optional Hub timeline/attachment hooks, and runs the
selected `LiveEngine` (`GeminiLiveCall` or `PipelineLiveCall`) from `gateway.live`.

Gateway boundary rule: this module NEVER imports `agent.py`, `episodes`, or `main.py`.
Host callbacks (`LiveCallbacks`) are injected from `agent/main.py` via `gateway.factory.build_stack()`.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
from collections.abc import AsyncIterator, Awaitable, Callable
from dataclasses import dataclass
from typing import Any

from google import genai
from websockets.asyncio.client import connect as ws_connect
from websockets.exceptions import ConnectionClosed

from gateway.base import LiveCallbacks as LiveCallbacks
from gateway.channels.jarvis_app.client import HubClient
from gateway.live.gemini import (
    DEFAULT_LIVE_MODE as DEFAULT_LIVE_MODE,
)
from gateway.live.gemini import (
    DEFAULT_LIVE_MODEL as DEFAULT_LIVE_MODEL,
)
from gateway.live.gemini import (
    DEFAULT_LIVE_VOICE as DEFAULT_LIVE_VOICE,
)
from gateway.live.gemini import (
    MODE_GEMINI_LIVE as MODE_GEMINI_LIVE,
)
from gateway.live.gemini import (
    MODE_PIPELINE as MODE_PIPELINE,
)
from gateway.live.gemini import (
    ROTATE_AFTER_ENV as ROTATE_AFTER_ENV,
)
from gateway.live.gemini import (
    CallMemory as CallMemory,
)
from gateway.live.gemini import (
    GeminiLiveCall as GeminiLiveCall,
)
from gateway.live.gemini import (
    TurnRecorder as TurnRecorder,
)
from gateway.live.gemini import (
    _build_live_config as _build_live_config,
)
from gateway.live.gemini import (
    _has_unexpected_script as _has_unexpected_script,
)
from gateway.live.gemini import (
    _parse_rotate_after as _parse_rotate_after,
)
from gateway.live.pipeline import PipelineLiveCall
from gateway.live.transport import (
    FRAME_MIC_PCM_16K as FRAME_MIC_PCM_16K,
)
from gateway.live.transport import (
    FRAME_VOICE_PCM_24K as FRAME_VOICE_PCM_24K,
)
from gateway.live.transport import (
    TOOL_FAILURE_ANSWER as TOOL_FAILURE_ANSWER,
)
from gateway.live.transport import (
    AttachmentFetcher,
    LiveEngine,
    TimelinePoster,
)
from voice.stt import GeminiSTT, STTProvider
from voice.tts import GeminiTTS, TTSProvider
from voice.vad import EnergyUtteranceDetector, UtteranceDetector

logger = logging.getLogger(__name__)

WS_CLOSE_UNKNOWN_SESSION = 4404

# How long a phone call's resume state outlives its last socket. Covers a Wi-Fi <-> mobile
# hand-over; Gemini itself keeps a resumption handle valid for 2 h.
CALL_MEMORY_TTL_S = 10 * 60.0


class HubLiveTransport:
    """`LiveTransport` adapter over an outbound `websockets` connection to Hub."""

    def __init__(self, hub_ws: Any) -> None:
        self._hub_ws = hub_ws

    async def receive(self) -> AsyncIterator[bytes | str]:
        try:
            async for raw in self._hub_ws:
                yield raw
        except ConnectionClosed:
            return

    async def send_json(self, payload: dict[str, Any]) -> None:
        await self._hub_ws.send(json.dumps(payload))

    async def send_bytes(self, data: bytes) -> None:
        await self._hub_ws.send(data)


def make_hub_timeline_poster(hub: HubClient) -> TimelinePoster:
    """Mirror finalized Live turns into Hub's chat timeline."""

    async def _post(role: str, text: str | None, attachment_ids: list[str] | None = None) -> None:
        if not text and not attachment_ids:
            return
        payload: dict[str, Any] = {"role": role, "meta": {"source": "live"}}
        if text:
            payload["text"] = text
        if attachment_ids:
            payload["attachment_ids"] = attachment_ids
        try:
            await hub.send_message(payload)
        except Exception:
            logger.warning("failed to post live timeline message (role=%s)", role, exc_info=True)

    return _post


def make_hub_attachment_fetcher(hub: HubClient) -> AttachmentFetcher:
    """Download mid-call photo attachments from Hub."""

    async def _fetch(att_id: str) -> bytes | None:
        return await hub.download_attachment(att_id)

    return _fetch


@dataclass(frozen=True)
class LiveEngineContext:
    """Per-session inputs handed to a `LiveEngineFactory` when Hub pairs a Live socket."""

    hub: HubClient
    hub_ws: Any
    callbacks: LiveCallbacks
    voice: str
    call_id: str | None
    mode: str
    clock: Callable[[], float]


LiveEngineFactory = Callable[[LiveEngineContext], Awaitable[LiveEngine]]


class JarvisLiveBridge:
    """Attaches to Hub for each requested Live session and runs it through a `LiveEngine`."""

    def __init__(
        self,
        hub_client: HubClient,
        callbacks: LiveCallbacks,
        *,
        model: str | None = None,
        api_key: str | None = None,
        ws_connector: Callable[..., Any] = ws_connect,
        genai_client_factory: Callable[[str], Any] | None = None,
        clock: Callable[[], float] = time.monotonic,
        engines: dict[str, LiveEngineFactory] | None = None,
        vad_factory: Callable[[], UtteranceDetector] = EnergyUtteranceDetector,
        stt_provider: STTProvider | None = None,
        tts_provider: TTSProvider | None = None,
    ) -> None:
        self._hub = hub_client
        self._callbacks = callbacks
        self._model = model or os.getenv("JARVIS_LIVE_MODEL", DEFAULT_LIVE_MODEL)
        self._api_key = os.getenv("GOOGLE_API_KEY", "") if api_key is None else api_key
        self._ws_connector = ws_connector
        self._genai_client_factory = genai_client_factory or self._default_genai_client
        self._clock = clock
        self._vad_factory = vad_factory
        self._stt_provider = stt_provider
        self._tts_provider = tts_provider
        rotate = os.getenv(ROTATE_AFTER_ENV, "").strip()
        self._rotate_after_s = _parse_rotate_after(rotate)
        self._calls: dict[str, CallMemory] = {}
        self._active: LiveEngine | None = None
        self._engines: dict[str, LiveEngineFactory] = {
            MODE_GEMINI_LIVE: self._build_gemini_engine,
            MODE_PIPELINE: self._build_pipeline_engine,
            **(engines or {}),
        }

    @property
    def is_active(self) -> bool:
        return self._active is not None and not self._active.closed.is_set()

    @property
    def supported_modes(self) -> tuple[str, ...]:
        return tuple(self._engines.keys())

    async def inject_proactive(self, text: str, *, event: str | None = None) -> bool:
        """Speak a proactive notification (reminder/heartbeat) on the active call, if any.
        Fire-and-forget safe: False when there is no call to speak on."""
        call = self._active
        cleaned = (text or "").strip()
        if not cleaned or call is None or call.closed.is_set():
            return False
        return await call.inject_proactive(cleaned, event=event)

    async def inject_typed(self, text: str, image_ids: list[str], quoted: str | None) -> bool:
        """Hand a typed chat message to the active call; False when there is none to take it."""
        call = self._active
        if call is None or call.closed.is_set():
            return False
        return await call.inject_typed(text, image_ids, quoted)

    @staticmethod
    def _default_genai_client(api_key: str) -> genai.Client:
        return genai.Client(api_key=api_key, http_options={"api_version": "v1beta"})

    def _resolve_mode(self, mode: str | None) -> tuple[str, LiveEngineFactory]:
        requested = (mode or DEFAULT_LIVE_MODE).strip() or DEFAULT_LIVE_MODE
        factory = self._engines.get(requested)
        if factory is not None:
            return requested, factory
        logger.warning("unknown live mode %r; falling back to %s", requested, DEFAULT_LIVE_MODE)
        return DEFAULT_LIVE_MODE, self._engines[DEFAULT_LIVE_MODE]

    async def _build_gemini_engine(self, ctx: LiveEngineContext) -> LiveEngine:
        memory = await self._memory_for(ctx.call_id, ctx.voice, ctx.mode)
        return GeminiLiveCall(
            transport=HubLiveTransport(ctx.hub_ws),
            callbacks=ctx.callbacks,
            genai_client=self._genai_client_factory(self._api_key),
            model=self._model,
            memory=memory,
            on_timeline=make_hub_timeline_poster(ctx.hub),
            fetch_attachment=make_hub_attachment_fetcher(ctx.hub),
            clock=ctx.clock,
            rotate_after_s=self._rotate_after_s,
        )

    async def _build_pipeline_engine(self, ctx: LiveEngineContext) -> LiveEngine:
        stt = self._stt_provider or GeminiSTT(api_key=self._api_key)
        tts = self._tts_provider or GeminiTTS(api_key=self._api_key)
        genai_client = self._genai_client_factory(self._api_key) if self._api_key else None
        return PipelineLiveCall(
            transport=HubLiveTransport(ctx.hub_ws),
            callbacks=ctx.callbacks,
            voice=ctx.voice,
            vad=self._vad_factory(),
            stt=stt,
            tts=tts,
            on_timeline=make_hub_timeline_poster(ctx.hub),
            fetch_attachment=make_hub_attachment_fetcher(ctx.hub),
            genai_client=genai_client,
            ready_model=f"pipeline:{getattr(tts, 'model', 'tts')}",
        )

    async def run_session(
        self,
        session_id: str,
        voice: str | None = None,
        call_id: str | None = None,
        mode: str | None = None,
    ) -> None:
        """Attach outbound to Hub `/bot/v1/live/{session_id}` and run the selected Live engine.

        A `call_id` the agent has seen recently resumes that call's Gemini session; without
        one (or once it has expired) the session starts fresh with a newly built prompt.
        """
        chosen_mode, factory = self._resolve_mode(mode)
        needs_gemini_key = factory == self._build_gemini_engine or (
            factory == self._build_pipeline_engine
            and (self._stt_provider is None or self._tts_provider is None)
        )
        if needs_gemini_key and not self._api_key:
            logger.error("live session %s aborted: GOOGLE_API_KEY not configured", session_id)
            return
        chosen_voice = (voice or DEFAULT_LIVE_VOICE).strip() or DEFAULT_LIVE_VOICE
        ws_url = self._hub.live_ws_url(session_id)
        headers = self._hub.ws_auth_headers()

        call: LiveEngine | None = None
        try:
            async with self._ws_connector(ws_url, additional_headers=headers) as hub_ws:
                ctx = LiveEngineContext(
                    hub=self._hub,
                    hub_ws=hub_ws,
                    callbacks=self._callbacks,
                    voice=chosen_voice,
                    call_id=call_id,
                    mode=chosen_mode,
                    clock=self._clock,
                )
                call = await factory(ctx)
                self._active = call
                await call.run()
        except ConnectionClosed as exc:
            close_code = exc.rcvd.code if exc.rcvd is not None else None
            if close_code == WS_CLOSE_UNKNOWN_SESSION:
                logger.info("live session %s expired before agent attached (4404)", session_id)
            else:
                logger.info("live session %s closed (code=%s)", session_id, close_code)
        except asyncio.CancelledError:
            raise
        except Exception:
            logger.exception("live session %s failed", session_id)
        finally:
            if call is not None and self._active is call:
                self._active = None

    async def _memory_for(
        self, call_id: str | None, voice: str, mode: str = DEFAULT_LIVE_MODE
    ) -> CallMemory:
        now = self._clock()
        for key in [k for k, m in self._calls.items() if now - m.last_seen > CALL_MEMORY_TTL_S]:
            del self._calls[key]
        existing = self._calls.get(call_id) if call_id else None
        if existing is not None and existing.voice == voice and existing.mode == mode:
            existing.last_seen = now
            return existing
        memory = CallMemory(
            system_prompt=await self._callbacks.build_prompt(),
            voice=voice,
            mode=mode,
            last_seen=now,
        )
        if call_id:
            self._calls[call_id] = memory
        return memory
