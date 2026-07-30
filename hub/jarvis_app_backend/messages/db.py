"""Queries over the `messages` table.

Schema and connection discipline live in `jarvis_app_backend.db` and
`schema.sql` — this module only reads and writes rows, against whatever
connection its caller hands it.
"""

from __future__ import annotations

import json
import sqlite3
from datetime import UTC, datetime

from ..attachments.db import (
    attachment_from_row,
    get_attachments_for_message,
    get_attachments_for_messages,
)
from .models import Message

# GET /v1/messages?limit= caps a bulk catch-up at 200. Over-limit is capped
# silently rather than rejected: the cap is the store's business, and a
# client asking for more history than it may have is not making an error.
DEFAULT_PAGE_LIMIT = 50
MAX_PAGE_LIMIT = 200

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


def stamp_delivered(conn: sqlite3.Connection, message_id: int) -> sqlite3.Row | None:
    """Record that a message has reached the agent, returning the row when this
    call is the one that stamped it — or None if it was already delivered.

    `delivered_at IS NULL` makes the stamp idempotent on its own, independent of
    the caller: a message is stamped at most once, so a caller can emit
    `message_updated` exactly when a non-None row comes back. Only
    `delivered_at` is written — the message's content has not changed, so
    `updated_at` is left alone.
    """
    cur = conn.execute(
        "UPDATE messages SET delivered_at = ? WHERE id = ? AND delivered_at IS NULL",
        (utcnow(), message_id),
    )
    return get_message(conn, message_id) if cur.rowcount else None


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


def update_message_blocks(
    conn: sqlite3.Connection, message_id: int, blocks: list[dict]
) -> sqlite3.Row | None:
    """Replace an assistant message's blocks, returning the updated row — or
    None if there is no such assistant message to update.

    Scoped to `role = 'assistant'`: the agent resolves the blocks it authored,
    and a user message has none to mutate, so a patch aimed at one is a miss
    (the caller turns that into a 404), never a silent corruption of the wrong
    row. `updated_at` bumps because the content genuinely changed here — unlike
    a delivery stamp, which leaves it alone.
    """
    now = utcnow()
    cur = conn.execute(
        "UPDATE messages SET blocks = ?, updated_at = ? WHERE id = ? AND role = 'assistant'",
        (json.dumps(blocks), now, message_id),
    )
    return get_message(conn, message_id) if cur.rowcount else None


def get_message_block(conn: sqlite3.Connection, message_id: int) -> dict | None:
    """The block an assistant message currently carries, as a plain dict —
    or None if there is no such assistant message, or it carries none.

    Scoped to `role = 'assistant'`, the same restriction `update_message_blocks`
    already applies: only the agent's own messages carry a block a tap can act
    on. At most one block per message — the hub enforces this on every send —
    so returning the first is unambiguous. Read straight off the stored JSON
    rather than through the strict `Block` union: this caller only reads
    `kind`, `state` and `payload` generically, whatever kind arrives, and has
    no need for Pydantic's kind-specific narrowing to do that.
    """
    row = conn.execute(
        "SELECT blocks FROM messages WHERE id = ? AND role = 'assistant'", (message_id,)
    ).fetchone()
    if row is None or row["blocks"] is None:
        return None
    blocks = json.loads(row["blocks"])
    return blocks[0] if blocks else None


def get_page(
    conn: sqlite3.Connection,
    *,
    since_id: int | None = None,
    before_id: int | None = None,
    limit: int = DEFAULT_PAGE_LIMIT,
) -> tuple[list[sqlite3.Row], bool]:
    """A page of history, oldest-first, plus whether more exist beyond it.

    Three modes, and `has_more` always points the way the caller is
    *travelling* — read that twice, because it means different things in
    each direction:

    - no cursor: the newest `limit` rows (the initial load). `has_more`
      means there is older history below this page.
    - `before_id=`: the `limit` rows older than that id. `has_more` means
      older still.
    - `since_id=`: the `limit` rows newer than that id (catch-up).
      `has_more` here means the caller is still behind — there is more
      *newer* history above this page, not more below it. Treating the flag
      as one thing regardless of direction scrolls the wrong way.

    Rows come back oldest-first regardless of which direction they were
    fetched in, since that is the order they render in and reversing a page
    is done exactly once, here — not by every caller.

    `id` is already the server-monotonic sort key (architecture §3), so
    unlike a mint-order-unstable identifier there is nothing to resolve a
    cursor *into* first: `since_id`/`before_id` bound the same column they
    compare against.
    """
    limit = max(1, min(limit, MAX_PAGE_LIMIT))
    # Ask for one more row than will be returned. Its presence answers
    # `has_more` for the cost of one extra row, instead of a second
    # COUNT(*) over the whole table.
    probe = limit + 1

    if since_id is not None:
        rows = conn.execute(
            "SELECT * FROM messages WHERE id > ? ORDER BY id ASC LIMIT ?",
            (since_id, probe),
        ).fetchall()
        has_more = len(rows) == probe
        rows = rows[:limit]
    elif before_id is not None:
        rows = conn.execute(
            "SELECT * FROM messages WHERE id < ? ORDER BY id DESC LIMIT ?",
            (before_id, probe),
        ).fetchall()
        has_more = len(rows) == probe
        # Drop the probe BEFORE reversing: it is the oldest row fetched, so
        # it sits at the end here and at the HEAD once reversed. Reverse
        # first and the slice keeps the probe and drops a real row instead.
        rows = list(reversed(rows[:limit]))
    else:
        rows = conn.execute(
            "SELECT * FROM messages ORDER BY id DESC LIMIT ?",
            (probe,),
        ).fetchall()
        has_more = len(rows) == probe
        rows = list(reversed(rows[:limit]))

    return rows, has_more


def _build_message(row: sqlite3.Row, attachment_rows: list[sqlite3.Row]) -> Message:
    """Assemble the wire envelope from a message row and its (already
    fetched) attachment rows. Blocks decode against the strict `Block` union,
    and that is safe rather than optimistic: every row reaching here was
    validated on the way in by that same strict path, so a stored block cannot
    carry a `kind` or a field these models do not know. Reading leniently would
    guard a state the write path makes unreachable."""
    return Message(
        id=row["id"],
        client_msg_id=row["client_msg_id"],
        role=row["role"],
        text=row["text"],
        blocks=json.loads(row["blocks"]) if row["blocks"] is not None else None,
        attachments=[attachment_from_row(a) for a in attachment_rows],
        meta=json.loads(row["meta"]),
        client_ts=row["client_ts"],
        delivered_at=row["delivered_at"],
        created_at=row["created_at"],
        updated_at=row["updated_at"],
    )


def message_from_row(conn: sqlite3.Connection, row: sqlite3.Row) -> Message:
    """A single stored row as the wire envelope. Attachments live in their
    own table, so building this envelope is itself a database read — every
    caller must reach it off the event loop (architecture §4), the same
    discipline as the row fetch that feeds it. For many rows at once (a
    history page), use `messages_from_rows` instead — this one query-per-call
    shape is right for a single message, not for a page of them.
    """
    return _build_message(row, get_attachments_for_message(conn, row["id"]))


def messages_from_rows(conn: sqlite3.Connection, rows: list[sqlite3.Row]) -> list[Message]:
    """Many stored rows as wire envelopes, with one attachments query for the
    whole batch rather than one per row — what a history page needs instead
    of calling `message_from_row` in a loop."""
    by_message_id = get_attachments_for_messages(conn, [row["id"] for row in rows])
    return [_build_message(row, by_message_id.get(row["id"], [])) for row in rows]
