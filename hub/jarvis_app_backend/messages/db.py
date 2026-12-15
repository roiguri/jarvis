"""Queries over the `messages` table.

Schema and connection discipline live in `jarvis_app_backend.db` and
`schema.sql` — this module mostly reads and writes rows, against whatever
connection its caller hands it. `update_message_blocks` is the one
exception: it is the single write path to `blocks`, so it also owns the
terminal-state invariant and refuses an illegal transition in wire-shaped
terms (status, code, detail) rather than leaving that to its caller.
"""

from __future__ import annotations

import json
import sqlite3
from datetime import UTC, datetime

from pydantic import TypeAdapter, ValidationError

from .. import db
from ..attachments.db import (
    attachment_from_row,
    get_attachments_for_message,
    get_attachments_for_messages,
)
from ..errors import ApiException
from .models import Block, Message

# Re-validates a stored block plus its new `state` on the way back in
# (below) — the same discriminated union a send already validates against,
# reused rather than a second, hand-written table of which kind allows which
# `state` values.
_BLOCK_ADAPTER = TypeAdapter(Block)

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
    assert cur.lastrowid is not None  # INSERT into INTEGER PRIMARY KEY always sets lastrowid
    row = get_message(conn, cur.lastrowid)
    assert row is not None  # the row we just inserted, in the same connection
    return row


def update_message_blocks(
    conn: sqlite3.Connection, message_id: int, state: str
) -> sqlite3.Row | None:
    """Resolve an assistant message's one block by setting its `state`,
    returning the updated row — or None if there is no such assistant
    message to update.

    Scoped to `role = 'assistant'`: the agent resolves the blocks it authored,
    and a user message has none to mutate, so a patch aimed at one is a miss
    (the caller turns that into a 404), never a silent corruption of the wrong
    row. `updated_at` bumps because the content genuinely changed here — unlike
    a delivery stamp, which leaves it alone.

    The caller supplies `state` alone (architecture §5) — there is no block
    to compare it against, because a body that cannot express content has
    nothing to compare. A message stored with no blocks still refuses the
    PATCH outright, as `ApiException("validation_error")`: with nothing
    stored, there is no block for `state` to apply to either way. Where a
    block *is* stored, its `kind` and `payload` carry over unchanged — only
    `state` moves — and the merged result is re-checked against the same
    discriminated `Block` union a send validates against, so a `state`
    outside the stored kind's own vocabulary (`confirmation`'s three
    outcomes) is refused rather than written and left to break on the next
    read.

    A resolution is terminal (architecture §5): once a stored block's `state`
    is non-null, a PATCH may change it only to the same value again — a
    different value is refused with the state that stands, via
    `ApiException("already_resolved")`, carrying `detail.state` the same way
    a stale tap does.

    Read-compare-write, so the whole thing runs inside its own transaction —
    same `BEGIN IMMEDIATE` discipline as `bot.db.fetch_and_ack` — because a
    bare read in autocommit is the TOCTOU `db.transaction`'s own docstring
    describes: two near-simultaneous callers could each read the same
    still-null `state` and each believe their own write legal. `BEGIN
    IMMEDIATE` takes the write lock before the read, so the second caller's
    read can only happen after the first has committed or rolled back, and
    therefore sees whatever the first one left behind.
    """
    with db.transaction(conn):
        row = get_message(conn, message_id)
        if row is None or row["role"] != "assistant":
            return None

        stored = json.loads(row["blocks"]) if row["blocks"] is not None else []
        if not stored:
            raise ApiException(422, "validation_error", "This message carries no blocks to patch.")

        current = stored[0]
        if current["state"] is not None and state != current["state"]:
            raise ApiException(
                422,
                "already_resolved",
                "This block has already been resolved.",
                detail={"state": current["state"]},
            )

        resolved = {**current, "state": state}
        try:
            _BLOCK_ADAPTER.validate_python(resolved)
        except ValidationError as exc:
            raise ApiException(
                422,
                "validation_error",
                f"`{state}` is not a valid state for a `{current['kind']}` block.",
            ) from exc

        now = utcnow()
        conn.execute(
            "UPDATE messages SET blocks = ?, updated_at = ? WHERE id = ?",
            (json.dumps([resolved]), now, message_id),
        )
        return get_message(conn, message_id)


def stamp_block_values(
    conn: sqlite3.Connection, message_id: int, block: dict, values: dict
) -> None:
    """Record on the block what a tap submitted, so a resolved form shows what
    was *sent* rather than what the agent proposed.

    **Takes the block the caller already read rather than reading it again.**
    `post_action` validated `values` against the fields that very dict
    declared; a re-read here could see a different row than the one just
    checked, which is the same reasoning `enqueue_action_update` gives for
    stamping `block_kind` and `callback_id` from the caller's row.

    **Opens no transaction of its own**, unlike `update_message_blocks` — the
    only caller already holds one, and this write has to commit with the
    enqueue beside it or the agent could receive a tap whose values were never
    stored (or the reverse).

    `updated_at` bumps because the row's content genuinely changed, the same
    reason a resolution bumps it. Nothing is published here: no client is
    waiting on this write, and the one that submitted already has these values
    on screen — every other reader learns them on the `message_updated` that
    carries the resolution, which is the first moment they mean anything.
    """
    conn.execute(
        "UPDATE messages SET blocks = ?, updated_at = ? WHERE id = ?",
        (json.dumps([{**block, "values": values}]), utcnow(), message_id),
    )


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


def _match_expression(term: str) -> str | None:
    """`term` as an FTS5 MATCH expression, or None when it holds no words.

    **The raw term can never reach MATCH.** FTS5 parses its right-hand side as
    a query language, so ordinary things a person types into a search box are
    syntax errors rather than searches: a lone `-`, an unclosed `(`, a bare
    `*`, a trailing `AND`, a single `"`. Passing the term through would turn a
    half-typed word into a 500.

    So every whitespace-separated token is wrapped as a quoted string, which
    makes it a literal phrase and strips the operators of their meaning —
    `AND` becomes the word "and", `-foo` becomes the word "foo". Inside such a
    string a `"` is escaped by doubling it. The tokens are then joined with an
    explicit `AND`, so several words mean "a message containing all of them"
    rather than "a message containing this exact phrase" — the latter is what
    quoting the whole term would give, and it would fail to find a message that
    holds both words apart.

    A token made only of punctuation tokenizes to nothing and is harmless, but
    a term with *no* tokens at all yields an empty expression, and an empty
    MATCH is itself a syntax error — hence None rather than "".

    **A NUL is the one character quoting cannot contain, so it is separated
    out first.** FTS5 reads the bound value as a NUL-terminated C string
    whatever the driver passed it, so a NUL truncates the term mid-token and
    leaves the opening quote unclosed — `unterminated string`, the exception
    this whole function exists to prevent. It is turned into a separator
    rather than deleted: splitting `a\0b` into two words is what the same
    input spelled with a space would do, where deleting would invent the
    single word `ab` that nobody typed. NUL is the only character that does
    this; every other C0 control byte, and DEL, already tokenize harmlessly.
    """
    tokens = term.replace("\0", " ").split()
    if not tokens:
        return None
    quoted = ['"' + token.replace('"', '""') + '"' for token in tokens]
    # The last token is the one still being typed, so it matches as a prefix.
    # Without this a search that runs as you type answers "no matches" for
    # every keystroke until a word happens to end — which reads as broken
    # rather than as unfinished. Only the last: the earlier tokens are words
    # the typist finished, and widening those would match `catastrophe` for
    # someone who typed `cat` and meant it.
    quoted[-1] += "*"
    return " AND ".join(quoted)


def search_messages(
    conn: sqlite3.Connection,
    term: str,
    *,
    limit: int = DEFAULT_PAGE_LIMIT,
    offset: int = 0,
) -> tuple[list[sqlite3.Row], bool]:
    """Messages whose text or block summary matches `term`, newest-first, plus
    whether more exist beyond this page.

    Ordered by `id` rather than by FTS5's relevance rank: `id` is the
    server-monotonic sort key (architecture §3), and a thread is read by when a
    thing was said. Ranking would also make `offset` paging unstable, since a
    later page's rank is computed against the same query but a different
    window.

    `has_more` is answered by fetching one row more than will be returned, the
    same trick `get_page` uses — a second `COUNT(*)` over an FTS match costs a
    whole extra traversal to say a number nothing displays.

    A term with no words returns nothing rather than raising, because the
    alternative is an exception thrown by a keystroke.
    """
    match = _match_expression(term)
    if match is None:
        return [], False

    limit = max(1, min(limit, MAX_PAGE_LIMIT))
    offset = max(0, offset)
    probe = limit + 1

    # `messages_fts` is spelled out rather than aliased: FTS5 resolves `MATCH`
    # against the table name itself, and an alias makes it an unknown column.
    rows = conn.execute(
        "SELECT messages.* FROM messages_fts "
        "JOIN messages ON messages.id = messages_fts.rowid "
        "WHERE messages_fts MATCH ? ORDER BY messages.id DESC LIMIT ? OFFSET ?",
        (match, probe, offset),
    ).fetchall()
    has_more = len(rows) == probe
    return rows[:limit], has_more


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
