"""`POST /v1/messages` — the client's send path.

Idempotent on `client_msg_id`: replaying the same key returns the row already
stored rather than creating a second one (architecture §5).
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, status

from .. import db
from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..messages.db import find_message_by_client_request, insert_message, message_from_row
from ..messages.models import Message, SendMessageRequest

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
