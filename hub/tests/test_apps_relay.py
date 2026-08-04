"""`GET|POST /v1/apps/{ns}/q/{entry}` — a client question relayed to the agent
and back, or failed honestly.

Pins: what the hub can refuse without asking the agent, it refuses before
enqueuing · a silent agent times out rather than hanging · a wedged agent cannot
accumulate parked requests without bound · the agent's own failures map to a
closed set of statuses · an answer nobody is waiting for is refused rather than
absorbed.
"""

from __future__ import annotations

import asyncio
import json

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
            {"id": "save", "method": "POST", "params": ["path"]},
        ],
    }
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


@pytest.fixture(autouse=True)
def _fresh_relay_and_registry():
    """Each test gets an empty relay and an empty app registry.

    The `app` object is module-level and both live on `app.state`, so without
    this a waiter left parked by one test counts against the next one's cap, and
    apps declared here stay declared for every later test in the run — including
    ones in other files asserting the registry starts empty.
    """
    from jarvis_app_backend.apps.registry import AppRegistry
    from jarvis_app_backend.apps.relay import QueryRelay

    app.state.query_relay = QueryRelay()
    app.state.app_registry = AppRegistry()
    yield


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


@pytest.fixture
async def declared(client, agent_headers):
    assert (await client.post("/bot/v1/apps", json=APPS, headers=agent_headers)).status_code == 204


async def _drain_query(client, agent_headers) -> dict:
    """Poll as the agent until the queued app_query appears, and return it."""
    for _ in range(50):
        r = await client.get(
            "/bot/v1/updates", params={"offset": 0, "timeout": 0}, headers=agent_headers
        )
        for update in r.json():
            if update["type"] == "app_query":
                return update
        await asyncio.sleep(0.02)
    raise AssertionError("no app_query update was queued")


async def _ask_and_answer(client, auth_headers, agent_headers, answer: dict, *, path="daily"):
    """Run a full round trip: the client asks, the agent answers, both settle."""

    async def _answer() -> None:
        update = await _drain_query(client, agent_headers)
        await client.post(
            f"/bot/v1/apps/{update['query_id']}/results", json=answer, headers=agent_headers
        )

    answering = asyncio.create_task(_answer())
    r = await client.get("/v1/apps/memory/q/list", params={"path": path}, headers=auth_headers)
    await answering
    return r


# ----------------------------------------------------------------- the happy path


async def test_a_query_returns_the_agents_payload_raw(
    client, auth_headers, agent_headers, declared
):
    payload = {"path": "daily", "entries": [{"name": "x.md", "kind": "file"}]}
    r = await _ask_and_answer(client, auth_headers, agent_headers, {"data": payload})
    assert r.status_code == 200
    # Raw: no envelope of the hub's own wrapped around the app's payload.
    assert r.json() == payload


async def test_the_agent_sees_the_declared_params(client, auth_headers, agent_headers, declared):
    seen: dict = {}

    async def _answer() -> None:
        update = await _drain_query(client, agent_headers)
        seen.update(update)
        await client.post(
            f"/bot/v1/apps/{update['query_id']}/results",
            json={"data": None},
            headers=agent_headers,
        )

    answering = asyncio.create_task(_answer())
    await client.get("/v1/apps/memory/q/list", params={"path": "daily"}, headers=auth_headers)
    await answering
    assert seen["ns"] == "memory"
    assert seen["entry_id"] == "list"
    assert seen["params"] == {"path": "daily"}
    assert seen["query_id"].startswith("q_")


async def test_a_null_payload_is_a_result_not_an_absent_one(
    client, auth_headers, agent_headers, declared
):
    # `data` is Any, so null/0/[]/{} are all legitimate answers and must not be
    # mistaken for "the agent sent no data".
    r = await _ask_and_answer(client, auth_headers, agent_headers, {"data": None})
    assert r.status_code == 200
    assert r.json() is None


# ------------------------------------------------- refused before the agent is asked


async def test_an_undeclared_app_is_404(client, auth_headers, declared):
    r = await client.get("/v1/apps/nope/q/list", headers=auth_headers)
    assert r.status_code == 404
    assert r.json()["error"]["code"] == "unknown_app"


async def test_an_undeclared_entry_is_404(client, auth_headers, declared):
    r = await client.get("/v1/apps/memory/q/nope", headers=auth_headers)
    assert r.status_code == 404
    assert r.json()["error"]["code"] == "unknown_entry"


async def test_the_wrong_verb_for_an_entry_is_405(client, auth_headers, declared):
    # `list` is declared GET; `save` is declared POST. Each refuses the other's.
    assert (await client.post("/v1/apps/memory/q/list", headers=auth_headers)).status_code == 405
    assert (await client.get("/v1/apps/memory/q/save", headers=auth_headers)).status_code == 405


async def test_an_undeclared_param_is_422(client, auth_headers, declared):
    r = await client.get("/v1/apps/memory/q/list", params={"nope": "1"}, headers=auth_headers)
    assert r.status_code == 422


async def test_an_over_long_param_value_is_422(client, auth_headers, declared):
    from jarvis_app_backend.routes.apps import MAX_PARAM_VALUE_LEN

    r = await client.get(
        "/v1/apps/memory/q/list",
        params={"path": "x" * (MAX_PARAM_VALUE_LEN + 1)},
        headers=auth_headers,
    )
    assert r.status_code == 422


async def test_a_param_value_is_otherwise_uninterpreted(
    client, auth_headers, agent_headers, declared
):
    # Traversal is NOT refused here: the hub cannot judge what a value addresses
    # without knowing what the app means by it, so the agent sandboxes. This
    # pins that deliberate choice, so silently adding a check breaks a test that
    # explains why it existed.
    seen: dict = {}

    async def _answer() -> None:
        update = await _drain_query(client, agent_headers)
        seen.update(update)
        await client.post(
            f"/bot/v1/apps/{update['query_id']}/results",
            json={"data": None},
            headers=agent_headers,
        )

    answering = asyncio.create_task(_answer())
    r = await client.get(
        "/v1/apps/memory/q/list", params={"path": "../../etc/passwd"}, headers=auth_headers
    )
    await answering
    assert r.status_code == 200
    assert seen["params"] == {"path": "../../etc/passwd"}


async def test_a_query_requires_a_device_token(client, agent_headers, declared):
    assert (await client.get("/v1/apps/memory/q/list")).status_code == 401
    assert (await client.get("/v1/apps/memory/q/list", headers=agent_headers)).status_code == 401


async def test_nothing_is_queued_when_the_hub_refuses_first(
    client, auth_headers, agent_headers, declared, db_path
):
    # A refusal the hub can make alone must cost no queue row — otherwise the
    # agent is woken for a question that was never asked.
    await client.get("/v1/apps/memory/q/nope", headers=auth_headers)
    conn = db.connect(db_path)
    queued = conn.execute("SELECT COUNT(*) AS n FROM bot_updates").fetchone()["n"]
    conn.close()
    assert queued == 0


# --------------------------------------------------------------- the agent's errors


@pytest.mark.parametrize(
    ("code", "expected"),
    [("not_found", 404), ("invalid_request", 422), ("something_else", 502)],
)
async def test_an_agent_error_maps_to_its_status(
    client, auth_headers, agent_headers, declared, code, expected
):
    r = await _ask_and_answer(
        client,
        auth_headers,
        agent_headers,
        {"error": {"code": code, "message": "nope"}},
    )
    assert r.status_code == expected
    assert r.json()["error"]["message"] == "nope"


@pytest.mark.parametrize(
    "body",
    [
        {"data": {"a": 1}, "error": {"code": "not_found", "message": "x"}},  # both
        {},  # neither
    ],
)
async def test_a_result_carries_exactly_one_of_data_or_error(
    client, auth_headers, agent_headers, declared, body
):
    async def _answer() -> int:
        update = await _drain_query(client, agent_headers)
        r = await client.post(
            f"/bot/v1/apps/{update['query_id']}/results", json=body, headers=agent_headers
        )
        return r.status_code

    answering = asyncio.create_task(_answer())
    # The client's own request times out, since the malformed result never
    # resolves it; shorten the wait so the test does not sit for the full one.
    app.state.query_relay._timeout_s = 0.5
    r = await client.get("/v1/apps/memory/q/list", headers=auth_headers)
    assert (await answering) == 422
    assert r.status_code == 504


# ------------------------------------------------------------- when nobody answers


async def test_a_silent_agent_times_out_rather_than_hanging(client, auth_headers, declared):
    app.state.query_relay._timeout_s = 0.3
    r = await client.get("/v1/apps/memory/q/list", headers=auth_headers)
    assert r.status_code == 504
    assert r.json()["error"]["code"] == "agent_timeout"


async def test_a_timed_out_query_releases_its_slot(client, auth_headers, declared):
    app.state.query_relay._timeout_s = 0.2
    await client.get("/v1/apps/memory/q/list", headers=auth_headers)
    assert app.state.query_relay.in_flight() == 0


async def test_an_answer_after_the_timeout_is_refused(
    client, auth_headers, agent_headers, declared
):
    # The late answer must not resolve a future that was already abandoned, and
    # the agent must be told rather than left believing it landed.
    app.state.query_relay._timeout_s = 0.2
    r = await client.get("/v1/apps/memory/q/list", headers=auth_headers)
    assert r.status_code == 504
    update = await _drain_query(client, agent_headers)
    late = await client.post(
        f"/bot/v1/apps/{update['query_id']}/results",
        json={"data": {"too": "late"}},
        headers=agent_headers,
    )
    assert late.status_code == 404
    assert late.json()["error"]["code"] == "unknown_query"


async def test_a_result_for_an_unknown_query_is_refused(client, agent_headers):
    r = await client.post(
        "/bot/v1/apps/q_NEVERISSUEDTHISONE0000000/results",
        json={"data": {}},
        headers=agent_headers,
    )
    assert r.status_code == 404


async def test_a_second_answer_to_the_same_query_is_refused(
    client, auth_headers, agent_headers, declared
):
    captured: dict = {}

    async def _answer() -> None:
        update = await _drain_query(client, agent_headers)
        captured.update(update)
        await client.post(
            f"/bot/v1/apps/{update['query_id']}/results",
            json={"data": {"first": True}},
            headers=agent_headers,
        )

    answering = asyncio.create_task(_answer())
    r = await client.get("/v1/apps/memory/q/list", headers=auth_headers)
    await answering
    assert r.status_code == 200

    second = await client.post(
        f"/bot/v1/apps/{captured['query_id']}/results",
        json={"data": {"second": True}},
        headers=agent_headers,
    )
    assert second.status_code == 404


async def test_results_requires_the_agent_token(client, auth_headers):
    assert (await client.post("/bot/v1/apps/q_X/results", json={"data": {}})).status_code == 401
    assert (
        await client.post("/bot/v1/apps/q_X/results", json={"data": {}}, headers=auth_headers)
    ).status_code == 401


# ------------------------------------------------------------------- the cap


async def test_the_in_flight_cap_is_enforced(client, auth_headers, declared):
    from jarvis_app_backend.apps.relay import QueryRelay

    app.state.query_relay = QueryRelay(timeout_s=0.5, max_in_flight=2)
    # Three at once against a cap of two: the third is refused rather than
    # parked, because an agent that stopped answering must not be able to hold
    # every request the client makes.
    results = await asyncio.gather(
        client.get("/v1/apps/memory/q/list", headers=auth_headers),
        client.get("/v1/apps/memory/q/list", headers=auth_headers),
        client.get("/v1/apps/memory/q/list", headers=auth_headers),
    )
    statuses = sorted(r.status_code for r in results)
    assert statuses == [503, 504, 504]
    busy = [r for r in results if r.status_code == 503][0]
    assert busy.json()["error"]["code"] == "busy"


# ------------------------------------------------------- what rides the queue


async def test_the_query_is_queued_as_an_app_query_update(client, auth_headers, declared, db_path):
    app.state.query_relay._timeout_s = 0.2
    await client.get("/v1/apps/memory/q/list", params={"path": "daily"}, headers=auth_headers)
    conn = db.connect(db_path)
    row = conn.execute("SELECT type, payload FROM bot_updates").fetchone()
    conn.close()
    assert row["type"] == "app_query"
    payload = json.loads(row["payload"])
    assert payload["ns"] == "memory"
    assert payload["entry_id"] == "list"
    assert payload["params"] == {"path": "daily"}
