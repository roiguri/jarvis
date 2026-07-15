"""`GET /v1/events` (`jarvis_app_backend.routes.events`) and the hub it reads
from (`jarvis_app_backend.events.EventHub`).

Pins: the route is guarded by `require_device` · an idempotent replay does
not fire a second event · the stream frames a published event with the
right `id:`/`event:`/`data:` · an idle stream gets a keepalive comment frame
· a subscriber's queue does not outlive it · a full/stuck subscriber is
dropped rather than backing up the publisher.

**Why the streaming assertions call `_stream()` directly instead of reading
a live response through `httpx.ASGITransport`:** that transport is not
actually incremental — `ASGITransport.handle_async_request` runs the whole
ASGI app to completion and only then hands httpx a `Response` (see
`httpx/_transports/asgi.py`), so a generator that is still open when the
test wants to read it never returns anything at all; the request just hangs
until it is cancelled. A real socket (uvicorn) does not have this
limitation, which is exactly why the phase Verify reads the live stream with
`curl` instead. `_stream()` and `EventHub` are the real, shipped code either
way — calling them directly is precise, not a shortcut around the harder
case.
"""

from __future__ import annotations

import asyncio
import time

import httpx
import pytest
from argon2 import PasswordHasher
from starlette.requests import Request

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.events import QUEUE_MAXSIZE, EventHub
from jarvis_app_backend.routes import events as events_route

PASSWORD = "correct horse battery staple"


@pytest.fixture(autouse=True)
def _fast_argon2(monkeypatch):
    """Shrink argon2 for speed — this file logs in once per test to get a
    device token, and the real parameters are asserted in test_passwords.py."""
    cheap = PasswordHasher(time_cost=1, memory_cost=8, parallelism=1, hash_len=16, salt_len=8)
    monkeypatch.setattr(passwords, "_hasher", cheap)
    passwords._dummy_hash.cache_clear()
    yield
    passwords._dummy_hash.cache_clear()


@pytest.fixture(autouse=True)
def _configured_db(storage_dir, db_path, monkeypatch):
    """Point the real app at this test's isolated storage. `ASGITransport`
    never runs ASGI lifespan, so nothing else will call `init_db()` here."""
    config_file = storage_dir.parent / "config.yaml"
    config_file.write_text(f"storage_dir: {storage_dir}\n")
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
async def token(client, user) -> str:
    r = await client.post(
        "/v1/auth/login",
        json={"username": user, "password": PASSWORD, "device_name": "Pixel 10 Pro"},
    )
    assert r.status_code == 200
    return r.json()["device_token"]


@pytest.fixture
def auth_headers(token) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}


def _send_body(**body) -> dict:
    body.setdefault("client_msg_id", "11111111-1111-4111-8111-111111111111")
    body.setdefault("client_ts", "2026-07-15T12:00:00+00:00")
    return body


async def _wait_until(predicate, timeout: float = 2.0) -> None:
    """Poll instead of a blind sleep — the thing being waited on is a
    scheduling detail (has the other task reached its first `await` yet?),
    not something to guess at with a fixed delay."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if predicate():
            return
        await asyncio.sleep(0.005)
    pytest.fail("condition never became true")


def _fake_request() -> Request:
    """Just enough of a `Request` for `_stream`'s own `is_disconnected()`
    check — nothing here has a real client behind it. Starlette's
    `is_disconnected()` wraps its one call to `receive` in an
    already-cancelled `anyio.CancelScope`, so a `receive` that never resolves
    is fine: it is cancelled before it would ever block anything."""

    async def _receive():
        await asyncio.Future()

    return Request({"type": "http", "method": "GET", "path": "/v1/events", "headers": []}, _receive)


# ---------------------------------------------------------------- auth


async def test_events_requires_a_device_token(client):
    r = await client.get("/v1/events")
    assert r.status_code == 401


# ---------------------------------------------------------------- the stream itself


async def test_stream_frames_a_published_event_with_its_id_and_type():
    hub = EventHub()
    agen = events_route._stream(_fake_request(), hub)

    task = asyncio.create_task(agen.__anext__())
    await _wait_until(lambda: hub.subscriber_count() == 1)

    hub.publish({"id": 412, "type": "message_created", "data": {"id": 412, "text": "hi"}})

    chunk = await asyncio.wait_for(task, timeout=1)
    assert chunk == 'id: 412\nevent: message_created\ndata: {"id": 412, "text": "hi"}\n\n'

    await agen.aclose()
    assert hub.subscriber_count() == 0, "closing the generator must free its subscription"


async def test_stream_emits_a_keepalive_comment_on_an_idle_queue(monkeypatch):
    # Production waits 15s; shortened here so the test doesn't.
    monkeypatch.setattr(events_route, "KEEPALIVE_INTERVAL_S", 0.02)
    hub = EventHub()
    agen = events_route._stream(_fake_request(), hub)

    chunk = await asyncio.wait_for(agen.__anext__(), timeout=1)

    assert chunk == ": keepalive\n\n"
    await agen.aclose()


# ---------------------------------------------------------------- publish on send


async def test_idempotent_replay_does_not_publish_a_second_event(client, auth_headers, monkeypatch):
    published = []
    monkeypatch.setattr(app.state.event_hub, "publish", lambda event: published.append(event))

    body = _send_body(text="only once, please")
    first = await client.post("/v1/messages", json=body, headers=auth_headers)
    second = await client.post("/v1/messages", json=body, headers=auth_headers)

    assert first.status_code == 201
    assert second.status_code == 201
    assert first.json()["id"] == second.json()["id"]
    assert len(published) == 1


# ---------------------------------------------------------------- the hub itself


async def test_dropped_subscriber_frees_its_queue():
    hub = EventHub()
    async with hub.subscribe() as queue:
        assert hub.subscriber_count() == 1
        queue.put_nowait({"id": 1, "type": "message_created", "data": {}})
    assert hub.subscriber_count() == 0


async def test_a_full_subscriber_queue_is_dropped_not_blocked():
    """The slow-consumer path: a publisher must never wait on a stuck
    subscriber's queue (architecture §4) — it drops that one connection
    instead."""
    hub = EventHub()
    async with hub.subscribe() as _queue:
        for i in range(QUEUE_MAXSIZE):
            hub.publish({"id": i, "type": "message_created", "data": {}})
        assert hub.subscriber_count() == 1  # still under the cap, still here

        started = time.perf_counter()
        hub.publish({"id": 999, "type": "message_created", "data": {}})
        elapsed = time.perf_counter() - started

        assert elapsed < 0.5, "publish must not block on a full queue"
        assert hub.subscriber_count() == 0, "an overflowing subscriber is dropped"


async def test_publish_with_no_subscribers_is_a_silent_no_op():
    """Nothing to fan out to yet; `publish` before any `subscribe` must not
    raise (architecture §5: `POST /v1/messages` publishes unconditionally on
    a new row, whether or not anyone is listening)."""
    hub = EventHub()
    hub.publish({"id": 1, "type": "message_created", "data": {}})
