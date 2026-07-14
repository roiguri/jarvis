"""SQLite connection and transaction discipline for the one database this
hub keeps (`config.Config.db_path`). Schema-independent: nothing here knows
what tables exist, so this module is safe to import before `schema.sql` has
a single `CREATE TABLE` in it.
"""

from __future__ import annotations

import sqlite3
from contextlib import contextmanager
from pathlib import Path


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


def init_db(path: str | Path) -> None:
    """Create the storage directory and apply `schema.sql`.

    No schema_guard: a schema change here is a wipe-and-recreate, not a
    migration — delete the database file and this recreates it from
    `schema.sql` on the next start.
    """
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    conn = connect(path)
    try:
        schema_sql = (Path(__file__).parent / "schema.sql").read_text()
        conn.executescript(schema_sql)
    finally:
        conn.close()
