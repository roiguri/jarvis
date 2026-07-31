"""Queries over the `push_registrations` table.

Schema and connection discipline live in `jarvis_app_backend.db` and
`schema.sql` — this module only reads and writes rows, against whatever
connection its caller hands it.
"""

from __future__ import annotations

import sqlite3
from dataclasses import dataclass
from datetime import UTC, datetime


def utcnow() -> str:
    return datetime.now(UTC).isoformat(timespec="seconds")


@dataclass(frozen=True)
class ActiveRegistration:
    """One device's push token, already filtered to devices that are still
    live — everything the send path needs and nothing it doesn't."""

    device_id: str
    token: str


def get_active_registrations(conn: sqlite3.Connection) -> list[ActiveRegistration]:
    """Every registration whose device has not been revoked.

    A revoked device is a soft-delete (`devices.revoked_at`), so its
    registration row survives the `ON DELETE CASCADE` that only fires on a
    hard delete — this join is the filter that keeps a signed-out phone from
    being tickled anyway (`schema.sql`'s comment on `push_registrations`
    explains why the cascade alone can't cover it)."""
    rows = conn.execute(
        "SELECT push_registrations.device_id AS device_id, push_registrations.token AS token "
        "FROM push_registrations "
        "JOIN devices ON devices.device_id = push_registrations.device_id "
        "WHERE devices.revoked_at IS NULL"
    ).fetchall()
    return [ActiveRegistration(device_id=row["device_id"], token=row["token"]) for row in rows]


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


def delete_registration(conn: sqlite3.Connection, device_id: str) -> None:
    """Prune a registration whose token FCM reports as dead
    (`PushResult.UNREGISTERED`) — the one place a row leaves this table
    outside a hard delete of its user or device, which the `ON DELETE
    CASCADE` off `devices` already covers. A revoked-but-not-deleted device
    is handled separately, by `get_active_registrations`'s filter, not by
    deleting its row here."""
    conn.execute("DELETE FROM push_registrations WHERE device_id = ?", (device_id,))
