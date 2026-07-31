"""`push.notify.notify_new_message` — the hook that tickles active push
registrations once an agent message lands, and its wiring into `POST
/bot/v1/messages`.

Pins: an agent message tickles every active registration exactly once, with
`{"type": "sync"}` and `high_priority=True` · a `role: "user"` message
tickles nothing, even with active registrations sitting there · a revoked
device's registration is skipped · no active registrations is not an error
· a sender that raises leaves the caller none the wiser (best-effort) ·
a send that comes back `UNREGISTERED` prunes that registration, while `OK`
and `ERROR` leave it in place · a real `POST /bot/v1/messages` schedules and
completes exactly one tickle per active registration · a real `POST
/v1/messages` (the user's own send) schedules none at all.
"""

from __future__ import annotations

import asyncio

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.messages.models import Message
from jarvis_app_backend.push.db import upsert_registration
from jarvis_app_backend.push.notify import notify_new_message
from jarvis_app_backend.push.sender import PushResult, RecordingSender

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
    config_file = storage_dir.parent / "config.yaml"
    config_file.write_text(f"storage_dir: {storage_dir}\nagent_token: {AGENT_TOKEN}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))
    db.init_db(db_path)
    return db_path


def _register(conn, user_id: str, device_name: str, token: str) -> str:
    """A user, a device, and its push registration — the chain
    `get_active_registrations` joins across."""
    device_id = auth_db.create_device(
        conn, user_id, f"hash-for-{device_name}".encode(), device_name
    )
    upsert_registration(conn, device_id, "android", token)
    return device_id


def _agent_message() -> Message:
    # `model_construct` skips validation of the rest of `Message`'s fields —
    # `notify_new_message` only ever reads `.role`, so a fully populated row
    # would be extra setup asserting nothing.
    return Message.model_construct(role="assistant")


def _user_message() -> Message:
    return Message.model_construct(role="user")


class _FakeApp:
    """Just enough of a FastAPI `app` for `notify_new_message`: a
    `.state.push_sender` to read."""

    class _State:
        pass

    def __init__(self, sender):
        self.state = self._State()
        self.state.push_sender = sender


# --------------------------------------------------- notify_new_message, direct


async def test_agent_message_tickles_every_active_registration(db_path):
    conn = db.connect(db_path)
    auth_db.create_user(conn, "testuser", passwords.hash_password(PASSWORD))
    _register(conn, "testuser", "phone-1", "tok-1")
    _register(conn, "testuser", "phone-2", "tok-2")
    conn.close()

    sender = RecordingSender()
    await notify_new_message(_FakeApp(sender), _agent_message())

    assert sorted(sender.calls) == sorted(
        [
            ("tok-1", {"type": "sync"}, True),
            ("tok-2", {"type": "sync"}, True),
        ]
    )


async def test_user_message_tickles_nothing(db_path):
    conn = db.connect(db_path)
    auth_db.create_user(conn, "testuser", passwords.hash_password(PASSWORD))
    _register(conn, "testuser", "phone-1", "tok-1")
    conn.close()

    sender = RecordingSender()
    await notify_new_message(_FakeApp(sender), _user_message())

    assert sender.calls == []


async def test_a_revoked_devices_registration_is_not_tickled(db_path):
    conn = db.connect(db_path)
    auth_db.create_user(conn, "testuser", passwords.hash_password(PASSWORD))
    _register(conn, "testuser", "phone-live", "tok-live")
    revoked_device_id = _register(conn, "testuser", "phone-revoked", "tok-revoked")
    auth_db.revoke_device(conn, revoked_device_id)
    conn.close()

    sender = RecordingSender()
    await notify_new_message(_FakeApp(sender), _agent_message())

    assert sender.calls == [("tok-live", {"type": "sync"}, True)]


async def test_no_active_registrations_is_not_an_error(db_path):
    conn = db.connect(db_path)
    auth_db.create_user(conn, "testuser", passwords.hash_password(PASSWORD))
    conn.close()

    sender = RecordingSender()
    await notify_new_message(_FakeApp(sender), _agent_message())  # must not raise

    assert sender.calls == []


async def test_a_sender_that_raises_does_not_propagate(db_path):
    conn = db.connect(db_path)
    auth_db.create_user(conn, "testuser", passwords.hash_password(PASSWORD))
    _register(conn, "testuser", "phone-1", "tok-1")
    conn.close()

    class _ExplodingSender:
        async def send(self, token, data, *, high_priority):
            raise RuntimeError("FCM is down")

    # Best-effort: a failing send must never surface as anything but a late
    # push, so this must return normally rather than raise.
    await notify_new_message(_FakeApp(_ExplodingSender()), _agent_message())


# ------------------------------------------------------- prune-on-unregistered


class _StubSender:
    """Returns whatever `PushResult` the test hands it per token, deterministic
    and network-free — driving the prune path without a real `FcmSender`."""

    def __init__(self, results: dict[str, PushResult]) -> None:
        self._results = results
        self.calls: list[str] = []

    async def send(self, token, data, *, high_priority):
        self.calls.append(token)
        return self._results[token]


async def test_unregistered_prunes_the_registration(db_path):
    conn = db.connect(db_path)
    auth_db.create_user(conn, "testuser", passwords.hash_password(PASSWORD))
    device_id = _register(conn, "testuser", "phone-dead", "tok-dead")
    conn.close()

    sender = _StubSender({"tok-dead": PushResult.UNREGISTERED})
    await notify_new_message(_FakeApp(sender), _agent_message())

    conn = db.connect(db_path)
    row = conn.execute(
        "SELECT * FROM push_registrations WHERE device_id = ?", (device_id,)
    ).fetchone()
    conn.close()
    assert row is None


async def test_ok_does_not_prune_the_registration(db_path):
    conn = db.connect(db_path)
    auth_db.create_user(conn, "testuser", passwords.hash_password(PASSWORD))
    device_id = _register(conn, "testuser", "phone-live", "tok-live")
    conn.close()

    sender = _StubSender({"tok-live": PushResult.OK})
    await notify_new_message(_FakeApp(sender), _agent_message())

    conn = db.connect(db_path)
    row = conn.execute(
        "SELECT * FROM push_registrations WHERE device_id = ?", (device_id,)
    ).fetchone()
    conn.close()
    assert row is not None


async def test_error_does_not_prune_the_registration(db_path):
    """`ERROR` may be transient (a bad response, a timeout) — only
    `UNREGISTERED` is FCM actually saying the token is dead."""
    conn = db.connect(db_path)
    auth_db.create_user(conn, "testuser", passwords.hash_password(PASSWORD))
    device_id = _register(conn, "testuser", "phone-flaky", "tok-flaky")
    conn.close()

    sender = _StubSender({"tok-flaky": PushResult.ERROR})
    await notify_new_message(_FakeApp(sender), _agent_message())

    conn = db.connect(db_path)
    row = conn.execute(
        "SELECT * FROM push_registrations WHERE device_id = ?", (device_id,)
    ).fetchone()
    conn.close()
    assert row is not None


# ----------------------------------------------------- route-level, end to end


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


async def _drain_push_tasks() -> None:
    """The route schedules the notify as a fire-and-forget task rather than
    awaiting it, so observing its effect means waiting for it explicitly —
    draining what `app.state.push_tasks` holds right now, not sleeping and
    hoping it has run by the time we look."""
    pending = list(app.state.push_tasks)
    if pending:
        await asyncio.gather(*pending)


async def test_a_real_bot_send_schedules_and_completes_one_tickle_per_registration(
    client, agent_headers, auth_headers, db_path
):
    conn = db.connect(db_path)
    device_id = conn.execute("SELECT device_id FROM devices").fetchone()["device_id"]
    upsert_registration(conn, device_id, "android", "tok-real")
    conn.close()

    sender = RecordingSender()
    app.state.push_sender = sender

    r = await client.post("/bot/v1/messages", json={"text": "on it"}, headers=agent_headers)
    assert r.status_code == 201

    await _drain_push_tasks()

    assert sender.calls == [("tok-real", {"type": "sync"}, True)]


async def test_a_real_user_send_schedules_no_tickle(client, auth_headers):
    sender = RecordingSender()
    app.state.push_sender = sender

    r = await client.post(
        "/v1/messages",
        json={
            "client_msg_id": "11111111-1111-4111-8111-111111111111",
            "client_ts": "2026-07-15T12:00:00+00:00",
            "text": "hi",
        },
        headers=auth_headers,
    )
    assert r.status_code == 201

    # Nothing was ever scheduled for this send path — not merely "nothing
    # was tickled" — since routes/messages.py never calls notify_new_message.
    assert app.state.push_tasks == set()
    await _drain_push_tasks()
    assert sender.calls == []
