"""Short-lived WebSocket authentication for Live Mode.

The HTTP dependencies (`require_device` / `require_agent`) take a `Request` and, for devices,
hold an `auth_conn` SQLite connection for the whole handler. A Live WebSocket stays open for
minutes, so the same checks run here in a short threadpool DB call that closes its connection
*before* `websocket.accept()`.
"""

from __future__ import annotations

from fastapi import WebSocket
from starlette.concurrency import run_in_threadpool

from .. import db
from ..auth.agent import check_agent_token
from ..auth.dependencies import AuthContext, bearer_token, resolve_device
from ..config import load_config
from ..errors import ApiException


def _verify_device(header: str) -> AuthContext | None:
    try:
        token = bearer_token(header)
    except ApiException:
        return None
    conn = db.connect(load_config().db_path)
    try:
        return resolve_device(conn, token)
    except ApiException:
        return None
    finally:
        conn.close()


async def authenticate_ws_device(websocket: WebSocket) -> AuthContext | None:
    """Validate a device bearer token on a WebSocket handshake without keeping any SQLite
    connection open."""
    return await run_in_threadpool(_verify_device, websocket.headers.get("authorization", ""))


def _verify_agent(header: str) -> bool:
    try:
        check_agent_token(header)
    except ApiException:
        return False
    return True


async def authenticate_ws_agent(websocket: WebSocket) -> bool:
    """Validate the static `AGENT_TOKEN` bearer on a bot WebSocket handshake off the event loop."""
    return await run_in_threadpool(_verify_agent, websocket.headers.get("authorization", ""))
