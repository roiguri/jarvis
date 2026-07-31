"""`POST /v1/push/register` — a device registers (or rotates) its push
token.

The device comes from the caller's own bearer token (`ctx.device_id`),
never from the body — a device may only register itself, the same trust
boundary `messages.py`'s attachment ownership check draws for a different
field. `token_or_topic` is the wire name; `push_registrations.token` is the
column it lands in.
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, status
from starlette.concurrency import run_in_threadpool

from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..push.db import upsert_registration
from ..push.models import PushRegisterRequest

router = APIRouter()


@router.post("/push/register", status_code=status.HTTP_204_NO_CONTENT)
async def register_push(
    body: PushRegisterRequest,
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> None:
    def _write() -> None:
        upsert_registration(conn, ctx.device_id, body.platform, body.token_or_topic)

    # SQLite is blocking, same as every other database-touching handler
    # (architecture §4).
    await run_in_threadpool(_write)
