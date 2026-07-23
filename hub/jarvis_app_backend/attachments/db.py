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
    device_id: str,
    kind: str,
    mime_type: str,
    size: int,
    storage_path: str,
    duration_ms: int | None,
    width: int | None,
    height: int | None,
    blur_preview: str | None,
) -> sqlite3.Row:
    """Insert a new row and return it.

    `attachment_id` is minted by the caller, before this call — the route
    needs it to name the file on disk before the row that describes it can
    exist, so the id can't be minted here the way `auth.db.create_device`
    mints its own.
    """
    conn.execute(
        "INSERT INTO attachments "
        "(id, device_id, kind, mime_type, size, storage_path, "
        " duration_ms, width, height, blur_preview, created_at) "
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        (
            attachment_id,
            device_id,
            kind,
            mime_type,
            size,
            storage_path,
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


def attachment_from_row(row: sqlite3.Row) -> Attachment:
    return Attachment(
        id=row["id"],
        kind=row["kind"],
        mime_type=row["mime_type"],
        size=row["size"],
        duration_ms=row["duration_ms"],
        width=row["width"],
        height=row["height"],
        blur_preview=row["blur_preview"],
    )
