"""`POST /bot/v1/events` — the ephemeral relay, and the id-less SSE framing it
depends on.

Pins: an ephemeral event frames with **no `id:` line** (a persistent one keeps
it) · a bot event publishes `{type, data}` with no `id` and persists no message
row · an unknown ephemeral type is a 422 · the surface is agent-only.
"""

from __future__ import annotations

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.routes.events import _frame

PASSWORD = "correct horse battery staple"
AGENT_TOKEN = "the-agent-token-for-this-test"
CHIP = {"type": "tool_call_started", "data": {"name": "search_library"}}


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


# ------------------------------------------------------------ the id-less frame


def test_an_ephemeral_event_frames_without_an_id_line():
    frame = _frame({"type": "tool_call_started", "data": {"name": "x"}})
    lines = frame.splitlines()
    assert not any(line.startswith("id:") for line in lines)
    assert lines[0] == "event: tool_call_started"


def test_a_persistent_event_still_frames_with_its_id():
    frame = _frame({"id": 7, "type": "message_created", "data": {}})
    assert frame.splitlines()[0] == "id: 7"


# ------------------------------------------------------------ the relay


async def test_bot_event_publishes_an_id_less_event(client, agent_headers, monkeypatch):
    published: list[dict] = []
    monkeypatch.setattr(app.state.event_hub, "publish", published.append)
    r = await client.post("/bot/v1/events", json=CHIP, headers=agent_headers)
    assert r.status_code == 204
    assert len(published) == 1
    assert published[0] == {"type": "tool_call_started", "data": {"name": "search_library"}}
    assert "id" not in published[0]  # ephemeral: no cursor


async def test_bot_event_persists_no_message(client, agent_headers, db_path):
    assert (
        await client.post("/bot/v1/events", json=CHIP, headers=agent_headers)
    ).status_code == 204
    conn = db.connect(db_path)
    count = conn.execute("SELECT COUNT(*) AS n FROM messages").fetchone()["n"]
    conn.close()
    assert count == 0


@pytest.mark.parametrize(
    "kind",
    [
        "tool_call_started",
        "tool_call_result",
        "agent_stream_delta",
        "agent_message_final",
        "agent_thinking",
    ],
)
async def test_bot_event_admits_the_whole_catalog(client, agent_headers, kind):
    r = await client.post("/bot/v1/events", json={"type": kind, "data": {}}, headers=agent_headers)
    assert r.status_code == 204


async def test_bot_event_relays_a_thinking_beat_with_its_ttl(client, agent_headers, monkeypatch):
    published: list[dict] = []
    monkeypatch.setattr(app.state.event_hub, "publish", published.append)
    r = await client.post(
        "/bot/v1/events",
        json={"type": "agent_thinking", "data": {"ttl_ms": 10_000}},
        headers=agent_headers,
    )
    assert r.status_code == 204
    assert published == [{"type": "agent_thinking", "data": {"ttl_ms": 10_000}}]


async def test_bot_event_rejects_an_unknown_type(client, agent_headers):
    r = await client.post(
        "/bot/v1/events", json={"type": "not_a_real_event", "data": {}}, headers=agent_headers
    )
    assert r.status_code == 422


async def test_bot_events_requires_the_agent_token(client, auth_headers):
    assert (await client.post("/bot/v1/events", json=CHIP)).status_code == 401
    assert (await client.post("/bot/v1/events", json=CHIP, headers=auth_headers)).status_code == 401
