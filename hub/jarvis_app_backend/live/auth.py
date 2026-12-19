"""Short-lived WebSocket authentication helpers for Live Mode.

HTTP auth dependencies (`require_device` / `require_agent`) take a `Request`
and, for devices, hold an `auth_conn` SQLite connection for the entire handler
lifetime. A Live WebSocket stays open for minutes, so we validate credentials
in a short-lived threadpool DB call and close the connection *before*
`websocket.accept()`.
"""

from __future__ import annotations

import secrets

from fastapi import WebSocket
from starlette.concurrency import run_in_threadpool

from .. import db
from ..auth import db as auth_db
from ..auth.dependencies import AuthContext
from ..auth.tokens import hash_token, tokens_equal
from ..config import load_config


def _extract_bearer(websocket: WebSocket) -> str | None:
    header = websocket.headers.get("authorization", "")
    scheme, _, token = header.partition(" ")
    if scheme.lower() != "bearer" or not token:
        return None
    return token


def _verify_device_token(token: str) -> AuthContext | None:
    conn = db.connect(load_config().db_path)
    try:
        token_hash = hash_token(token)
        row = auth_db.get_device_by_token_hash(conn, token_hash)
        if row is None or not tokens_equal(row["token_hash"], token_hash):
            return None
        if row["revoked_at"] is not None:
            return None
        user = auth_db.get_user(conn, row["user_id"])
        if user is None:
            return None
        auth_db.touch_device(conn, row["device_id"])
        return AuthContext(user_id=user["user_id"], device_id=row["device_id"])
    finally:
        conn.close()


async def authenticate_ws_device(websocket: WebSocket) -> AuthContext | None:
    """Validate a device bearer token on a WebSocket handshake without keeping
    any SQLite connection open."""
    token = _extract_bearer(websocket)
    if token is None:
        return None
    return await run_in_threadpool(_verify_device_token, token)


def authenticate_ws_agent(websocket: WebSocket) -> bool:
    """Validate the static `AGENT_TOKEN` bearer on a bot WebSocket handshake."""
    token = _extract_bearer(websocket)
    if token is None:
        return False
    configured = load_config().agent_token
    if not configured:
        return False
    return secrets.compare_digest(token, configured)
