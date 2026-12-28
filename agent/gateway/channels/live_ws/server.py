"""Generic direct Live voice WebSocket channel (`WS /v1/live`).

Exposes Jarvis's channel-agnostic `PipelineLiveCall` over a FastAPI WebSocket
for household home voice satellites (wall panels, wake-word satellites, etc.).

Gateway boundary rule: never imports `agent.py`, `tools/`, `main.py`, or any
sibling channel under `gateway/channels/`. Domain callbacks are injected by the
host via `gateway.factory.create_live_ws_router`.
"""

from __future__ import annotations

import asyncio
import contextlib
import hmac
import json
import logging
import os
import time
from collections.abc import AsyncIterator, Callable
from dataclasses import dataclass
from typing import Any

from fastapi import APIRouter, WebSocket, WebSocketDisconnect

import principals
from gateway.base import LiveCallbacks
from gateway.live.gemini import DEFAULT_LIVE_VOICE
from gateway.live.pipeline import PipelineLiveCall
from gateway.live.transport import FRAME_MIC_PCM_16K
from voice.stt import GeminiSTT, STTProvider
from voice.tts import GeminiTTS, TTSProvider
from voice.vad import EnergyUtteranceDetector, UtteranceDetector, frame_rms

logger = logging.getLogger(__name__)

CHANNEL_NAME = "live_ws"
MAX_BINARY_FRAME_BYTES = 64 * 1024
DEFAULT_IDLE_TIMEOUT_S = 60.0
DEFAULT_PING_INTERVAL_S = 20.0
DEFAULT_INITIAL_SKILLS: tuple[str, ...] = ("home_assistant",)
DEFAULT_ACTIVITY_RMS = 0.015

WS_CLOSE_IDLE_TIMEOUT = 1000
WS_CLOSE_FRAME_TOO_LARGE = 1009
WS_CLOSE_BACKEND_ERROR = 1011
WS_CLOSE_REPLACED = 4001
WS_CLOSE_UNAUTHORIZED = 4401
WS_CLOSE_FORBIDDEN = 4403

LiveWSCallbacksFactory = Callable[[principals.Caller, set[str] | None], LiveCallbacks]


def parse_live_ws_tokens(raw: str | None) -> dict[str, str]:
    """Parse ``LIVE_WS_TOKENS`` (``sender_id:secret,...``) into ``{sender_id: secret}``.

    Malformed entries are skipped with a warning that never prints secret values.
    """
    if not raw:
        return {}
    tokens: dict[str, str] = {}
    for entry in raw.split(","):
        cleaned = entry.strip()
        if not cleaned:
            continue
        if ":" not in cleaned:
            logger.warning("Ignoring malformed LIVE_WS_TOKENS entry (missing ':' separator)")
            continue
        sender_id, secret = cleaned.split(":", 1)
        sender_id = sender_id.strip()
        secret = secret.strip()
        if not sender_id or not secret:
            logger.warning("Ignoring malformed LIVE_WS_TOKENS entry (empty sender_id or secret)")
            continue
        tokens[sender_id] = secret
    return tokens


def _parse_float_env(
    name: str,
    default: float | None,
    *,
    allow_zero: bool = False,
) -> float | None:
    raw = os.getenv(name)
    if raw is None or not raw.strip():
        return default
    try:
        value = float(raw.strip())
    except ValueError:
        logger.warning("Invalid %s=%r; using default %r", name, raw, default)
        return default
    if value < 0 or (not allow_zero and value == 0):
        logger.warning(
            "%s %s=%r; using default %r",
            "Negative" if allow_zero else "Non-positive",
            name,
            raw,
            default,
        )
        return default
    return value


def _parse_initial_skills_env(
    name: str = "LIVE_WS_INITIAL_SKILLS",
    default: tuple[str, ...] = DEFAULT_INITIAL_SKILLS,
) -> tuple[str, ...]:
    raw = os.getenv(name)
    if raw is None:
        return default
    return tuple(s.strip() for s in raw.split(",") if s.strip())


def _extract_token(websocket: WebSocket) -> str | None:
    """Extract bearer token from ``Authorization: Bearer <token>`` or ``X-Live-Token``."""
    auth = websocket.headers.get("authorization")
    if auth:
        scheme, _, value = auth.strip().partition(" ")
        if scheme.lower() == "bearer" and value.strip():
            return value.strip()
    alt = websocket.headers.get("x-live-token")
    if alt and alt.strip():
        return alt.strip()
    return None


def _authenticate(token: str | None, tokens: dict[str, str]) -> str | None:
    """Constant-time lookup of ``sender_id`` by presented token."""
    if not token or not tokens:
        return None
    matched_sender: str | None = None
    for sender_id, expected in tokens.items():
        if hmac.compare_digest(token, expected) and matched_sender is None:
            matched_sender = sender_id
    return matched_sender


class FastAPILiveTransport:
    """`LiveTransport` adapter over a FastAPI `WebSocket` with size, idle, and eviction guards."""

    def __init__(
        self,
        websocket: WebSocket,
        *,
        sender_id: str,
        idle_timeout_s: float = DEFAULT_IDLE_TIMEOUT_S,
        max_frame_bytes: int = MAX_BINARY_FRAME_BYTES,
        activity_rms: float = DEFAULT_ACTIVITY_RMS,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._ws = websocket
        self._sender_id = sender_id
        self._idle_timeout_s = idle_timeout_s
        self._max_frame_bytes = max_frame_bytes
        self._activity_rms = activity_rms
        self._clock = clock
        self._last_activity = clock()
        self._in_turn = False
        self._evicted = asyncio.Event()
        self._closed = False

    def evict(self) -> None:
        """Signal the receive loop to terminate because a newer socket replaced this one."""
        self._evicted.set()

    async def close(self, code: int = WS_CLOSE_IDLE_TIMEOUT, reason: str = "") -> None:
        if self._closed:
            return
        self._closed = True
        with contextlib.suppress(Exception):
            await self._ws.close(code=code, reason=reason)

    async def receive(self) -> AsyncIterator[bytes | str]:
        while not self._evicted.is_set() and not self._closed:
            remaining = self._idle_timeout_s - (self._clock() - self._last_activity)
            if remaining <= 0:
                if self._in_turn:
                    wait_s = min(1.0, max(0.05, self._idle_timeout_s))
                else:
                    logger.info(
                        "live_ws idle timeout after %.1fs for sender=%s",
                        self._idle_timeout_s,
                        self._sender_id,
                    )
                    await self.close(code=WS_CLOSE_IDLE_TIMEOUT, reason="idle_timeout")
                    return
            else:
                wait_s = remaining

            recv_task = asyncio.create_task(self._ws.receive())
            evict_task = asyncio.create_task(self._evicted.wait())
            try:
                done, _ = await asyncio.wait(
                    {recv_task, evict_task},
                    timeout=wait_s,
                    return_when=asyncio.FIRST_COMPLETED,
                )
            finally:
                for task in (recv_task, evict_task):
                    if not task.done():
                        task.cancel()
                        with contextlib.suppress(asyncio.CancelledError, Exception):
                            await task

            if self._evicted.is_set():
                return
            if not done:
                continue

            try:
                msg = recv_task.result()
            except (WebSocketDisconnect, RuntimeError):
                return

            if msg.get("type") == "websocket.disconnect":
                return

            data = msg.get("bytes")
            if data is not None:
                if len(data) > self._max_frame_bytes:
                    logger.warning(
                        "live_ws oversized binary frame (%d > %d bytes) for sender=%s",
                        len(data),
                        self._max_frame_bytes,
                        self._sender_id,
                    )
                    await self.close(code=WS_CLOSE_FRAME_TOO_LARGE, reason="frame_too_large")
                    return
                if len(data) > 1 and data[0] == FRAME_MIC_PCM_16K:
                    if frame_rms(data[1:]) >= self._activity_rms:
                        self._last_activity = self._clock()
                yield data
                continue

            text = msg.get("text")
            if text is not None:
                if len(text.encode("utf-8")) > self._max_frame_bytes:
                    logger.warning(
                        "live_ws oversized text frame for sender=%s",
                        self._sender_id,
                    )
                    await self.close(code=WS_CLOSE_FRAME_TOO_LARGE, reason="frame_too_large")
                    return
                if self._handle_keepalive_ping(text):
                    await self.send_json({"type": "pong"})
                    continue
                self._last_activity = self._clock()
                yield text

    @staticmethod
    def _handle_keepalive_ping(raw: str) -> bool:
        try:
            parsed = json.loads(raw)
        except json.JSONDecodeError:
            return False
        return isinstance(parsed, dict) and parsed.get("type") == "ping"

    async def send_json(self, payload: dict[str, Any]) -> None:
        if self._closed:
            return
        msg_type = payload.get("type")
        if msg_type == "tool_status":
            state = payload.get("state")
            if state == "running":
                self._in_turn = True
            elif state == "done":
                self._in_turn = False
        elif msg_type in ("turn_complete", "interrupted"):
            self._in_turn = False
        if msg_type not in ("ready", "pong"):
            self._last_activity = self._clock()
        await self._ws.send_text(json.dumps(payload))

    async def send_bytes(self, data: bytes) -> None:
        if self._closed:
            return
        self._last_activity = self._clock()
        await self._ws.send_bytes(data)


@dataclass
class _ActiveSession:
    transport: FastAPILiveTransport

    async def evict(self) -> None:
        self.transport.evict()
        await self.transport.close(code=WS_CLOSE_REPLACED, reason="replaced")


class LiveWSServer:
    """Manages authenticated household `WS /v1/live` sessions."""

    def __init__(
        self,
        callbacks_factory: LiveWSCallbacksFactory,
        *,
        tokens: dict[str, str] | None = None,
        registry_provider: Callable[[], principals.PrincipalRegistry] = principals.get_registry,
        api_key: str | None = None,
        voice: str | None = None,
        idle_timeout_s: float | None = None,
        max_frame_bytes: int = MAX_BINARY_FRAME_BYTES,
        speech_rms: float | None = None,
        barge_in_rms: float | None = None,
        min_utterance_rms: float | None = None,
        default_initial_skills: tuple[str, ...] | None = None,
        vad_factory: Callable[[], UtteranceDetector] | None = None,
        stt_provider: STTProvider | None = None,
        tts_provider: TTSProvider | None = None,
        clock: Callable[[], float] = time.monotonic,
        pace_playback: bool = True,
    ) -> None:
        self._callbacks_factory = callbacks_factory
        self._tokens_override = tokens
        self._registry_provider = registry_provider
        self._api_key = os.getenv("GOOGLE_API_KEY", "") if api_key is None else api_key
        self._voice = (
            voice or os.getenv("LIVE_WS_VOICE", DEFAULT_LIVE_VOICE)
        ).strip() or DEFAULT_LIVE_VOICE
        resolved_idle = (
            idle_timeout_s
            if idle_timeout_s is not None
            else _parse_float_env("LIVE_WS_IDLE_TIMEOUT_S", DEFAULT_IDLE_TIMEOUT_S)
        )
        self._idle_timeout_s = (
            resolved_idle if resolved_idle is not None else DEFAULT_IDLE_TIMEOUT_S
        )
        self._max_frame_bytes = max_frame_bytes
        self._speech_rms = (
            speech_rms if speech_rms is not None else _parse_float_env("LIVE_WS_SPEECH_RMS", None)
        )
        self._barge_in_rms = (
            barge_in_rms
            if barge_in_rms is not None
            else _parse_float_env("LIVE_WS_BARGE_IN_RMS", None)
        )
        self._min_utterance_rms = (
            min_utterance_rms
            if min_utterance_rms is not None
            else _parse_float_env("LIVE_WS_MIN_UTTERANCE_RMS", None, allow_zero=True)
        )
        self._default_initial_skills = (
            default_initial_skills
            if default_initial_skills is not None
            else _parse_initial_skills_env()
        )
        self._vad_factory = vad_factory
        self._stt_provider = stt_provider
        self._tts_provider = tts_provider
        self._clock = clock
        self._pace_playback = pace_playback
        self._active: dict[str, _ActiveSession] = {}

    def _tokens(self) -> dict[str, str]:
        if self._tokens_override is not None:
            return self._tokens_override
        return parse_live_ws_tokens(os.getenv("LIVE_WS_TOKENS"))

    def _build_vad(self) -> UtteranceDetector:
        if self._vad_factory is not None:
            return self._vad_factory()
        vad_kwargs: dict[str, float] = {}
        if self._speech_rms is not None:
            vad_kwargs["speech_rms"] = self._speech_rms
        if self._barge_in_rms is not None:
            vad_kwargs["barge_in_rms"] = self._barge_in_rms
        return EnergyUtteranceDetector(**vad_kwargs)

    def _resolve_initial_skills(self, caller: principals.Caller) -> set[str] | None:
        skills = caller.initial_skills or self._default_initial_skills
        return set(skills) if skills else None

    async def handle_websocket(self, websocket: WebSocket) -> None:
        token = _extract_token(websocket)
        sender_id = _authenticate(token, self._tokens())
        if sender_id is None:
            logger.warning("live_ws rejected unauthenticated connection")
            await websocket.close(code=WS_CLOSE_UNAUTHORIZED, reason="unauthorized")
            return

        caller = self._registry_provider().resolve(CHANNEL_NAME, sender_id=sender_id)
        if caller is None or caller.tier != principals.HOUSEHOLD_TIER:
            logger.warning(
                "live_ws rejected sender=%s (resolved=%s, tier=%s)",
                sender_id,
                caller.id if caller else None,
                caller.tier if caller else None,
            )
            await websocket.close(code=WS_CLOSE_FORBIDDEN, reason="forbidden")
            return

        needs_api_key = self._stt_provider is None or self._tts_provider is None
        if needs_api_key and not self._api_key:
            logger.error("live_ws aborted for sender=%s: GOOGLE_API_KEY not configured", sender_id)
            await websocket.close(code=WS_CLOSE_BACKEND_ERROR, reason="voice_backend_unconfigured")
            return

        await websocket.accept()

        transport = FastAPILiveTransport(
            websocket,
            sender_id=sender_id,
            idle_timeout_s=self._idle_timeout_s,
            max_frame_bytes=self._max_frame_bytes,
            activity_rms=(
                self._speech_rms if self._speech_rms is not None else DEFAULT_ACTIVITY_RMS
            ),
            clock=self._clock,
        )
        session = _ActiveSession(transport=transport)

        prev = self._active.get(sender_id)
        self._active[sender_id] = session
        try:
            if prev is not None:
                logger.info("live_ws evicting previous active session for sender=%s", sender_id)
                await prev.evict()
            if self._active.get(sender_id) is not session:
                await transport.close(code=WS_CLOSE_REPLACED, reason="replaced")
                return

            initial_skills = self._resolve_initial_skills(caller)
            callbacks = self._callbacks_factory(caller, initial_skills)
            stt = self._stt_provider or GeminiSTT(api_key=self._api_key)
            tts = self._tts_provider or GeminiTTS(api_key=self._api_key)
            vad = self._build_vad()

            call = PipelineLiveCall(
                transport=transport,
                callbacks=callbacks,
                voice=self._voice,
                vad=vad,
                stt=stt,
                tts=tts,
                on_timeline=None,
                fetch_attachment=None,
                genai_client=None,
                ready_model=f"pipeline:{getattr(tts, 'model', 'tts')}",
                pace_playback=self._pace_playback,
                min_utterance_rms=self._min_utterance_rms,
            )
            logger.info(
                "live_ws session started (sender=%s, principal=%s, room=%s, skills=%s)",
                sender_id,
                caller.id,
                caller.room,
                sorted(initial_skills) if initial_skills else [],
            )
            await call.run()
        except WebSocketDisconnect:
            pass
        except asyncio.CancelledError:
            raise
        except Exception:
            logger.exception("live_ws session failed for sender=%s", sender_id)
        finally:
            if self._active.get(sender_id) is session:
                self._active.pop(sender_id, None)
            await transport.close()
            logger.info("live_ws session ended (sender=%s)", sender_id)

    def create_router(self) -> APIRouter:
        router = APIRouter()

        @router.websocket("/v1/live")
        async def live_ws_endpoint(websocket: WebSocket) -> None:
            await self.handle_websocket(websocket)

        return router


def create_live_ws_router(
    callbacks_factory: LiveWSCallbacksFactory,
    **kwargs: Any,
) -> APIRouter:
    """Build the FastAPI APIRouter exposing ``WS /v1/live``."""
    return LiveWSServer(callbacks_factory, **kwargs).create_router()
