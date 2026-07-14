"""Queries over the `users` table.

Schema and connection discipline live one level up, in `jarvis_app_backend.db`
and `schema.sql` — this module only reads and writes rows, against whatever
connection its caller hands it. Timestamps are ISO-8601 UTC strings — SQLite
has no date type, and text sorts chronologically when it's ISO-8601.
"""

from __future__ import annotations

import re
import sqlite3
from datetime import UTC, datetime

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
