"""`attachment_ids` on `POST /v1/messages`, `attachments[]` on `Message`, and
`GET /v1/attachments/{id}` (architecture §5, *Composing a message*; §6, the
URL formed client-side).

Pins: an uploaded id can be referenced by a send and read back through the
message and the fetch route · `attachments[]` comes back in the order the
user arranged in `attachment_ids`, not upload order, on both the send
response and a later history read · a message may carry attachments and no
text (the at-least-one-carrier rule counts them) · a message with none of
text/blocks/attachments is still a 422 · the trust boundary — an unknown id
or one belonging to another device is a 422 at send time · the per-message
count cap · the GET route requires a device token, any device's, not only
the uploader's.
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


async def _login(client, user, device_name="Pixel 10 Pro") -> str:
    r = await client.post(
        "/v1/auth/login",
        json={"username": user, "password": PASSWORD, "device_name": device_name},
    )
    assert r.status_code == 200, r.text
    return r.json()["device_token"]


@pytest.fixture
async def auth_headers(client, user) -> dict[str, str]:
    token = await _login(client, user, "Pixel 10 Pro")
    return {"Authorization": f"Bearer {token}"}


@pytest.fixture
async def other_device_headers(client, user) -> dict[str, str]:
    """A second device on the *same* account — the trust boundary the send
    path enforces is per-device, not per-user."""
    token = await _login(client, user, "Someone Else's Pixel")
    return {"Authorization": f"Bearer {token}"}


def _upload(client, headers, *, content=b"\xff\xd8\xff jpeg bytes", content_type="image/jpeg"):
    return client.post(
        "/v1/attachments",
        headers=headers,
        files={"file": ("photo.jpg", content, content_type)},
    )


def _send(client, headers, *, client_msg_id="11111111-1111-4111-8111-111111111111", **body):
    body["client_msg_id"] = client_msg_id
    body.setdefault("client_ts", "2026-07-15T12:00:00+00:00")
    return client.post("/v1/messages", json=body, headers=headers)


# ---------------------------------------------------------------- round trip


async def test_upload_send_fetch_round_trip(client, auth_headers):
    content = b"\xff\xd8\xff" + b"jpeg bytes" * 50
    uploaded = (await _upload(client, auth_headers, content=content)).json()

    sent = await _send(client, auth_headers, text="check this out", attachment_ids=[uploaded["id"]])
    assert sent.status_code == 201, sent.text
    body = sent.json()
    assert len(body["attachments"]) == 1
    assert body["attachments"][0]["id"] == uploaded["id"]
    assert body["attachments"][0]["kind"] == "image"
    assert body["attachments"][0]["mime_type"] == "image/jpeg"
    assert body["attachments"][0]["size"] == len(content)

    fetched = await client.get(f"/v1/attachments/{uploaded['id']}", headers=auth_headers)
    assert fetched.status_code == 200, fetched.text
    assert fetched.content == content
    assert fetched.headers["content-type"] == "image/jpeg"


async def test_filename_round_trips_through_send_and_read(client, auth_headers):
    """`filename` rides the multipart part header at upload, not a `send`
    field — it must still be there on both the send response's `attachments[]`
    and a later `GET /v1/messages` read, since it lives on the row the whole
    way through."""
    uploaded = (
        await client.post(
            "/v1/attachments",
            headers=auth_headers,
            files={"file": ("Lease-2026.pdf", b"%PDF-1.4 fake", "application/pdf")},
        )
    ).json()
    assert uploaded["filename"] == "Lease-2026.pdf"

    sent = await _send(
        client, auth_headers, text="here's the lease", attachment_ids=[uploaded["id"]]
    )
    assert sent.status_code == 201, sent.text
    assert sent.json()["attachments"][0]["filename"] == "Lease-2026.pdf"

    hist = await client.get("/v1/messages", headers=auth_headers)
    row = next(m for m in hist.json()["items"] if m["id"] == sent.json()["id"])
    assert row["attachments"][0]["filename"] == "Lease-2026.pdf"


async def test_attachments_also_come_back_over_get_messages(client, auth_headers):
    uploaded = (await _upload(client, auth_headers)).json()
    sent = (await _send(client, auth_headers, text="hi", attachment_ids=[uploaded["id"]])).json()

    hist = await client.get("/v1/messages", headers=auth_headers)
    row = next(m for m in hist.json()["items"] if m["id"] == sent["id"])
    assert [a["id"] for a in row["attachments"]] == [uploaded["id"]]


async def test_a_message_with_no_attachments_reports_an_empty_list(client, auth_headers):
    sent = await _send(client, auth_headers, text="no pictures here")
    assert sent.json()["attachments"] == []


async def test_attachments_come_back_in_the_send_list_order(client, auth_headers):
    """`attachments[]` mirrors the order the user arranged in `attachment_ids`
    at send time — not upload-completion order, and not the ids' own sort
    order — on both the send response and a later `GET /v1/messages` read."""
    first = (await _upload(client, auth_headers)).json()
    second = (await _upload(client, auth_headers)).json()
    third = (await _upload(client, auth_headers)).json()
    scrambled = [third["id"], first["id"], second["id"]]

    sent = await _send(client, auth_headers, text="three pics, my order", attachment_ids=scrambled)
    assert [a["id"] for a in sent.json()["attachments"]] == scrambled

    hist = await client.get("/v1/messages", headers=auth_headers)
    row = next(m for m in hist.json()["items"] if m["id"] == sent.json()["id"])
    assert [a["id"] for a in row["attachments"]] == scrambled


async def test_a_page_of_several_messages_keeps_each_ones_attachments_straight(
    client, auth_headers
):
    """`GET /v1/messages` batches its attachments query across the whole
    page (one query, not one per row) — this pins that the batching does not
    mix attachments across messages or drop the ones with none."""
    a = (await _upload(client, auth_headers)).json()
    b = (await _upload(client, auth_headers)).json()
    c = (await _upload(client, auth_headers)).json()

    with_a = (
        await _send(
            client,
            auth_headers,
            client_msg_id="a0000000-1111-4111-8111-111111111111",
            text="first",
            attachment_ids=[a["id"]],
        )
    ).json()
    bare = (
        await _send(
            client,
            auth_headers,
            client_msg_id="b0000000-1111-4111-8111-111111111111",
            text="no attachments here",
        )
    ).json()
    with_c_then_b = (
        await _send(
            client,
            auth_headers,
            client_msg_id="c0000000-1111-4111-8111-111111111111",
            text="third",
            attachment_ids=[c["id"], b["id"]],
        )
    ).json()

    hist = await client.get("/v1/messages", headers=auth_headers)
    by_id = {m["id"]: m for m in hist.json()["items"]}
    assert [x["id"] for x in by_id[with_a["id"]]["attachments"]] == [a["id"]]
    assert by_id[bare["id"]]["attachments"] == []
    assert [x["id"] for x in by_id[with_c_then_b["id"]]["attachments"]] == [c["id"], b["id"]]


# ---------------------------------------------------------------- composition


async def test_a_bare_attachment_message_with_no_text_is_accepted(client, auth_headers):
    uploaded = (await _upload(client, auth_headers)).json()
    sent = await _send(client, auth_headers, attachment_ids=[uploaded["id"]])
    assert sent.status_code == 201, sent.text
    assert sent.json()["text"] is None
    assert len(sent.json()["attachments"]) == 1


async def test_a_message_with_no_carrier_at_all_is_still_a_422(client, auth_headers):
    sent = await _send(client, auth_headers)
    assert sent.status_code == 422


# ---------------------------------------------------------------- the trust boundary


async def test_an_unknown_attachment_id_is_a_422(client, auth_headers):
    sent = await _send(
        client, auth_headers, text="hi", attachment_ids=["att_00000000000000000000000000"]
    )
    assert sent.status_code == 422, sent.text
    assert sent.json()["error"]["code"] == "validation_error"


async def test_an_attachment_belonging_to_another_device_is_a_422(
    client, auth_headers, other_device_headers
):
    uploaded = (await _upload(client, other_device_headers)).json()
    sent = await _send(client, auth_headers, text="not mine", attachment_ids=[uploaded["id"]])
    assert sent.status_code == 422, sent.text
    assert sent.json()["error"]["code"] == "validation_error"


async def test_rejected_attachment_ids_leave_the_message_unwritten(client, auth_headers):
    """A 422 on the attachment check must not still create the message — the
    whole send is one transaction."""
    sent = await _send(
        client, auth_headers, text="hi", attachment_ids=["att_00000000000000000000000000"]
    )
    assert sent.status_code == 422

    hist = await client.get("/v1/messages", headers=auth_headers)
    assert hist.json()["items"] == []


# ---------------------------------------------------------------- the count cap


async def test_more_attachment_ids_than_the_cap_in_one_send_is_rejected(
    client, auth_headers, storage_dir
):
    _write_config(storage_dir, attachment_count_cap=2)
    ids = [(await _upload(client, auth_headers)).json()["id"] for _ in range(3)]

    sent = await _send(client, auth_headers, text="too many", attachment_ids=ids)
    assert sent.status_code == 422, sent.text
    assert sent.json()["error"]["code"] == "validation_error"


async def test_exactly_the_cap_is_accepted(client, auth_headers, storage_dir):
    _write_config(storage_dir, attachment_count_cap=2)
    ids = [(await _upload(client, auth_headers)).json()["id"] for _ in range(2)]

    sent = await _send(client, auth_headers, text="right at the limit", attachment_ids=ids)
    assert sent.status_code == 201, sent.text
    assert len(sent.json()["attachments"]) == 2


# ---------------------------------------------------------------- the fetch route's auth


async def test_fetching_an_attachment_without_a_device_token_is_401(client, auth_headers):
    uploaded = (await _upload(client, auth_headers)).json()
    r = await client.get(f"/v1/attachments/{uploaded['id']}")
    assert r.status_code == 401


async def test_an_unknown_attachment_id_on_fetch_is_404(client, auth_headers):
    r = await client.get("/v1/attachments/att_00000000000000000000000000", headers=auth_headers)
    assert r.status_code == 404


async def test_any_device_on_the_account_can_fetch_an_attachment_already_in_a_message(
    client, auth_headers, other_device_headers
):
    """Ownership is checked at send time, not at fetch time: once an
    attachment id is exposed through a message's `attachments[]`, every
    device on the account can already see it there, so the fetch route does
    not re-check who uploaded it — only that the caller holds a device
    token at all."""
    uploaded = (await _upload(client, auth_headers)).json()
    await _send(client, auth_headers, text="hi", attachment_ids=[uploaded["id"]])

    r = await client.get(f"/v1/attachments/{uploaded['id']}", headers=other_device_headers)
    assert r.status_code == 200
