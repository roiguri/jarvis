"""SQLite connection, transaction discipline, and the migration runner for the
one database this hub keeps (`config.Config.db_path`).

`connect` and `transaction` are schema-independent — nothing in them knows what
tables exist. `init_db` is the schema-aware boot path: it applies the frozen
baseline (`schema.sql`, version 0) and then every pending migration under
`migrations/`, in order, recording each in `schema_migrations`. A database is
carried forward, never wiped to absorb a schema change — that is what the
migrations are for.
"""

from __future__ import annotations

import sqlite3
from collections.abc import Iterator
from contextlib import contextmanager
from datetime import UTC, datetime
from pathlib import Path

_MIGRATIONS_DIR = Path(__file__).parent / "migrations"
_BASELINE_VERSION = 0


def connect(path: str | Path) -> sqlite3.Connection:
    # check_same_thread=False: FastAPI resolves sync dependencies in a
    # threadpool while `async def` handlers run on the event loop, so one
    # request's connection legitimately crosses threads. It is never used
    # *concurrently* from two threads — a request touches it sequentially —
    # which is the condition this flag actually relaxes.
    conn = sqlite3.connect(path, isolation_level=None, check_same_thread=False)
    conn.row_factory = sqlite3.Row
    # busy_timeout FIRST, and the order is load-bearing. Writers serialize in
    # SQLite; without a timeout the loser of a race for a lock gets an
    # immediate "database is locked" instead of waiting its turn. That
    # includes the very next line: switching a database into WAL takes a
    # brief EXCLUSIVE lock, so two processes opening a fresh file at the same
    # moment — which is exactly what booting more than one worker does — race
    # there. Set the timeout second and it is armed one line too late to
    # cover the statement most likely to need it: observed for real, with one
    # worker dying on `journal_mode=WAL` and leaving a created-but-empty
    # database behind for the other.
    conn.execute("PRAGMA busy_timeout=5000")
    conn.execute("PRAGMA journal_mode=WAL")
    # SQLite silently ignores `ON DELETE CASCADE` unless this is set on every
    # connection that touches the database — there is no per-database way to
    # turn it on once.
    conn.execute("PRAGMA foreign_keys=ON")
    return conn


@contextmanager
def transaction(conn: sqlite3.Connection):
    """Serialize a read-then-write sequence against other writers.

    `isolation_level=None` is autocommit, so a bare SELECT-then-INSERT is
    *not* atomic: two callers can both see no existing row, both act on that,
    and the loser dies on a constraint instead of seeing the winner's row.
    `BEGIN IMMEDIATE` takes the write lock up front, so the second caller
    waits and then sees the first one's write.
    """
    conn.execute("BEGIN IMMEDIATE")
    try:
        yield conn
    except BaseException:
        conn.execute("ROLLBACK")
        raise
    conn.execute("COMMIT")


def utcnow() -> str:
    return datetime.now(UTC).isoformat(timespec="seconds")


def read_history_epoch(conn: sqlite3.Connection) -> str:
    """The database's lineage id, stamped once by migration 0001 and never
    rewritten. Callers read it once at startup (`app.py`'s lifespan) and hold
    it in memory — this is not meant to run on a request path.
    """
    row = conn.execute("SELECT value FROM history_epoch").fetchone()
    return row["value"]


def init_db(path: str | Path, migrations_dir: str | Path = _MIGRATIONS_DIR) -> None:
    """Bring the database at `path` up to the current schema.

    Applies the frozen baseline (`schema.sql`, version 0) on a new database,
    then every pending migration in `migrations_dir` in ascending order. Each
    step already recorded in `schema_migrations` is skipped, so this is safe to
    run on every boot; a database is never wiped to absorb a schema change.
    """
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    conn = connect(path)
    try:
        # The registry is created idempotently and outside the per-step
        # transaction because the steps query it: `CREATE TABLE IF NOT EXISTS`
        # is a no-op once it exists and safe under the connect-time busy_timeout
        # if two boots race here.
        conn.execute(
            "CREATE TABLE IF NOT EXISTS schema_migrations ("
            "  version INTEGER PRIMARY KEY,"
            "  applied_at TEXT NOT NULL"
            ")"
        )
        baseline_sql = (Path(__file__).parent / "schema.sql").read_text()
        _apply(conn, _BASELINE_VERSION, baseline_sql)
        for version, migration_sql in _pending_migrations(migrations_dir):
            _apply(conn, version, migration_sql)
    finally:
        conn.close()


def _pending_migrations(migrations_dir: str | Path) -> list[tuple[int, str]]:
    """Every `NNNN_name.sql` under `migrations_dir`, ascending by version.

    The zero-padded integer prefix is the version; the baseline is version 0, so
    files start at 0001. Already-applied ones are filtered by `_apply`, not here.
    """
    steps: list[tuple[int, str]] = []
    seen: set[int] = set()
    for sql_file in sorted(Path(migrations_dir).glob("*.sql")):
        version = int(sql_file.name.split("_", 1)[0])
        # Two files claiming the same version is a copy-paste of the prefix: the
        # first would stamp it and the second would be silently skipped, its
        # changes lost. Fail loud instead.
        if version in seen:
            raise ValueError(f"two migrations share version {version:04d}: {sql_file.name}")
        seen.add(version)
        steps.append((version, sql_file.read_text()))
    return steps


def _apply(conn: sqlite3.Connection, version: int, sql: str) -> None:
    """Run one migration and record it as a single transaction.

    The check, the schema change, and the version stamp share one
    `BEGIN IMMEDIATE`, and that is load-bearing twice. A crash between the change
    and the stamp would otherwise leave a non-idempotent migration (an `ALTER`)
    applied-but-unrecorded, so the next boot re-runs it and fails; here the whole
    step rolls back and re-applies cleanly. And a second booter is made to wait
    on the write lock, then sees the stamp rather than the absence it saw a
    moment earlier, so it does not double-apply. `executescript` cannot run the
    body: it commits the open transaction before executing, dropping the lock
    mid-step — so the SQL is applied one statement at a time.
    """
    with transaction(conn):
        already = conn.execute(
            "SELECT 1 FROM schema_migrations WHERE version = ?", (version,)
        ).fetchone()
        if already:
            return
        for statement in _statements(sql):
            conn.execute(statement)
        conn.execute(
            "INSERT INTO schema_migrations (version, applied_at) VALUES (?, ?)",
            (version, utcnow()),
        )


def _statements(script: str) -> Iterator[str]:
    """Yield one complete SQL statement at a time.

    `sqlite3.complete_statement` is SQLite's own completeness check, so a `;`
    inside a string literal, a comment, or a trigger's `BEGIN ... END` body does
    not end a statement — which a naive split on `;` would, severing a trigger.
    Statements are yielded singly because they must be applied individually (see
    `_apply`), not handed to `executescript`.
    """
    buffer = ""
    for line in script.splitlines(keepends=True):
        buffer += line
        if sqlite3.complete_statement(buffer):
            yield buffer
            buffer = ""
    if buffer.strip() and not _is_blank_or_comment(buffer):
        raise ValueError(f"migration ends with an incomplete statement: {buffer.strip()[:60]!r}")


def _is_blank_or_comment(text: str) -> bool:
    return all(not line.strip() or line.strip().startswith("--") for line in text.splitlines())
