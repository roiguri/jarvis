"""Device signals (`/v1/signals/{kind}` and `GET /bot/v1/signals` + `/bot/v1/updates`)."""

from __future__ import annotations

import asyncio

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords

PASSWORD = "correct horse battery staple"
AGENT_TOKEN = "test-agent-token-32-bytes-long-0000"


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
    config_file.write_text(f"storage_dir: {storage_dir}\nagent_token: {AGENT_TOKEN}\n")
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
def bot_headers() -> dict[str, str]:
    return {"Authorization": f"Bearer {AGENT_TOKEN}"}


async def _login(client: httpx.AsyncClient, username: str, device_name: str) -> dict[str, str]:
    r = await client.post(
        "/v1/auth/login",
        json={"username": username, "password": PASSWORD, "device_name": device_name},
    )
    assert r.status_code == 200
    return {"Authorization": f"Bearer {r.json()['device_token']}"}


async def test_put_signal_persists_and_wakes_bot_long_poll(client, user, bot_headers) -> None:
    headers = await _login(client, user, "Pixel 10 Pro")

    poll_task = asyncio.create_task(
        client.get("/bot/v1/updates", params={"offset": 0, "timeout": 5.0}, headers=bot_headers)
    )
    await asyncio.sleep(0.05)

    r = await client.put(
        "/v1/signals/next_alarm",
        headers=headers,
        json={
            "payload": {"next_alarm_at": "2026-11-30T07:00:00+02:00", "timezone": "Asia/Jerusalem"},
            "observed_at": "2026-11-29T23:00:00+02:00",
        },
    )
    assert r.status_code == 200
    body = r.json()
    assert body["kind"] == "next_alarm"
    assert body["payload"]["timezone"] == "Asia/Jerusalem"
    assert body["device_id"]

    poll_resp = await asyncio.wait_for(poll_task, timeout=2.0)
    assert poll_resp.status_code == 200
    updates = poll_resp.json()
    assert len(updates) == 1
    upd = updates[0]
    assert upd["type"] == "device_signal"
    assert upd["device_id"] == body["device_id"]
    assert upd["kind"] == "next_alarm"
    assert upd["signal"]["payload"]["timezone"] == "Asia/Jerusalem"

    # Ack the update and confirm GET /bot/v1/signals returns the persisted snapshot.
    ack_resp = await client.get(
        "/bot/v1/updates",
        params={"offset": upd["update_id"] + 1, "timeout": 0},
        headers=bot_headers,
    )
    assert ack_resp.json() == []

    sig_resp = await client.get("/bot/v1/signals", headers=bot_headers)
    assert sig_resp.status_code == 200
    signals = sig_resp.json()["signals"]
    assert len(signals) == 1
    assert signals[0]["device_id"] == body["device_id"]


async def test_unchanged_payload_refreshes_observed_at_without_enqueuing(
    client, user, bot_headers
) -> None:
    headers = await _login(client, user, "Pixel 10 Pro")

    first = await client.put(
        "/v1/signals/next_alarm",
        headers=headers,
        json={
            "payload": {"next_alarm_at": "2026-11-30T07:00:00+02:00", "timezone": "Asia/Jerusalem"},
            "observed_at": "2026-11-29T22:00:00+02:00",
        },
    )
    assert first.status_code == 200

    # Drain first update.
    u1 = (
        await client.get("/bot/v1/updates", params={"offset": 0, "timeout": 0}, headers=bot_headers)
    ).json()
    assert len(u1) == 1
    next_offset = u1[0]["update_id"] + 1

    # Same instant expressed in UTC + newer observed_at: should NOT enqueue a second update.
    second = await client.put(
        "/v1/signals/next_alarm",
        headers=headers,
        json={
            "payload": {"next_alarm_at": "2026-11-30T05:00:00Z", "timezone": "Asia/Jerusalem"},
            "observed_at": "2026-11-29T23:00:00+02:00",
        },
    )
    assert second.status_code == 200

    u2 = (
        await client.get(
            "/bot/v1/updates", params={"offset": next_offset, "timeout": 0}, headers=bot_headers
        )
    ).json()
    assert u2 == []

    # Stored observed_at and updated_at were refreshed, and payload matches canonical UTC.
    stored = (await client.get("/bot/v1/signals", headers=bot_headers)).json()["signals"]
    assert len(stored) == 1
    assert stored[0]["observed_at"].startswith("2026-11-29T21:00:00")
    assert stored[0]["updated_at"] >= first.json()["updated_at"]
    assert stored[0]["payload"]["next_alarm_at"] == first.json()["payload"]["next_alarm_at"]

    # Moving the alarm DOES enqueue a new update with canonical UTC timestamp.
    moved = await client.put(
        "/v1/signals/next_alarm",
        headers=headers,
        json={
            "payload": {"next_alarm_at": "2026-11-30T07:45:00+02:00", "timezone": "Asia/Jerusalem"},
            "observed_at": "2026-11-29T23:30:00+02:00",
        },
    )
    assert moved.status_code == 200
    assert moved.json()["payload"]["next_alarm_at"].startswith("2026-11-30T05:45:00")
    u3 = (
        await client.get(
            "/bot/v1/updates", params={"offset": next_offset, "timeout": 0}, headers=bot_headers
        )
    ).json()
    assert len(u3) == 1
    assert u3[0]["signal"]["payload"]["next_alarm_at"] == moved.json()["payload"]["next_alarm_at"]


async def test_delete_signal_clears_and_is_idempotent(client, user, bot_headers) -> None:
    headers = await _login(client, user, "Pixel 10 Pro")

    # Deleting when nothing exists is a 204 no-op with no bot update.
    r0 = await client.delete("/v1/signals/next_alarm", headers=headers)
    assert r0.status_code == 204
    assert (
        await client.get("/bot/v1/updates", params={"offset": 0, "timeout": 0}, headers=bot_headers)
    ).json() == []

    # Publish, drain, then delete.
    await client.put(
        "/v1/signals/next_alarm",
        headers=headers,
        json={
            "payload": {"next_alarm_at": None, "timezone": "Asia/Jerusalem"},
            "observed_at": "2026-11-29T22:00:00Z",
        },
    )
    u1 = (
        await client.get("/bot/v1/updates", params={"offset": 0, "timeout": 0}, headers=bot_headers)
    ).json()
    next_offset = u1[0]["update_id"] + 1

    r1 = await client.delete("/v1/signals/next_alarm", headers=headers)
    assert r1.status_code == 204

    u2 = (
        await client.get(
            "/bot/v1/updates", params={"offset": next_offset, "timeout": 0}, headers=bot_headers
        )
    ).json()
    assert len(u2) == 1
    assert u2[0]["type"] == "device_signal"
    assert u2[0]["kind"] == "next_alarm"
    assert u2[0]["signal"] is None

    # Gone from GET /bot/v1/signals.
    assert (await client.get("/bot/v1/signals", headers=bot_headers)).json() == {"signals": []}

    # Second delete is an idempotent no-op.
    r2 = await client.delete("/v1/signals/next_alarm", headers=headers)
    assert r2.status_code == 204
    u3 = (
        await client.get(
            "/bot/v1/updates",
            params={"offset": u2[0]["update_id"] + 1, "timeout": 0},
            headers=bot_headers,
        )
    ).json()
    assert u3 == []


async def test_revoked_device_excluded_from_bot_signals(client, user, bot_headers) -> None:
    h1 = await _login(client, user, "Phone A")
    h2 = await _login(client, user, "Phone B")

    body = {
        "payload": {"next_alarm_at": "2026-11-30T07:00:00+02:00", "timezone": "Asia/Jerusalem"},
        "observed_at": "2026-11-29T22:00:00Z",
    }
    s1 = (await client.put("/v1/signals/next_alarm", headers=h1, json=body)).json()
    s2 = (await client.put("/v1/signals/next_alarm", headers=h2, json=body)).json()

    # Revoke Phone A via logout.
    logout = await client.post("/v1/auth/logout", headers=h1)
    assert logout.status_code == 200

    active = (await client.get("/bot/v1/signals", headers=bot_headers)).json()["signals"]
    assert [s["device_id"] for s in active] == [s2["device_id"]]
    assert s1["device_id"] != s2["device_id"]


async def test_validation_and_auth_boundaries(client, user, bot_headers) -> None:
    headers = await _login(client, user, "Pixel 10 Pro")

    # Unauthenticated client rejected for both PUT and DELETE.
    r = await client.put(
        "/v1/signals/next_alarm",
        json={
            "payload": {"next_alarm_at": None, "timezone": "Asia/Jerusalem"},
            "observed_at": "2026-11-29T22:00:00Z",
        },
    )
    assert r.status_code == 401
    assert (await client.delete("/v1/signals/next_alarm")).status_code == 401

    # Device bearer cannot call bot endpoint.
    assert (await client.get("/bot/v1/signals", headers=headers)).status_code == 401

    # Unknown signal kind rejected for both PUT and DELETE.
    r_kind = await client.put(
        "/v1/signals/battery",
        headers=headers,
        json={
            "payload": {"next_alarm_at": None, "timezone": "Asia/Jerusalem"},
            "observed_at": "2026-11-29T22:00:00Z",
        },
    )
    assert r_kind.status_code == 422
    assert (await client.delete("/v1/signals/battery", headers=headers)).status_code == 422

    # Naive observed_at rejected.
    r_naive = await client.put(
        "/v1/signals/next_alarm",
        headers=headers,
        json={
            "payload": {"next_alarm_at": None, "timezone": "Asia/Jerusalem"},
            "observed_at": "2026-11-29T22:00:00",
        },
    )
    assert r_naive.status_code == 422

    # Extra field rejected.
    r_extra = await client.put(
        "/v1/signals/next_alarm",
        headers=headers,
        json={
            "payload": {"next_alarm_at": None, "timezone": "Asia/Jerusalem", "extra": 1},
            "observed_at": "2026-11-29T22:00:00Z",
        },
    )
    assert r_extra.status_code == 422


def test_migration_0003_applies_cleanly_to_existing_db(tmp_path) -> None:
    """Rehearse upgrading a pre-0003 database to confirm device_signals lands cleanly."""
    path = tmp_path / "upgrade.sqlite"
    conn = db.connect(path)
    # Apply baseline + migrations 0001 and 0002 only.
    schema_sql = (db._MIGRATIONS_DIR.parent / "schema.sql").read_text(encoding="utf-8")
    conn.executescript(schema_sql)
    conn.execute(
        "CREATE TABLE IF NOT EXISTS schema_migrations "
        "(version INTEGER PRIMARY KEY, applied_at TEXT NOT NULL)"
    )
    conn.execute(
        "INSERT INTO schema_migrations (version, applied_at) VALUES (0, '2026-01-01T00:00:00Z')"
    )
    for ver in (1, 2):
        mig = next(db._MIGRATIONS_DIR.glob(f"{ver:04d}_*.sql"))
        conn.executescript(mig.read_text(encoding="utf-8"))
        conn.execute(
            "INSERT INTO schema_migrations (version, applied_at) VALUES (?, '2026-01-01T00:00:00Z')",
            (ver,),
        )
    conn.close()

    # Now run init_db — should apply 0003_device_signals.sql cleanly.
    db.init_db(path)
    conn = db.connect(path)
    versions = [
        r["version"] for r in conn.execute("SELECT version FROM schema_migrations ORDER BY version")
    ]
    assert 3 in versions
    tables = {
        r["name"] for r in conn.execute("SELECT name FROM sqlite_master WHERE type = 'table'")
    }
    assert "device_signals" in tables
    conn.close()


async def test_hard_delete_user_cascades_device_signals(client, user, db_path) -> None:
    headers = await _login(client, user, "Pixel 10 Pro")
    r = await client.put(
        "/v1/signals/next_alarm",
        headers=headers,
        json={
            "payload": {"next_alarm_at": "2026-11-30T07:00:00+02:00", "timezone": "Asia/Jerusalem"},
            "observed_at": "2026-11-29T22:00:00Z",
        },
    )
    assert r.status_code == 200

    conn = db.connect(db_path)
    assert conn.execute("SELECT COUNT(*) FROM device_signals").fetchone()[0] == 1
    with db.transaction(conn):
        conn.execute("DELETE FROM users WHERE user_id = ?", (user,))
    assert conn.execute("SELECT COUNT(*) FROM device_signals").fetchone()[0] == 0
    conn.close()
