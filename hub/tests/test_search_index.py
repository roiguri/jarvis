"""The FTS index behind message search: the migration that creates and
backfills it, the triggers that keep it true, and `search_messages`.

The property that matters most is the backfill. Triggers only fire on future
writes, so a database that already holds history is the only shape in which a
non-backfilling migration can be told apart from a correct one — hence
`test_migration_backfills_history_written_before_it`, which is the reason this
file stands up databases by hand rather than only using the app fixture.
"""

from __future__ import annotations

import json
import sqlite3
from pathlib import Path

import pytest

from jarvis_app_backend import db
from jarvis_app_backend.messages import db as messages_db

_TS = "2026-08-02T00:00:00+00:00"

_MIGRATIONS = Path(db.__file__).parent / "migrations"


def _insert(conn: sqlite3.Connection, *, text=None, blocks=None, role="user") -> int:
    cursor = conn.execute(
        "INSERT INTO messages (role, text, blocks, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
        (role, text, json.dumps(blocks) if blocks is not None else None, _TS, _TS),
    )
    return int(cursor.lastrowid)


def _block(summary: str) -> dict:
    return {
        "kind": "confirmation",
        "summary": summary,
        "state": None,
        "payload": {"callback_id": "c1", "body": "Confirm?"},
    }


def _found(conn: sqlite3.Connection, term: str) -> list[int]:
    rows, _ = messages_db.search_messages(conn, term)
    return [row["id"] for row in rows]


@pytest.fixture
def conn(db_path: Path):
    """A fully-migrated, empty database."""
    db.init_db(db_path)
    connection = db.connect(db_path)
    yield connection
    connection.close()


# ── what the index covers ────────────────────────────────────────────────


def test_a_word_in_a_message_finds_it(conn):
    found = _insert(conn, text="book the lisbon flights")
    _insert(conn, text="nothing relevant here")
    assert _found(conn, "lisbon") == [found]


def test_a_word_in_a_block_summary_finds_its_message(conn):
    found = _insert(conn, text=None, blocks=[_block("Deadlift 5x5 logged")], role="assistant")
    assert _found(conn, "deadlift") == [found]


def test_text_and_summary_are_searched_as_one_body(conn):
    both = _insert(conn, text="here is the receipt", blocks=[_block("Booking confirmed")])
    assert _found(conn, "receipt booking") == [both]


def test_a_message_with_neither_text_nor_blocks_is_indexed_but_matches_nothing(conn):
    _insert(conn)
    assert conn.execute("SELECT count(*) FROM messages_fts").fetchone()[0] == 1
    assert _found(conn, "anything") == []


def test_results_are_newest_first(conn):
    first = _insert(conn, text="flights out")
    second = _insert(conn, text="flights back")
    assert _found(conn, "flights") == [second, first]


# ── the triggers ─────────────────────────────────────────────────────────


def test_an_edit_is_findable_by_its_new_words_and_not_its_old(conn):
    message_id = _insert(conn, text="compare lisbon and porto")
    conn.execute(
        "UPDATE messages SET text = ? WHERE id = ?", ("compare madrid and porto", message_id)
    )
    assert _found(conn, "madrid") == [message_id]
    assert _found(conn, "lisbon") == []


def test_a_resummarised_block_is_findable_by_its_new_summary(conn):
    message_id = _insert(conn, blocks=[_block("Booking pending")], role="assistant")
    conn.execute(
        "UPDATE messages SET blocks = ? WHERE id = ?",
        (json.dumps([_block("Booking cancelled")]), message_id),
    )
    assert _found(conn, "cancelled") == [message_id]
    assert _found(conn, "pending") == []


def test_a_delivery_stamp_does_not_rewrite_the_index_row(conn):
    """The UPDATE trigger is scoped to `text, blocks`, and this is what that
    scope buys — `stamp_delivered` runs on the hot path of every message the
    agent receives, and an unscoped trigger would re-index each one.

    **Asserted by rows written, not by rows read.** An unscoped trigger leaves
    the index perfectly *correct*: it rewrites the same body over itself, so
    every content check still passes and the only trace is the work done.
    `total_changes` counts rows the statement touched, triggers included — one
    for the message alone, an order of magnitude more once FTS5 re-indexes."""
    message_id = _insert(conn, text="lisbon flights")

    before = conn.total_changes
    messages_db.stamp_delivered(conn, message_id)
    written = conn.total_changes - before

    assert written == 1, f"a delivery stamp wrote {written} rows; the index was re-written"
    assert _found(conn, "lisbon") == [message_id]


def test_resolving_a_block_through_its_own_write_path_keeps_it_findable(conn):
    message_id = _insert(conn, blocks=[_block("Booking pending")], role="assistant")
    messages_db.update_message_blocks(conn, message_id, "confirmed")
    assert _found(conn, "pending") == [message_id]


def test_a_deleted_message_leaves_no_index_row(conn):
    message_id = _insert(conn, text="lisbon flights")
    conn.execute("DELETE FROM messages WHERE id = ?", (message_id,))
    assert _found(conn, "lisbon") == []
    assert conn.execute("SELECT count(*) FROM messages_fts").fetchone()[0] == 0


# ── terms a person actually types ────────────────────────────────────────


@pytest.mark.parametrize(
    "term",
    [
        "AND",
        "foo AND",
        "(",
        ")",
        "((",
        '"',
        'un"matched',
        "-",
        "*",
        "NEAR(",
        "a OR",
        "^",
        ":",
        "-x",
        # FTS5 reads the bound value as a NUL-terminated C string, so a NUL
        # truncates the term mid-token and leaves the quote open. It is the
        # only character quoting cannot contain, and `?q=%00` is all it takes
        # to send one.
        "\x00",
        "NUL\x00byte",
        "\x00leading",
        "trailing\x00",
    ],
)
def test_a_term_of_operators_or_punctuation_never_raises(conn, term):
    _insert(conn, text="book the lisbon flights")
    rows, has_more = messages_db.search_messages(conn, term)
    assert has_more is False
    assert isinstance(rows, list)


def test_operators_are_matched_as_words_not_obeyed(conn):
    both = _insert(conn, text="alpha and beta")
    _insert(conn, text="alpha only")
    assert _found(conn, "alpha and") == [both]


def test_several_words_mean_all_of_them_not_a_phrase(conn):
    apart = _insert(conn, text="flights leave from porto on friday")
    assert _found(conn, "flights porto") == [apart]
    assert _found(conn, "flights unrelated") == []


def test_a_nul_separates_words_the_way_a_space_does(conn):
    """Not stripped — separated. Deleting the NUL would splice `lisbon` and
    `flights` into one word nobody typed, and then find nothing."""
    message_id = _insert(conn, text="book the lisbon flights")
    assert _found(conn, "lisbon\x00flights") == [message_id]
    assert _found(conn, "lisbon flights") == [message_id]


@pytest.mark.parametrize("term", ["", "   ", "\t\n", "\x00", "\x00\x00"])
def test_a_term_with_no_words_finds_nothing(conn, term):
    _insert(conn, text="book the lisbon flights")
    assert messages_db.search_messages(conn, term) == ([], False)


def test_the_word_being_typed_matches_as_a_prefix(conn):
    """The screen searches as you type, so every intermediate keystroke is a
    real query. Whole-word-only would answer "no matches" for all of them
    until a word happened to end."""
    message_id = _insert(conn, text="book the lisbon flights")
    for partial in ["l", "lis", "lisb", "lisbo", "lisbon"]:
        assert _found(conn, partial) == [message_id], partial


def test_only_the_last_word_is_a_prefix(conn):
    """An earlier token is a word the typist finished. Widening it would match
    `catastrophe` for someone who typed `cat` and meant it."""
    _insert(conn, text="catastrophe strikes")
    assert _found(conn, "cat") != []  # still being typed
    assert _found(conn, "cat strikes") == []  # finished, and not that word


def test_a_prefix_still_matches_the_whole_word(conn):
    message_id = _insert(conn, text="book the lisbon flights")
    assert _found(conn, "lisbon") == [message_id]
    assert _found(conn, "lisbon flights") == [message_id]


def test_matching_is_case_insensitive(conn):
    message_id = _insert(conn, text="book the Lisbon flights")
    assert _found(conn, "LISBON") == [message_id]


# ── paging ───────────────────────────────────────────────────────────────


def test_limit_and_offset_page_with_an_honest_has_more(conn):
    ids = [_insert(conn, text=f"flights option {n}") for n in range(5)]
    newest_first = list(reversed(ids))

    first, more = messages_db.search_messages(conn, "flights", limit=2)
    assert ([row["id"] for row in first], more) == (newest_first[:2], True)

    second, more = messages_db.search_messages(conn, "flights", limit=2, offset=2)
    assert ([row["id"] for row in second], more) == (newest_first[2:4], True)

    last, more = messages_db.search_messages(conn, "flights", limit=2, offset=4)
    assert ([row["id"] for row in last], more) == (newest_first[4:], False)


def test_an_exactly_full_last_page_reports_no_more(conn):
    ids = [_insert(conn, text=f"flights option {n}") for n in range(4)]
    rows, more = messages_db.search_messages(conn, "flights", limit=2, offset=2)
    assert ([row["id"] for row in rows], more) == (list(reversed(ids))[2:], False)


def test_an_offset_past_the_end_is_empty_rather_than_an_error(conn):
    _insert(conn, text="flights")
    assert messages_db.search_messages(conn, "flights", offset=500) == ([], False)


def test_the_limit_is_capped_at_the_page_maximum(conn):
    _insert(conn, text="flights")
    rows, _ = messages_db.search_messages(conn, "flights", limit=10_000)
    assert [row["id"] for row in rows] == [1]


# ── the migration ────────────────────────────────────────────────────────


def _migrations_through_0001(tmp_path: Path) -> Path:
    """A migrations directory holding everything before the search index."""
    directory = tmp_path / "pre"
    directory.mkdir()
    for sql_file in sorted(_MIGRATIONS.glob("*.sql")):
        if int(sql_file.name.split("_", 1)[0]) < 2:
            (directory / sql_file.name).write_text(sql_file.read_text())
    return directory


def test_migration_backfills_history_written_before_it(db_path: Path, tmp_path: Path):
    """The failure this pins: `VALUES('rebuild')` in place of the explicit
    `INSERT … SELECT`. It rebuilds the index from content the FTS table already
    holds, which for rows it has never seen is nothing — so it succeeds and
    indexes zero rows. Only a database that already carries history can tell
    the two apart."""
    db.init_db(db_path, migrations_dir=_migrations_through_0001(tmp_path))

    conn = db.connect(db_path)
    try:
        assert (
            conn.execute(
                "SELECT count(*) FROM sqlite_master WHERE name = 'messages_fts'"
            ).fetchone()[0]
            == 0
        )
        old_text = _insert(conn, text="book the lisbon flights")
        old_block = _insert(conn, blocks=[_block("Deadlift 5x5 logged")], role="assistant")
    finally:
        conn.close()

    db.init_db(db_path)

    conn = db.connect(db_path)
    try:
        assert _found(conn, "lisbon") == [old_text]
        assert _found(conn, "deadlift") == [old_block]
    finally:
        conn.close()


def test_history_written_before_the_migration_still_tracks_edits_after_it(
    db_path: Path, tmp_path: Path
):
    """A backfilled row must be a full index row, not a snapshot: the triggers
    have to reach it too."""
    db.init_db(db_path, migrations_dir=_migrations_through_0001(tmp_path))
    conn = db.connect(db_path)
    try:
        message_id = _insert(conn, text="compare lisbon and porto")
    finally:
        conn.close()

    db.init_db(db_path)

    conn = db.connect(db_path)
    try:
        conn.execute(
            "UPDATE messages SET text = ? WHERE id = ?", ("compare madrid and porto", message_id)
        )
        assert _found(conn, "madrid") == [message_id]
        assert _found(conn, "lisbon") == []
    finally:
        conn.close()


def test_a_fresh_database_gets_the_index_from_the_migration(db_path: Path):
    """`schema.sql` is frozen at version 0 and does not carry this table, so a
    new database can only have it by replaying the migration."""
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        assert (
            conn.execute(
                "SELECT count(*) FROM sqlite_master WHERE name = 'messages_fts'"
            ).fetchone()[0]
            == 1
        )
        assert 2 in [
            row["version"] for row in conn.execute("SELECT version FROM schema_migrations")
        ]
    finally:
        conn.close()


def test_the_migration_is_applied_once_and_not_re_run(db_path: Path):
    """Re-running it would double every backfilled row."""
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        _insert(conn, text="lisbon flights")
    finally:
        conn.close()

    db.init_db(db_path)

    conn = db.connect(db_path)
    try:
        assert conn.execute("SELECT count(*) FROM messages_fts").fetchone()[0] == 1
    finally:
        conn.close()
