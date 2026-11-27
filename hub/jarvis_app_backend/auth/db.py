"""Queries over the `users` and `devices` tables.

Schema and connection discipline live one level up, in `jarvis_app_backend.db`
and `schema.sql` — this module only reads and writes rows, against whatever
connection its caller hands it. Timestamps are ISO-8601 UTC strings — SQLite
has no date type, and text sorts chronologically when it's ISO-8601.
"""

from __future__ import annotations

import re
import sqlite3
from datetime import UTC, datetime

from ..ids import new_ulid

# Identity is intentionally NOT opaque: `user_id` is the username itself, not
# a generated key. That is legible at the personal scale this runs at, and an
# accepted trade: renaming a user means rewriting every row that names one.
USER_ID_PATTERN = re.compile(r"^[a-z0-9_-]{2,32}$")


def utcnow() -> str:
    return datetime.now(UTC).isoformat(timespec="seconds")


class InvalidUserIdError(ValueError):
    pass


class UserExistsError(ValueError):
    pass


def create_user(
    conn: sqlite3.Connection,
    user_id: str,
    password_hash: str,
    display_name: str | None = None,
) -> None:
    if not USER_ID_PATTERN.match(user_id):
        raise InvalidUserIdError(f"user_id must match {USER_ID_PATTERN.pattern}")
    try:
        conn.execute(
            "INSERT INTO users (user_id, display_name, password_hash, created_at) "
            "VALUES (?, ?, ?, ?)",
            (user_id, display_name or user_id, password_hash, utcnow()),
        )
    except sqlite3.IntegrityError as exc:
        raise UserExistsError(f"user {user_id!r} already exists") from exc


def get_user(conn: sqlite3.Connection, user_id: str) -> sqlite3.Row | None:
    return conn.execute("SELECT * FROM users WHERE user_id = ?", (user_id,)).fetchone()


def set_password_hash(conn: sqlite3.Connection, user_id: str, password_hash: str) -> None:
    """Overwrite the stored hash — login's transparent-upgrade path on a
    weaker-than-current hash."""
    conn.execute("UPDATE users SET password_hash = ? WHERE user_id = ?", (password_hash, user_id))


# ---------------------------------------------------------------- devices


def create_device(
    conn: sqlite3.Connection,
    user_id: str,
    token_hash: bytes,
    device_name: str | None,
) -> str:
    device_id = new_ulid("d_")
    conn.execute(
        "INSERT INTO devices (device_id, user_id, token_hash, device_name, created_at) "
        "VALUES (?, ?, ?, ?, ?)",
        (device_id, user_id, token_hash, device_name, utcnow()),
    )
    return device_id


def get_device_by_token_hash(conn: sqlite3.Connection, token_hash: bytes) -> sqlite3.Row | None:
    return conn.execute("SELECT * FROM devices WHERE token_hash = ?", (token_hash,)).fetchone()


def touch_device(conn: sqlite3.Connection, device_id: str) -> None:
    """Stamp `last_seen_at`. The guard calls this only after a request has
    passed every check, so it records the last *accepted* use — a revoked or
    rejected attempt never reaches it and leaves no trace here.
    """
    conn.execute("UPDATE devices SET last_seen_at = ? WHERE device_id = ?", (utcnow(), device_id))


def revoke_device(conn: sqlite3.Connection, device_id: str) -> bool:
    cur = conn.execute(
        "UPDATE devices SET revoked_at = ? WHERE device_id = ? AND revoked_at IS NULL",
        (utcnow(), device_id),
    )
    return cur.rowcount > 0


def list_devices(conn: sqlite3.Connection, user_id: str) -> list[sqlite3.Row]:
    return conn.execute(
        "SELECT * FROM devices WHERE user_id = ? ORDER BY created_at", (user_id,)
    ).fetchall()
