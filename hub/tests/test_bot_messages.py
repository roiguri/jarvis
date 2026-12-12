"""`POST /bot/v1/messages` and `PATCH /bot/v1/messages/{id}` — the agent's write
path.

Pins: a bot send persists an `assistant` row (source defaults to `agent`, never
delivered) and fires one `message_created` that reaches the client · a bare
send and an unknown block kind are each a 422 · the surface is agent-only · a
patch resolves the stored block's `state` and fires one `message_updated` · a
patch of an unknown id, or of a *user* message, is a 404 · a patch naming a
`state` outside the stored kind's own vocabulary is a 422 · a patch that
would change a resolved block to a different state is refused, carrying that
state in `detail`, and the stored state does not move · a patch re-sending
the same resolved state is accepted as a no-op · a patch against a message
with no blocks is refused.

`attachment_ids` on a bot send — validation, linking, the count cap, and the
trust boundary — is `test_bot_attachments.py`'s, not this file's.
"""

from __future__ import annotations

import json
import threading
import time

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


@pytest.fixture
def published(monkeypatch) -> list[dict]:
    events: list[dict] = []
    monkeypatch.setattr(app.state.event_hub, "publish", events.append)
    return events


# --------------------------------------------------------------------- send


async def test_bot_send_persists_an_assistant_message_and_emits_created(
    client, agent_headers, auth_headers, published
):
    r = await client.post("/bot/v1/messages", json={"text": "on it"}, headers=agent_headers)
    assert r.status_code == 201
    body = r.json()
    assert body["role"] == "assistant"
    assert body["text"] == "on it"
    assert body["meta"] == {"source": "agent"}  # the default when meta is omitted
    assert body["client_msg_id"] is None
    assert body["delivered_at"] is None  # the agent's own message is never "delivered"

    created = [e for e in published if e["type"] == "message_created"]
    assert len(created) == 1
    assert created[0]["id"] == body["id"]

    # it reaches the client's history
    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    assert any(m["id"] == body["id"] and m["role"] == "assistant" for m in hist["items"])


async def test_bot_send_carries_blocks(client, agent_headers):
    r = await client.post(
        "/bot/v1/messages",
        json={"text": "confirm?", "blocks": [CONFIRMATION]},
        headers=agent_headers,
    )
    assert r.status_code == 201
    blocks = r.json()["blocks"]
    assert len(blocks) == 1
    assert blocks[0]["kind"] == "confirmation"
    assert blocks[0]["state"] is None


# ------------------------------------------------ `summary`/`title`/`body`


async def test_bot_send_confirmation_round_trips_summary_and_body(
    client, agent_headers, auth_headers
):
    r = await client.post(
        "/bot/v1/messages", json={"blocks": [CONFIRMATION]}, headers=agent_headers
    )
    assert r.status_code == 201
    sent = r.json()

    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    got = next(m for m in hist["items"] if m["id"] == sent["id"])
    block = got["blocks"][0]
    assert block["summary"] == CONFIRMATION["summary"]
    assert block["payload"]["body"] == CONFIRMATION["payload"]["body"]
    assert block["payload"]["title"] is None  # genuinely absent, not ""


async def test_bot_send_confirmation_with_a_title_round_trips_it(
    client, agent_headers, auth_headers
):
    with_title = {
        "kind": "confirmation",
        "summary": "Delete Severance with files (1.2 TB)?",
        "payload": {
            "callback_id": "c2",
            "title": "Confirm deletion",
            "body": "Delete Severance with files (1.2 TB)?",
        },
    }
    r = await client.post("/bot/v1/messages", json={"blocks": [with_title]}, headers=agent_headers)
    assert r.status_code == 201
    sent = r.json()

    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    got = next(m for m in hist["items"] if m["id"] == sent["id"])
    assert got["blocks"][0]["payload"]["title"] == "Confirm deletion"


async def test_bot_send_confirmation_without_summary_is_a_422(client, agent_headers):
    r = await client.post(
        "/bot/v1/messages",
        json={
            "blocks": [
                {"kind": "confirmation", "payload": {"callback_id": "c1", "body": "Delete?"}}
            ]
        },
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_bot_send_confirmation_without_body_is_a_422(client, agent_headers):
    """`body` carries the question and is required, unlike `title`."""
    r = await client.post(
        "/bot/v1/messages",
        json={
            "blocks": [
                {"kind": "confirmation", "summary": "Delete?", "payload": {"callback_id": "c1"}}
            ]
        },
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_bot_send_honours_an_explicit_meta_source(client, agent_headers):
    r = await client.post(
        "/bot/v1/messages",
        json={"text": "a nudge", "meta": {"source": "reminder"}},
        headers=agent_headers,
    )
    assert r.status_code == 201
    assert r.json()["meta"] == {"source": "reminder"}


async def test_bot_send_cannot_claim_source_user(client, agent_headers):
    # An assistant message that says it came from the user is incoherent, and
    # the narrowed source literal makes it a 422, not a stored contradiction.
    r = await client.post(
        "/bot/v1/messages",
        json={"text": "not from me", "meta": {"source": "user"}},
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_bot_send_needs_text_or_blocks(client, agent_headers):
    assert (
        await client.post("/bot/v1/messages", json={}, headers=agent_headers)
    ).status_code == 422


async def test_bot_send_rejects_an_unknown_block_kind(client, agent_headers):
    r = await client.post(
        "/bot/v1/messages",
        json={"blocks": [{"kind": "not_a_real_kind"}]},
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_bot_send_rejects_two_interactive_blocks(client, agent_headers):
    """Every kind is interactive (architecture §5) — a `confirmation` next to
    a `buttons` block is refused, same as two of the same kind (below)."""
    buttons = {
        "kind": "buttons",
        "summary": "Yes or no?",
        "payload": {"options": [{"action_id": "yes", "label": "Yes"}]},
    }
    r = await client.post(
        "/bot/v1/messages",
        json={"blocks": [CONFIRMATION, buttons]},
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_bot_send_rejects_two_blocks_of_the_same_kind(client, agent_headers):
    """The check counts blocks, not distinct kinds — two `confirmation`s are
    refused too."""
    r = await client.post(
        "/bot/v1/messages",
        json={"blocks": [CONFIRMATION, CONFIRMATION]},
        headers=agent_headers,
    )
    assert r.status_code == 422


async def test_bot_send_requires_the_agent_token(client, auth_headers):
    assert (await client.post("/bot/v1/messages", json={"text": "x"})).status_code == 401
    # a device token is not an agent token
    r = await client.post("/bot/v1/messages", json={"text": "x"}, headers=auth_headers)
    assert r.status_code == 401


# --------------------------------------------------------------------- patch


async def test_bot_patch_resolves_state_and_emits_updated(client, agent_headers, published):
    sent = (
        await client.post(
            "/bot/v1/messages",
            json={"text": "confirm?", "blocks": [CONFIRMATION]},
            headers=agent_headers,
        )
    ).json()
    published.clear()  # drop the message_created from the send

    r = await client.patch(
        f"/bot/v1/messages/{sent['id']}", json={"state": "confirmed"}, headers=agent_headers
    )
    assert r.status_code == 200
    assert r.json()["blocks"][0]["state"] == "confirmed"

    updated = [e for e in published if e["type"] == "message_updated"]
    assert len(updated) == 1
    assert updated[0]["id"] == sent["id"]
    assert updated[0]["data"]["blocks"][0]["state"] == "confirmed"


async def test_bot_patch_bumps_updated_at_but_not_created_at(client, agent_headers, monkeypatch):
    """The content changed, so `updated_at` moves; `created_at` does not. Pinned
    deterministically because `utcnow()` is second-resolution — a same-second
    patch would leave the two equal by coincidence, not by rule."""
    from jarvis_app_backend.messages import db as messages_db

    sent = (
        await client.post(
            "/bot/v1/messages",
            json={"text": "confirm?", "blocks": [CONFIRMATION]},
            headers=agent_headers,
        )
    ).json()
    monkeypatch.setattr(messages_db, "utcnow", lambda: "2099-01-01T00:00:00+00:00")
    r = await client.patch(
        f"/bot/v1/messages/{sent['id']}",
        json={"state": "confirmed"},
        headers=agent_headers,
    )
    body = r.json()
    assert body["updated_at"] == "2099-01-01T00:00:00+00:00"
    assert body["created_at"] == sent["created_at"]


async def test_bot_patch_of_an_unknown_id_is_404(client, agent_headers):
    r = await client.patch(
        "/bot/v1/messages/999999", json={"state": "confirmed"}, headers=agent_headers
    )
    assert r.status_code == 404


async def test_bot_patch_will_not_touch_a_user_message(client, agent_headers, auth_headers):
    sent = (
        await client.post(
            "/v1/messages",
            json={
                "client_msg_id": "11111111-1111-4111-8111-111111111111",
                "client_ts": "2026-07-15T12:00:00+00:00",
                "text": "a user message",
            },
            headers=auth_headers,
        )
    ).json()
    # The agent may only mutate messages it authored; a user row is out of reach.
    r = await client.patch(
        f"/bot/v1/messages/{sent['id']}", json={"state": "confirmed"}, headers=agent_headers
    )
    assert r.status_code == 404


async def test_bot_patch_rejects_a_state_outside_the_stored_kinds_vocabulary(client, agent_headers):
    sent = (
        await client.post(
            "/bot/v1/messages",
            json={"text": "confirm?", "blocks": [CONFIRMATION]},
            headers=agent_headers,
        )
    ).json()
    r = await client.patch(
        f"/bot/v1/messages/{sent['id']}",
        json={"state": "not_a_real_state"},
        headers=agent_headers,
    )
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "validation_error"


# ------------------------------------------------------- the terminal-state guard


async def _send_and_resolve(client, agent_headers, state: str) -> dict:
    sent = (
        await client.post(
            "/bot/v1/messages",
            json={"text": "confirm?", "blocks": [CONFIRMATION]},
            headers=agent_headers,
        )
    ).json()
    r = await client.patch(
        f"/bot/v1/messages/{sent['id']}",
        json={"state": state},
        headers=agent_headers,
    )
    assert r.status_code == 200
    return sent


async def test_a_patch_changing_a_resolved_state_is_refused(client, agent_headers, auth_headers):
    sent = await _send_and_resolve(client, agent_headers, "confirmed")

    r = await client.patch(
        f"/bot/v1/messages/{sent['id']}",
        json={"state": "cancelled"},
        headers=agent_headers,
    )
    assert r.status_code == 422
    error = r.json()["error"]
    assert error["code"] == "already_resolved"
    assert error["detail"] == {"state": "confirmed"}

    # the stored state never moved
    hist = (await client.get("/v1/messages", headers=auth_headers)).json()
    got = next(m for m in hist["items"] if m["id"] == sent["id"])
    assert got["blocks"][0]["state"] == "confirmed"


async def test_a_patch_re_sending_the_same_resolved_state_is_a_no_op(
    client, agent_headers, published
):
    sent = await _send_and_resolve(client, agent_headers, "confirmed")
    published.clear()

    r = await client.patch(
        f"/bot/v1/messages/{sent['id']}",
        json={"state": "confirmed"},
        headers=agent_headers,
    )
    assert r.status_code == 200
    assert r.json()["blocks"][0]["state"] == "confirmed"
    # still accepted, not silently dropped — the ordinary message_updated fires
    updated = [e for e in published if e["type"] == "message_updated"]
    assert len(updated) == 1


async def test_a_patch_against_a_message_with_no_blocks_is_refused(client, agent_headers):
    sent = (
        await client.post("/bot/v1/messages", json={"text": "just text"}, headers=agent_headers)
    ).json()
    r = await client.patch(
        f"/bot/v1/messages/{sent['id']}", json={"state": "confirmed"}, headers=agent_headers
    )
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "validation_error"


def test_concurrent_patches_race_and_only_one_ever_wins(db_path):
    """A real concurrency test, not a mock of one: two threads, two independent
    connections to the same file, each racing to resolve the same block to a
    different outcome.

    A non-transactional guard (a bare read, then a bare write, no lock held
    across the two) would let both threads read `state = None` before either
    writes — get_message is patched here to sleep between the read and the
    write it feeds, which is exactly the window such a guard would have. Both
    would then pass the check and both would report success, the second
    silently clobbering the first — precisely the broadcast race this slice
    closes (architecture §5). Against the real, transactional guard, `BEGIN
    IMMEDIATE` in the delayed thread already holds the write lock before its
    sleep, so the other thread's own `BEGIN IMMEDIATE` blocks until the first
    commits — its read then sees the first thread's committed state and is
    correctly refused. Confirmed by running this once against a version with
    `db.transaction` stripped from `update_message_blocks`: both threads
    reported success and the assertions below failed."""
    from jarvis_app_backend import db
    from jarvis_app_backend.messages import db as messages_db
    from jarvis_app_backend.messages.db import get_message, insert_message

    db.init_db(db_path)
    setup_conn = db.connect(db_path)
    row = insert_message(
        setup_conn,
        client_msg_id=None,
        role="assistant",
        text="confirm?",
        blocks=[{**CONFIRMATION, "state": None}],
        meta={"source": "agent"},
        client_ts=None,
    )
    message_id = row["id"]
    setup_conn.close()

    real_get_message = messages_db.get_message
    started_slow_read = threading.Event()

    def slow_get_message(conn, mid):
        result = real_get_message(conn, mid)
        if mid == message_id and not started_slow_read.is_set():
            started_slow_read.set()
            time.sleep(0.3)
        return result

    results: list[tuple[str, str]] = []

    def _attempt(state: str) -> None:
        conn = db.connect(db_path)
        try:
            messages_db.update_message_blocks(conn, message_id, state)
            results.append(("ok", state))
        except messages_db.ApiException as exc:
            results.append((exc.code, state))
        finally:
            conn.close()

    messages_db.get_message = slow_get_message
    try:
        t_slow = threading.Thread(target=_attempt, args=("confirmed",))
        t_slow.start()
        started_slow_read.wait(timeout=5)  # let the slow thread take the write lock first
        t_fast = threading.Thread(target=_attempt, args=("cancelled",))
        t_fast.start()
        t_slow.join()
        t_fast.join()
    finally:
        messages_db.get_message = real_get_message

    oks = [r for r in results if r[0] == "ok"]
    rejected = [r for r in results if r[0] == "already_resolved"]
    assert len(oks) == 1, results
    assert len(rejected) == 1, results

    conn = db.connect(db_path)
    try:
        final = get_message(conn, message_id)
    finally:
        conn.close()
    stored_state = json.loads(final["blocks"])[0]["state"]
    assert stored_state == oks[0][1]  # whichever one actually won the lock stands


async def test_bot_send_idempotent_on_client_msg_id(client, auth_headers, monkeypatch):
    """Replaying a bot send with the same `client_msg_id` returns the stored
    row without duplicating history, SSE events, or push notifications."""
    from jarvis_app_backend.routes import bot as bot_routes

    pushed: list[int] = []

    async def fake_notify(_app, message):
        pushed.append(message.id)

    monkeypatch.setattr(bot_routes, "notify_new_message", fake_notify)

    key = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
    bot_headers = {"Authorization": f"Bearer {AGENT_TOKEN}"}
    async with app.state.event_hub.subscribe() as queue:
        first = await client.post(
            "/bot/v1/messages",
            headers=bot_headers,
            json={"client_msg_id": key, "text": "hello once"},
        )
        replay = await client.post(
            "/bot/v1/messages",
            headers=bot_headers,
            json={"client_msg_id": key, "text": "hello once"},
        )
        events = []
        while not queue.empty():
            events.append(queue.get_nowait())

    assert first.status_code == 201
    assert replay.status_code == 201
    assert first.json()["id"] == replay.json()["id"]
    assert first.json()["client_msg_id"] == key
    assert len(events) == 1
    assert events[0]["type"] == "message_created"
    assert pushed == [first.json()["id"]]

    history = await client.get("/v1/messages", headers=auth_headers)
    assert len(history.json()["items"]) == 1


async def test_bot_send_without_client_msg_id_still_creates_distinct_rows(client, auth_headers):
    bot_headers = {"Authorization": f"Bearer {AGENT_TOKEN}"}
    r1 = await client.post("/bot/v1/messages", headers=bot_headers, json={"text": "one"})
    r2 = await client.post("/bot/v1/messages", headers=bot_headers, json={"text": "one"})
    assert r1.status_code == 201 and r2.status_code == 201
    assert r1.json()["id"] != r2.json()["id"]
    assert r1.json()["client_msg_id"] is None
    assert r2.json()["client_msg_id"] is None
