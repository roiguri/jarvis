"""`scripts/fake_agent.py` driven against a live in-process hub.

Pins: it declares its commands (they surface on `GET /v1/commands`) · a user
message round-trips to an echoed assistant reply · a keyword sends the demo
`card` block and relays tool chips · the `attach` keyword uploads and sends
the demo image/voice/file bundle · and — the reason the poll loop is two
tasks — in slow-turn mode the message is **acked (`delivered_at`) before the
reply exists**, because the fetcher's re-poll acks while the consumer is still
thinking. Also: a tap on a live confirmation resolves it to `confirmed` or
`cancelled` via PATCH and a `message_updated` reaches the stream · a tap
naming a `callback_id` this process never issued locks the block as
`expired` · and a `callback_id` already resolved re-affirms that same
outcome rather than being conflated with an unknown one.
"""

from __future__ import annotations

import asyncio
import contextlib
import importlib.util
from pathlib import Path

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords

_FAKE_AGENT_PATH = Path(__file__).resolve().parents[2] / "scripts" / "fake_agent.py"
_spec = importlib.util.spec_from_file_location("fake_agent", _FAKE_AGENT_PATH)
fake_agent = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(fake_agent)

PASSWORD = "correct horse battery staple"
AGENT_TOKEN = "the-agent-token-for-this-test"
USER_MSG = {
    "client_msg_id": "11111111-1111-4111-8111-111111111111",
    "client_ts": "2026-07-15T12:00:00+00:00",
    "text": "hello jarvis",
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
    # `ASGITransport` never runs ASGI lifespan (`test_db.py`'s finding), so
    # nothing else creates `attachments_dir` here the way `app.py`'s real
    # startup path does — needed for the `attach` keyword's uploads.
    from jarvis_app_backend.config import load_config

    load_config().attachments_dir.mkdir(parents=True, exist_ok=True)
    return db_path


@pytest.fixture(autouse=True)
def _short_poll(monkeypatch):
    # Keep an empty poll from hanging the real 25s during a test; a queued
    # message still wakes it far faster via the hub's notifier.
    monkeypatch.setattr(fake_agent, "POLL_TIMEOUT_S", 2.0)


@pytest.fixture
def user(db_path):
    conn = db.connect(db_path)
    auth_db.create_user(conn, "testuser", passwords.hash_password(PASSWORD), "Test User")
    conn.close()
    return "testuser"


@pytest.fixture
async def device_client(user) -> httpx.AsyncClient:
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as c:
        r = await c.post(
            "/v1/auth/login",
            json={"username": user, "password": PASSWORD, "device_name": "Pixel 10 Pro"},
        )
        c.headers["Authorization"] = f"Bearer {r.json()['device_token']}"
        yield c


@pytest.fixture
async def agent_client() -> httpx.AsyncClient:
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app),
        base_url="http://test",
        headers={"Authorization": f"Bearer {AGENT_TOKEN}"},
        timeout=None,
    ) as c:
        yield c


@contextlib.asynccontextmanager
async def _running(agent_client, think_delay=0.0):
    stop = asyncio.Event()
    task = asyncio.create_task(fake_agent.run(agent_client, think_delay=think_delay, stop=stop))
    await asyncio.sleep(0.15)  # declare commands, reach the first poll
    try:
        yield
    finally:
        stop.set()
        with contextlib.suppress(TimeoutError):
            await asyncio.wait_for(task, timeout=5)


async def _wait_for(device_client, predicate, timeout=3.0):
    loop = asyncio.get_running_loop()
    deadline = loop.time() + timeout
    while loop.time() < deadline:
        items = (await device_client.get("/v1/messages")).json()["items"]
        found = predicate(items)
        if found is not None:
            return found
        await asyncio.sleep(0.02)
    raise AssertionError("timed out waiting for the hub to reach the expected state")


def _assistant(items):
    return next((m for m in items if m["role"] == "assistant"), None)


def _seeded(items):
    return [m for m in items if m["role"] == "assistant" and m["text"].startswith("Seeded message")]


def _seeded_at_least(n):
    def pred(items):
        s = _seeded(items)
        return s if len(s) >= n else None

    return pred


async def test_declares_its_commands(agent_client, device_client):
    async with _running(agent_client):
        assert (await device_client.get("/v1/commands")).json() == fake_agent.COMMANDS


async def test_a_user_message_round_trips_to_an_echoed_reply(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json=USER_MSG)
        reply = await _wait_for(device_client, _assistant)
        assert reply["text"] == "You said: hello jarvis"


async def test_a_keyword_sends_a_card_and_relays_chips(agent_client, device_client, monkeypatch):
    published: list[dict] = []
    monkeypatch.setattr(app.state.event_hub, "publish", published.append)
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "show me a card"})
        reply = await _wait_for(device_client, _assistant)
    assert reply["blocks"][0]["kind"] == "card"
    chips = [e["type"] for e in published if str(e.get("type", "")).startswith("tool_call")]
    assert chips == ["tool_call_started", "tool_call_result"]


async def test_the_attach_keyword_sends_the_demo_attachment_bundle(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "attach please"})
        reply = await _wait_for(device_client, _assistant)

    attachments = reply["attachments"]
    assert len(attachments) == 3
    image, voice, file_ = attachments
    assert image["kind"] == "image"
    assert image["mime_type"] == "image/jpeg"
    assert image["width"] == fake_agent.DEMO_IMAGE_WIDTH
    assert image["height"] == fake_agent.DEMO_IMAGE_HEIGHT
    assert voice["kind"] == "audio"
    assert voice["mime_type"] == "audio/ogg"
    assert voice["duration_ms"] == fake_agent.DEMO_VOICE_DURATION_MS
    assert file_["kind"] == "file"
    assert file_["mime_type"] == "application/pdf"


def _gallery_reply(items):
    return next(
        (m for m in items if m["role"] == "assistant" and m["text"].startswith("A gallery of")),
        None,
    )


async def test_the_gallery_keyword_sends_that_many_images(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "gallery 3"})
        reply = await _wait_for(device_client, _gallery_reply)
    attachments = reply["attachments"]
    assert len(attachments) == 3
    assert {a["kind"] for a in attachments} == {"image"}
    assert len({a["id"] for a in attachments}) == 3  # each upload is its own attachment


async def test_a_bare_gallery_uses_the_arrangement_boundary_default(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "gallery"})
        reply = await _wait_for(device_client, _gallery_reply)
    assert len(reply["attachments"]) == fake_agent.GALLERY_DEFAULT


async def test_gallery_clamps_to_a_ceiling(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "gallery 99"})
        reply = await _wait_for(device_client, _gallery_reply)
    assert len(reply["attachments"]) == fake_agent.GALLERY_MAX


async def test_gallery_only_triggers_as_a_command_not_mid_sentence(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post(
            "/v1/messages", json={**USER_MSG, "text": "gallery of great paintings"}
        )
        # Getting the ordinary echo at all proves it was not treated as the command —
        # the gallery path returns before the echo is ever sent.
        reply = await _wait_for(device_client, _assistant)
    assert reply["text"] == "You said: gallery of great paintings"


async def test_a_transient_poll_error_does_not_kill_the_fetch_loop(
    agent_client, device_client, monkeypatch
):
    """One failed poll logs and retries rather than silently killing the fetcher
    (which would leave the consumer idle forever)."""
    monkeypatch.setattr(fake_agent, "POLL_ERROR_BACKOFF_S", 0.05)
    real_get = fake_agent._get_updates
    calls = {"n": 0}

    async def flaky(client, offset):
        calls["n"] += 1
        if calls["n"] == 1:
            raise httpx.ConnectError("boom")
        return await real_get(client, offset)

    monkeypatch.setattr(fake_agent, "_get_updates", flaky)
    async with _running(agent_client):
        await device_client.post("/v1/messages", json=USER_MSG)
        reply = await _wait_for(device_client, _assistant)
    assert calls["n"] >= 2  # it retried past the first failure
    assert reply["text"] == "You said: hello jarvis"


async def test_the_confirm_keyword_sends_a_confirmation_block(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "confirm the delete"})
        reply = await _wait_for(device_client, _assistant)
    block = reply["blocks"][0]
    assert block["kind"] == "confirmation"
    assert block["payload"]["callback_id"] == "demo-confirm-1"
    # this fixture sends no message `text` of its own — the question lives in
    # the block's own `payload.body`; `summary` is the block's plain-text
    # fallback for wherever the block itself cannot be shown
    assert reply["text"] is None
    assert block["summary"] == fake_agent.CONFIRM_BLOCK["summary"]
    assert block["payload"]["body"] == fake_agent.CONFIRM_BLOCK["payload"]["body"]
    assert block.get("state") is None


async def test_slow_turn_acks_the_message_before_the_reply_exists(agent_client, device_client):
    async with _running(agent_client, think_delay=1.0):
        sent = (await device_client.post("/v1/messages", json=USER_MSG)).json()

        # The ack lands fast — on the fetcher's re-poll, not after the turn.
        await _wait_for(
            device_client,
            lambda items: next(
                (m for m in items if m["id"] == sent["id"] and m["delivered_at"]), None
            ),
            timeout=1.0,
        )
        # And the reply is not here yet: the consumer is still in its think delay.
        items = (await device_client.get("/v1/messages")).json()["items"]
        assert _assistant(items) is None

        reply = await _wait_for(device_client, _assistant, timeout=3.0)
        assert reply["text"] == "You said: hello jarvis"


async def test_seed_keyword_emits_that_many_messages(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "seed 3"})
        seeded = await _wait_for(device_client, _seeded_at_least(3))
    assert len(seeded) == 3
    assert {m["text"] for m in seeded} == {f"Seeded message {i} of 3" for i in range(1, 4)}


async def test_a_bare_seed_uses_a_bounded_default(agent_client, device_client, monkeypatch):
    # Patched small so the test stays fast; the point is that a bare `seed` emits the
    # default, not one, and not a number pulled from the (absent) argument.
    monkeypatch.setattr(fake_agent, "SEED_DEFAULT", 4)
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "seed"})
        seeded = await _wait_for(device_client, _seeded_at_least(4))
    assert len(seeded) == 4


def test_the_seed_default_crosses_a_page_boundary():
    # The whole point of the slice: a bare `seed` must cross the hub's 50-row page, or
    # backfill has nothing older to fetch. Guards someone quietly lowering it. (The bound
    # is the page boundary, not "several pages" — that is a demo choice, not a pin.)
    assert fake_agent.SEED_DEFAULT > 50


async def test_seed_clamps_to_a_ceiling(agent_client, device_client, monkeypatch):
    monkeypatch.setattr(fake_agent, "SEED_MAX", 2)
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "seed 9"})
        await _wait_for(device_client, _seeded_at_least(2))
        # Let any over-emission past the ceiling show up before asserting the count.
        await asyncio.sleep(0.2)
        items = (await device_client.get("/v1/messages")).json()["items"]
    assert len(_seeded(items)) == 2


async def test_seed_only_triggers_as_a_command_not_mid_sentence(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "seed the lawn later"})
        # Getting the ordinary echo at all proves it was not treated as the command —
        # the seed path returns before the echo is ever sent.
        reply = await _wait_for(device_client, _assistant)
        items = (await device_client.get("/v1/messages")).json()["items"]
    assert reply["text"] == "You said: seed the lawn later"
    assert _seeded(items) == []


async def test_a_non_seed_message_still_echoes_once(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json=USER_MSG)  # "hello jarvis"
        await _wait_for(device_client, _assistant)
        items = (await device_client.get("/v1/messages")).json()["items"]
    replies = [m for m in items if m["role"] == "assistant"]
    assert len(replies) == 1
    assert replies[0]["text"] == "You said: hello jarvis"


# ------------------------------------------------------------- confirmations


def _resolved(message_id):
    def pred(items):
        m = next((m for m in items if m["id"] == message_id), None)
        if m is not None and m["blocks"][0]["state"] is not None:
            return m
        return None

    return pred


async def test_a_confirm_tap_resolves_the_block_via_patch(agent_client, device_client, monkeypatch):
    published: list[dict] = []
    monkeypatch.setattr(app.state.event_hub, "publish", published.append)
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "confirm the delete"})
        reply = await _wait_for(device_client, _assistant)
        message_id = reply["id"]

        await device_client.post(
            "/v1/actions", json={"message_id": message_id, "action_id": "confirm"}
        )
        resolved = await _wait_for(device_client, _resolved(message_id))

    block = resolved["blocks"][0]
    assert block["state"] == "confirmed"
    # The PATCH changed only `state` — everything else is still the block
    # `fake_agent` actually sent (the served payload also carries the
    # optional fields' defaults, absent from the literal).
    assert block["kind"] == fake_agent.CONFIRM_BLOCK["kind"]
    assert block["summary"] == fake_agent.CONFIRM_BLOCK["summary"]
    assert block["payload"]["callback_id"] == fake_agent.CONFIRM_BLOCK["payload"]["callback_id"]
    assert block["payload"]["body"] == fake_agent.CONFIRM_BLOCK["payload"]["body"]

    updates = [
        e for e in published if e.get("type") == "message_updated" and e.get("id") == message_id
    ]
    assert updates, "expected a message_updated event for the resolved block"


async def test_the_reserved_cancel_action_resolves_to_cancelled(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "confirm the delete"})
        reply = await _wait_for(device_client, _assistant)
        message_id = reply["id"]

        await device_client.post(
            "/v1/actions", json={"message_id": message_id, "action_id": "cancel"}
        )
        resolved = await _wait_for(device_client, _resolved(message_id))

    assert resolved["blocks"][0]["state"] == "cancelled"


async def test_a_tap_naming_a_callback_id_it_never_issued_locks_as_expired(
    agent_client, device_client
):
    """A confirmation `fake_agent` never sent — the stand-in for one an
    earlier, now-forgotten process sent before a restart. Its `callback_id`
    is missing from this run's store entirely, which this process cannot
    tell apart from a restart having forgotten it — both get the same
    answer."""
    orphan = {
        **fake_agent.CONFIRM_BLOCK,
        "payload": {**fake_agent.CONFIRM_BLOCK["payload"], "callback_id": "never-issued"},
    }
    async with _running(agent_client):
        sent = (await agent_client.post("/bot/v1/messages", json={"blocks": [orphan]})).json()

        await device_client.post(
            "/v1/actions", json={"message_id": sent["id"], "action_id": "confirm"}
        )
        resolved = await _wait_for(device_client, _resolved(sent["id"]))

    assert resolved["blocks"][0]["state"] == "expired"
    assert resolved["blocks"][0]["payload"]["callback_id"] == "never-issued"


async def test_an_already_resolved_callback_reaffirms_rather_than_expiring(
    agent_client, device_client
):
    """A second tap on an already-resolved `callback_id` re-affirms the
    stored outcome rather than deriving a fresh one from the new tap — the
    second tap here names `"cancel"`, so an implementation that re-derived
    instead of reading the store would produce `"cancelled"` and this would
    catch it."""
    sent = (
        await agent_client.post("/bot/v1/messages", json={"blocks": [fake_agent.CONFIRM_BLOCK]})
    ).json()
    callback_id = fake_agent.CONFIRM_BLOCK["payload"]["callback_id"]

    def _update(action_id: str) -> dict:
        return {
            "update_id": 0,
            "type": "action",
            "message_id": sent["id"],
            "action_id": action_id,
            "block_kind": "confirmation",
            "callback_id": callback_id,
        }

    confirmations: dict[str, str | None] = {callback_id: None}

    await fake_agent._resolve_action(agent_client, _update("confirm"), confirmations)
    assert confirmations[callback_id] == "confirmed"

    # Tapped again, naming the opposite outcome: the callback is now
    # known-and-resolved, not unknown, so this must re-affirm "confirmed"
    # rather than deriving "cancelled" from this tap's own `action_id`.
    await fake_agent._resolve_action(agent_client, _update("cancel"), confirmations)
    assert confirmations[callback_id] == "confirmed"

    items = (await device_client.get("/v1/messages")).json()["items"]
    resolved = next(m for m in items if m["id"] == sent["id"])
    assert resolved["blocks"][0]["state"] == "confirmed"
