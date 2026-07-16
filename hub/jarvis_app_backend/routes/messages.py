"""`POST /v1/messages` — the client's send path. `GET /v1/messages` — the
history, cursor-paginated in both directions.

Send is idempotent on `client_msg_id`: replaying the same key returns the
row already stored rather than creating a second one (architecture §5), and
only a genuinely new row publishes a `message_created` event — a replay must
not hand a subscriber a second copy of something it already saw.
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, Query, Request, status
from starlette.concurrency import run_in_threadpool

from .. import db
from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..bot.db import enqueue_message_update
from ..errors import ApiException
from ..messages.db import (
    DEFAULT_PAGE_LIMIT,
    find_message_by_client_request,
    get_page,
    insert_message,
    message_from_row,
)
from ..messages.models import Message, MessagesPage, SendMessageRequest

router = APIRouter()


@router.post("/messages", response_model=Message, status_code=status.HTTP_201_CREATED)
async def send_message(
    body: SendMessageRequest,
    request: Request,
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> Message:
    def _write() -> tuple[sqlite3.Row, bool]:
        with db.transaction(conn):
            existing = find_message_by_client_request(conn, body.client_msg_id)
            if existing is not None:
                return existing, False
            row = insert_message(
                conn,
                client_msg_id=body.client_msg_id,
                role="user",
                text=body.text,
                blocks=[b.model_dump(mode="json") for b in body.blocks] if body.blocks else None,
                meta={"source": "user"},
                client_ts=body.client_ts,
            )
            # In the same transaction as the insert, so the message and the
            # agent's copy of it commit together — never a message the agent
            # will never see, nor an update pointing at a message that rolled
            # back. Only a genuinely new user message enqueues; a replay above
            # returns early and adds nothing.
            enqueue_message_update(conn, row)
            return row, True

    # SQLite is blocking, and this can wait on `BEGIN IMMEDIATE`'s write lock
    # for as long as `busy_timeout` allows — off the loop, same as every other
    # database-touching handler (architecture §4).
    row, is_new = await run_in_threadpool(_write)
    message = message_from_row(row)
    if is_new:
        # Back on the loop, having returned from `run_in_threadpool` — the one
        # place `EventHub.publish` and the notifier may be touched.
        request.app.state.event_hub.publish(
            {"id": message.id, "type": "message_created", "data": message.model_dump(mode="json")}
        )
        # Wake any agent hanging on `GET /bot/v1/updates`: `_write` enqueued a
        # bot_update, and it is committed now that the threadpool call returned.
        await request.app.state.update_notifier.notify()
    return message


@router.get("/messages", response_model=MessagesPage)
def get_messages(
    since_id: int | None = Query(default=None),
    before_id: int | None = Query(default=None),
    limit: int = Query(default=DEFAULT_PAGE_LIMIT, ge=1),
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> MessagesPage:
    """History, oldest-first. No cursor = the newest page; `before_id` =
    older; `since_id` = newer (catch-up).

    `since_id` and `before_id` are mutually exclusive rather than
    combinable: combining them would need the two cursors to agree which
    end `limit` counts from and which direction `has_more` points, and
    nothing needs that — a 422 is cheaper than a second set of semantics to
    get right.
    """
    if since_id is not None and before_id is not None:
        raise ApiException(
            422,
            "validation_error",
            "Pass at most one of `since_id` or `before_id`.",
        )

    rows, has_more = get_page(conn, since_id=since_id, before_id=before_id, limit=limit)
    return MessagesPage(items=[message_from_row(r) for r in rows], has_more=has_more)
