"""POST /v1/messages: composition, idempotency, and the block taxonomy's
structural rules."""

from __future__ import annotations

import httpx
import pytest
from argon2 import PasswordHasher
from pydantic import ValidationError

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.messages.models import LenientBlockAdapter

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
    never runs ASGI lifespan (test_db.py's finding), so nothing else will call
    `init_db()` here."""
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


def _send(client, headers, **body):
    body.setdefault("client_msg_id", "11111111-1111-4111-8111-111111111111")
    body.setdefault("client_ts", "2026-07-15T12:00:00+00:00")
    return client.post("/v1/messages", json=body, headers=headers)


# ---------------------------------------------------------------- the send


async def test_send_with_text_returns_the_created_row(client, auth_headers):
    r = await _send(client, auth_headers, text="hello jarvis")
    assert r.status_code == 201
    body = r.json()
    assert isinstance(body["id"], int)
    assert body["role"] == "user"
    assert body["text"] == "hello jarvis"
    assert body["blocks"] is None
    assert body["meta"] == {"source": "user"}
    assert body["client_msg_id"] == "11111111-1111-4111-8111-111111111111"
    assert body["delivered_at"] is None
    assert body["created_at"] and body["updated_at"]


async def test_send_requires_a_device_token(client):
    r = await _send(client, {}, text="hello")
    assert r.status_code == 401


async def test_send_with_only_blocks_is_accepted(client, auth_headers):
    r = await _send(
        client,
        auth_headers,
        blocks=[{"kind": "buttons", "options": [{"action_id": "yes", "label": "Yes"}]}],
    )
    assert r.status_code == 201
    assert r.json()["text"] is None
    assert r.json()["blocks"][0]["kind"] == "buttons"


# ---------------------------------------------------------------- composition


async def test_composition_neither_text_nor_blocks_is_a_422(client, auth_headers):
    r = await _send(client, auth_headers)
    assert r.status_code == 422


async def test_composition_empty_text_and_empty_blocks_is_still_a_422(client, auth_headers):
    """Empty string / empty list are not a carrier — the composition rule
    checks for actual content, not merely a present key."""
    r = await _send(client, auth_headers, text="", blocks=[])
    assert r.status_code == 422


async def test_a_malformed_client_msg_id_is_a_422(client, auth_headers):
    """The key is the reconciliation handle, so a garbage value must be
    refused at the door — not stored and left to never match a replay."""
    r = await _send(client, auth_headers, client_msg_id="not-a-uuid", text="hi")
    assert r.status_code == 422


# ---------------------------------------------------------------- idempotency


async def test_idempotency_double_post_same_client_msg_id_returns_the_same_row(
    client, auth_headers
):
    first = await _send(client, auth_headers, text="only once, please")
    second = await _send(client, auth_headers, text="only once, please")
    assert first.status_code == 201
    assert second.status_code == 201
    assert first.json()["id"] == second.json()["id"]
    assert first.json() == second.json()


async def test_idempotency_different_client_msg_id_makes_a_new_row(client, auth_headers):
    a = await _send(
        client, auth_headers, client_msg_id="aaaaaaaa-1111-4111-8111-111111111111", text="a"
    )
    b = await _send(
        client, auth_headers, client_msg_id="bbbbbbbb-1111-4111-8111-111111111111", text="b"
    )
    assert a.json()["id"] != b.json()["id"]


# ---------------------------------------------------------------- block taxonomy


async def test_unknown_block_kind_inbound_is_a_422(client, auth_headers):
    r = await _send(client, auth_headers, blocks=[{"kind": "crad", "title": "typo"}])
    assert r.status_code == 422


async def test_confirmation_with_a_prose_field_is_a_422(client, auth_headers):
    """The schema itself refuses this — a `confirmation` has no field a
    question could go in, so naming one is an unrecognised extra field, not a
    value the model silently accepts."""
    r = await _send(
        client,
        auth_headers,
        blocks=[{"kind": "confirmation", "callback_id": "del_1", "title": "Delete this?"}],
    )
    assert r.status_code == 422


async def test_buttons_with_a_prose_field_is_a_422(client, auth_headers):
    r = await _send(
        client,
        auth_headers,
        blocks=[
            {
                "kind": "buttons",
                "prompt": "Pick one",
                "options": [{"action_id": "a", "label": "A"}],
            }
        ],
    )
    assert r.status_code == 422


async def test_card_keeps_its_own_prose(client, auth_headers):
    """The asymmetry cuts one way: card and form keep their content."""
    r = await _send(
        client,
        auth_headers,
        blocks=[{"kind": "card", "title": "Workout", "body": "3x5 squat"}],
    )
    assert r.status_code == 201
    assert r.json()["blocks"][0]["body"] == "3x5 squat"


# ---------------------------------------------------------------- LenientBlockAdapter


def test_lenient_adapter_decodes_known_kinds_normally():
    blocks = LenientBlockAdapter.validate_python(
        [{"kind": "buttons", "options": [{"action_id": "a", "label": "A"}], "state": None}]
    )
    assert blocks[0].kind == "buttons"
    assert blocks[0].options[0].action_id == "a"


def test_lenient_adapter_does_not_sink_on_an_unrecognised_kind():
    """The read-side counterpart to the inbound 422: a block kind this hub's
    models don't know decodes to a placeholder instead of raising, so one
    unknown block does not take the rest of the message down with it."""
    blocks = LenientBlockAdapter.validate_python(
        [
            {"kind": "buttons", "options": [{"action_id": "a", "label": "A"}]},
            {"kind": "some_future_kind", "anything": "goes"},
        ]
    )
    assert blocks[0].kind == "buttons"
    assert blocks[1].kind == "some_future_kind"


def test_strict_adapter_does_raise_on_an_unrecognised_kind():
    """Confirms the asymmetry the two adapters exist to express: the same
    unrecognised kind that decodes leniently on the read side is a hard
    validation error on the strict, inbound one."""
    from jarvis_app_backend.messages.models import SendMessageRequest

    with pytest.raises(ValidationError):
        SendMessageRequest(
            client_msg_id="11111111-1111-4111-8111-111111111111",
            client_ts="2026-07-15T12:00:00+00:00",
            blocks=[{"kind": "some_future_kind", "anything": "goes"}],
        )
