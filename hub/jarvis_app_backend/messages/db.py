"""Queries over the `messages` table.

Schema and connection discipline live in `jarvis_app_backend.db` and
`schema.sql` — this module only reads and writes rows, against whatever
connection its caller hands it.
"""

from __future__ import annotations

import json
import sqlite3
from datetime import UTC, datetime

from .models import Message

_INSERT = (
    "INSERT INTO messages "
    "(client_msg_id, role, text, blocks, meta, client_ts, delivered_at, created_at, updated_at) "
    "VALUES (?, ?, ?, ?, ?, ?, NULL, ?, ?)"
)


def utcnow() -> str:
    return datetime.now(UTC).isoformat(timespec="seconds")


def find_message_by_client_request(
    conn: sqlite3.Connection, client_msg_id: str
) -> sqlite3.Row | None:
    """Has this `client_msg_id` already been stored?

    With no idempotency ledger and no expiry, `client_msg_id UNIQUE` on the
    `messages` table *is* the entire idempotency mechanism: this is the read
    half of it, and "idempotent replay returns the existing row" (architecture
    §5) is this function, called directly by the send route rather than
    behind a fallback for an index row that has since expired.
    """
    return conn.execute(
        "SELECT * FROM messages WHERE client_msg_id = ?", (client_msg_id,)
    ).fetchone()


def get_message(conn: sqlite3.Connection, message_id: int) -> sqlite3.Row | None:
    return conn.execute("SELECT * FROM messages WHERE id = ?", (message_id,)).fetchone()


def insert_message(
    conn: sqlite3.Connection,
    *,
    client_msg_id: str | None,
    role: str,
    text: str | None,
    blocks: list[dict] | None,
    meta: dict,
    client_ts: str | None,
) -> sqlite3.Row:
    """Insert a new row and return it.

    Callers on the idempotent send path must check
    `find_message_by_client_request` first, inside the same `db.transaction` —
    `BEGIN IMMEDIATE` takes the write lock up front, so a second request
    racing on the same `client_msg_id` waits behind the first rather than
    both reaching this insert.
    """
    now = utcnow()
    cur = conn.execute(
        _INSERT,
        (
            client_msg_id,
            role,
            text,
            json.dumps(blocks) if blocks is not None else None,
            json.dumps(meta),
            client_ts,
            now,
            now,
        ),
    )
    row = get_message(conn, cur.lastrowid)
    assert row is not None  # the row we just inserted, in the same connection
    return row


def message_from_row(row: sqlite3.Row) -> Message:
    """A stored row as the wire envelope. Blocks decode against the strict
    `Block` union: every row this function is handed today was itself
    validated on the way in, by the same strict path (`SendMessageRequest`),
    so there is nothing here yet for the lenient reader to catch. That reader
    (`LenientBlockAdapter`) exists for the read paths still to come — a
    history fetch or a bot-authored message — where a row may hold a `kind`
    newer than this hub's models.
    """
    return Message(
        id=row["id"],
        client_msg_id=row["client_msg_id"],
        role=row["role"],
        text=row["text"],
        blocks=json.loads(row["blocks"]) if row["blocks"] is not None else None,
        meta=json.loads(row["meta"]),
        client_ts=row["client_ts"],
        delivered_at=row["delivered_at"],
        created_at=row["created_at"],
        updated_at=row["updated_at"],
    )
