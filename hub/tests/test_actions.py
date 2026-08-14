"""`POST /v1/actions` — a tap on a live block, and the update it enqueues.

Pins: a tap on a live confirmation is accepted and shows up on the agent's
long-poll carrying `message_id`, `action_id`, `block_kind` and `callback_id`
· a tap on a live `card` carries no `callback_id` (the kind has none) · an
`action_id` the block did not declare, or is not one of `confirmation`'s two
reserved outcomes, is a 422 · a tap on an already-resolved block is refused,
carrying that block's resolved `state` in the error's `detail` · a tap
naming an unknown message, a message with no block, or a *user* message is
a 404 · the surface is client-only · the hub never flips `state` itself —
only the PATCH the agent later sends does that · acking past an action
update deletes it and never crashes the poll.

For a `form`: the reserved `submit` is the only action it accepts · `values`
reaches the agent unchanged, `null`s included · an unknown key, a missing
declared field, or no `values` at all are each a 422 · and `values` on a kind
that declares no fields is refused outright.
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

CONFIRMATION = {
    "kind": "confirmation",
    "summary": "Delete this?",
    "payload": {"callback_id": "c1", "body": "Delete this?"},
}

CARD = {
    "kind": "card",
    "summary": "Signal Lost",
    "payload": {
        "title": "Signal Lost",
        "actions": [
            {"action_id": "add", "label": "Add to watchlist"},
            {"action_id": "skip", "label": "Not tonight"},
        ],
    },
}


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


async def _send_block(client, agent_headers, block: dict) -> dict:
    r = await client.post("/bot/v1/messages", json={"blocks": [block]}, headers=agent_headers)
    assert r.status_code == 201
    return r.json()


async def _updates(client, agent_headers) -> list[dict]:
    r = await client.get("/bot/v1/updates", params={"timeout": 0}, headers=agent_headers)
    assert r.status_code == 200, r.text
    return r.json()


# --------------------------------------------------------------------- the tap


async def test_a_tap_on_a_live_confirmation_is_accepted_and_reaches_the_agent(
    client, agent_headers, auth_headers
):
    sent = await _send_block(client, agent_headers, CONFIRMATION)

    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    assert r.status_code == 202

    updates = await _updates(client, agent_headers)
    action_updates = [u for u in updates if u["type"] == "action"]
    assert len(action_updates) == 1
    update = action_updates[0]
    assert update["message_id"] == sent["id"]
    assert update["action_id"] == "confirm"
    assert update["block_kind"] == "confirmation"
    assert update["callback_id"] == "c1"
    assert isinstance(update["update_id"], int)


async def test_the_reserved_cancel_action_is_also_accepted(client, agent_headers, auth_headers):
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "cancel"},
        headers=auth_headers,
    )
    assert r.status_code == 202


async def test_a_tap_does_not_itself_resolve_the_block(client, agent_headers, auth_headers):
    """The hub validates and relays; only the agent's later PATCH changes
    `state` (architecture §5, §10 D13)."""
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    got = next(m for m in hist["items"] if m["id"] == sent["id"])
    assert got["blocks"][0]["state"] is None


async def test_a_tap_on_a_card_carries_no_callback_id(client, agent_headers, auth_headers):
    """`card` declares no `callback_id` of its own — unlike `confirmation`,
    whose payload always carries one."""
    sent = await _send_block(client, agent_headers, CARD)
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "add"},
        headers=auth_headers,
    )
    assert r.status_code == 202

    update = next(u for u in await _updates(client, agent_headers) if u["type"] == "action")
    assert update["block_kind"] == "card"
    assert update["action_id"] == "add"
    assert update["callback_id"] is None


# --------------------------------------------------------------------- the ack


async def test_acking_past_an_action_update_does_not_crash_the_poll(
    client, agent_headers, auth_headers
):
    """`fetch_and_ack`'s ack-stamp path reads a message id off a `type =
    'message'` payload — an action's payload has no `id` key at all, only
    `message_id`. This drives an ack *past* an action row, so that filter is
    actually exercised rather than only reasoned about."""
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    first = await _updates(client, agent_headers)
    action_update = next(u for u in first if u["type"] == "action")

    r = await client.get(
        "/bot/v1/updates",
        params={"offset": action_update["update_id"] + 1, "timeout": 0},
        headers=agent_headers,
    )
    assert r.status_code == 200, r.text
    assert r.json() == []  # acked past it; nothing left at or above the offset

    # The ack was real, not merely tolerated: re-polling from 0 sees nothing.
    assert await _updates(client, agent_headers) == []


# ------------------------------------------------------------- unknown affordance


async def test_an_unreserved_action_on_a_confirmation_is_a_422(client, agent_headers, auth_headers):
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "snooze"},
        headers=auth_headers,
    )
    assert r.status_code == 422


async def test_an_undeclared_action_on_a_card_is_a_422(client, agent_headers, auth_headers):
    sent = await _send_block(client, agent_headers, CARD)
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "not_a_declared_id"},
        headers=auth_headers,
    )
    assert r.status_code == 422


# ------------------------------------------------------------------- staleness


async def test_a_tap_on_an_already_resolved_block_is_refused(client, agent_headers, auth_headers):
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    await client.patch(
        f"/bot/v1/messages/{sent['id']}", json={"state": "confirmed"}, headers=agent_headers
    )

    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    assert r.status_code == 422
    error = r.json()["error"]
    assert error["code"] == "already_resolved"
    assert error["detail"] == {"state": "confirmed"}


async def test_a_repeat_tap_on_a_live_confirmation_enqueues_a_second_update(
    client, agent_headers, auth_headers
):
    """Two taps on a still-live block are each their own update — the guard
    above only refuses a tap once the agent has actually resolved it."""
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    for _ in range(2):
        r = await client.post(
            "/v1/actions",
            json={"message_id": sent["id"], "action_id": "confirm"},
            headers=auth_headers,
        )
        assert r.status_code == 202
    action_updates = [u for u in await _updates(client, agent_headers) if u["type"] == "action"]
    assert len(action_updates) == 2


# --------------------------------------------------------------------- 404s


async def test_a_tap_on_an_unknown_message_is_a_404(client, auth_headers):
    r = await client.post(
        "/v1/actions", json={"message_id": 999999, "action_id": "confirm"}, headers=auth_headers
    )
    assert r.status_code == 404


async def test_a_tap_on_a_message_with_no_block_is_a_404(client, agent_headers, auth_headers):
    r = await client.post("/bot/v1/messages", json={"text": "just text"}, headers=agent_headers)
    sent = r.json()
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    assert r.status_code == 404


async def test_a_tap_on_a_user_message_is_a_404(client, auth_headers):
    sent = (
        await client.post(
            "/v1/messages",
            json={
                "client_msg_id": "11111111-1111-4111-8111-111111111111",
                "client_ts": "2026-07-15T12:00:00+00:00",
                "text": "hello",
            },
            headers=auth_headers,
        )
    ).json()
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    assert r.status_code == 404


# --------------------------------------------------------------------- auth


async def test_actions_requires_a_device_token(client):
    r = await client.post("/v1/actions", json={"message_id": 1, "action_id": "confirm"})
    assert r.status_code == 401


async def test_an_agent_token_is_not_a_device_token(client, agent_headers):
    r = await client.post(
        "/v1/actions",
        json={"message_id": 1, "action_id": "confirm"},
        headers=agent_headers,
    )
    assert r.status_code == 401


async def test_values_on_a_kind_that_declares_no_fields_is_a_422(client, agent_headers, auth_headers):
    """`values` belongs to a `form` and to nothing else. This used to be
    structural — the field did not exist, so `extra="forbid"` refused the key —
    and is now an explicit check, because the field does exist and the request
    body cannot tell which kind it names until the block is looked up. An empty
    dict is refused like any other: the rule is about the key being there at
    all, not about it carrying anything."""
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm", "values": {}},
        headers=auth_headers,
    )
    assert r.status_code == 422


# ---------------------------------------------------------------- form submits

FORM = {
    "kind": "form",
    "summary": "Push day - 3 boxes to fill",
    "payload": {
        "callback_id": "w1",
        "title": "Push day",
        "subtitle": "2 exercises",
        "submit_label": "Log workout",
        "rows": [
            {
                "label": "Bench press",
                "fields": [
                    {"field_id": "bench_reps", "type": "number", "unit": "reps", "default": 8},
                    {"field_id": "bench_weight", "type": "number", "unit": "kg", "default": 60},
                ],
            },
            {
                "label": "Core finisher",
                "fields": [{"field_id": "core", "type": "text", "default": "plank 3x45s"}],
            },
        ],
    },
}

ALL_FIELDS = {"bench_reps": 8, "bench_weight": 62.5, "core": "plank 3x60s"}


async def test_a_form_submit_reaches_the_agent_with_its_values_unchanged(
    client, agent_headers, auth_headers
):
    sent = await _send_block(client, agent_headers, FORM)

    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "submit", "values": ALL_FIELDS},
        headers=auth_headers,
    )
    assert r.status_code == 202

    updates = await _updates(client, agent_headers)
    update = [u for u in updates if u["type"] == "action"][0]
    assert update["action_id"] == "submit"
    assert update["block_kind"] == "form"
    assert update["callback_id"] == "w1"
    assert update["values"] == ALL_FIELDS


async def test_a_whole_number_reaches_the_agent_as_a_whole_number(
    client, agent_headers, auth_headers
):
    """A count must not widen into a decimal on the way. `8 == 8.0` in Python,
    so the equality check in the test above cannot see this — it needs the
    types themselves, and it exists because `8.0` reps is not what anybody
    typed."""
    sent = await _send_block(client, agent_headers, FORM)
    await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "submit", "values": ALL_FIELDS},
        headers=auth_headers,
    )

    updates = await _updates(client, agent_headers)
    values = [u for u in updates if u["type"] == "action"][0]["values"]
    assert isinstance(values["bench_reps"], int) and not isinstance(values["bench_reps"], bool)
    assert isinstance(values["bench_weight"], float)
    assert isinstance(values["core"], str)


async def test_a_field_left_empty_travels_as_null_and_is_accepted(
    client, agent_headers, auth_headers
):
    """The distinction the missing-key refusal exists to protect: `null` says
    the user saw the box and left it, which the agent can act on."""
    sent = await _send_block(client, agent_headers, FORM)
    values = {**ALL_FIELDS, "bench_weight": None}

    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "submit", "values": values},
        headers=auth_headers,
    )
    assert r.status_code == 202

    updates = await _updates(client, agent_headers)
    update = [u for u in updates if u["type"] == "action"][0]
    assert update["values"]["bench_weight"] is None


async def test_an_unknown_key_in_values_is_a_422(client, agent_headers, auth_headers):
    sent = await _send_block(client, agent_headers, FORM)
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "submit", "values": {**ALL_FIELDS, "squat": 100}},
        headers=auth_headers,
    )
    assert r.status_code == 422


async def test_a_declared_field_missing_from_values_is_a_422(client, agent_headers, auth_headers):
    """Absence must stay impossible, or `null` stops meaning "left empty" and
    starts meaning "either left empty or dropped in transit"."""
    sent = await _send_block(client, agent_headers, FORM)
    partial = {k: v for k, v in ALL_FIELDS.items() if k != "core"}
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "submit", "values": partial},
        headers=auth_headers,
    )
    assert r.status_code == 422


async def test_a_form_submit_with_no_values_at_all_is_a_422(client, agent_headers, auth_headers):
    sent = await _send_block(client, agent_headers, FORM)
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "submit"},
        headers=auth_headers,
    )
    assert r.status_code == 422


async def test_a_form_tap_naming_anything_but_submit_is_a_422(client, agent_headers, auth_headers):
    """A form declares no actions and has exactly one outcome, so `submit` is
    reserved the way `confirm`/`cancel` are for a confirmation."""
    sent = await _send_block(client, agent_headers, FORM)
    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "log", "values": ALL_FIELDS},
        headers=auth_headers,
    )
    assert r.status_code == 422


async def test_a_confirmation_tap_still_carries_no_values_key_to_the_agent(
    client, agent_headers, auth_headers
):
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    updates = await _updates(client, agent_headers)
    update = [u for u in updates if u["type"] == "action"][0]
    assert update["values"] is None
