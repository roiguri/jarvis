"""`GET /bot/v1/updates` and the `bot_updates` queue behind it.

Pins the ack protocol (architecture §5): a client send enqueues exactly one
update · the surface is agent-only, and a device token is not an agent token ·
`offset=0` returns the batch and acks nothing · polling *past* an update deletes
it, stamps `delivered_at` on its message, and emits exactly one `message_updated`
(the ✓✓) · a re-poll past an already-acked update emits nothing more · an
idempotent client replay enqueues no second update.

Also the long-poll hang (`UpdateNotifier`): an empty poll waits its `timeout`
then returns empty · a notify wakes a waiter early · the lost-wakeup guard
returns at once when a notify already moved the sequence · a hanging poll is
woken the moment a concurrent send enqueues.
"""

from __future__ import annotations

import asyncio
import threading
import time

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.bot import db as bot_db
from jarvis_app_backend.bot.db import enqueue_message_update, fetch_and_ack
from jarvis_app_backend.bot.notifier import UpdateNotifier
from jarvis_app_backend.messages.db import insert_message
from jarvis_app_backend.routes.bot import _fetch_and_ack_uncancellable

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


async def _updates(client, agent_headers, offset=None, timeout=0):
    # timeout defaults to 0 so an empty poll returns at once: these tests assert
    # queue contents, not the hang. The hang/wake behaviour has its own tests
    # below, which pass an explicit timeout.
    params = {"timeout": timeout}
    if offset is not None:
        params["offset"] = offset
    r = await client.get("/bot/v1/updates", params=params, headers=agent_headers)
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


# ------------------------------------------------- durability across a restart


def test_a_queued_update_survives_a_hub_restart(db_path):
    """The queue is durable: an unacked update is an ordinary SQLite row,
    deleted only on ack, so a hub restart — which re-runs `init_db` — must not
    drop it. The live phase Verify drives the real process restart; this pins the
    `CREATE TABLE IF NOT EXISTS` persistence the schema relies on."""
    db.init_db(db_path)
    conn = db.connect(db_path)
    with db.transaction(conn):
        row = insert_message(
            conn,
            client_msg_id=None,
            role="user",
            text="survive the restart",
            blocks=None,
            meta={"source": "user"},
            client_ts=None,
        )
        enqueue_message_update(conn, row)
    conn.close()

    db.init_db(db_path)  # what a restart does
    conn = db.connect(db_path)
    try:
        _, updates = fetch_and_ack(conn, 0)
    finally:
        conn.close()
    assert len(updates) == 1
    assert updates[0]["type"] == "message"


# ------------------------------------------------- cancelling a poll mid-fetch


async def test_a_cancelled_poll_still_lets_fetch_and_ack_finish_and_ack_once(db_path):
    """The defect this closes: cancelling the coroutine that awaits
    `fetch_and_ack` on the threadpool must not let `conn` be handed back to a
    caller who might close it while the worker thread is still using it.
    `fetch_and_ack` is patched to still be mid-call when the cancel lands
    (real work, just slowed down) — a naive `await run_in_threadpool(...)`
    would let the cancellation propagate immediately regardless, which this
    test would catch below as `finished` not yet set."""
    db.init_db(db_path)
    conn = db.connect(db_path)
    with db.transaction(conn):
        row = insert_message(
            conn,
            client_msg_id=None,
            role="user",
            text="hi",
            blocks=None,
            meta={"source": "user"},
            client_ts=None,
        )
        update_id = enqueue_message_update(conn, row)

    real_fetch_and_ack = bot_db.fetch_and_ack
    finished = threading.Event()

    def slow_fetch_and_ack(conn, offset):
        time.sleep(0.2)  # still running on the worker thread when we cancel below
        result = real_fetch_and_ack(conn, offset)
        finished.set()
        return result

    bot_db.fetch_and_ack = slow_fetch_and_ack
    try:
        loop = asyncio.get_running_loop()
        task = asyncio.create_task(_fetch_and_ack_uncancellable(conn, update_id + 1, loop))
        await asyncio.sleep(0.05)  # let the worker thread actually reach the sleep
        task.cancel()

        with pytest.raises(asyncio.CancelledError):
            await task

        # The cancellation only reached us because the worker was truly done —
        # not because we stopped waiting on it.
        assert finished.is_set()
    finally:
        bot_db.fetch_and_ack = real_fetch_and_ack

    # And the ack genuinely landed, exactly once: a fresh poll at the same
    # offset acks nothing further.
    _, updates = fetch_and_ack(conn, update_id + 1)
    assert updates == []
    conn.close()


async def test_a_poll_cancelled_before_its_worker_starts_does_not_wait_for_a_worker_that_never_runs(
    db_path, monkeypatch
):
    """The hang this closes. Cancelling the awaiting task also cancels the future the
    threadpool will resolve, and a worker that has not yet picked the job up then skips it —
    `done` is never set, and waiting for it never ends. Modelled directly, without timing:
    a threadpool that never runs the job at all.

    The job, run late — as a worker that dequeued it just as the cancel landed — must also
    leave `conn` alone, since nobody is waiting on it any more."""
    db.init_db(db_path)
    conn = db.connect(db_path)
    captured = []
    touched = []
    dispatched = asyncio.Event()

    async def never_runs(func):
        captured.append(func)
        dispatched.set()
        await asyncio.Event().wait()

    monkeypatch.setattr("jarvis_app_backend.routes.bot.run_in_threadpool", never_runs)
    monkeypatch.setattr(bot_db, "fetch_and_ack", lambda conn, offset: touched.append(offset))

    loop = asyncio.get_running_loop()
    task = asyncio.create_task(_fetch_and_ack_uncancellable(conn, 1, loop))
    try:
        # Bounded waits throughout, never `wait_for` on the task itself: on a timeout that cancels
        # the task, and a regressed handler swallows the cancel and `wait_for` then waits for it
        # forever — turning the failure this test exists to report into a hang.
        waiter = asyncio.ensure_future(dispatched.wait())
        ready, _ = await asyncio.wait({waiter}, timeout=2.0)
        waiter.cancel()
        assert waiter in ready, "the poll never dispatched its job"

        task.cancel()
        finished, _ = await asyncio.wait({task}, timeout=2.0)
        stuck = task not in finished

        # The worker arriving after the fact. Besides being what the test checks, it is what lets
        # a regressed handler finish, so the failure is reported here and not at teardown.
        captured[0]()
        if stuck:
            await asyncio.wait({task}, timeout=2.0)

        assert not stuck, (
            "a poll cancelled before its worker started waited on a worker that never ran"
        )
        assert task.cancelled()
        assert touched == [], "a worker that arrived after the cancel used the connection"
    finally:
        if not task.done():
            task.cancel()
        conn.close()


# ------------------------------------------------- the waiter (UpdateNotifier)


async def test_wait_returns_after_the_timeout_when_no_notify_arrives():
    n = UpdateNotifier()
    loop = asyncio.get_running_loop()
    start = loop.time()
    await n.wait(n.sequence(), timeout=0.05)
    assert loop.time() - start >= 0.05


async def test_wait_wakes_on_a_notify_well_before_the_timeout():
    n = UpdateNotifier()
    loop = asyncio.get_running_loop()
    task = asyncio.create_task(n.wait(n.sequence(), timeout=5.0))
    await asyncio.sleep(0.02)  # let the waiter reach its wait
    start = loop.time()
    await n.notify()
    await asyncio.wait_for(task, timeout=1.0)
    assert loop.time() - start < 1.0  # woken by the notify, not the 5s timeout


async def test_wait_returns_at_once_when_a_notify_already_moved_the_sequence():
    """The lost-wakeup guard: a notify that lands between a caller reading the
    sequence and calling `wait` must not be slept through."""
    n = UpdateNotifier()
    loop = asyncio.get_running_loop()
    seq = n.sequence()
    await n.notify()  # the notify the caller is about to miss
    start = loop.time()
    await n.wait(seq, timeout=5.0)  # must see the moved sequence and return now
    assert loop.time() - start < 0.5


# ------------------------------------------------- the hang, end to end


async def test_an_empty_poll_hangs_for_its_timeout_then_returns_empty(client, agent_headers):
    loop = asyncio.get_running_loop()
    start = loop.time()
    assert await _updates(client, agent_headers, timeout=0.2) == []
    assert loop.time() - start >= 0.2  # it waited rather than returning at once


async def test_a_hanging_poll_is_woken_by_a_concurrent_send(client, auth_headers, agent_headers):
    loop = asyncio.get_running_loop()
    poll = asyncio.create_task(_updates(client, agent_headers, timeout=5.0))
    await asyncio.sleep(0.1)  # let the poll get past its empty fetch and hang
    start = loop.time()
    sent = (await _send(client, auth_headers, text="wake up")).json()
    updates = await asyncio.wait_for(poll, timeout=3.0)
    assert loop.time() - start < 3.0  # the send woke it, it did not time out
    assert len(updates) == 1
    assert updates[0]["message"]["id"] == sent["id"]
