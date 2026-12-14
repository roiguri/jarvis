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
`expired` · a `callback_id` already resolved re-affirms that same outcome
rather than being conflated with an unknown one · two confirmations
outstanding at once carry different `callback_id`s and resolve independently
· an untapped confirmation is swept to `expired` on its own once its TTL
passes, one resolved inside the TTL is never swept, and a sweep that loses a
race to a tap has its PATCH refused without raising or overwriting the
tap's outcome.
"""

from __future__ import annotations

import asyncio
import contextlib
import importlib.util
import sys
import uuid
from pathlib import Path

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords

_SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"
# `fake_agent` imports its sibling `fake_agent_fitness` the way a script imports
# a module beside it, which resolves because running a script seeds `sys.path`
# with the script's own directory. Loading it from a file below does not, so the
# directory goes on the path here or the sibling import fails at module level —
# taking the whole suite's collection with it, not just this file's.
if str(_SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(_SCRIPTS_DIR))

_FAKE_AGENT_PATH = _SCRIPTS_DIR / "fake_agent.py"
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
async def _running(agent_client, think_delay=0.0, confirm_ttl_s=60.0):
    # `confirm_ttl_s` defaults well past any test's runtime, so the sweep never
    # fires unless a test asks for a short one.
    stop = asyncio.Event()
    task = asyncio.create_task(
        fake_agent.run(
            agent_client, think_delay=think_delay, confirm_ttl_s=confirm_ttl_s, stop=stop
        )
    )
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


async def test_a_turn_emits_thinking_beats_that_stop_once_it_ends(
    agent_client, device_client, monkeypatch
):
    """The heartbeat behind the "Jarvis is thinking" indicator: at least one beat
    goes out while a turn is running, each carrying the module's own `ttl_ms`, and
    the beat loop is cancelled the moment the turn's reply is sent — not left
    ticking into the gap after, which would be indistinguishable from a second
    turn's own beats starting early."""
    monkeypatch.setattr(fake_agent, "THINKING_BEAT_INTERVAL_S", 0.05)
    published: list[dict] = []
    monkeypatch.setattr(app.state.event_hub, "publish", published.append)
    async with _running(agent_client, think_delay=0.2):
        await device_client.post("/v1/messages", json=USER_MSG)
        await _wait_for(device_client, _assistant, timeout=3.0)
        count_at_reply = len([e for e in published if e["type"] == "agent_thinking"])
        # Several more beat intervals' worth of time — long enough to catch a loop
        # that kept ticking past the turn it belonged to.
        await asyncio.sleep(0.2)
        count_after_wait = len([e for e in published if e["type"] == "agent_thinking"])

    assert count_at_reply > 0
    assert count_after_wait == count_at_reply, "the beat kept ticking past the turn's own end"
    beats = [e for e in published if e["type"] == "agent_thinking"]
    assert all(b["data"] == {"ttl_ms": fake_agent.THINKING_BEAT_TTL_MS} for b in beats)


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
    assert block["payload"]["callback_id"]  # fresh per send, not a fixed literal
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
    # optional fields' defaults, absent from the literal), except
    # `callback_id`, which `fake_agent` mints fresh per send rather than
    # reusing the literal's.
    assert block["kind"] == fake_agent.CONFIRM_BLOCK["kind"]
    assert block["summary"] == fake_agent.CONFIRM_BLOCK["summary"]
    assert block["payload"]["callback_id"]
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

    confirmations = {callback_id: {"message_id": sent["id"], "sent_at": 0.0, "state": None}}

    await fake_agent._resolve_action(agent_client, _update("confirm"), confirmations)
    assert confirmations[callback_id]["state"] == "confirmed"

    # Tapped again, naming the opposite outcome: the callback is now
    # known-and-resolved, not unknown, so this must re-affirm "confirmed"
    # rather than deriving "cancelled" from this tap's own `action_id`.
    await fake_agent._resolve_action(agent_client, _update("cancel"), confirmations)
    assert confirmations[callback_id]["state"] == "confirmed"

    items = (await device_client.get("/v1/messages")).json()["items"]
    resolved = next(m for m in items if m["id"] == sent["id"])
    assert resolved["blocks"][0]["state"] == "confirmed"


def _confirmation_messages(items):
    return [
        m
        for m in items
        if m["role"] == "assistant" and m.get("blocks") and m["blocks"][0]["kind"] == "confirmation"
    ]


async def test_two_live_confirmations_resolve_independently(agent_client, device_client):
    """The defect a shared literal `callback_id` used to cause: two live
    confirmations collapsed into one `confirmations` entry, so the first tap to
    arrive decided both, regardless of which block it named. Two confirmations
    outstanding at once, resolved with opposite actions, must each land on its
    own outcome."""
    async with _running(agent_client):
        await device_client.post(
            "/v1/messages",
            json={
                **USER_MSG,
                "client_msg_id": "22222222-2222-2222-2222-222222222222",
                "text": "confirm the delete",
            },
        )
        await device_client.post(
            "/v1/messages",
            json={
                **USER_MSG,
                "client_msg_id": "33333333-3333-3333-3333-333333333333",
                "text": "confirm the delete",
            },
        )
        first, second = await _wait_for(
            device_client,
            lambda items: (
                _confirmation_messages(items) if len(_confirmation_messages(items)) >= 2 else None
            ),
        )
        assert (
            first["blocks"][0]["payload"]["callback_id"]
            != second["blocks"][0]["payload"]["callback_id"]
        )

        await device_client.post(
            "/v1/actions", json={"message_id": first["id"], "action_id": "confirm"}
        )
        await device_client.post(
            "/v1/actions", json={"message_id": second["id"], "action_id": "cancel"}
        )

        resolved_first = await _wait_for(device_client, _resolved(first["id"]))
        resolved_second = await _wait_for(device_client, _resolved(second["id"]))

    assert resolved_first["blocks"][0]["state"] == "confirmed"
    assert resolved_second["blocks"][0]["state"] == "cancelled"


# ------------------------------------------------------- the confirmation sweep


async def test_an_untapped_confirmation_expires_once_the_ttl_passes(
    agent_client, device_client, monkeypatch
):
    """Nothing taps the block; the sweep — not a restart — is what has to
    lock it as `expired`, on its own timer. `confirm_ttl_s` and the sweep's
    check interval are both cut to a fraction of a second so this pins the
    behavior without a real wait anywhere near the CLI's own default."""
    monkeypatch.setattr(fake_agent, "CONFIRM_SWEEP_INTERVAL_S", 0.05)
    async with _running(agent_client, confirm_ttl_s=0.1):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "confirm the delete"})
        reply = await _wait_for(device_client, _assistant)
        resolved = await _wait_for(device_client, _resolved(reply["id"]), timeout=2.0)
    assert resolved["blocks"][0]["state"] == "expired"


async def test_a_resolved_confirmation_is_never_swept(agent_client, monkeypatch):
    """Pins the sweep's own skip check (`entry["state"] is not None`) directly,
    rather than going through a real hub message: the hub's independent
    terminal-state guard would refuse the same PATCH regardless of whether
    the sweep skipped it first, so a version of this test that only checks
    the outcome on the hub passes even with that check deleted — it would be
    pinning the hub's guarantee (which has its own tests), not the sweep's. A
    call-counter on `_bot_patch` discriminates the two: if the sweep ever
    attempts a PATCH for an already-resolved entry, this fails whether or not
    the hub would go on to refuse it."""
    calls = []

    async def spy(client, message_id, state):
        calls.append((message_id, state))

    monkeypatch.setattr(fake_agent, "_bot_patch", spy)

    confirmations = {"cb-1": {"message_id": 1, "sent_at": 0.0, "state": "confirmed"}}
    await fake_agent._sweep_pending(agent_client, confirmations, ttl_s=0.0)

    assert calls == []  # the sweep never even attempted a PATCH
    assert confirmations["cb-1"]["state"] == "confirmed"


async def test_a_sweep_that_loses_a_race_to_a_tap_swallows_the_refusal(agent_client, device_client):
    """The sweep and a tap can race for the same block — the hub makes a
    resolved `state` terminal, so the loser's PATCH is refused with a 422.
    Modelled directly, without timing: the block is already resolved on the
    hub — as if a tap's PATCH had just won the race — while the store's own
    entry still reads pending, exactly the gap between the sweep deciding to
    PATCH and that PATCH landing. The sweep's refused PATCH must not raise,
    must not retry, and must leave the entry as it found it rather than
    overwrite it with `expired` (`APP_CHANNEL_PLAN` B2)."""
    sent = (
        await agent_client.post("/bot/v1/messages", json={"blocks": [fake_agent.CONFIRM_BLOCK]})
    ).json()
    await agent_client.patch(f"/bot/v1/messages/{sent['id']}", json={"state": "confirmed"})

    callback_id = fake_agent.CONFIRM_BLOCK["payload"]["callback_id"]
    confirmations = {callback_id: {"message_id": sent["id"], "sent_at": 0.0, "state": None}}

    await fake_agent._sweep_pending(agent_client, confirmations, ttl_s=0.0)  # must not raise

    assert confirmations[callback_id]["state"] is None  # not clobbered with "expired"
    items = (await device_client.get("/v1/messages")).json()["items"]
    resolved = next(m for m in items if m["id"] == sent["id"])
    assert resolved["blocks"][0]["state"] == "confirmed"  # the hub's real outcome, untouched


async def test_a_tap_that_loses_a_race_to_the_sweep_does_not_corrupt_the_store(agent_client):
    """The mirror of the sweep's own discipline: `_resolve_action` must not write a
    decision into the store before knowing the PATCH that decision rode in on
    actually landed. Modelled directly: the block is already expired on the hub —
    as if the sweep had just won — while the tap's own store entry still reads
    pending. The tap's now-refused PATCH still raises (`_consume_loop` logs it and
    moves on, unchanged by this), but the store must be left exactly as it was,
    not stamped with an outcome the hub never accepted."""
    sent = (
        await agent_client.post("/bot/v1/messages", json={"blocks": [fake_agent.CONFIRM_BLOCK]})
    ).json()
    await agent_client.patch(f"/bot/v1/messages/{sent['id']}", json={"state": "expired"})

    callback_id = fake_agent.CONFIRM_BLOCK["payload"]["callback_id"]
    confirmations = {callback_id: {"message_id": sent["id"], "sent_at": 0.0, "state": None}}
    update = {
        "update_id": 0,
        "type": "action",
        "message_id": sent["id"],
        "action_id": "confirm",
        "block_kind": "confirmation",
        "callback_id": callback_id,
    }

    with pytest.raises(httpx.HTTPStatusError):
        await fake_agent._resolve_action(agent_client, update, confirmations)

    assert confirmations[callback_id]["state"] is None  # not stamped "confirmed"


async def test_a_transient_sweep_error_does_not_kill_the_sweep_loop(
    agent_client, device_client, monkeypatch
):
    """One failed sweep tick logs and retries rather than silently killing the
    sweeper — which would otherwise leave every confirmation in the store live
    forever, with the rest of the process still up and answering polls."""
    monkeypatch.setattr(fake_agent, "CONFIRM_SWEEP_INTERVAL_S", 0.05)
    real_patch = fake_agent._bot_patch
    calls = {"n": 0}

    async def flaky(client, message_id, state):
        calls["n"] += 1
        if calls["n"] == 1:
            raise httpx.ConnectError("boom")
        return await real_patch(client, message_id, state)

    monkeypatch.setattr(fake_agent, "_bot_patch", flaky)
    async with _running(agent_client, confirm_ttl_s=0.1):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "confirm the delete"})
        reply = await _wait_for(device_client, _assistant)
        resolved = await _wait_for(device_client, _resolved(reply["id"]), timeout=2.0)
    assert calls["n"] >= 2  # it retried past the first failure
    assert resolved["blocks"][0]["state"] == "expired"


# ---------------------------------------------------------------- the form demo


async def test_the_logset_keyword_sends_a_form_block(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "logset please"})
        reply = await _wait_for(device_client, _assistant)
    block = reply["blocks"][0]
    assert block["kind"] == "form"
    assert block["payload"]["callback_id"]  # fresh per send, not the literal
    assert block.get("state") is None
    # Unlike the confirmation demo this one does carry `text`: a form's payload
    # has rows but no prose, so the message would otherwise open on a bare card.
    assert reply["text"]
    assert block["payload"]["title"] == fake_agent.FORM_BLOCK["payload"]["title"]
    assert block["payload"]["submit_label"] == "Log workout"
    rows = block["payload"]["rows"]
    assert [row["label"] for row in rows] == [
        "Bench press",
        "Incline press",
        "Cable fly",
        "Core finisher",
    ]
    # A row of two names both its boxes; a row of one need not, and does not.
    assert [f["unit"] for f in rows[0]["fields"]] == ["reps", "kg"]
    assert rows[3]["fields"][0]["unit"] is None
    # Every box arrives prefilled — a form is corrected, not composed.
    assert all(f["default"] is not None for row in rows for f in row["fields"])


async def test_a_form_submit_reaches_the_agent_and_resolves_as_logged(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "logset please"})
        reply = await _wait_for(device_client, _assistant)
        message_id = reply["id"]
        declared = {
            f["field_id"] for row in reply["blocks"][0]["payload"]["rows"] for f in row["fields"]
        }
        values = {field_id: None for field_id in declared}
        values["bench_reps"] = 8
        values["bench_weight"] = 62.5
        values["core"] = "plank 3x60s"

        r = await device_client.post(
            "/v1/actions",
            json={"message_id": message_id, "action_id": "submit", "values": values},
        )
        assert r.status_code == 202
        resolved = await _wait_for(device_client, _resolved(message_id))

    assert resolved["blocks"][0]["state"] == "logged"
    # The rows are untouched by the resolution — the PATCH carries `state` alone.
    assert resolved["blocks"][0]["payload"]["submit_label"] == "Log workout"


async def test_an_untapped_form_expires_on_the_same_sweep(agent_client, device_client, monkeypatch):
    """One store and one sweep serve both kinds — nothing about expiry was ever
    specific to a confirmation, so a form left alone locks the same way."""
    monkeypatch.setattr(fake_agent, "CONFIRM_SWEEP_INTERVAL_S", 0.05)
    async with _running(agent_client, confirm_ttl_s=0.1):
        await device_client.post("/v1/messages", json={**USER_MSG, "text": "logset please"})
        reply = await _wait_for(device_client, _assistant)
        resolved = await _wait_for(device_client, _resolved(reply["id"]), timeout=2.0)
    assert resolved["blocks"][0]["state"] == "expired"


async def test_a_form_tap_naming_a_callback_id_it_never_issued_locks_as_expired(
    agent_client, device_client
):
    """The unknown-handle rule is the store's, not the confirmation's: a form
    whose `callback_id` this run never issued is a decision that is gone."""
    async with _running(agent_client):
        sent = await agent_client.post(
            "/bot/v1/messages",
            json={"blocks": [fake_agent._form_block("never-issued")]},
        )
        message_id = sent.json()["id"]
        declared = {
            f["field_id"] for row in fake_agent.FORM_BLOCK["payload"]["rows"] for f in row["fields"]
        }
        await device_client.post(
            "/v1/actions",
            json={
                "message_id": message_id,
                "action_id": "submit",
                "values": {field_id: None for field_id in declared},
            },
        )
        resolved = await _wait_for(device_client, _resolved(message_id))

    assert resolved["blocks"][0]["state"] == "expired"


# ---------------------------------------------------------------- the collections app


async def _home(device_client):
    r = await device_client.get("/v1/apps/collections/q/home")
    assert r.status_code == 200, r.text
    return r.json()["collections"]


async def _set_collections_state(device_client, state):
    await device_client.post(
        "/v1/messages",
        json={
            **USER_MSG,
            "client_msg_id": str(uuid.uuid4()),
            "text": f"collections {state}",
        },
    )
    await _wait_for(
        device_client,
        lambda items: next(
            (m for m in items if m["role"] == "assistant" and state in m["text"]), None
        ),
    )


async def test_it_declares_all_collections_entries(agent_client, device_client):
    async with _running(agent_client):
        apps = (await device_client.get("/v1/apps")).json()
    declared = next(a for a in apps if a["ns"] == "collections")
    assert [(e["id"], e["method"], e["params"]) for e in declared["entries"]] == [
        ("home", "GET", []),
        ("collection", "GET", ["collection_id"]),
        ("file", "GET", ["file_id"]),
        ("update_item", "POST", ["item_id", "changes"]),
        ("quick_add", "POST", ["collection_id", "title", "section"]),
        ("delete_item", "POST", ["item_id"]),
    ]


async def test_home_answers_summaries_sorted_by_name_computed_from_the_data(
    agent_client, device_client
):
    async with _running(agent_client):
        rows = await _home(device_client)

    names = [r["name"] for r in rows]
    assert names == sorted(names, key=str.casefold)
    by_name = {r["name"]: r for r in rows}
    # open_count counts what is not closed, and is null exactly when there is no status.
    assert by_name["Shopping"]["open_count"] == 2
    assert by_name["Shopping"]["item_count"] == 4
    assert by_name["Wine Log"]["has_status"] is False
    assert by_name["Wine Log"]["open_count"] is None
    assert by_name["Someday"]["open_count"] == 0
    assert by_name["Someday"]["item_count"] == 0
    assert by_name["Old Projects"]["archived"] is True
    assert "רשימת קניות" in names
    assert set(rows[0]) == {
        "collection_id",
        "name",
        "archived",
        "has_status",
        "open_count",
        "item_count",
        "updated_at",
    }


async def test_a_collections_entry_this_agent_does_not_handle_is_not_found(
    agent_client, device_client
):
    async with _running(agent_client):
        r = await device_client.post("/v1/apps/collections/q/nonesuch")
    assert r.status_code == 404
    assert r.json()["error"]["code"] == "unknown_entry"


async def _update(device_client, item_id, changes):
    return await device_client.post(
        "/v1/apps/collections/q/update_item",
        params={"item_id": str(item_id), "changes": changes},
    )


async def test_update_item_changes_status_and_recomputes_closed_and_the_counts(
    agent_client, device_client
):
    async with _running(agent_client):
        before = {r["name"]: r for r in await _home(device_client)}
        r = await _update(device_client, 10, '{"status": "done"}')
        after = {r["name"]: r for r in await _home(device_client)}
        detail = (await _collection(device_client, 2)).json()

    assert r.status_code == 200
    item = r.json()["item"]
    assert (item["item_id"], item["status"], item["closed"]) == (10, "done", True)
    # The answer, the detail and home all agree, and the times moved.
    assert next(i for i in detail["items"] if i["item_id"] == 10)["status"] == "done"
    assert after["Packing List"]["open_count"] == before["Packing List"]["open_count"] - 1
    assert after["Packing List"]["updated_at"] > before["Packing List"]["updated_at"]
    assert item["updated_at"] > item["created_at"]


async def test_update_item_can_take_a_status_back(agent_client, device_client):
    async with _running(agent_client):
        await _update(device_client, 11, '{"status": "open"}')
        r = await _update(device_client, 11, '{"status": "done"}')
    assert r.json()["item"]["closed"] is True


async def test_update_item_not_found_for_an_unknown_item(agent_client, device_client):
    async with _running(agent_client):
        r = await _update(device_client, 9999, '{"status": "done"}')
    assert r.status_code == 404
    assert r.json()["error"]["code"] == "not_found"


@pytest.mark.parametrize(
    ("item_id", "changes", "fragment"),
    [
        (10, '{"status": "frozen"}', "choose one of"),
        (10, "not json", "JSON object"),
        (10, "[1, 2]", "JSON object"),
        (10, "{}", "non-empty"),
        (10, '{"title": "x"}', "only change `status`"),
        (50, '{"status": "done"}', "archived"),
        (20, '{"status": "done"}', "no status"),
    ],
)
async def test_update_item_invalid_request_says_why_in_words(
    agent_client, device_client, item_id, changes, fragment
):
    async with _running(agent_client):
        r = await _update(device_client, item_id, changes)
    assert r.status_code == 422
    error = r.json()["error"]
    assert error["code"] == "invalid_request"
    assert fragment in error["message"]


async def test_an_armed_failure_fails_the_next_write_only(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post(
            "/v1/messages",
            json={
                **USER_MSG,
                "client_msg_id": str(uuid.uuid4()),
                "text": "collections fail not_found",
            },
        )
        await _wait_for(
            device_client,
            lambda items: next(
                (m for m in items if m["role"] == "assistant" and "will fail" in m["text"]), None
            ),
        )
        failed = await _update(device_client, 10, '{"status": "done"}')
        worked = await _update(device_client, 10, '{"status": "done"}')

    assert failed.status_code == 404
    assert failed.json()["error"]["code"] == "not_found"
    assert worked.status_code == 200


async def test_switching_state_forgets_edits(agent_client, device_client):
    async with _running(agent_client):
        await _update(device_client, 10, '{"status": "done"}')
        await _set_collections_state(device_client, "normal")
        detail = (await _collection(device_client, 2)).json()
    assert next(i for i in detail["items"] if i["item_id"] == 10)["status"] == "open"


async def _collection(device_client, collection_id):
    return await device_client.get(
        "/v1/apps/collections/q/collection", params={"collection_id": str(collection_id)}
    )


async def test_collection_answers_summary_schema_and_items_in_display_order(
    agent_client, device_client
):
    async with _running(agent_client):
        shopping = (await _collection(device_client, 1)).json()
        packing = (await _collection(device_client, 2)).json()
        wine = (await _collection(device_client, 3)).json()

    assert set(shopping) == {"collection", "items"}
    assert shopping["collection"]["schema"]["status"]["closed"] == ["bought", "dropped"]
    # By section in the collection's own order, unsectioned last, then by position.
    assert [(i["section"], i["title"]) for i in shopping["items"]] == [
        ("Furniture & Home", 'כורסה (Armchair) - Patton "Suits"'),
        ("Furniture & Home", "Desk lamp"),
        ("Sport", "Trail shoes"),
        (None, "Phone case"),
    ]
    assert [i["title"] for i in packing["items"]] == [
        "Passport",
        "Travel insurance printout",
        "Boarding pass",
        "Rain jacket",
        "Wool socks",
        "Charger",
        "Power bank",
    ]
    # `closed` comes from the schema, and is null across the board with no status.
    assert [i["closed"] for i in shopping["items"]] == [False, True, False, True]
    assert wine["collection"]["schema"]["status"] is None
    assert all(i["status"] is None and i["closed"] is None for i in wine["items"])
    assert wine["items"][0]["fields"]["tags"] == ["spanish", "oak"]


async def test_collection_summary_agrees_with_its_home_row(agent_client, device_client):
    async with _running(agent_client):
        rows = {r["collection_id"]: r for r in await _home(device_client)}
        for collection_id, row in rows.items():
            detail = (await _collection(device_client, collection_id)).json()
            summary = {k: v for k, v in detail["collection"].items() if k != "schema"}
            assert summary == row
            assert len(detail["items"]) == row["item_count"]


async def test_an_unknown_collection_is_not_found(agent_client, device_client):
    async with _running(agent_client):
        r = await _collection(device_client, 999)
    assert r.status_code == 404
    assert r.json()["error"]["code"] == "not_found"


async def test_a_dropped_collection_leaves_home_and_answers_not_found(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post(
            "/v1/messages",
            json={**USER_MSG, "client_msg_id": str(uuid.uuid4()), "text": "collections drop 3"},
        )
        await _wait_for(
            device_client,
            lambda items: next(
                (m for m in items if m["role"] == "assistant" and "dropped" in m["text"]), None
            ),
        )
        assert 3 not in [r["collection_id"] for r in await _home(device_client)]
        assert (await _collection(device_client, 3)).status_code == 404

        # Switching the state brings everything back.
        await _set_collections_state(device_client, "normal")
        assert 3 in [r["collection_id"] for r in await _home(device_client)]


async def test_the_collections_command_switches_what_home_answers(agent_client, device_client):
    async with _running(agent_client):
        await _set_collections_state(device_client, "empty")
        assert await _home(device_client) == []

        await _set_collections_state(device_client, "archived")
        rows = await _home(device_client)
    assert [r["archived"] for r in rows] == [True]


def test_every_fixture_collection_covers_a_shape_the_screens_need():
    all_collections = fake_agent.collection_fixtures.STATES["normal"]
    statuses = [c["schema"]["status"] for c in all_collections]
    assert any(s is None for s in statuses)
    assert any(s is not None and s["closed"] == [] for s in statuses)
    assert any(s is not None and s["closed"] == ["done"] for s in statuses)
    # A two-state status that is not open/done, so the widened checkbox has a list to be seen on.
    assert any(
        s is not None
        and len(s["states"]) == 2
        and len(s["closed"]) == 1
        and s["states"] != ["open", "done"]
        for s in statuses
    )
    assert any(c["schema"]["sections"] for c in all_collections)
    assert any(not c["items"] for c in all_collections)
    assert any(c["archived"] for c in all_collections)
    types = {f["type"] for c in all_collections for f in c["schema"]["fields"]}
    assert {"money", "url", "rating", "choice", "tags", "date"} <= types


def test_every_fixture_item_carries_its_times_and_the_sheet_shapes_are_covered():
    items = [it for c in fake_agent.collection_fixtures.STATES["normal"] for it in c["items"]]
    assert all(it["created_at"] and it["updated_at"] for it in items)
    # Some edited after they were added, some never touched: the sheet draws both.
    assert any(it["updated_at"] != it["created_at"] for it in items)
    assert any(it["updated_at"] == it["created_at"] for it in items)
    notes = [it["notes"] for it in items if it["notes"]]
    assert notes
    # A long multi-line Hebrew note, and an English one, so both directions are reachable.
    assert any("\n" in n and any("א" <= ch <= "ת" for ch in n) and len(n) > 150 for n in notes)
    assert any("\n" in n and n.isascii() for n in notes)


def test_a_sectioned_collection_has_tags_that_dead_end_so_both_filters_can_be_tried_together():
    fixtures = fake_agent.collection_fixtures.STATES["normal"]
    both = [
        c
        for c in fixtures
        if c["schema"]["sections"] and any(f["type"] == "tags" for f in c["schema"]["fields"])
    ]
    assert both
    packing = both[0]
    tag_sets = [set(it["fields"].get("tags", [])) for it in packing["items"]]
    all_tags = set().union(*tag_sets)
    # Some pair of tags is never carried by one item: choosing one leaves the other unavailable.
    assert any(
        not any({a, b} <= tags for tags in tag_sets) for a in all_tags for b in all_tags if a < b
    )
    sections = {it["section"] for it in packing["items"]}
    assert None in sections and len(sections - {None}) >= 2


async def test_a_two_state_status_that_is_not_open_and_done_can_be_ticked(
    agent_client, device_client
):
    async with _running(agent_client):
        detail = (await _collection(device_client, 8)).json()
        status = detail["collection"]["schema"]["status"]
        r = await _update(device_client, 60, '{"status": "read"}')
        after = (await _collection(device_client, 8)).json()

    assert status == {"states": ["unread", "read"], "closed": ["read"]}
    assert [i["closed"] for i in detail["items"]] == [False, True, False]
    assert r.json()["item"]["closed"] is True
    assert after["collection"]["open_count"] == detail["collection"]["open_count"] - 1


async def _add(device_client, **params):
    return await device_client.post(
        "/v1/apps/collections/q/quick_add", params={k: str(v) for k, v in params.items()}
    )


async def test_quick_add_creates_an_item_at_the_end_with_the_first_open_state(
    agent_client, device_client
):
    async with _running(agent_client):
        before = {r["name"]: r for r in await _home(device_client)}
        r = await _add(device_client, collection_id=6, title="  Learn to juggle  ")
        detail = (await _collection(device_client, 6)).json()
        after = {r["name"]: r for r in await _home(device_client)}

    assert r.status_code == 200
    item = r.json()["item"]
    assert item["title"] == "Learn to juggle"
    assert (item["status"], item["closed"], item["section"], item["position"]) == (
        "open",
        False,
        None,
        1,
    )
    assert item["created_at"] == item["updated_at"]
    assert [i["item_id"] for i in detail["items"]] == [item["item_id"]]
    assert after["Someday"]["item_count"] == before["Someday"]["item_count"] + 1
    assert after["Someday"]["open_count"] == before["Someday"]["open_count"] + 1
    assert after["Someday"]["updated_at"] > before["Someday"]["updated_at"]


async def test_quick_add_uses_the_first_open_state_of_a_custom_status(agent_client, device_client):
    async with _running(agent_client):
        r = await _add(device_client, collection_id=4, title="New idea")
    assert r.json()["item"]["status"] == "queued"


async def test_quick_add_to_a_collection_with_no_status_leaves_status_null(
    agent_client, device_client
):
    async with _running(agent_client):
        r = await _add(device_client, collection_id=3, title="2020 Vouvray")
    item = r.json()["item"]
    assert (item["status"], item["closed"]) == (None, None)


async def test_quick_add_into_a_section_lands_at_that_sections_end(agent_client, device_client):
    async with _running(agent_client):
        r = await _add(device_client, collection_id=2, title="Umbrella", section="Clothes")
        detail = (await _collection(device_client, 2)).json()

    item = r.json()["item"]
    assert (item["section"], item["position"]) == ("Clothes", 3)
    clothes = [i["title"] for i in detail["items"] if i["section"] == "Clothes"]
    assert clothes[-1] == "Umbrella"


async def test_quick_add_without_a_section_on_a_sectioned_collection_lands_unsectioned(
    agent_client, device_client
):
    async with _running(agent_client):
        r = await _add(device_client, collection_id=2, title="Sunglasses")
        detail = (await _collection(device_client, 2)).json()

    assert r.json()["item"]["section"] is None
    assert detail["items"][-1]["title"] == "Sunglasses"


async def test_quick_add_accepts_a_new_section_and_orders_it_after_the_rest(
    agent_client, device_client
):
    async with _running(agent_client):
        await _add(device_client, collection_id=2, title="Toothbrush", section="Toiletries")
        detail = (await _collection(device_client, 2)).json()

    sections = [i["section"] for i in detail["items"] if i["section"]]
    assert sections[-1] == "Toiletries"
    assert sections.index("Toiletries") > sections.index("Clothes")


async def test_quick_add_ids_never_repeat(agent_client, device_client):
    async with _running(agent_client):
        a = (await _add(device_client, collection_id=6, title="a")).json()["item"]["item_id"]
        b = (await _add(device_client, collection_id=6, title="b")).json()["item"]["item_id"]
    assert a != b


@pytest.mark.parametrize(
    ("params", "code", "status", "fragment"),
    [
        ({"collection_id": 6, "title": "   "}, "invalid_request", 422, "`title` is required"),
        ({"collection_id": 6}, "invalid_request", 422, "`title` is required"),
        (
            {"collection_id": 6, "title": "x", "section": "Anything"},
            "invalid_request",
            422,
            "no sections",
        ),
        ({"collection_id": 7, "title": "x"}, "invalid_request", 422, "archived"),
        ({"collection_id": 999, "title": "x"}, "not_found", 404, "No collection"),
        ({"collection_id": "abc", "title": "x"}, "invalid_request", 422, "positive integer"),
    ],
)
async def test_quick_add_refusals_say_why_in_words(
    agent_client, device_client, params, code, status, fragment
):
    async with _running(agent_client):
        r = await _add(device_client, **params)
    assert r.status_code == status
    error = r.json()["error"]
    assert error["code"] == code
    assert fragment in error["message"]


async def test_an_armed_failure_fails_quick_add_too(agent_client, device_client):
    async with _running(agent_client):
        await device_client.post(
            "/v1/messages",
            json={
                **USER_MSG,
                "client_msg_id": str(uuid.uuid4()),
                "text": "collections fail invalid_request",
            },
        )
        await _wait_for(
            device_client,
            lambda items: next(
                (m for m in items if m["role"] == "assistant" and "will fail" in m["text"]), None
            ),
        )
        failed = await _add(device_client, collection_id=6, title="x")
        worked = await _add(device_client, collection_id=6, title="x")
    assert failed.status_code == 422
    assert worked.status_code == 200


async def test_an_added_item_can_then_be_ticked_and_state_switching_forgets_it(
    agent_client, device_client
):
    async with _running(agent_client):
        item_id = (await _add(device_client, collection_id=6, title="x")).json()["item"]["item_id"]
        ticked = await _update(device_client, item_id, '{"status": "done"}')
        await _set_collections_state(device_client, "normal")
        detail = (await _collection(device_client, 6)).json()
    assert ticked.json()["item"]["closed"] is True
    assert detail["items"] == []


async def _delete(device_client, item_id):
    return await device_client.post(
        "/v1/apps/collections/q/delete_item", params={"item_id": str(item_id)}
    )


async def test_delete_item_removes_it_and_moves_the_counts_and_times(agent_client, device_client):
    async with _running(agent_client):
        before = {r["name"]: r for r in await _home(device_client)}
        r = await _delete(device_client, 10)
        detail = (await _collection(device_client, 2)).json()
        after = {r["name"]: r for r in await _home(device_client)}

    assert r.status_code == 200
    assert r.json() == {"deleted": 10}
    assert 10 not in [i["item_id"] for i in detail["items"]]
    assert after["Packing List"]["item_count"] == before["Packing List"]["item_count"] - 1
    assert after["Packing List"]["open_count"] == before["Packing List"]["open_count"] - 1
    assert after["Packing List"]["updated_at"] > before["Packing List"]["updated_at"]
    assert len(detail["items"]) == after["Packing List"]["item_count"]


async def test_deleting_an_item_twice_is_not_found_the_second_time(agent_client, device_client):
    async with _running(agent_client):
        await _delete(device_client, 10)
        again = await _delete(device_client, 10)
    assert again.status_code == 404
    assert again.json()["error"]["code"] == "not_found"


async def test_delete_item_for_an_unknown_item_is_not_found(agent_client, device_client):
    async with _running(agent_client):
        r = await _delete(device_client, 9999)
    assert r.status_code == 404
    assert r.json()["error"]["code"] == "not_found"


async def test_delete_item_refuses_an_archived_collection_in_words(agent_client, device_client):
    async with _running(agent_client):
        r = await _delete(device_client, 50)
    assert r.status_code == 422
    error = r.json()["error"]
    assert error["code"] == "invalid_request"
    assert "archived" in error["message"]


async def test_delete_item_with_a_bad_id_is_invalid(agent_client, device_client):
    async with _running(agent_client):
        r = await device_client.post(
            "/v1/apps/collections/q/delete_item", params={"item_id": "abc"}
        )
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "invalid_request"


async def test_an_added_item_can_be_deleted_and_its_id_is_not_reused(agent_client, device_client):
    async with _running(agent_client):
        first = (await _add(device_client, collection_id=6, title="a")).json()["item"]["item_id"]
        deleted = await _delete(device_client, first)
        second = (await _add(device_client, collection_id=6, title="b")).json()["item"]["item_id"]
        detail = (await _collection(device_client, 6)).json()
    assert deleted.json() == {"deleted": first}
    assert second != first
    assert [i["item_id"] for i in detail["items"]] == [second]


async def test_an_armed_failure_fails_delete_item_too_and_state_switching_restores_it(
    agent_client, device_client
):
    async with _running(agent_client):
        await device_client.post(
            "/v1/messages",
            json={
                **USER_MSG,
                "client_msg_id": str(uuid.uuid4()),
                "text": "collections fail internal",
            },
        )
        await _wait_for(
            device_client,
            lambda items: next(
                (m for m in items if m["role"] == "assistant" and "will fail" in m["text"]), None
            ),
        )
        failed = await _delete(device_client, 10)
        worked = await _delete(device_client, 10)
        await _set_collections_state(device_client, "normal")
        detail = (await _collection(device_client, 2)).json()
    assert failed.status_code >= 500
    assert worked.status_code == 200
    assert 10 in [i["item_id"] for i in detail["items"]]
