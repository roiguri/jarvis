"""`db.py` + `schema.sql`: the connect/transaction discipline, the declared
tables, the `devices.user_id → users` cascade, and the app's lifespan, which
is what actually calls `init_db()` on boot.
"""

from __future__ import annotations

import sqlite3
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
        "schema_migrations",
        "history_epoch",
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
    fresh connection: `busy_timeout` before `journal_mode=WAL`. This is a
    regression guard on statement order, not a reproduction of the
    multi-process boot race the order exists to avoid — proving that race
    would need two processes racing to open the same fresh file, which this
    single-connection test does not attempt.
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
