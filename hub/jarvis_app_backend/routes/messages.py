"""`POST /v1/messages` — the client's send path. `GET /v1/messages` — the
history, cursor-paginated in both directions.

Send is idempotent on `client_msg_id`: replaying the same key returns the
row already stored rather than creating a second one (architecture §5), and
only a genuinely new row publishes a `message_created` event — a replay must
not hand a subscriber a second copy of something it already saw.

`attachment_ids` rides the same transaction as the insert: every id must
already exist and belong to the sending device — an attachment another
device uploaded is not a caller's to attach (the trust boundary) — and the
count is capped before either check runs, since a caller who sent too many
ids gets the cheap answer without a database round trip.
"""

from __future__ import annotations

import sqlite3

from fastapi import APIRouter, Depends, Query, Request, status
from starlette.concurrency import run_in_threadpool

from .. import db
from ..attachments.db import get_attachments_by_ids, link_attachments_to_message
from ..auth.dependencies import AuthContext, auth_conn, require_device
from ..bot.db import enqueue_message_update
from ..config import load_config
from ..errors import ApiException
from ..messages.db import (
    DEFAULT_PAGE_LIMIT,
    find_message_by_client_request,
    get_message,
    get_page,
    insert_message,
    message_from_row,
    messages_from_rows,
)
from ..messages.models import Message, MessagesPage, SendMessageRequest
from ..messages.quote import build_reply_quote

router = APIRouter()


def _validate_attachment_ids(
    conn: sqlite3.Connection, attachment_ids: list[str], device_id: str
) -> None:
    """Every id must resolve to a row owned by `device_id`. Raises the first
    problem found rather than collecting all of them — a 422 that names one
    bad id is enough for a client to fix its request and retry."""
    by_id = {row["id"]: row for row in get_attachments_by_ids(conn, attachment_ids)}
    for attachment_id in attachment_ids:
        row = by_id.get(attachment_id)
        if row is None:
            raise ApiException(422, "validation_error", f"Unknown attachment `{attachment_id}`.")
        if row["device_id"] != device_id:
            raise ApiException(
                422,
                "validation_error",
                f"Attachment `{attachment_id}` does not belong to this device.",
            )


@router.post("/messages", response_model=Message, status_code=status.HTTP_201_CREATED)
async def send_message(
    body: SendMessageRequest,
    request: Request,
    ctx: AuthContext = Depends(require_device),
    conn: sqlite3.Connection = Depends(auth_conn),
) -> Message:
    cfg = load_config()
    if len(body.attachment_ids) > cfg.attachment_count_cap:
        raise ApiException(
            422,
            "validation_error",
            f"A message may carry at most {cfg.attachment_count_cap} attachments.",
        )

    def _write() -> tuple[Message, bool]:
        with db.transaction(conn):
            existing = find_message_by_client_request(conn, body.client_msg_id)
            if existing is not None:
                return message_from_row(conn, existing), False
            if body.attachment_ids:
                _validate_attachment_ids(conn, body.attachment_ids, ctx.device_id)
            meta: dict = {"source": "user"}
            if body.reply_to is not None:
                original = get_message(conn, body.reply_to)
                if original is None:
                    raise ApiException(
                        422, "validation_error", f"Unknown message `{body.reply_to}`."
                    )
                # Frozen here, from the original as it stands now.
                meta["reply_to"] = build_reply_quote(conn, original).model_dump(mode="json")
            row = insert_message(
                conn,
                client_msg_id=body.client_msg_id,
                role="user",
                text=body.text,
                blocks=[b.model_dump(mode="json") for b in body.blocks] if body.blocks else None,
                meta=meta,
                client_ts=body.client_ts,
            )
            if body.attachment_ids:
                link_attachments_to_message(conn, body.attachment_ids, row["id"])
            # In the same transaction as the insert, so the message and the
            # agent's copy of it commit together — never a message the agent
            # will never see, nor an update pointing at a message that rolled
            # back. Only a genuinely new user message enqueues; a replay above
            # returns early and adds nothing. Reads the row back with its
            # attachments now linked, so the agent's copy carries them too.
            enqueue_message_update(conn, row)
            return message_from_row(conn, row), True

    # SQLite is blocking, and this can wait on `BEGIN IMMEDIATE`'s write lock
    # for as long as `busy_timeout` allows — off the loop, same as every other
    # database-touching handler (architecture §4). Building the `Message`
    # (which itself reads the attachments table) happens in here too, for the
    # same reason.
    message, is_new = await run_in_threadpool(_write)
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
    # One attachments query for the whole page (`messages_from_rows`), not one
    # per row — up to `MAX_PAGE_LIMIT` point-queries otherwise.
    return MessagesPage(items=messages_from_rows(conn, rows), has_more=has_more)
