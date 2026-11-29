"""`db.py` + `schema.sql`: the connect/transaction discipline, the declared
tables, the `devices.user_id → users` cascade, and the app's lifespan, which
is what actually calls `init_db()` on boot.
"""

from __future__ import annotations

import sqlite3
import threading
import time
from pathlib import Path

import httpx
import pytest

from jarvis_app_backend import db


def _insert_message(conn: sqlite3.Connection, client_msg_id: str | None) -> None:
    conn.execute(
        "INSERT INTO messages (client_msg_id, role, created_at, updated_at) "
        "VALUES (?, 'user', '2026-07-14T00:00:00+00:00', '2026-07-14T00:00:00+00:00')",
        (client_msg_id,),
    )


def test_init_db_creates_exactly_the_declared_tables(db_path: Path) -> None:
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        rows = conn.execute(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'"
        ).fetchall()
    finally:
        conn.close()
    # The exact set of tables a fresh boot creates: the baseline schema plus
    # every migration `init_db` applies along the way. A table lands only when
    # a feature first reads it, so this set grows one table at a time — an
    # unexpected name here means a table was added before anything reads it.
    # `schema_migrations` is the runner's own bookkeeping (db.py), read on every
    # boot to decide what to apply, so it belongs here too; `history_epoch` is
    # migration 0001's (`db.read_history_epoch`, health.py).
    assert {r["name"] for r in rows} == {
        "users",
        "devices",
        "messages",
        "bot_updates",
        "attachments",
        "push_registrations",
        "device_signals",
        "schema_migrations",
        "history_epoch",
        # One `CREATE VIRTUAL TABLE` produces six names. `messages_fts` is the
        # one anything queries; the other five are FTS5's own storage, created
        # and owned by it. `_content` is present because this is an ordinary
        # FTS5 table — an external-content or contentless one would not have
        # it, and its absence here would mean the index had quietly become a
        # shape that cannot take an UPDATE.
        "messages_fts",
        "messages_fts_config",
        "messages_fts_content",
        "messages_fts_data",
        "messages_fts_docsize",
        "messages_fts_idx",
    }


def test_messages_table_has_the_impl_column_list(db_path: Path) -> None:
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        columns = {row["name"] for row in conn.execute("PRAGMA table_info(messages)")}
    finally:
        conn.close()
    assert columns == {
        "id",
        "client_msg_id",
        "role",
        "text",
        "blocks",
        "meta",
        "client_ts",
        "delivered_at",
        "created_at",
        "updated_at",
    }


def test_client_msg_id_unique_rejects_a_duplicate(db_path: Path) -> None:
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        _insert_message(conn, "dupe-key")
        with pytest.raises(sqlite3.IntegrityError):
            _insert_message(conn, "dupe-key")
    finally:
        conn.close()


def test_two_null_client_msg_ids_are_both_allowed(db_path: Path) -> None:
    """Agent messages mint no `client_msg_id`. The send path's idempotency
    depends on SQLite treating each NULL under a UNIQUE column as distinct
    from every other NULL, rather than colliding on the same "empty" value."""
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        _insert_message(conn, None)
        _insert_message(conn, None)  # must not raise
        count = conn.execute(
            "SELECT COUNT(*) AS n FROM messages WHERE client_msg_id IS NULL"
        ).fetchone()["n"]
    finally:
        conn.close()
    assert count == 2


def test_journal_mode_is_wal(db_path: Path) -> None:
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        mode = conn.execute("PRAGMA journal_mode").fetchone()[0]
    finally:
        conn.close()
    assert mode.lower() == "wal"


def test_foreign_keys_pragma_is_on(db_path: Path) -> None:
    """Pins that the pragma is set on this connection. The cascade test below
    is what proves the pragma is doing something, not just present."""
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        enabled = conn.execute("PRAGMA foreign_keys").fetchone()[0]
    finally:
        conn.close()
    assert enabled == 1


def _insert_user(conn: sqlite3.Connection, user_id: str) -> None:
    conn.execute(
        "INSERT INTO users (user_id, created_at) VALUES (?, '2026-07-14T00:00:00+00:00')",
        (user_id,),
    )


def _insert_device(conn: sqlite3.Connection, device_id: str, user_id: str) -> None:
    conn.execute(
        "INSERT INTO devices (device_id, user_id, token_hash, created_at) "
        "VALUES (?, ?, ?, '2026-07-14T00:00:00+00:00')",
        (device_id, user_id, b"token-hash-bytes"),
    )


def test_deleting_a_user_cascades_its_devices_away(db_path: Path) -> None:
    """`devices.user_id REFERENCES users(user_id) ON DELETE CASCADE` is only
    honoured because `foreign_keys=ON` is set on every connection — SQLite
    accepts the constraint in the schema either way, but silently never acts
    on it without the pragma. Deleting the user and finding the device gone
    is the only thing that catches that silence."""
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        _insert_user(conn, "u1")
        _insert_device(conn, "d1", "u1")
        conn.execute("DELETE FROM users WHERE user_id = ?", ("u1",))
        count = conn.execute(
            "SELECT COUNT(*) AS n FROM devices WHERE device_id = ?", ("d1",)
        ).fetchone()["n"]
    finally:
        conn.close()
    assert count == 0


def test_connect_sets_busy_timeout_before_journal_mode(
    db_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """Pins the *order* of the pragma statements `db.connect` issues on a
    fresh connection: `busy_timeout` before `journal_mode=WAL`, so every
    statement after it queues for a held lock instead of failing at once.

    The order does **not** protect the WAL switch itself — SQLite does not
    consult the busy handler for that one, which is why `db._switch_to_wal`
    does its own waiting and why the tests below exist.
    """
    statements: list[str] = []
    real_connect = sqlite3.connect

    def _traced_connect(*args, **kwargs):
        conn = real_connect(*args, **kwargs)
        conn.set_trace_callback(statements.append)
        return conn

    monkeypatch.setattr(db.sqlite3, "connect", _traced_connect)
    conn = db.connect(db_path)
    conn.close()

    pragmas = [s for s in statements if s.strip().upper().startswith("PRAGMA")]
    busy_idx = next(i for i, s in enumerate(pragmas) if "busy_timeout" in s.lower())
    journal_idx = next(i for i, s in enumerate(pragmas) if "journal_mode" in s.lower())
    assert busy_idx < journal_idx


def _hold_the_write_lock(path: Path) -> sqlite3.Connection:
    """A second connection sitting on the write lock, the way a boot applying a
    migration does. Deliberately raw `sqlite3.connect`, not `db.connect`: on a
    fresh file the latter would convert it to WAL, which is the very state these
    tests need to *not* be in yet."""
    holder = sqlite3.connect(path, isolation_level=None)
    holder.execute("PRAGMA busy_timeout=5000")
    holder.execute("CREATE TABLE IF NOT EXISTS lock_probe (x)")
    holder.execute("BEGIN IMMEDIATE")
    holder.execute("INSERT INTO lock_probe VALUES (1)")
    return holder


def test_connect_succeeds_while_another_connection_holds_the_write_lock(db_path: Path) -> None:
    """The hot path: every connection after the first finds the file already in
    WAL, where the pragma is a no-op that does not need the file to itself. This
    is what the retry must never start costing — `auth_conn` opens one of these
    per request, and a boot holding the write lock must not stall them."""
    db.init_db(db_path)  # leaves the file in WAL
    holder = _hold_the_write_lock(db_path)
    try:
        started = time.monotonic()
        conn = db.connect(db_path)
        elapsed = time.monotonic() - started
        try:
            assert conn.execute("PRAGMA journal_mode").fetchone()[0].lower() == "wal"
        finally:
            conn.close()
    finally:
        holder.execute("ROLLBACK")
        holder.close()
    assert elapsed < db._WAL_RETRY_PAUSE_S, "the no-op pragma waited on something"


def test_connect_waits_out_a_concurrent_boot_converting_the_file(db_path: Path) -> None:
    """The fault this retry exists for, made deterministic: the file is not yet
    in WAL and someone else holds the write lock, so the switch is refused. The
    lock is released while `db.connect` is mid-retry, and it must then succeed
    rather than having already given up — before the retry it raised on the
    first refusal, so this failed outright."""
    holder = _hold_the_write_lock(db_path)
    hold_for_s = 0.05
    result: list[object] = []

    def open_it() -> None:
        try:
            conn = db.connect(db_path)
            try:
                result.append(conn.execute("PRAGMA journal_mode").fetchone()[0].lower())
            finally:
                conn.close()
        except Exception as exc:  # noqa: BLE001 — the assertion below reports it
            result.append(exc)

    opener = threading.Thread(target=open_it)
    started = time.monotonic()
    opener.start()
    time.sleep(hold_for_s)
    holder.execute("ROLLBACK")
    holder.close()
    opener.join(timeout=5.0)
    elapsed = time.monotonic() - started

    assert not opener.is_alive(), "db.connect never returned"
    assert result == ["wal"]
    # Proves the retry is what carried it, rather than the lock having quietly
    # been free all along.
    assert elapsed >= hold_for_s


def test_connect_gives_up_loudly_rather_than_running_without_wal(
    db_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """A lock that never clears must end as a raised error, never as a usable
    connection in the pre-WAL mode where writers block readers. That failure
    would not crash anything — it would surface much later as stalls nobody can
    attribute, which is why it is pinned rather than left to review."""
    monkeypatch.setattr(db, "_WAL_RETRY_BUDGET_S", 0.05)
    holder = _hold_the_write_lock(db_path)
    try:
        with pytest.raises(sqlite3.OperationalError):
            db.connect(db_path)
    finally:
        holder.execute("ROLLBACK")
        holder.close()


def test_connect_does_not_retry_a_failure_that_is_not_contention(tmp_path: Path) -> None:
    """A path SQLite cannot open is a fault, not a queue. Retrying it would buy
    nothing and cost the full budget on every attempt — on `auth_conn`'s
    per-request path, that is a fast, clear error turned into a slow one."""
    started = time.monotonic()
    with pytest.raises(sqlite3.OperationalError):
        db.connect(tmp_path)  # a directory, not a database file
    assert time.monotonic() - started < db._WAL_RETRY_BUDGET_S


def test_transaction_commits_on_success(db_path: Path) -> None:
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        with db.transaction(conn):
            _insert_message(conn, "committed")
        count = conn.execute(
            "SELECT COUNT(*) AS n FROM messages WHERE client_msg_id = 'committed'"
        ).fetchone()["n"]
    finally:
        conn.close()
    assert count == 1


def test_transaction_rolls_back_on_exception(db_path: Path) -> None:
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        with pytest.raises(RuntimeError):
            with db.transaction(conn):
                _insert_message(conn, "rolled-back")
                raise RuntimeError("boom")
        count = conn.execute(
            "SELECT COUNT(*) AS n FROM messages WHERE client_msg_id = 'rolled-back'"
        ).fetchone()["n"]
    finally:
        conn.close()
    assert count == 0


def test_init_db_is_safe_to_run_on_an_existing_database(db_path: Path) -> None:
    """The app calls `init_db()` on every start, not only on a fresh file."""
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        _insert_message(conn, "survives-reinit")
    finally:
        conn.close()

    db.init_db(db_path)  # must not raise, must not touch existing rows

    conn = db.connect(db_path)
    try:
        count = conn.execute(
            "SELECT COUNT(*) AS n FROM messages WHERE client_msg_id = 'survives-reinit'"
        ).fetchone()["n"]
    finally:
        conn.close()
    assert count == 1


async def test_app_lifespan_creates_the_database_at_the_configured_path(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """`httpx.ASGITransport`, used everywhere else in this suite, never runs
    ASGI lifespan events — a `_lifespan` that raised unconditionally would
    still leave every other test in the repo green. Driving
    `app.router.lifespan_context` directly is what actually calls `init_db()`
    against the path `load_config()` resolves, the same path `uvicorn` boots
    against.
    """
    from jarvis_app_backend.app import app

    storage_dir = tmp_path / "storage"
    config_file = tmp_path / "config.yaml"
    config_file.write_text(f"storage_dir: {storage_dir}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))

    db_file = storage_dir / "jarvis.sqlite"
    assert not db_file.exists()

    async with app.router.lifespan_context(app):
        pass

    assert db_file.exists()


async def test_app_lifespan_seeds_the_live_history_epoch_onto_app_state(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    """This pins the wiring in `_lifespan` that reads the epoch into
    `app.state` — not the epoch's own well-formedness or stability across a
    reboot, which `test_migrations.py` already pins directly against `db.py`.

    Every other health test (`test_health.py`) goes through a hand-built
    fixture that seeds `app.state.history_epoch` itself, because
    `ASGITransport` never runs ASGI lifespan (this file's sibling test,
    above, is the same finding). That leaves the actual `_lifespan` code
    untested — a wrong config, wrong connection, or a forgotten assignment
    there would not fail any existing test. Driving the real
    `app.router.lifespan_context` closes that gap: `GET /v1/health` is
    served, inside that context, by the app.state the real lifespan set.
    """
    from jarvis_app_backend.app import app

    storage_dir = tmp_path / "storage"
    config_file = tmp_path / "config.yaml"
    config_file.write_text(f"storage_dir: {storage_dir}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))

    async with app.router.lifespan_context(app):
        async with httpx.AsyncClient(
            transport=httpx.ASGITransport(app=app), base_url="http://test"
        ) as client:
            resp = await client.get("/v1/health")

    conn = db.connect(storage_dir / "jarvis.sqlite")
    try:
        stored_epoch = db.read_history_epoch(conn)
    finally:
        conn.close()
    assert resp.json()["history_epoch"] == stored_epoch
