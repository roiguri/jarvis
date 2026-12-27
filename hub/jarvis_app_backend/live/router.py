"""Client (`WSS /v1/live`) and Bot (`WSS /bot/v1/live/{session_id}`) WebSocket routes."""

from __future__ import annotations

import asyncio
import contextlib

from fastapi import APIRouter, WebSocket
from starlette.concurrency import run_in_threadpool
from starlette.responses import PlainTextResponse

from .. import db
from ..bot.db import enqueue_live_session_update
from ..config import load_config
from ..ids import new_ulid
from .auth import authenticate_ws_agent, authenticate_ws_device
from .relay import (
    WS_CLOSE_AGENT_UNAVAILABLE,
    WS_CLOSE_UNKNOWN_SESSION,
    LiveRelay,
    sanitize_call_id,
    sanitize_mode,
    sanitize_voice,
)

client_router = APIRouter()
bot_router = APIRouter()


async def _deny_unauthorized(websocket: WebSocket) -> None:
    """Reject an unauthenticated WS handshake with a real HTTP 401 before accept."""
    await websocket.send_denial_response(PlainTextResponse("unauthorized", status_code=401))


def _enqueue_live_request(
    session_id: str, voice: str | None, call_id: str | None, mode: str | None = None
) -> int:
    conn = db.connect(load_config().db_path)
    try:
        with db.transaction(conn):
            return enqueue_live_session_update(
                conn, session_id=session_id, voice=voice, call_id=call_id, mode=mode
            )
    finally:
        conn.close()


@client_router.websocket("/live")
async def client_live_ws(
    websocket: WebSocket,
    voice: str | None = None,
    call_id: str | None = None,
    mode: str | None = None,
) -> None:
    """Open a full-duplex Live voice session relayed to the outbound agent. `call_id` is the
    phone's own id for the call, the same across its reconnects."""
    ctx = await authenticate_ws_device(websocket)
    if ctx is None:
        await _deny_unauthorized(websocket)
        return

    await websocket.accept()
    relay: LiveRelay = websocket.app.state.live_relay
    session_id = new_ulid("live_")
    clean_voice = sanitize_voice(voice)
    clean_mode = sanitize_mode(mode)
    slot = relay.register_client(session_id, websocket)

    try:
        if slot.evicted:
            return
        await run_in_threadpool(
            _enqueue_live_request, session_id, clean_voice, sanitize_call_id(call_id), clean_mode
        )
        if slot.evicted:
            return
        await websocket.app.state.update_notifier.notify()

        try:
            await asyncio.wait_for(
                asyncio.shield(slot.agent_ready), timeout=relay.connect_timeout_s
            )
        except TimeoutError:
            if not slot.agent_ready.done():
                slot.agent_ready.cancel()
            relay.release(slot)
            with contextlib.suppress(Exception):
                await websocket.close(code=WS_CLOSE_AGENT_UNAVAILABLE, reason="agent_unavailable")
            return
        except asyncio.CancelledError:
            # Eviction cancels `slot.agent_ready`; propagate external task cancellation (shutdown).
            if not slot.agent_ready.cancelled():
                raise
            return

        await relay.pump_pair(slot)
    finally:
        relay.release(slot)


@bot_router.websocket("/live/{session_id}")
async def bot_live_ws(websocket: WebSocket, session_id: str) -> None:
    """Outbound agent attachment to a waiting client Live session."""
    if not await authenticate_ws_agent(websocket):
        await _deny_unauthorized(websocket)
        return

    await websocket.accept()
    relay: LiveRelay = websocket.app.state.live_relay
    slot = relay.attach_agent(session_id, websocket)
    if slot is None:
        await websocket.close(code=WS_CLOSE_UNKNOWN_SESSION, reason="unknown_session")
        return

    try:
        await slot.done.wait()
    except asyncio.CancelledError:
        relay.release(slot)
        raise
