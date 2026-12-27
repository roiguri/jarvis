"""Single-slot in-memory WebSocket rendezvous and dumb frame relay.

Mirrors `apps/relay.py` (`QueryRelay`): the update asking the agent to attach
rides the durable `bot_updates` queue while the live socket pairing lives only
in this process. Max 1 active Live session at a time; a new client connect
evicts any prior session (`4409 replaced`) so Wi-Fi <-> 5G reconnects never
stall behind a half-open socket.
"""

from __future__ import annotations

import asyncio
import contextlib
import logging
import re
from dataclasses import dataclass, field

from fastapi import WebSocket, WebSocketDisconnect

_log = logging.getLogger(__name__)

LIVE_CONNECT_TIMEOUT_S = 10.0
MAX_WS_FRAME_BYTES = 65_536

WS_CLOSE_UNKNOWN_SESSION = 4404
WS_CLOSE_AGENT_UNAVAILABLE = 4408
WS_CLOSE_REPLACED = 4409
WS_CLOSE_MESSAGE_TOO_BIG = 1009

_VOICE_RE = re.compile(r"^[A-Za-z0-9_-]{1,32}$")
_CALL_ID_RE = re.compile(r"^[A-Za-z0-9_-]{8,64}$")
_MODE_RE = re.compile(r"^[A-Za-z0-9_-]{1,32}$")


def sanitize_voice(raw: str | None) -> str | None:
    """Validate optional voice hint by charset/length only — Hub stays dumb on
    Gemini voice names."""
    if not raw:
        return None
    cleaned = raw.strip()
    if not cleaned or not _VOICE_RE.match(cleaned):
        return None
    return cleaned


def sanitize_mode(raw: str | None) -> str | None:
    """Validate optional Live engine mode hint by charset/length only — Hub stays
    dumb on agent engine names."""
    if not raw:
        return None
    cleaned = raw.strip()
    if not cleaned or not _MODE_RE.match(cleaned):
        return None
    return cleaned


def sanitize_call_id(raw: str | None) -> str | None:
    """Validate the phone's optional per-call id by charset/length only. Hub never interprets
    it: it only carries it to the agent, which resumes that call's Gemini session."""
    cleaned = (raw or "").strip()
    return cleaned if _CALL_ID_RE.match(cleaned) else None


@dataclass
class LiveSessionSlot:
    session_id: str
    client_ws: WebSocket
    agent_ready: asyncio.Future[WebSocket]
    agent_ws: WebSocket | None = None
    evicted: bool = False
    done: asyncio.Event = field(default_factory=asyncio.Event)


async def _safe_close(ws: WebSocket | None, code: int = 1000, reason: str = "") -> None:
    if ws is None:
        return
    with contextlib.suppress(Exception):
        await ws.close(code=code, reason=reason)


class LiveRelay:
    """Process-lifetime single-slot rendezvous on `app.state.live_relay`."""

    def __init__(
        self,
        connect_timeout_s: float = LIVE_CONNECT_TIMEOUT_S,
        max_frame_bytes: int = MAX_WS_FRAME_BYTES,
    ) -> None:
        self._slot: LiveSessionSlot | None = None
        self._connect_timeout_s = connect_timeout_s
        self._max_frame_bytes = max_frame_bytes
        self._evict_tasks: set[asyncio.Task[None]] = set()

    @property
    def connect_timeout_s(self) -> float:
        return self._connect_timeout_s

    @property
    def max_frame_bytes(self) -> int:
        return self._max_frame_bytes

    async def _evict_slot(self, previous: LiveSessionSlot) -> None:
        """Close both sides of an evicted slot with `4409` before waking `bot_live_ws`."""
        try:
            await asyncio.gather(
                _safe_close(previous.client_ws, WS_CLOSE_REPLACED, "replaced"),
                _safe_close(previous.agent_ws, WS_CLOSE_REPLACED, "replaced"),
                return_exceptions=True,
            )
        finally:
            previous.done.set()

    def register_client(self, session_id: str, client_ws: WebSocket) -> LiveSessionSlot:
        """Install `session_id` as the sole active Live slot, evicting any
        previous pending or active session in a background task so a half-open
        mobile socket can never stall the replacement reconnect."""
        previous = self._slot
        loop = asyncio.get_running_loop()
        slot = LiveSessionSlot(
            session_id=session_id,
            client_ws=client_ws,
            agent_ready=loop.create_future(),
        )
        self._slot = slot
        if previous is not None:
            previous.evicted = True
            if not previous.agent_ready.done():
                previous.agent_ready.cancel()
            task = asyncio.create_task(self._evict_slot(previous))
            self._evict_tasks.add(task)
            task.add_done_callback(self._evict_tasks.discard)
        return slot

    def attach_agent(self, session_id: str, agent_ws: WebSocket) -> LiveSessionSlot | None:
        """Pair an inbound agent socket with the waiting client slot.

        Returns `None` if `session_id` is unknown, already paired, or expired
        (the caller closes with `4404`).
        """
        slot = self._slot
        if slot is None or slot.session_id != session_id:
            return None
        if slot.agent_ws is not None or slot.agent_ready.done():
            return None
        slot.agent_ws = agent_ws
        slot.agent_ready.set_result(agent_ws)
        return slot

    def release(self, slot: LiveSessionSlot) -> None:
        """Release `slot` if it is still the current one and wake `bot_live_ws`
        (unless `_evict_slot` owns closing it with `4409` first)."""
        if self._slot is slot:
            self._slot = None
        if not slot.evicted:
            slot.done.set()

    def active_session_id(self) -> str | None:
        return self._slot.session_id if self._slot is not None else None

    async def pump_pair(self, slot: LiveSessionSlot) -> None:
        """Forward binary and text frames verbatim between client and agent
        until either side closes, errors, or exceeds `max_frame_bytes`."""
        client_ws = slot.client_ws
        agent_ws = slot.agent_ws
        if agent_ws is None:
            return

        async def _forward(src: WebSocket, dst: WebSocket, direction: str) -> None:
            try:
                while True:
                    message = await src.receive()
                    msg_type = message.get("type")
                    if msg_type == "websocket.disconnect":
                        return
                    if msg_type != "websocket.receive":
                        continue
                    raw_bytes = message.get("bytes")
                    if raw_bytes is not None:
                        if len(raw_bytes) > self._max_frame_bytes:
                            await _safe_close(src, WS_CLOSE_MESSAGE_TOO_BIG, "frame_too_large")
                            return
                        await dst.send_bytes(raw_bytes)
                    else:
                        raw_text = message.get("text")
                        if raw_text is not None:
                            if (
                                len(raw_text) > self._max_frame_bytes
                                or len(raw_text.encode("utf-8")) > self._max_frame_bytes
                            ):
                                await _safe_close(src, WS_CLOSE_MESSAGE_TOO_BIG, "frame_too_large")
                                return
                            await dst.send_text(raw_text)
            except WebSocketDisconnect:
                return
            except asyncio.CancelledError:
                raise
            except Exception:
                _log.debug("live relay %s stopped", direction, exc_info=True)
                return

        c2a = asyncio.create_task(_forward(client_ws, agent_ws, "client->agent"))
        a2c = asyncio.create_task(_forward(agent_ws, client_ws, "agent->client"))
        try:
            await asyncio.wait({c2a, a2c}, return_when=asyncio.FIRST_COMPLETED)
        finally:
            for task in (c2a, a2c):
                if not task.done():
                    task.cancel()
            for task in (c2a, a2c):
                with contextlib.suppress(asyncio.CancelledError, Exception):
                    await task
            if not slot.evicted:
                await _safe_close(client_ws, 1000)
                await _safe_close(agent_ws, 1000)
