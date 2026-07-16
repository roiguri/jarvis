"""`POST /bot/v1/commands` (the agent declares) and `GET /v1/commands` (the
client reads the slash menu).

Pins: the menu is empty until the agent declares · a declare is returned
verbatim by the client · a re-declare replaces the whole list · each surface
requires its own credential · a malformed command is a 422.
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
COMMANDS = [
    {"name": "remind", "description": "Set a reminder"},
    {"name": "weather", "description": "Today's forecast"},
]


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


async def test_menu_is_empty_until_the_agent_declares(client, auth_headers):
    r = await client.get("/v1/commands", headers=auth_headers)
    assert r.status_code == 200
    assert r.json() == []


async def test_a_declared_menu_is_returned_verbatim(client, agent_headers, auth_headers):
    assert (
        await client.post("/bot/v1/commands", json=COMMANDS, headers=agent_headers)
    ).status_code == 204
    r = await client.get("/v1/commands", headers=auth_headers)
    assert r.status_code == 200
    assert r.json() == COMMANDS


async def test_a_redeclare_replaces_the_whole_menu(client, agent_headers, auth_headers):
    await client.post("/bot/v1/commands", json=COMMANDS, headers=agent_headers)
    replacement = [{"name": "help", "description": "What can you do?"}]
    await client.post("/bot/v1/commands", json=replacement, headers=agent_headers)
    assert (await client.get("/v1/commands", headers=auth_headers)).json() == replacement


async def test_get_commands_requires_a_device_token(client, agent_headers):
    # No token, and an agent token, are both rejected on the client surface.
    assert (await client.get("/v1/commands")).status_code == 401
    assert (await client.get("/v1/commands", headers=agent_headers)).status_code == 401


async def test_declare_commands_requires_the_agent_token(client, auth_headers):
    assert (await client.post("/bot/v1/commands", json=COMMANDS)).status_code == 401
    assert (
        await client.post("/bot/v1/commands", json=COMMANDS, headers=auth_headers)
    ).status_code == 401


async def test_a_malformed_command_is_rejected(client, agent_headers):
    r = await client.post(
        "/bot/v1/commands", json=[{"name": "no_description"}], headers=agent_headers
    )
    assert r.status_code == 422
