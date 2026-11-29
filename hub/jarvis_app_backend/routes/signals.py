"""`PUT`/`DELETE /v1/signals/{kind}` — a paired device publishes or clears one
of its typed ambient signals (starting with `next_alarm`).

The device comes strictly from the caller's bearer token (`ctx.device_id`),
never from the request body, so a device may only publish or clear its own
signals. Unchanged payloads refresh `observed_at`/`updated_at` in SQLite
without enqueuing a redundant `bot_updates` row.
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, Request, status
from starlette.concurrency import run_in_threadpool

from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..signals.db import delete_signal, upsert_signal
from ..signals.models import DeviceSignal, PutSignalRequest, SignalKind

router = APIRouter()


@router.put("/signals/{kind}", response_model=DeviceSignal)
async def put_signal(
    kind: SignalKind,
    body: PutSignalRequest,
    request: Request,
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> DeviceSignal:
    def _write() -> tuple[DeviceSignal, bool]:
        return upsert_signal(
            conn,
            device_id=ctx.device_id,
            kind=kind,
            payload=body.payload,
            observed_at=body.observed_at,
        )

    signal, enqueued = await run_in_threadpool(_write)
    if enqueued:
        await request.app.state.update_notifier.notify()
    return signal


@router.delete("/signals/{kind}", status_code=status.HTTP_204_NO_CONTENT)
async def clear_signal(
    kind: SignalKind,
    request: Request,
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> None:
    def _delete() -> bool:
        return delete_signal(conn, device_id=ctx.device_id, kind=kind)

    deleted = await run_in_threadpool(_delete)
    if deleted:
        await request.app.state.update_notifier.notify()
