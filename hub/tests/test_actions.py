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


async def _drain(client, agent_headers) -> None:
    """Ack everything queued, the way the agent does — by polling *past* it.

    `_updates` above deliberately does not ack (offset 0 acks nothing), which
    is what lets most tests here read the queue repeatedly. A test about the
    outstanding-tap guard needs the opposite: the guard reads unacked rows, so
    proving it stops firing means genuinely emptying the queue.
    """
    queued = await _updates(client, agent_headers)
    if not queued:
        return
    r = await client.get(
        "/bot/v1/updates",
        params={"offset": max(u["update_id"] for u in queued) + 1, "timeout": 0},
        headers=agent_headers,
    )
    assert r.status_code == 200, r.text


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


async def test_a_repeat_tap_while_the_first_is_still_queued_is_refused(
    client, agent_headers, auth_headers
):
    """One block, one outstanding tap. **This inverts what used to be pinned
    here** — two taps on a still-live block each enqueued their own update, so
    the agent received one decision twice.

    The device cannot prevent it: a request timeout is indistinguishable there
    from a hub that never received the tap, so both settle as a failure that
    correctly returns the card to live controls, and an ordinary retry sends a
    second tap. Only the hub can arbitrate, because only the hub holds the
    queue.
    """
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    first = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    assert first.status_code == 202

    second = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )

    assert second.status_code == 422
    assert second.json()["error"]["code"] == "already_pending"
    action_updates = [u for u in await _updates(client, agent_headers) if u["type"] == "action"]
    assert len(action_updates) == 1


async def test_a_tap_on_a_different_block_is_unaffected_by_another_block_pending(
    client, agent_headers, auth_headers
):
    """The guard is per block, not per device — two live blocks are two
    independent decisions, and one waiting on the agent must not silence the
    other."""
    first_msg = await _send_block(client, agent_headers, CONFIRMATION)
    second_msg = await _send_block(client, agent_headers, CONFIRMATION)

    a = await client.post(
        "/v1/actions",
        json={"message_id": first_msg["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    b = await client.post(
        "/v1/actions",
        json={"message_id": second_msg["id"], "action_id": "cancel"},
        headers=auth_headers,
    )

    assert (a.status_code, b.status_code) == (202, 202)
    action_updates = [u for u in await _updates(client, agent_headers) if u["type"] == "action"]
    assert len(action_updates) == 2


async def test_a_tap_is_allowed_again_once_the_agent_has_acked_the_first(
    client, agent_headers, auth_headers
):
    """An acked update is deleted, so the guard stops firing — which is what
    keeps this a guard against *duplicate delivery* rather than a permanent
    one-tap-per-block rule the block's own `state` is already there to enforce.
    """
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    # Draining the queue is the ack — `_updates` polls past what it read.
    await _drain(client, agent_headers)

    again = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )

    assert again.status_code == 202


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


async def test_values_on_a_kind_that_declares_no_fields_is_a_422(
    client, agent_headers, auth_headers
):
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
        json={
            "message_id": sent["id"],
            "action_id": "submit",
            "values": {**ALL_FIELDS, "squat": 100},
        },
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


# ------------------------------------------------------- the submitted values


async def _live_form(client, agent_headers) -> dict:
    return await _send_block(client, agent_headers, FORM)


VALUES = {"bench_reps": 8, "bench_weight": 62.5, "core": None}


async def test_a_submit_records_its_values_on_the_block(client, agent_headers, auth_headers):
    """What makes a resolved form a record rather than an echo. The payload
    carries the agent's `default`s; without this the only values a restored
    card could draw are those, which are right whenever nothing was edited and
    wrong the rest of the time."""
    sent = await _live_form(client, agent_headers)

    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "submit", "values": VALUES},
        headers=auth_headers,
    )
    assert r.status_code == 202

    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    block = next(m for m in hist["items"] if m["id"] == sent["id"])["blocks"][0]
    assert block["values"] == VALUES
    # A whole number stays whole. The agent is promised this on the wire, and
    # it has to survive the round trip through storage too, or a card reads
    # back `8.0` where `8` was typed.
    assert block["values"]["bench_reps"] == 8
    assert isinstance(block["values"]["bench_reps"], int)
    # Recording a tap is not resolving one — only the agent's PATCH does that.
    assert block["state"] is None


async def test_a_null_value_is_recorded_as_null_rather_than_dropped(
    client, agent_headers, auth_headers
):
    """`null` means *seen and left empty*, which is information. Storing it as
    an absent key would collapse it into *never sent*, permanently."""
    sent = await _live_form(client, agent_headers)
    await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "submit", "values": VALUES},
        headers=auth_headers,
    )

    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    block = next(m for m in hist["items"] if m["id"] == sent["id"])["blocks"][0]
    assert "core" in block["values"]
    assert block["values"]["core"] is None


async def test_a_tap_that_carries_no_values_records_none(client, agent_headers, auth_headers):
    """A confirmation collects nothing, so there is nothing to record — and the
    field stays absent rather than becoming an empty object, which would claim
    the block collects fields it never declared."""
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )

    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    block = next(m for m in hist["items"] if m["id"] == sent["id"])["blocks"][0]
    assert "values" not in block


async def test_a_refused_tap_records_nothing(client, agent_headers, auth_headers):
    """The write sits after every check, inside the same transaction — so a tap
    the hub rejects leaves no trace to be read back later as a submission."""
    sent = await _live_form(client, agent_headers)

    r = await client.post(
        "/v1/actions",
        json={
            "message_id": sent["id"],
            "action_id": "submit",
            "values": {**VALUES, "not_a_field": 1},
        },
        headers=auth_headers,
    )
    assert r.status_code == 422

    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    block = next(m for m in hist["items"] if m["id"] == sent["id"])["blocks"][0]
    assert block["values"] is None


async def test_an_agent_may_not_send_a_form_carrying_values(client, agent_headers):
    """The refusal that makes the field mean anything. `values` is evidence of
    what a user submitted, and evidence the agent can author is not evidence —
    without this an agent could send a form pre-stamped with a submission that
    never happened, and a client would render it under the word `logged`.
    """
    r = await client.post(
        "/bot/v1/messages",
        json={"blocks": [{**FORM, "values": {"bench_reps": 8, "bench_weight": 60, "core": None}}]},
        headers=agent_headers,
    )

    assert r.status_code == 422
    assert r.json()["error"]["code"] == "client_authored_field"


async def test_an_agent_may_still_send_an_ordinary_form(client, agent_headers):
    """The refusal is about the one field, not about forms — the guard must not
    have made the normal send path stricter."""
    r = await client.post("/bot/v1/messages", json={"blocks": [FORM]}, headers=agent_headers)
    assert r.status_code == 201
    assert r.json()["blocks"][0]["values"] is None


async def test_a_resolved_block_answers_already_resolved_even_with_a_tap_still_queued(
    client, agent_headers, auth_headers
):
    """The two refusals overlap, and this pins which one wins.

    An agent PATCHes and only acks its update on the *next* poll, so a resolved
    block can still carry an unacked action — a real window, not a contrived
    one. Answering `already_pending` there would report a wait while the hub is
    holding the actual outcome, and `already_resolved` carries that outcome in
    `detail` so the client can lock to it without a refetch.
    """
    sent = await _send_block(client, agent_headers, CONFIRMATION)
    await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )
    # Resolve WITHOUT acking — the update stays queued, which is the window.
    patched = await client.patch(
        f"/bot/v1/messages/{sent['id']}",
        json={"state": "confirmed"},
        headers=agent_headers,
    )
    assert patched.status_code == 200
    assert [u for u in await _updates(client, agent_headers) if u["type"] == "action"]

    r = await client.post(
        "/v1/actions",
        json={"message_id": sent["id"], "action_id": "confirm"},
        headers=auth_headers,
    )

    assert r.status_code == 422
    assert r.json()["error"]["code"] == "already_resolved"
    assert r.json()["error"]["detail"] == {"state": "confirmed"}
