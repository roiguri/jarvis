"""The bot API (`Bearer <AGENT_TOKEN>`, architecture §5) — the agent-facing
surface.

`GET /bot/v1/updates` is the agent's long-poll: it returns whatever is queued
and, for now, returns immediately rather than waiting. The offset *is* the ack:
polling past an update stamps `delivered_at` on its message and emits
`message_updated`, which is what drives the client's ✓✓. The agent opts into
nothing — the poll it already makes is the signal.
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, Query, Request
from starlette.concurrency import run_in_threadpool

from ..auth.agent import require_agent
from ..auth.dependencies import auth_conn
from ..bot import db as bot_db
from ..bot.models import BotUpdate
from ..messages.db import message_from_row
from ..messages.models import Message

router = APIRouter()


@router.get("/updates", response_model=list[BotUpdate])
async def get_updates(
    request: Request,
    offset: int = Query(default=0, ge=0),
    _: None = Depends(require_agent),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> list[BotUpdate]:
    # The stamp/delete/select touch SQLite and can wait on the write lock, so
    # they run off the loop — same discipline as every other DB handler (§4).
    newly_stamped, updates = await run_in_threadpool(bot_db.fetch_and_ack, conn, offset)

    # Back on the loop, the one place the event hub may be touched: each message
    # this poll acked gets its delivered_at receipt as a message_updated.
    hub = request.app.state.event_hub
    for row in newly_stamped:
        msg = message_from_row(row)
        hub.publish({"id": msg.id, "type": "message_updated", "data": msg.model_dump(mode="json")})

    return [
        BotUpdate(
            update_id=row["id"],
            type=row["type"],
            message=Message.model_validate_json(row["payload"]),
        )
        for row in updates
    ]
