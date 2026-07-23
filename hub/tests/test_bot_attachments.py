"""`POST`/`GET /bot/v1/attachments` and `attachment_ids` on `POST /bot/v1/messages`
— the agent's half of the streaming-upload core `routes/attachments.py` already
wired up for a device (architecture §5, §4).

Pins: an agent-uploaded attachment can be referenced by a bot send and comes
back on the message the same way a device-sent one does · that message
reaches the client's `GET /v1/messages` with `attachments[]` populated · the
send fires one `message_created` carrying them, the same SSE path a device
send uses · a bare-attachment agent message (no text) is accepted · the
per-message count cap applies to a bot send too · the trust boundary now cuts
both ways — a device-uploaded attachment does not belong to the agent, and a
bot-uploaded one does not belong to any device · both attachment routes
require the agent token, not a device one.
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
    from jarvis_app_backend.config import load_config

    load_config().attachments_dir.mkdir(parents=True, exist_ok=True)
    return db_path


def _write_config(storage_dir, **overrides) -> None:
    """Rewrite this test's `config.yaml` with extra keys — `load_config()` has
    no cache, so a test may retune the cap it's exercising mid-run."""
    lines = [f"storage_dir: {storage_dir}", f"agent_token: {AGENT_TOKEN}"]
    for key, value in overrides.items():
        lines.append(f"{key}: {value}")
    (storage_dir.parent / "config.yaml").write_text("\n".join(lines) + "\n")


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


def _bot_upload(client, *, content=b"\xff\xd8\xff jpeg bytes", content_type="image/jpeg", **fields):
    data = {k: str(v) for k, v in fields.items()}
    return client.post(
        "/bot/v1/attachments",
        headers={"Authorization": f"Bearer {AGENT_TOKEN}"},
        files={"file": ("photo.jpg", content, content_type)},
        data=data,
    )


def _bot_send(client, **body):
    return client.post(
        "/bot/v1/messages", json=body, headers={"Authorization": f"Bearer {AGENT_TOKEN}"}
    )


# ---------------------------------------------------------------- round trip


async def test_bot_uploads_and_sends_with_ids(client):
    content = b"\xff\xd8\xff" + b"jpeg bytes" * 50
    uploaded = (await _bot_upload(client, content=content)).json()
    assert uploaded["id"].startswith("att_")
    assert uploaded["kind"] == "image"

    sent = await _bot_send(client, text="here's a photo", attachment_ids=[uploaded["id"]])
    assert sent.status_code == 201, sent.text
    body = sent.json()
    assert len(body["attachments"]) == 1
    assert body["attachments"][0]["id"] == uploaded["id"]
    assert body["attachments"][0]["mime_type"] == "image/jpeg"
    assert body["attachments"][0]["size"] == len(content)


async def test_bot_upload_captures_the_multipart_filename(client):
    r = await client.post(
        "/bot/v1/attachments",
        headers={"Authorization": f"Bearer {AGENT_TOKEN}"},
        files={"file": ("demo-file.pdf", b"%PDF-1.4 fake", "application/pdf")},
    )
    assert r.status_code == 201, r.text
    assert r.json()["filename"] == "demo-file.pdf"


async def test_the_agents_attachments_reach_the_client_read_path(client, auth_headers):
    """The client's own `GET /v1/messages` — not a bot-only view — carries
    the bot-sent message's `attachments[]`."""
    uploaded = (await _bot_upload(client)).json()
    sent = (await _bot_send(client, text="look at this", attachment_ids=[uploaded["id"]])).json()

    hist = await client.get("/v1/messages", headers=auth_headers)
    row = next(m for m in hist.json()["items"] if m["id"] == sent["id"])
    assert [a["id"] for a in row["attachments"]] == [uploaded["id"]]
    assert row["role"] == "assistant"


async def test_bot_send_with_attachments_emits_message_created_carrying_them(client, published):
    """The SSE path a client subscribes to: a bot send with attachments fires
    exactly one `message_created`, and its payload's `attachments[]` is
    populated — not just the HTTP response."""
    uploaded = (await _bot_upload(client)).json()
    sent = (await _bot_send(client, text="incoming", attachment_ids=[uploaded["id"]])).json()

    created = [e for e in published if e["type"] == "message_created"]
    assert len(created) == 1
    assert created[0]["id"] == sent["id"]
    assert [a["id"] for a in created[0]["data"]["attachments"]] == [uploaded["id"]]


async def test_attachments_come_back_in_the_send_list_order(client):
    first = (await _bot_upload(client)).json()
    second = (await _bot_upload(client)).json()
    scrambled = [second["id"], first["id"]]

    sent = await _bot_send(client, text="two, my order", attachment_ids=scrambled)
    assert [a["id"] for a in sent.json()["attachments"]] == scrambled


# ---------------------------------------------------------------- composition


async def test_a_bare_attachment_bot_message_with_no_text_is_accepted(client):
    uploaded = (await _bot_upload(client)).json()
    sent = await _bot_send(client, attachment_ids=[uploaded["id"]])
    assert sent.status_code == 201, sent.text
    assert sent.json()["text"] is None
    assert len(sent.json()["attachments"]) == 1


async def test_a_bot_message_with_no_carrier_at_all_is_still_a_422(client):
    sent = await _bot_send(client)
    assert sent.status_code == 422


# ---------------------------------------------------------------- the trust boundary


async def test_an_unknown_attachment_id_on_bot_send_is_a_422(client):
    sent = await _bot_send(client, text="hi", attachment_ids=["att_00000000000000000000000000"])
    assert sent.status_code == 422, sent.text
    assert sent.json()["error"]["code"] == "validation_error"


async def test_a_device_uploaded_attachment_does_not_belong_to_the_agent(client, auth_headers):
    uploaded = (
        await client.post(
            "/v1/attachments",
            headers=auth_headers,
            files={"file": ("photo.jpg", b"\xff\xd8\xff jpeg bytes", "image/jpeg")},
        )
    ).json()

    sent = await _bot_send(client, text="not mine", attachment_ids=[uploaded["id"]])
    assert sent.status_code == 422, sent.text
    assert sent.json()["error"]["code"] == "validation_error"


async def test_a_bot_uploaded_attachment_does_not_belong_to_a_device(client, auth_headers):
    """The trust boundary cuts both ways: a device send's own ownership check
    (`routes/messages.py`) compares against a real `device_id`, so a
    bot-uploaded row (`device_id IS NULL`) never matches it either."""
    uploaded = (await _bot_upload(client)).json()

    sent = await client.post(
        "/v1/messages",
        json={
            "client_msg_id": "11111111-1111-4111-8111-111111111111",
            "client_ts": "2026-07-15T12:00:00+00:00",
            "text": "not mine either",
            "attachment_ids": [uploaded["id"]],
        },
        headers=auth_headers,
    )
    assert sent.status_code == 422, sent.text
    assert sent.json()["error"]["code"] == "validation_error"


async def test_rejected_bot_attachment_ids_leave_the_message_unwritten(client, auth_headers):
    sent = await _bot_send(client, text="hi", attachment_ids=["att_00000000000000000000000000"])
    assert sent.status_code == 422

    hist = await client.get("/v1/messages", headers=auth_headers)
    assert hist.json()["items"] == []


# ---------------------------------------------------------------- the count cap


async def test_more_attachment_ids_than_the_cap_in_one_bot_send_is_rejected(client, storage_dir):
    _write_config(storage_dir, attachment_count_cap=2)
    ids = [(await _bot_upload(client)).json()["id"] for _ in range(3)]

    sent = await _bot_send(client, text="too many", attachment_ids=ids)
    assert sent.status_code == 422, sent.text
    assert sent.json()["error"]["code"] == "validation_error"


async def test_exactly_the_cap_is_accepted_on_a_bot_send(client, storage_dir):
    _write_config(storage_dir, attachment_count_cap=2)
    ids = [(await _bot_upload(client)).json()["id"] for _ in range(2)]

    sent = await _bot_send(client, text="right at the limit", attachment_ids=ids)
    assert sent.status_code == 201, sent.text
    assert len(sent.json()["attachments"]) == 2


# ---------------------------------------------------------------- passthrough metadata


async def test_bot_audio_upload_carries_duration_ms_through_untouched(client):
    r = await _bot_upload(
        client, content=b"OggS" + b"\x00" * 40, content_type="audio/ogg", duration_ms=3120
    )
    assert r.status_code == 201, r.text
    body = r.json()
    assert body["kind"] == "audio"
    assert body["duration_ms"] == 3120


async def test_bot_image_upload_carries_dimensions_and_blur_preview_through_untouched(client):
    r = await _bot_upload(
        client,
        content=b"\xff\xd8\xff" + b"jpeg bytes" * 10,
        content_type="image/jpeg",
        width=640,
        height=480,
        blur_preview="a-thumbhash-string",
    )
    assert r.status_code == 201, r.text
    body = r.json()
    assert body["width"] == 640
    assert body["height"] == 480
    assert body["blur_preview"] == "a-thumbhash-string"


# ---------------------------------------------------------------- the surface's own auth


async def test_bot_upload_requires_the_agent_token(client, auth_headers):
    r = await client.post("/bot/v1/attachments", files={"file": ("x.jpg", b"abc", "image/jpeg")})
    assert r.status_code == 401
    # a device token is not an agent token
    r = await client.post(
        "/bot/v1/attachments",
        headers=auth_headers,
        files={"file": ("x.jpg", b"abc", "image/jpeg")},
    )
    assert r.status_code == 401


async def test_bot_fetch_requires_the_agent_token(client, auth_headers):
    uploaded = (await _bot_upload(client)).json()

    r = await client.get(f"/bot/v1/attachments/{uploaded['id']}")
    assert r.status_code == 401
    r = await client.get(f"/bot/v1/attachments/{uploaded['id']}", headers=auth_headers)
    assert r.status_code == 401


async def test_bot_can_fetch_its_own_upload(client):
    content = b"\xff\xd8\xff" + b"jpeg bytes" * 20
    uploaded = (await _bot_upload(client, content=content)).json()

    r = await client.get(
        f"/bot/v1/attachments/{uploaded['id']}",
        headers={"Authorization": f"Bearer {AGENT_TOKEN}"},
    )
    assert r.status_code == 200
    assert r.content == content


async def test_bot_can_fetch_an_attachment_a_device_uploaded(client, auth_headers):
    """The agent's own inbound-media path (Track B) needs to read bytes a
    device sent, not only its own uploads — the fetch route carries no
    per-caller ownership check, only that the caller cleared its own auth."""
    content = b"\xff\xd8\xff device-uploaded bytes"
    uploaded = (
        await client.post(
            "/v1/attachments",
            headers=auth_headers,
            files={"file": ("photo.jpg", content, "image/jpeg")},
        )
    ).json()

    r = await client.get(
        f"/bot/v1/attachments/{uploaded['id']}",
        headers={"Authorization": f"Bearer {AGENT_TOKEN}"},
    )
    assert r.status_code == 200
    assert r.content == content


async def test_an_unknown_attachment_id_on_bot_fetch_is_404(client):
    r = await client.get(
        "/bot/v1/attachments/att_00000000000000000000000000",
        headers={"Authorization": f"Bearer {AGENT_TOKEN}"},
    )
    assert r.status_code == 404


# ---------------------------------------------------------------- the caps still apply


async def test_bot_oversized_upload_is_rejected(client, storage_dir):
    _write_config(storage_dir, attachment_max_bytes=1024)
    r = await _bot_upload(client, content=b"x" * 2048, content_type="image/jpeg")
    assert r.status_code == 413, r.text
    assert r.json()["error"]["code"] == "payload_too_large"


async def test_bot_disallowed_mime_is_rejected(client):
    r = await _bot_upload(
        client, content=b"MZ" + b"\x00" * 20, content_type="application/x-msdownload"
    )
    assert r.status_code == 422, r.text
    assert r.json()["error"]["code"] == "validation_error"
