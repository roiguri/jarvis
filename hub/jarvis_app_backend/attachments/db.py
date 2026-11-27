"""Queries over the `attachments` table.

Schema and connection discipline live in `jarvis_app_backend.db` and
`schema.sql` — this module only reads and writes rows, against whatever
connection its caller hands it.
"""

from __future__ import annotations

import sqlite3
from datetime import UTC, datetime

from .models import Attachment


def utcnow() -> str:
    return datetime.now(UTC).isoformat(timespec="seconds")


def insert_attachment(
    conn: sqlite3.Connection,
    *,
    attachment_id: str,
    device_id: str | None,
    kind: str,
    mime_type: str,
    size: int,
    storage_path: str,
    filename: str | None,
    duration_ms: int | None,
    width: int | None,
    height: int | None,
    blur_preview: str | None,
) -> sqlite3.Row:
    """Insert a new row and return it.

    `attachment_id` is minted by the caller, before this call — the route
    needs it to name the file on disk before the row that describes it can
    exist, so the id can't be minted here the way `auth.db.create_device`
    mints its own. `device_id` is `None` for a bot upload — the agent has no
    per-row identity to record (see the table's own comment in `schema.sql`).
    """
    conn.execute(
        "INSERT INTO attachments "
        "(id, device_id, kind, mime_type, size, storage_path, filename, "
        " duration_ms, width, height, blur_preview, created_at) "
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        (
            attachment_id,
            device_id,
            kind,
            mime_type,
            size,
            storage_path,
            filename,
            duration_ms,
            width,
            height,
            blur_preview,
            utcnow(),
        ),
    )
    row = get_attachment(conn, attachment_id)
    assert row is not None  # the row we just inserted, in the same connection
    return row


def get_attachment(conn: sqlite3.Connection, attachment_id: str) -> sqlite3.Row | None:
    return conn.execute("SELECT * FROM attachments WHERE id = ?", (attachment_id,)).fetchone()


def get_attachments_by_ids(
    conn: sqlite3.Connection, attachment_ids: list[str]
) -> list[sqlite3.Row]:
    """Every row among `attachment_ids` that actually exists, in one query —
    the send route's existence-and-ownership check reads them all at once
    rather than one round trip per id. Silent about ids with no matching row;
    the caller compares the count (or the id set) against what it asked for."""
    if not attachment_ids:
        return []
    placeholders = ",".join("?" for _ in attachment_ids)
    return conn.execute(
        f"SELECT * FROM attachments WHERE id IN ({placeholders})", attachment_ids
    ).fetchall()


def link_attachments_to_message(
    conn: sqlite3.Connection, attachment_ids: list[str], message_id: int
) -> None:
    """Set `message_id` and `position` on every row in `attachment_ids`.
    `position` is the id's index in this list — the order the user arranged
    the attachments in on the composer — so a later read can serve them back
    in that order rather than whatever order they finished uploading in.
    Called only after the send route has already confirmed each id exists and
    belongs to the sending device — this does no checking of its own.
    """
    for position, attachment_id in enumerate(attachment_ids):
        conn.execute(
            "UPDATE attachments SET message_id = ?, position = ? WHERE id = ?",
            (message_id, position, attachment_id),
        )


def get_attachments_for_message(conn: sqlite3.Connection, message_id: int) -> list[sqlite3.Row]:
    """One message's linked attachments, in the sender's arranged order."""
    return conn.execute(
        "SELECT * FROM attachments WHERE message_id = ? ORDER BY position ASC", (message_id,)
    ).fetchall()


def get_attachments_for_messages(
    conn: sqlite3.Connection, message_ids: list[int]
) -> dict[int, list[sqlite3.Row]]:
    """The batched counterpart to `get_attachments_for_message`: every row
    linked to any of `message_ids`, in one query, grouped by `message_id` and
    ordered by `position` within each group. For a caller building many
    messages at once (a history page) — one query for the whole page instead
    of one per message row."""
    if not message_ids:
        return {}
    placeholders = ",".join("?" for _ in message_ids)
    rows = conn.execute(
        f"SELECT * FROM attachments WHERE message_id IN ({placeholders}) "
        "ORDER BY message_id, position",
        message_ids,
    ).fetchall()
    grouped: dict[int, list[sqlite3.Row]] = {}
    for row in rows:
        grouped.setdefault(row["message_id"], []).append(row)
    return grouped


def attachment_from_row(row: sqlite3.Row) -> Attachment:
    return Attachment(
        id=row["id"],
        kind=row["kind"],
        mime_type=row["mime_type"],
        size=row["size"],
        filename=row["filename"],
        duration_ms=row["duration_ms"],
        width=row["width"],
        height=row["height"],
        blur_preview=row["blur_preview"],
    )
