"""`POST /v1/messages` — the client's send path. `GET /v1/messages` — the
history, cursor-paginated in both directions.

Send is idempotent on `client_msg_id`: replaying the same key returns the
row already stored rather than creating a second one (architecture §5).
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, Query, status

from .. import db
from ..auth.dependencies import AuthContext, auth_conn, require_device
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
def send_message(
    body: SendMessageRequest,
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> Message:
    with db.transaction(conn):
        existing = find_message_by_client_request(conn, body.client_msg_id)
        if existing is not None:
            row = existing
        else:
            row = insert_message(
                conn,
                client_msg_id=body.client_msg_id,
                role="user",
                text=body.text,
                blocks=[b.model_dump(mode="json") for b in body.blocks] if body.blocks else None,
                meta={"source": "user"},
                client_ts=body.client_ts,
            )
    return message_from_row(row)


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
