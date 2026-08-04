"""`POST /bot/v1/apps` (the agent declares) and `GET /v1/apps` (the client reads
the app list).

Pins: the list is empty until the agent declares · a declare is returned
verbatim · a re-declare replaces the whole set · each surface requires its own
credential · an app nothing can call, a colliding name and an unroutable
identifier are each a 422.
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
APPS = [
    {
        "ns": "memory",
        "name": "Memory",
        "entries": [
            {"id": "list", "method": "GET", "params": ["path"]},
            {"id": "read", "method": "GET", "params": ["path"]},
        ],
    },
    {
        "ns": "fitness",
        "name": "Fitness",
        "entries": [{"id": "workouts", "method": "GET", "params": []}],
    },
]


@pytest.fixture(autouse=True)
def _fresh_registry():
    """The `app` object is module-level and the registry lives on `app.state`,
    so apps declared by any earlier test are still declared here. Without this
    reset the empty-until-declared case passes or fails on run order."""
    from jarvis_app_backend.apps.registry import AppRegistry

    app.state.app_registry = AppRegistry()
    yield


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


async def test_the_list_is_empty_until_the_agent_declares(client, auth_headers):
    r = await client.get("/v1/apps", headers=auth_headers)
    assert r.status_code == 200
    assert r.json() == []


async def test_declared_apps_are_returned_verbatim(client, agent_headers, auth_headers):
    assert (await client.post("/bot/v1/apps", json=APPS, headers=agent_headers)).status_code == 204
    r = await client.get("/v1/apps", headers=auth_headers)
    assert r.status_code == 200
    assert r.json() == APPS


async def test_a_redeclare_replaces_the_whole_set(client, agent_headers, auth_headers):
    await client.post("/bot/v1/apps", json=APPS, headers=agent_headers)
    replacement = [
        {"ns": "lists", "name": "Lists", "entries": [{"id": "all", "method": "GET", "params": []}]}
    ]
    await client.post("/bot/v1/apps", json=replacement, headers=agent_headers)
    assert (await client.get("/v1/apps", headers=auth_headers)).json() == replacement


async def test_declaring_nothing_empties_the_list(client, agent_headers, auth_headers):
    # An agent that stops serving its apps must be able to say so. Without this
    # the only way to clear the screen would be a hub restart.
    await client.post("/bot/v1/apps", json=APPS, headers=agent_headers)
    assert (await client.post("/bot/v1/apps", json=[], headers=agent_headers)).status_code == 204
    assert (await client.get("/v1/apps", headers=auth_headers)).json() == []


async def test_get_apps_requires_a_device_token(client, agent_headers):
    # No token, and an agent token, are both rejected on the client surface.
    assert (await client.get("/v1/apps")).status_code == 401
    assert (await client.get("/v1/apps", headers=agent_headers)).status_code == 401


async def test_declare_apps_requires_the_agent_token(client, auth_headers):
    assert (await client.post("/bot/v1/apps", json=APPS)).status_code == 401
    assert (await client.post("/bot/v1/apps", json=APPS, headers=auth_headers)).status_code == 401


async def test_an_app_with_no_entries_is_rejected(client, agent_headers):
    r = await client.post(
        "/bot/v1/apps",
        json=[{"ns": "memory", "name": "Memory", "entries": []}],
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_duplicate_entry_ids_within_one_app_are_rejected(client, agent_headers):
    r = await client.post(
        "/bot/v1/apps",
        json=[
            {
                "ns": "memory",
                "name": "Memory",
                "entries": [
                    {"id": "list", "method": "GET", "params": []},
                    {"id": "list", "method": "POST", "params": []},
                ],
            }
        ],
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_duplicate_namespaces_across_apps_are_rejected(client, agent_headers):
    # Two manifests under one ns would make the client's ns->screen lookup
    # ambiguous, and the winner would be declaration order.
    r = await client.post(
        "/bot/v1/apps",
        json=[
            {"ns": "memory", "name": "Memory", "entries": [{"id": "a", "method": "GET"}]},
            {"ns": "memory", "name": "Other", "entries": [{"id": "b", "method": "GET"}]},
        ],
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_an_unknown_method_is_rejected(client, agent_headers):
    r = await client.post(
        "/bot/v1/apps",
        json=[{"ns": "memory", "name": "Memory", "entries": [{"id": "list", "method": "DELETE"}]}],
        headers=agent_headers,
    )
    assert r.status_code == 422


@pytest.mark.parametrize(
    "ns",
    [
        "../etc",  # path traversal, once this reaches a URL
        "mem/ory",  # a separator that would split the path
        "Memory",  # case, which would fold differently across systems
        "1memory",  # leading digit
        "",  # empty
        "memory-app",  # a hyphen is not in the identifier charset
    ],
)
async def test_an_unroutable_namespace_is_rejected(client, agent_headers, ns):
    r = await client.post(
        "/bot/v1/apps",
        json=[{"ns": ns, "name": "Memory", "entries": [{"id": "list", "method": "GET"}]}],
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_an_unroutable_entry_id_is_rejected(client, agent_headers):
    r = await client.post(
        "/bot/v1/apps",
        json=[{"ns": "memory", "name": "Memory", "entries": [{"id": "../read", "method": "GET"}]}],
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_an_unroutable_param_name_is_rejected(client, agent_headers):
    # Params become query-string keys, so they take the same charset as the ids.
    r = await client.post(
        "/bot/v1/apps",
        json=[
            {
                "ns": "memory",
                "name": "Memory",
                "entries": [{"id": "list", "method": "GET", "params": ["not a name"]}],
            }
        ],
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_an_unknown_field_on_a_manifest_is_rejected(client, agent_headers):
    # extra="forbid" is what stops a typo'd field being silently dropped.
    r = await client.post(
        "/bot/v1/apps",
        json=[
            {
                "ns": "memory",
                "name": "Memory",
                "icon": "memories",
                "entries": [{"id": "list", "method": "GET"}],
            }
        ],
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_an_empty_name_is_rejected(client, agent_headers):
    r = await client.post(
        "/bot/v1/apps",
        json=[{"ns": "memory", "name": "", "entries": [{"id": "list", "method": "GET"}]}],
        headers=agent_headers,
    )
    assert r.status_code == 422
