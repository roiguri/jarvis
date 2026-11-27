"""`POST /v1/attachments`: the multipart upload, its caps, and the one thing
that actually matters about it — that a large upload never buffers into
memory or blocks the loop, so it cannot stall a concurrent SSE stream or bot
long-poll (architecture §4, the rule this route exists to prove out).
"""

from __future__ import annotations

import asyncio
import io
import resource
import time

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.config import load_config
from jarvis_app_backend.routes import attachments as attachments_route
from jarvis_app_backend.routes import events as events_route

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
    """Isolated storage, plus an `agent_token` so the bot surface is open.

    `ASGITransport` never runs ASGI lifespan (`test_db.py`'s finding), so
    nothing else creates `attachments_dir` here — the real deploy path
    (`app.py`'s lifespan) does that at startup; a test has to do it itself.
    """
    config_file = storage_dir.parent / "config.yaml"
    config_file.write_text(f"storage_dir: {storage_dir}\nagent_token: {AGENT_TOKEN}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))
    db.init_db(db_path)
    load_config().attachments_dir.mkdir(parents=True, exist_ok=True)
    return db_path


def _write_config(storage_dir, **overrides) -> None:
    """Rewrite this test's `config.yaml` with extra keys. `load_config()` has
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


def _upload(
    client,
    headers,
    *,
    content=b"\xff\xd8\xff not really a jpeg",
    content_type="image/jpeg",
    **fields,
):
    data = {k: str(v) for k, v in fields.items()}
    return client.post(
        "/v1/attachments",
        headers=headers,
        files={"file": ("photo.jpg", content, content_type)},
        data=data,
    )


def _send(client, headers, *, client_msg_id="11111111-1111-4111-8111-111111111111", **body):
    body["client_msg_id"] = client_msg_id
    body.setdefault("client_ts", "2026-07-15T12:00:00+00:00")
    return client.post("/v1/messages", json=body, headers=headers)


# ---------------------------------------------------------------- the surface


async def test_upload_requires_a_device_token(client):
    r = await client.post("/v1/attachments", files={"file": ("x.jpg", b"abc", "image/jpeg")})
    assert r.status_code == 401


# ---------------------------------------------------------------- happy path


async def test_happy_upload_returns_the_row(client, auth_headers):
    content = b"\xff\xd8\xff" + b"jpeg bytes" * 100
    r = await _upload(client, auth_headers, content=content, content_type="image/jpeg")
    assert r.status_code == 201, r.text
    body = r.json()
    assert body["id"].startswith("att_")
    assert body["kind"] == "image"
    assert body["mime_type"] == "image/jpeg"
    assert body["size"] == len(content)


async def test_the_bytes_are_actually_written_to_disk(client, auth_headers, storage_dir):
    content = b"\xff\xd8\xff" + b"jpeg bytes" * 100
    r = await _upload(client, auth_headers, content=content, content_type="image/jpeg")
    attachment_id = r.json()["id"]

    stored = storage_dir / "attachments" / attachment_id
    assert stored.read_bytes() == content


async def test_audio_upload_carries_duration_ms_through_untouched(client, auth_headers):
    r = await _upload(
        client,
        auth_headers,
        content=b"OggS" + b"\x00" * 40,
        content_type="audio/ogg",
        duration_ms=4210,
    )
    assert r.status_code == 201, r.text
    body = r.json()
    assert body["kind"] == "audio"
    assert body["duration_ms"] == 4210
    assert body["width"] is None and body["blur_preview"] is None


async def test_image_upload_carries_dimensions_and_blur_preview_through_untouched(
    client, auth_headers
):
    r = await _upload(
        client,
        auth_headers,
        content=b"\xff\xd8\xff" + b"jpeg bytes" * 10,
        content_type="image/jpeg",
        width=1080,
        height=1920,
        blur_preview="a-thumbhash-string",
    )
    assert r.status_code == 201, r.text
    body = r.json()
    assert body["width"] == 1080
    assert body["height"] == 1920
    assert body["blur_preview"] == "a-thumbhash-string"


async def test_upload_captures_the_multipart_filename(client, auth_headers):
    r = await client.post(
        "/v1/attachments",
        headers=auth_headers,
        files={"file": ("Lease-2026.pdf", b"%PDF-1.4 fake", "application/pdf")},
    )
    assert r.status_code == 201, r.text
    assert r.json()["filename"] == "Lease-2026.pdf"


def _raw_multipart_upload(client, headers, *, filename: str, content: bytes, content_type: str):
    """Post a multipart body built by hand, its `Content-Disposition` filename
    given as raw bytes rather than run through httpx's own `files=` tuple API.

    That API can't produce every filename this route must tolerate: a falsy
    filename (`None`/`""`) is dropped from the header entirely rather than
    sent as `filename=""`, and control/bidi codepoints in the filename get
    HTML5-form-percent-escaped (a literal `%00`, three printable characters —
    not the raw NUL byte a hostile or malformed client could actually send).
    Building the body ourselves puts the exact bytes on the wire.
    """
    boundary = b"testboundary"
    body = (
        b"--" + boundary + b"\r\n"
        b'Content-Disposition: form-data; name="file"; filename="'
        + filename.encode("utf-8")
        + b'"\r\n'
        b"Content-Type: " + content_type.encode() + b"\r\n\r\n" + content + b"\r\n"
        b"--" + boundary + b"--\r\n"
    )
    return client.post(
        "/v1/attachments",
        headers={
            **headers,
            "Content-Type": f"multipart/form-data; boundary={boundary.decode()}",
        },
        content=body,
    )


async def test_upload_with_no_filename_leaves_it_null(client, auth_headers):
    """A part with an empty `filename` in its Content-Disposition (still a
    file part — `filename` present, just empty; httpx's own tuple API can't
    produce this, since it treats a falsy filename as "omit the attribute
    entirely", so the body is built by hand) must degrade to `filename: null`,
    not error.
    """
    r = await _raw_multipart_upload(
        client,
        auth_headers,
        filename="",
        content=b"\xff\xd8\xff jpeg bytes",
        content_type="image/jpeg",
    )
    assert r.status_code == 201, r.text
    assert r.json()["filename"] is None


async def test_upload_strips_control_and_bidi_override_characters(client, auth_headers):
    """A filename can originate from a file an agent relays from an external
    source, so it's untrusted display text: a bidi-override codepoint
    (U+202E — the RTL-override trick that can make a hidden extension render
    as something else) and a raw NUL byte must both be gone from the stored
    and returned filename, not just escaped or passed through."""
    r = await _raw_multipart_upload(
        client,
        auth_headers,
        filename="‮Lease\x00-2026.pdf",
        content=b"%PDF-1.4 fake",
        content_type="application/pdf",
    )
    assert r.status_code == 201, r.text
    assert r.json()["filename"] == "Lease-2026.pdf"


async def test_upload_does_not_over_strip_a_legitimate_unicode_filename(client, auth_headers):
    """The control/bidi strip is narrow — real non-ASCII text (here, Hebrew)
    must pass through unchanged, same as any other ordinary filename."""
    r = await client.post(
        "/v1/attachments",
        headers=auth_headers,
        files={"file": ("דוח.pdf", b"%PDF-1.4 fake", "application/pdf")},
    )
    assert r.status_code == 201, r.text
    assert r.json()["filename"] == "דוח.pdf"


async def test_upload_strips_a_path_from_a_client_supplied_filename(client, auth_headers):
    """`filename` is display-only text, never a filesystem path — a client
    that hands over a path (deliberately or via a sloppy picker) must not
    have any of it beyond the base name land in the row."""
    r = await client.post(
        "/v1/attachments",
        headers=auth_headers,
        files={"file": ("../../etc/passwd", b"\xff\xd8\xff jpeg bytes", "image/jpeg")},
    )
    assert r.status_code == 201, r.text
    assert r.json()["filename"] == "passwd"


@pytest.mark.parametrize(
    "mime_type,expected_kind",
    [
        ("video/mp4", "file"),
        ("application/pdf", "file"),
    ],
)
async def test_video_and_pdf_render_as_a_file_chip_not_a_dedicated_kind(
    client, auth_headers, mime_type, expected_kind
):
    r = await _upload(client, auth_headers, content=b"\x00" * 64, content_type=mime_type)
    assert r.status_code == 201, r.text
    assert r.json()["kind"] == expected_kind


# ---------------------------------------------------------------- the caps


async def test_oversized_upload_is_rejected(client, auth_headers, storage_dir):
    _write_config(storage_dir, attachment_max_bytes=1024)
    r = await _upload(client, auth_headers, content=b"x" * 2048, content_type="image/jpeg")
    assert r.status_code == 413, r.text
    assert r.json()["error"]["code"] == "payload_too_large"


async def test_disallowed_mime_is_rejected(client, auth_headers):
    r = await _upload(
        client, auth_headers, content=b"MZ" + b"\x00" * 20, content_type="application/x-msdownload"
    )
    assert r.status_code == 422, r.text
    assert r.json()["error"]["code"] == "validation_error"


# ---------------------------------------------------------------- failure cleanup


async def test_a_failed_insert_after_persist_leaves_no_orphan_file(
    client, auth_headers, storage_dir, monkeypatch
):
    """The bytes are already on disk by the time `insert_attachment` runs —
    a DB failure after that point must not leave a stray blob with no row
    to ever reference it (`_unlink_best_effort`), and it must not swallow
    the real failure either.
    """

    def _boom(*args, **kwargs):
        raise RuntimeError("simulated insert failure")

    monkeypatch.setattr(attachments_route, "insert_attachment", _boom)

    with pytest.raises(RuntimeError, match="simulated insert failure"):
        await _upload(client, auth_headers, content=b"\xff\xd8\xff" + b"jpeg bytes" * 10)

    assert list((storage_dir / "attachments").iterdir()) == []


# ---------------------------------------------------------------- the one that matters


def _fake_request():
    """Just enough of a `Request` for `_stream`'s `is_disconnected()` check —
    mirrors `test_events.py`'s helper; nothing here has a real client behind
    it."""
    from starlette.requests import Request

    async def _receive():
        await asyncio.Future()

    return Request({"type": "http", "method": "GET", "path": "/v1/events", "headers": []}, _receive)


async def _wait_until(predicate, timeout: float = 2.0) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if predicate():
            return
        await asyncio.sleep(0.005)
    pytest.fail("condition never became true")


async def test_concurrent_large_uploads_do_not_stall_sse_or_the_bot_longpoll(
    client, auth_headers, agent_headers, storage_dir
):
    """The single-worker rule (architecture §4), exercised for real: several
    big uploads run concurrently with an open SSE stream and a hanging bot
    long-poll.

    The RSS assertion below is the proof that actually matters here, and the
    only one of these that a whole-file-in-memory regression is guaranteed to
    trip: if the upload path ever buffered a received part as one in-memory
    object instead of streaming it, RSS would climb by roughly the bytes in
    flight. The "still not done" / elapsed-time checks are a secondary,
    best-effort signal, not an equivalent guarantee — the concurrency-sensitive
    work here is Starlette's own async stream consume (already threaded
    upstream of `_persist`), so a `_persist` that copied its already-received
    chunks with a slow, non-threadpooled `write()` would still be a bug
    (architecture §4) but is not guaranteed to make this particular assertion
    fail; scheduling can let the small send/SSE/poll cycle race ahead of it
    regardless. Do not read a pass here as proof that no blocking write is
    possible — only the RSS check carries that weight.
    """
    hub = app.state.event_hub
    agen = events_route._stream(_fake_request(), hub)
    sse_task = asyncio.create_task(agen.__anext__())
    await _wait_until(lambda: hub.subscriber_count() == 1)

    poll_task = asyncio.create_task(
        client.get("/bot/v1/updates", params={"timeout": 5}, headers=agent_headers)
    )
    await asyncio.sleep(0.05)  # let the poll get past its empty fetch and hang

    upload_size = 20 * 1024 * 1024
    n_uploads = 5
    payload = b"\xff\xd8\xff" + (b"0123456789abcdef" * (upload_size // 16))
    # A raw `bytes` file field is encoded by httpx as a single chunk the size
    # of the whole file (`httpx._multipart.FileField.render_data`) — real
    # bytes over a socket never arrive that way, and testing against it would
    # measure the test client's own buffering, not the server's. A file-like
    # object forces httpx's real 64 KiB-chunked read loop instead, so what
    # reaches the ASGI app here is the same shape a real upload delivers.
    # Built before `rss_before` so each copy's allocation is a one-time setup
    # cost, not counted as growth caused by the upload itself.
    file_likes = [io.BytesIO(payload) for _ in range(n_uploads)]

    rss_before = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss

    upload_task = asyncio.gather(
        *[
            _upload(client, auth_headers, content=file_likes[i], content_type="image/jpeg")
            for i in range(n_uploads)
        ]
    )
    await asyncio.sleep(0.02)  # give the uploads a head start before the small request races them

    send_started = time.monotonic()
    sent = await _send(client, auth_headers, text="hello while uploads are in flight")
    assert sent.status_code == 201

    sse_chunk = await asyncio.wait_for(sse_task, timeout=2.0)
    assert "message_created" in sse_chunk
    poll_response = await asyncio.wait_for(poll_task, timeout=2.0)
    send_elapsed = time.monotonic() - send_started

    # The proof that matters: the small send/SSE/long-poll round trip finished
    # while the big uploads were *still running* — the loop had to interleave
    # them, which a blocking upload path cannot do.
    assert not upload_task.done(), (
        "the send+SSE+poll cycle only finished after the uploads did — "
        "the upload path is blocking the loop instead of streaming"
    )
    assert send_elapsed < 1.0

    updates = poll_response.json()
    assert len(updates) == 1
    assert updates[0]["message"]["text"] == "hello while uploads are in flight"

    results = await asyncio.wait_for(upload_task, timeout=10.0)
    for r in results:
        assert r.status_code == 201, r.text
        assert r.json()["size"] == len(payload)

    rss_after = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    total_uploaded_kb = (upload_size * n_uploads) / 1024
    growth_kb = rss_after - rss_before
    assert growth_kb < total_uploaded_kb / 4, (
        f"RSS grew {growth_kb} KiB uploading {total_uploaded_kb} KiB total — "
        "looks like the upload is tracked in memory, not streamed to disk"
    )

    await agen.aclose()
