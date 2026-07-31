"""Queries over the `push_registrations` table.

Schema and connection discipline live in `jarvis_app_backend.db` and
`schema.sql` — this module only reads and writes rows, against whatever
connection its caller hands it.
"""

from __future__ import annotations

import sqlite3
from datetime import UTC, datetime


def utcnow() -> str:
    return datetime.now(UTC).isoformat(timespec="seconds")


def upsert_registration(
    conn: sqlite3.Connection, device_id: str, platform: str, token: str
) -> None:
    """Insert this device's registration, or overwrite it in place if one
    already exists — `device_id` is the table's own primary key, so a
    second registration for the same device is a token rotation, never a
    second row."""
    now = utcnow()
    conn.execute(
        "INSERT INTO push_registrations (device_id, platform, token, created_at, updated_at) "
        "VALUES (?, ?, ?, ?, ?) "
        "ON CONFLICT(device_id) DO UPDATE SET "
        "platform = excluded.platform, token = excluded.token, updated_at = excluded.updated_at",
        (device_id, platform, token, now, now),
    )
