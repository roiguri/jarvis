"""`POST /v1/push/register` — a device registers or rotates its push token,
and the cascade `push_registrations` rides off `devices`.

Pins: register creates exactly one row, for the caller's own device (never
one named in the body) · re-registering with a new token updates that row in
place rather than adding a second one · deleting the owning user takes its
devices and their registrations with it — the `foreign_keys=ON` cascade this
table is the first to prove can actually fail without the pragma.
"""

from __future__ import annotations

import sqlite3

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords

PASSWORD = "correct horse battery staple"


@pytest.fixture(autouse=True)
def _fast_argon2(monkeypatch):
    cheap = PasswordHasher(time_cost=1, memory_cost=8, parallelism=1, hash_len=16, salt_len=8)
    monkeypatch.setattr(passwords, "_hasher", cheap)
    passwords._dummy_hash.cache_clear()
    yield
    passwords._dummy_hash.cache_clear()


@pytest.fixture(autouse=True)
def _configured_db(storage_dir, db_path, monkeypatch):
    config_file = storage_dir.parent / "config.yaml"
    config_file.write_text(f"storage_dir: {storage_dir}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))
    db.init_db(db_path)
    return db_path


@pytest.fixture
def user(db_path):
    conn = db.connect(db_path)
    auth_db.create_user(conn, "testuser", passwords.hash_password(PASSWORD), "Test User")
    conn.close()
    return "testuser"


@pytest.fixture
async def client() -> httpx.AsyncClient:
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as c:
        yield c


@pytest.fixture
async def auth_headers(client, user) -> dict[str, str]:
    r = await client.post(
        "/v1/auth/login",
        json={"username": user, "password": PASSWORD, "device_name": "Pixel 10 Pro"},
    )
    assert r.status_code == 200
    return {"Authorization": f"Bearer {r.json()['device_token']}"}


@pytest.fixture
async def device_id(client, auth_headers, db_path) -> str:
    """The device the login above just created — read back by its token
    hash would need the raw token, which the fixture above doesn't keep, so
    this reads it straight off the one row `devices` holds in a fresh test
    database."""
    conn = db.connect(db_path)
    row = conn.execute("SELECT device_id FROM devices").fetchone()
    conn.close()
    return row["device_id"]


def _registrations(db_path) -> list[sqlite3.Row]:
    conn = db.connect(db_path)
    try:
        return conn.execute("SELECT * FROM push_registrations").fetchall()
    finally:
        conn.close()


# --------------------------------------------------------------- register


async def test_register_creates_exactly_one_row_for_the_callers_device(
    client, auth_headers, device_id, db_path
):
    r = await client.post(
        "/v1/push/register",
        json={"platform": "android", "token_or_topic": "tok-abc"},
        headers=auth_headers,
    )
    assert r.status_code == 204
    assert r.content == b""

    rows = _registrations(db_path)
    assert len(rows) == 1
    assert rows[0]["device_id"] == device_id
    assert rows[0]["platform"] == "android"
    assert rows[0]["token"] == "tok-abc"


async def test_the_device_is_taken_from_the_bearer_token_never_the_body(
    client, auth_headers, device_id, db_path
):
    """There is no device field on the wire to smuggle a different one
    through — `PushRegisterRequest.model_config = extra="forbid"` refuses an
    unknown key outright."""
    r = await client.post(
        "/v1/push/register",
        json={
            "platform": "android",
            "token_or_topic": "tok-abc",
            "device_id": "d_someone-elses-device",
        },
        headers=auth_headers,
    )
    assert r.status_code == 422

    r = await client.post(
        "/v1/push/register",
        json={"platform": "android", "token_or_topic": "tok-abc"},
        headers=auth_headers,
    )
    assert r.status_code == 204
    rows = _registrations(db_path)
    assert len(rows) == 1
    assert rows[0]["device_id"] == device_id


async def test_reregistering_with_a_new_token_updates_in_place(client, auth_headers, db_path):
    await client.post(
        "/v1/push/register",
        json={"platform": "android", "token_or_topic": "tok-abc"},
        headers=auth_headers,
    )
    r = await client.post(
        "/v1/push/register",
        json={"platform": "android", "token_or_topic": "tok-xyz"},
        headers=auth_headers,
    )
    assert r.status_code == 204

    rows = _registrations(db_path)
    assert len(rows) == 1  # still one row, not a second
    assert rows[0]["token"] == "tok-xyz"


async def test_register_requires_a_device_token(client):
    r = await client.post(
        "/v1/push/register", json={"platform": "android", "token_or_topic": "tok-abc"}
    )
    assert r.status_code == 401


# --------------------------------------------------------------- the cascade


def test_deleting_a_user_cascades_its_devices_and_their_registrations_away(db_path):
    """`push_registrations.device_id REFERENCES devices(device_id) ON DELETE
    CASCADE`, chained off `devices.user_id REFERENCES users(user_id) ON
    DELETE CASCADE`: deleting the user must take both the device and its
    registration with it in one statement, relying on SQLite's cascade to
    walk the chain rather than a caller deleting each table by hand.
    """
    db.init_db(db_path)
    conn = db.connect(db_path)
    try:
        auth_db.create_user(conn, "cascadeuser", passwords.hash_password(PASSWORD))
        device_id = auth_db.create_device(conn, "cascadeuser", b"some-token-hash", "Pixel")
        conn.execute(
            "INSERT INTO push_registrations (device_id, platform, token, created_at, updated_at) "
            "VALUES (?, 'android', 'tok-abc', '2026-07-14T00:00:00+00:00', "
            "'2026-07-14T00:00:00+00:00')",
            (device_id,),
        )

        conn.execute("DELETE FROM users WHERE user_id = ?", ("cascadeuser",))

        device_count = conn.execute(
            "SELECT COUNT(*) AS n FROM devices WHERE device_id = ?", (device_id,)
        ).fetchone()["n"]
        registration_count = conn.execute(
            "SELECT COUNT(*) AS n FROM push_registrations WHERE device_id = ?", (device_id,)
        ).fetchone()["n"]
    finally:
        conn.close()
    assert device_count == 0
    assert registration_count == 0


def test_the_cascade_depends_on_foreign_keys_being_on(db_path):
    """The same delete as above, but with the pragma turned off on this
    connection — SQLite still accepts `ON DELETE CASCADE` in the schema
    either way, but silently never acts on it without `foreign_keys=ON`. If
    this assertion ever failed, it would mean the *previous* test could pass
    for the wrong reason (e.g. an application-level delete instead of the
    real cascade), so it is pinned here as the version of the test that
    genuinely can fail.
    """
    db.init_db(db_path)
    conn = db.connect(db_path)
    conn.execute("PRAGMA foreign_keys=OFF")
    try:
        auth_db.create_user(conn, "cascadeuser", passwords.hash_password(PASSWORD))
        device_id = auth_db.create_device(conn, "cascadeuser", b"some-token-hash", "Pixel")
        conn.execute(
            "INSERT INTO push_registrations (device_id, platform, token, created_at, updated_at) "
            "VALUES (?, 'android', 'tok-abc', '2026-07-14T00:00:00+00:00', "
            "'2026-07-14T00:00:00+00:00')",
            (device_id,),
        )

        conn.execute("DELETE FROM users WHERE user_id = ?", ("cascadeuser",))

        registration_count = conn.execute(
            "SELECT COUNT(*) AS n FROM push_registrations WHERE device_id = ?", (device_id,)
        ).fetchone()["n"]
    finally:
        conn.close()
    # Without the pragma, SQLite leaves the orphan behind — the silence the
    # pragma exists to close off.
    assert registration_count == 1
