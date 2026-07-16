"""`GET /bot/v1/updates` and the `bot_updates` queue behind it.

Pins the ack protocol (architecture §5): a client send enqueues exactly one
update · the surface is agent-only, and a device token is not an agent token ·
`offset=0` returns the batch and acks nothing · polling *past* an update deletes
it, stamps `delivered_at` on its message, and emits exactly one `message_updated`
(the ✓✓) · a re-poll past an already-acked update emits nothing more · an
idempotent client replay enqueues no second update.
"""

from __future__ import annotations

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords

PASSWORD = "correct horse battery staple"
AGENT_TOKEN = "the-agent-token-for-this-test"


@pytest.fixture(autouse=True)
def _fast_argon2(monkeypatch):
    cheap = PasswordHasher(time_cost=1, memory_cost=8, parallelism=1, hash_len=16, salt_len=8)
    monkeypatch.setattr(passwords, "_hasher", cheap)
    passwords._dummy_hash.cache_clear()
    yield
    passwords._dummy_hash.cache_clear()


@pytest.fixture(autouse=True)
def _configured_db(storage_dir, db_path, monkeypatch):
    """Isolated storage, plus an `agent_token` so the bot surface is open. The
    device path and the agent path both read this one config."""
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
async def auth_headers(client, user) -> dict[str, str]:
    r = await client.post(
        "/v1/auth/login",
        json={"username": user, "password": PASSWORD, "device_name": "Pixel 10 Pro"},
    )
    assert r.status_code == 200
    return {"Authorization": f"Bearer {r.json()['device_token']}"}


@pytest.fixture
def agent_headers() -> dict[str, str]:
    return {"Authorization": f"Bearer {AGENT_TOKEN}"}


def _send(client, headers, *, client_msg_id="11111111-1111-4111-8111-111111111111", **body):
    body["client_msg_id"] = client_msg_id
    body.setdefault("client_ts", "2026-07-15T12:00:00+00:00")
    return client.post("/v1/messages", json=body, headers=headers)


async def _updates(client, agent_headers, offset=None):
    url = "/bot/v1/updates" if offset is None else f"/bot/v1/updates?offset={offset}"
    r = await client.get(url, headers=agent_headers)
    assert r.status_code == 200, r.text
    return r.json()


# ------------------------------------------------------------------- the surface


async def test_updates_requires_the_agent_token(client):
    assert (await client.get("/bot/v1/updates")).status_code == 401


async def test_a_device_token_is_not_an_agent_token(client, auth_headers):
    # The two surfaces do not share a credential — a valid device token is
    # rejected here just like no token at all.
    assert (await client.get("/bot/v1/updates", headers=auth_headers)).status_code == 401


# ------------------------------------------------------------------- enqueue


async def test_a_client_send_enqueues_one_update(client, auth_headers, agent_headers):
    sent = (await _send(client, auth_headers, text="hello jarvis")).json()
    updates = await _updates(client, agent_headers)
    assert len(updates) == 1
    assert updates[0]["type"] == "message"
    assert updates[0]["message"]["id"] == sent["id"]
    assert updates[0]["message"]["text"] == "hello jarvis"
    assert isinstance(updates[0]["update_id"], int)


async def test_an_idempotent_replay_enqueues_no_second_update(client, auth_headers, agent_headers):
    await _send(client, auth_headers, text="hello")
    await _send(client, auth_headers, text="hello")  # same client_msg_id → replay
    assert len(await _updates(client, agent_headers)) == 1


# ------------------------------------------------------------------- the ack


async def test_offset_zero_returns_the_batch_and_acks_nothing(client, auth_headers, agent_headers):
    sent = (await _send(client, auth_headers, text="hi")).json()
    assert len(await _updates(client, agent_headers)) == 1  # offset defaults to 0

    # Undelivered until the agent polls PAST it.
    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    row = next(m for m in hist["items"] if m["id"] == sent["id"])
    assert row["delivered_at"] is None


async def test_polling_past_an_update_acks_stamps_and_emits(
    client, auth_headers, agent_headers, monkeypatch
):
    published: list[dict] = []
    monkeypatch.setattr(app.state.event_hub, "publish", published.append)

    sent = (await _send(client, auth_headers, text="hi")).json()
    updates = await _updates(client, agent_headers)
    update_id = updates[0]["update_id"]

    acked = await _updates(client, agent_headers, offset=update_id + 1)
    assert acked == []  # the update was deleted on ack

    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    row = next(m for m in hist["items"] if m["id"] == sent["id"])
    assert row["delivered_at"] is not None

    updated = [e for e in published if e["type"] == "message_updated"]
    assert len(updated) == 1
    assert updated[0]["id"] == sent["id"]
    assert updated[0]["data"]["delivered_at"] is not None


async def test_an_acked_update_is_deleted_not_merely_filtered(client, auth_headers, agent_headers):
    """Acking deletes the row, it does not just move the offset past it: a fresh
    poll from `offset=0` sees nothing, where a filter-only ack would hand the
    acked update straight back."""
    sent = (await _send(client, auth_headers, text="hi")).json()
    update_id = (await _updates(client, agent_headers))[0]["update_id"]
    await _updates(client, agent_headers, offset=update_id + 1)  # ack it
    assert await _updates(client, agent_headers, offset=0) == []
    _ = sent


async def test_repolling_past_an_acked_update_emits_nothing_more(
    client, auth_headers, agent_headers, monkeypatch
):
    sent = (await _send(client, auth_headers, text="hi")).json()
    update_id = (await _updates(client, agent_headers))[0]["update_id"]
    await _updates(client, agent_headers, offset=update_id + 1)  # first ack

    published: list[dict] = []
    monkeypatch.setattr(app.state.event_hub, "publish", published.append)
    again = await _updates(client, agent_headers, offset=update_id + 1)
    assert again == []
    assert [e for e in published if e["type"] == "message_updated"] == []
    _ = sent  # the row is already stamped; a re-poll must not re-stamp or re-emit
