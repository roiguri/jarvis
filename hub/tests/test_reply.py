"""Quote-reply on the hub: `reply_to` on the send, the frozen `meta.reply_to`
snapshot it becomes, and the fold into the agent's copy of the text.

Pins: the snapshot's contents (text, markdown, photo, video, reply to a reply) ·
the snapshot rides every read path (send, page, SSE, idempotent replay) · an
unknown id is a 422 · a bot cannot set `reply_to` · a reply's queued update
carries the quote line ahead of the user's words while the stored text stays
theirs · a message that is not a reply is queued exactly as before.
"""

from __future__ import annotations

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.messages.models import ReplyQuote
from jarvis_app_backend.messages.quote import EXCERPT_MAX_CHARS, fold_reply, plain_excerpt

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


_COUNTER = iter(range(1, 10_000))


def _send(client, headers, **body):
    body.setdefault("client_msg_id", f"00000000-0000-4000-8000-{next(_COUNTER):012d}")
    body.setdefault("client_ts", "2026-07-15T12:00:00+00:00")
    return client.post("/v1/messages", json=body, headers=headers)


async def _bot_say(client, agent_headers, **body) -> dict:
    r = await client.post("/bot/v1/messages", json=body, headers=agent_headers)
    assert r.status_code == 201, r.text
    return r.json()


async def _bot_attachment(client, agent_headers, *, content_type, filename, **fields) -> dict:
    r = await client.post(
        "/bot/v1/attachments",
        headers=agent_headers,
        files={"file": (filename, b"\xff\xd8\xff bytes" * 20, content_type)},
        data={k: str(v) for k, v in fields.items()},
    )
    assert r.status_code in (200, 201), r.text
    return r.json()


async def _updates(client, agent_headers) -> list[dict]:
    r = await client.get("/bot/v1/updates", params={"timeout": 0}, headers=agent_headers)
    assert r.status_code == 200, r.text
    return r.json()


# ---------------------------------------------------------------- the snapshot


async def test_a_reply_carries_a_snapshot_of_a_text_message(client, auth_headers, agent_headers):
    original = await _bot_say(client, agent_headers, text="⏰ Dentist, 15:00")
    r = await _send(client, auth_headers, text="done, thanks", reply_to=original["id"])
    assert r.status_code == 201, r.text
    body = r.json()
    assert body["text"] == "done, thanks"
    assert body["meta"] == {
        "source": "user",
        "reply_to": {
            "id": original["id"],
            "role": "assistant",
            "excerpt": "⏰ Dentist, 15:00",
            "thumbnail": None,
        },
    }


async def test_a_message_that_is_not_a_reply_has_no_reply_to_key(client, auth_headers):
    r = await _send(client, auth_headers, text="hello")
    assert r.json()["meta"] == {"source": "user"}


async def test_the_excerpt_is_plain_text_and_capped(client, auth_headers, agent_headers):
    original = await _bot_say(
        client,
        agent_headers,
        text="## Plan\n\n- **bold** and [a link](https://x.example)\n" + "w " * 400,
    )
    r = await _send(client, auth_headers, text="ok", reply_to=original["id"])
    excerpt = r.json()["meta"]["reply_to"]["excerpt"]
    assert excerpt.startswith("Plan bold and a link ")
    assert "\n" not in excerpt and "**" not in excerpt and "](" not in excerpt
    assert len(excerpt) <= EXCERPT_MAX_CHARS and excerpt.endswith("…")


async def test_a_reply_to_your_own_message_is_quoted_as_the_user(client, auth_headers):
    first = (await _send(client, auth_headers, text="remind me at five")).json()
    r = await _send(client, auth_headers, text="actually six", reply_to=first["id"])
    assert r.json()["meta"]["reply_to"]["role"] == "user"
    assert r.json()["meta"]["reply_to"]["excerpt"] == "remind me at five"


async def test_a_reply_to_a_reply_quotes_only_that_replys_own_words(client, auth_headers):
    first = (await _send(client, auth_headers, text="one")).json()
    second = (await _send(client, auth_headers, text="two", reply_to=first["id"])).json()
    third = (await _send(client, auth_headers, text="three", reply_to=second["id"])).json()
    assert third["meta"]["reply_to"]["excerpt"] == "two"
    assert third["meta"]["reply_to"]["id"] == second["id"]


async def test_a_photo_is_quoted_with_its_thumbnail(client, auth_headers, agent_headers):
    photo = await _bot_attachment(
        client, agent_headers, content_type="image/jpeg", filename="p.jpg", blur_preview="AAAA"
    )
    original = await _bot_say(client, agent_headers, attachment_ids=[photo["id"]])
    r = await _send(client, auth_headers, text="nice", reply_to=original["id"])
    quote = r.json()["meta"]["reply_to"]
    assert quote["excerpt"] == "Photo"
    captioned = await _bot_say(
        client, agent_headers, text="the shelf", attachment_ids=[photo["id"]]
    )
    again = await _send(client, auth_headers, text="nice", reply_to=captioned["id"])
    assert again.json()["meta"]["reply_to"]["excerpt"] == "Photo · the shelf"
    assert quote["thumbnail"] == {
        "attachment_id": photo["id"],
        "kind": "image",
        "blur_preview": "AAAA",
    }


async def test_a_video_is_quoted_with_a_video_thumbnail(client, auth_headers, agent_headers):
    video = await _bot_attachment(
        client, agent_headers, content_type="video/mp4", filename="v.mp4", blur_preview="BBBB"
    )
    original = await _bot_say(
        client, agent_headers, text="watch this", attachment_ids=[video["id"]]
    )
    r = await _send(client, auth_headers, text="wow", reply_to=original["id"])
    quote = r.json()["meta"]["reply_to"]
    assert quote["excerpt"] == "Video · watch this"
    assert quote["thumbnail"]["kind"] == "video"
    assert quote["thumbnail"]["attachment_id"] == video["id"]


async def test_a_voice_note_has_a_label_and_no_thumbnail(client, auth_headers, agent_headers):
    audio = await _bot_attachment(
        client, agent_headers, content_type="audio/ogg", filename="n.ogg", duration_ms=1000
    )
    original = await _bot_say(client, agent_headers, attachment_ids=[audio["id"]])
    quote = (await _send(client, auth_headers, text="ok", reply_to=original["id"])).json()["meta"][
        "reply_to"
    ]
    assert quote["excerpt"] == "Voice note"
    assert quote["thumbnail"] is None


async def test_the_snapshot_is_frozen_not_looked_up_again(
    client, auth_headers, agent_headers, db_path
):
    original = await _bot_say(client, agent_headers, text="before")
    sent = (await _send(client, auth_headers, text="ok", reply_to=original["id"])).json()
    conn = db.connect(db_path)
    conn.execute("UPDATE messages SET text = 'after' WHERE id = ?", (original["id"],))
    conn.commit()
    conn.close()
    page = (await client.get("/v1/messages", headers=auth_headers)).json()["items"]
    stored = next(m for m in page if m["id"] == sent["id"])
    assert stored["meta"]["reply_to"]["excerpt"] == "before"


# ---------------------------------------------------------------- refusals


async def test_an_unknown_reply_target_is_a_422(client, auth_headers):
    r = await _send(client, auth_headers, text="hi", reply_to=99999)
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "validation_error"


async def test_a_bot_cannot_set_reply_to(client, agent_headers):
    r = await client.post(
        "/bot/v1/messages",
        json={
            "text": "x",
            "meta": {"source": "agent", "reply_to": {"id": 1, "role": "user", "excerpt": "x"}},
        },
        headers=agent_headers,
    )
    assert r.status_code == 422


# ---------------------------------------------------------------- every read path


async def test_the_snapshot_rides_page_sse_and_idempotent_replay(
    client, auth_headers, agent_headers, published
):
    original = await _bot_say(client, agent_headers, text="the original")
    published.clear()
    cid = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
    first = await _send(client, auth_headers, client_msg_id=cid, text="re", reply_to=original["id"])
    replay = await _send(
        client, auth_headers, client_msg_id=cid, text="re", reply_to=original["id"]
    )
    quote = first.json()["meta"]["reply_to"]
    assert replay.json()["meta"]["reply_to"] == quote

    assert [e["type"] for e in published] == ["message_created"]
    assert published[0]["data"]["meta"]["reply_to"] == quote

    page = (await client.get("/v1/messages", headers=auth_headers)).json()["items"]
    assert next(m for m in page if m["id"] == first.json()["id"])["meta"]["reply_to"] == quote


# ---------------------------------------------------------------- the agent's copy


async def test_a_replys_update_is_folded_while_the_stored_text_is_not(
    client, auth_headers, agent_headers, db_path
):
    original = await _bot_say(client, agent_headers, text="⏰ Dentist, 15:00")
    conn = db.connect(db_path)
    conn.execute(
        "UPDATE messages SET created_at = '2026-10-18T11:02:41+00:00' WHERE id = ?",
        (original["id"],),
    )
    conn.commit()
    conn.close()

    sent = (await _send(client, auth_headers, text="done, thanks", reply_to=original["id"])).json()
    assert sent["text"] == "done, thanks"

    updates = await _updates(client, agent_headers)
    assert len(updates) == 1
    message = updates[0]["message"]
    assert (
        message["text"]
        == '[In reply to Jarvis (2026-10-18T11:02Z): "⏰ Dentist, 15:00"]\ndone, thanks'
    )
    assert message["id"] == sent["id"]

    page = (await client.get("/v1/messages", headers=auth_headers)).json()["items"]
    assert next(m for m in page if m["id"] == sent["id"])["text"] == "done, thanks"


async def test_a_reply_to_the_users_own_message_folds_as_you(client, auth_headers, agent_headers):
    first = (await _send(client, auth_headers, text="remind me at five")).json()
    await _updates(client, agent_headers)
    await _send(client, auth_headers, text="six", reply_to=first["id"])
    updates = await _updates(client, agent_headers)
    texts = [u["message"]["text"] for u in updates]
    assert texts[-1].startswith("[In reply to You (")
    assert texts[-1].endswith('"remind me at five"]\nsix')


async def test_a_non_replys_update_is_unchanged(client, auth_headers, agent_headers):
    sent = (await _send(client, auth_headers, text="hello jarvis")).json()
    updates = await _updates(client, agent_headers)
    assert updates[0]["message"] == sent


# ---------------------------------------------------------------- units


def test_fold_without_words_is_the_line_alone():
    quote = ReplyQuote(id=1, role="assistant", excerpt="x")
    assert (
        fold_reply(None, quote, "2026-10-18T11:02:41+00:00")
        == '[In reply to Jarvis (2026-10-18T11:02Z): "x"]'
    )


def test_fold_converts_an_offset_time_to_utc():
    quote = ReplyQuote(id=1, role="user", excerpt="x")
    assert fold_reply("y", quote, "2026-10-18T13:02:00+02:00").startswith(
        "[In reply to You (2026-10-18T11:02Z)"
    )


@pytest.mark.parametrize(
    ("markdown", "plain"),
    [
        ("**bold** and *italic*", "bold and italic"),
        ("snake_case_name stays", "snake_case_name stays"),
        ("```py\nprint(1)\n```", "print(1)"),
        ("> quoted\n> lines", "quoted lines"),
        ("![alt](http://x) text", "alt text"),
        ("1. one\n2. two", "one two"),
    ],
)
def test_plain_excerpt(markdown, plain):
    assert plain_excerpt(markdown) == plain
