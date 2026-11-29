"""The migration runner in `db.init_db`: a frozen baseline (version 0) plus
numbered `.sql` deltas, each applied once and recorded in `schema_migrations`.

The property that matters is that a change survives the schema moving — the
database is carried forward, never wiped — and that the apply-and-stamp is one
transaction, so a crash or a second booter cannot half-apply a migration.
"""

from __future__ import annotations

import re
import sqlite3
import threading
from pathlib import Path

import pytest

from jarvis_app_backend import db

_EPOCH_FORM = re.compile(r"^[0-9a-f]{32}$")

_TS = "2026-08-02T00:00:00+00:00"
_ADD_COLUMN = "ALTER TABLE messages ADD COLUMN edited_at TEXT;"


def _migrations_dir(tmp_path: Path, files: dict[str, str]) -> Path:
    """A migrations directory holding the given `{filename: sql}` files."""
    directory = tmp_path / "migrations"
    directory.mkdir()
    for name, sql in files.items():
        (directory / name).write_text(sql)
    return directory


def _seed_two_messages(db_path: Path) -> None:
    conn = db.connect(db_path)
    try:
        for role in ("user", "assistant"):
            conn.execute(
                "INSERT INTO messages (role, created_at, updated_at) VALUES (?, ?, ?)",
                (role, _TS, _TS),
            )
    finally:
        conn.close()


def _read(db_path: Path, query: str) -> list:
    conn = db.connect(db_path)
    try:
        return conn.execute(query).fetchall()
    finally:
        conn.close()


def _versions(db_path: Path) -> list[int]:
    rows = _read(db_path, "SELECT version FROM schema_migrations ORDER BY version")
    return [r["version"] for r in rows]


def _message_columns(db_path: Path) -> set[str]:
    return {r["name"] for r in _read(db_path, "PRAGMA table_info(messages)")}


def test_a_fresh_database_applies_the_baseline_and_stamps_version_zero(
    db_path: Path, tmp_path: Path
) -> None:
    # An empty migrations dir, not the package's real one: this test is about
    # the runner applying *no* pending migrations, a property the real
    # migrations dir stops holding the day it ships its first one (0001, below).
    migrations = _migrations_dir(tmp_path, {})
    db.init_db(db_path, migrations_dir=migrations)
    tables = {
        r["name"]
        for r in _read(
            db_path,
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'",
        )
    }
    assert _versions(db_path) == [0]
    assert "messages" in tables
    assert "schema_migrations" in tables


def test_a_pending_migration_advances_the_version_and_applies_its_change(
    db_path: Path, tmp_path: Path
) -> None:
    migrations = _migrations_dir(tmp_path, {"0001_add_edited_at.sql": _ADD_COLUMN})
    db.init_db(db_path, migrations_dir=migrations)
    assert _versions(db_path) == [0, 1]
    assert "edited_at" in _message_columns(db_path)


def test_reboot_does_not_re_run_an_applied_migration(db_path: Path, tmp_path: Path) -> None:
    # A re-boot must skip the already-applied ALTER: re-running it would fail on
    # a duplicate column, so a green second boot is the proof it was skipped.
    migrations = _migrations_dir(tmp_path, {"0001_add_edited_at.sql": _ADD_COLUMN})
    db.init_db(db_path, migrations_dir=migrations)
    db.init_db(db_path, migrations_dir=migrations)  # must not raise
    assert _versions(db_path) == [0, 1]  # not re-stamped


def test_seeded_rows_survive_a_migration(db_path: Path, tmp_path: Path) -> None:
    db.init_db(db_path)  # the real migrations dir: baseline + every shipped migration
    _seed_two_messages(db_path)
    # A version far above anything shipped. A number just past the current tip
    # would collide the moment the next real migration lands — the runner would
    # see it already stamped and skip it, and this test would fail for a reason
    # that has nothing to do with what it checks.
    migrations = _migrations_dir(tmp_path, {"9001_add_edited_at.sql": _ADD_COLUMN})
    db.init_db(db_path, migrations_dir=migrations)  # migrate the populated database
    rows = _read(db_path, "SELECT role FROM messages ORDER BY id")
    assert [r["role"] for r in rows] == ["user", "assistant"]
    assert "edited_at" in _message_columns(db_path)


def test_a_failing_migration_rolls_back_leaving_no_trace(db_path: Path, tmp_path: Path) -> None:
    # A valid change followed by a statement that fails: the step is one
    # transaction, so both the change and the stamp must roll back.
    bad = f"{_ADD_COLUMN}\nINSERT INTO no_such_table VALUES (1);\n"
    migrations = _migrations_dir(tmp_path, {"0001_bad.sql": bad})
    with pytest.raises(sqlite3.OperationalError):
        db.init_db(db_path, migrations_dir=migrations)
    assert _versions(db_path) == [0]  # baseline stood; the migration is unstamped
    assert "edited_at" not in _message_columns(db_path)  # its change rolled back


def test_concurrent_boot_applies_a_migration_exactly_once(db_path: Path, tmp_path: Path) -> None:
    # Two boots race on a non-idempotent ALTER. Because the check, the change,
    # and the stamp share one BEGIN IMMEDIATE, the loser waits on the write lock
    # and then sees the stamp — so neither double-applies and crashes.
    migrations = _migrations_dir(tmp_path, {"0001_add_edited_at.sql": _ADD_COLUMN})
    errors: list[Exception] = []

    def boot() -> None:
        try:
            db.init_db(db_path, migrations_dir=migrations)
        except Exception as exc:  # noqa: BLE001 — the test asserts none occurred
            errors.append(exc)

    threads = [threading.Thread(target=boot) for _ in range(2)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()

    assert errors == []
    assert _versions(db_path) == [0, 1]


def test_two_migrations_sharing_a_version_fail_loud(db_path: Path, tmp_path: Path) -> None:
    # A copy-pasted version prefix would otherwise silently drop the second
    # file's changes (the first stamps the version, the second is skipped).
    migrations = _migrations_dir(
        tmp_path,
        {"0001_add_edited_at.sql": _ADD_COLUMN, "0001_add_something_else.sql": _ADD_COLUMN},
    )
    with pytest.raises(ValueError, match="share version 0001"):
        db.init_db(db_path, migrations_dir=migrations)


def test_statements_splits_by_statement_not_by_stray_semicolons() -> None:
    # A `;` inside a comment or a string literal must not end a statement, or a
    # migration would be torn at the wrong place and half-applied.
    script = (
        "-- a comment with a semicolon; not a statement end\n"
        "INSERT INTO t (label) VALUES ('a;b');\n"
        "INSERT INTO t (label) VALUES ('c');\n"
    )
    statements = [s.strip() for s in db._statements(script)]
    assert len(statements) == 2
    assert statements[0].endswith("('a;b');")
    assert statements[1].endswith("('c');")


def test_statements_does_not_sever_a_trigger_body() -> None:
    # A trigger's inner `;` must not split the statement, or a future FTS
    # migration would be torn in half and half-applied.
    script = (
        "CREATE TABLE t (a INTEGER);\n"
        "CREATE TRIGGER bump AFTER INSERT ON t BEGIN\n"
        "  UPDATE t SET a = a + 1;\n"
        "END;\n"
    )
    statements = [s.strip() for s in db._statements(script)]
    assert len(statements) == 2
    assert statements[0].startswith("CREATE TABLE")
    assert statements[1].startswith("CREATE TRIGGER")
    assert statements[1].endswith("END;")


# 0001_history_epoch.sql — the shipped migration (real file, real migrations
# dir; every test below uses the default `migrations_dir`, not a synthetic
# one), because these pin what the file itself does, not the runner's general
# mechanics. The epoch is D20's rebuilt-hub signal: it must be well-formed,
# stable across a reboot, and different across a wipe — that last property is
# the one the whole feature rests on.


def _epoch(db_path: Path) -> str:
    conn = db.connect(db_path)
    try:
        return db.read_history_epoch(conn)
    finally:
        conn.close()


def test_a_fresh_database_gets_a_well_formed_history_epoch(db_path: Path) -> None:
    db.init_db(db_path)
    # That 0001 ran, not that it is the last one — the shipped set grows, and
    # this test is about the epoch's form, not the migration count.
    assert 1 in _versions(db_path)
    assert _EPOCH_FORM.match(_epoch(db_path))


def test_the_shipped_migrations_are_exactly_the_known_versions(db_path: Path) -> None:
    """The one place that pins *which* migrations a fresh boot applies.

    Deliberately exact, and expected to be edited by the migration that adds a
    number — the same discipline the declared-tables guard keeps for tables. An
    unexpected version means a file landed that nothing announced; a missing one
    means a shipped file stopped being applied. Kept here rather than folded
    into a test about something else, so that widening one assertion cannot
    quietly drop this one.

    `_versions` is also gapless by construction here: the runner applies in
    ascending order and stamps each, so a hole would mean a skipped file.
    """
    db.init_db(db_path)
    assert _versions(db_path) == [0, 1, 2, 3]


def test_reboot_does_not_change_the_history_epoch(db_path: Path) -> None:
    db.init_db(db_path)
    first = _epoch(db_path)
    db.init_db(db_path)  # a restart: same file, migration 0001 already stamped
    assert _epoch(db_path) == first


def test_two_independently_created_databases_get_different_epochs(
    db_path: Path, tmp_path: Path
) -> None:
    # This is the property a wipe-detects-as-new-lineage feature rests on: an
    # epoch that could repeat across a wipe would silently fail to detect one.
    other_db_path = tmp_path / "other.sqlite"
    db.init_db(db_path)
    db.init_db(other_db_path)
    assert _epoch(db_path) != _epoch(other_db_path)
