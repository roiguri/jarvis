"""`GET /v1/search` — the endpoint over the FTS index.

The index's own behaviour is pinned in `test_search_index.py`; what is asserted
here is the wire: authentication, the shapes a caller can ask for, and the one
input that is rejected rather than answered.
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


async def _seed(client, headers, texts: list[str]) -> list[int]:
    ids = []
    for n, text in enumerate(texts):
        r = await client.post(
            "/v1/messages",
            json={
                "text": text,
                "client_msg_id": f"1111111{n}-1111-4111-8111-111111111111",
                "client_ts": "2026-07-15T12:00:00+00:00",
            },
            headers=headers,
        )
        assert r.status_code == 201, r.text
        ids.append(r.json()["id"])
    return ids


# ---------------------------------------------------------------- the wire


async def test_search_requires_a_device_token(client):
    r = await client.get("/v1/search", params={"q": "lisbon"})
    assert r.status_code == 401


async def test_a_word_finds_the_message_that_holds_it(client, auth_headers):
    ids = await _seed(client, auth_headers, ["book the lisbon flights", "unrelated"])
    r = await client.get("/v1/search", params={"q": "lisbon"}, headers=auth_headers)
    assert r.status_code == 200
    body = r.json()
    assert [m["id"] for m in body["items"]] == [ids[0]]
    assert body["has_more"] is False


async def test_results_come_back_newest_first(client, auth_headers):
    ids = await _seed(client, auth_headers, ["flights out", "flights back"])
    r = await client.get("/v1/search", params={"q": "flights"}, headers=auth_headers)
    assert [m["id"] for m in r.json()["items"]] == list(reversed(ids))


async def test_a_result_is_a_whole_message_envelope(client, auth_headers):
    await _seed(client, auth_headers, ["book the lisbon flights"])
    item = (await client.get("/v1/search", params={"q": "lisbon"}, headers=auth_headers)).json()[
        "items"
    ][0]
    # The same shape history serves, so a hit needs no second fetch to render.
    assert item["role"] == "user"
    assert item["text"] == "book the lisbon flights"
    assert item["meta"] == {"source": "user"}
    assert "created_at" in item and "client_msg_id" in item


async def test_no_match_is_an_empty_page_not_an_error(client, auth_headers):
    await _seed(client, auth_headers, ["book the lisbon flights"])
    r = await client.get("/v1/search", params={"q": "reykjavik"}, headers=auth_headers)
    assert r.status_code == 200
    assert r.json() == {"items": [], "has_more": False}


# ---------------------------------------------------------------- paging


async def test_limit_and_offset_page_with_an_honest_has_more(client, auth_headers):
    ids = await _seed(client, auth_headers, [f"flights option {n}" for n in range(5)])
    newest_first = list(reversed(ids))

    first = await client.get(
        "/v1/search", params={"q": "flights", "limit": 2}, headers=auth_headers
    )
    assert [m["id"] for m in first.json()["items"]] == newest_first[:2]
    assert first.json()["has_more"] is True

    last = await client.get(
        "/v1/search", params={"q": "flights", "limit": 2, "offset": 4}, headers=auth_headers
    )
    assert [m["id"] for m in last.json()["items"]] == newest_first[4:]
    assert last.json()["has_more"] is False


async def test_an_offset_past_the_end_is_an_empty_page(client, auth_headers):
    await _seed(client, auth_headers, ["flights"])
    r = await client.get("/v1/search", params={"q": "flights", "offset": 500}, headers=auth_headers)
    assert r.status_code == 200
    assert r.json() == {"items": [], "has_more": False}


@pytest.mark.parametrize("params", [{"limit": 0}, {"limit": -1}, {"offset": -1}])
async def test_a_nonsense_page_window_is_refused(client, auth_headers, params):
    r = await client.get("/v1/search", params={"q": "flights", **params}, headers=auth_headers)
    assert r.status_code == 422


# ---------------------------------------------------------------- the term


@pytest.mark.parametrize("params", [{}, {"q": ""}])
async def test_a_missing_or_empty_term_is_refused(client, auth_headers, params):
    r = await client.get("/v1/search", params=params, headers=auth_headers)
    assert r.status_code == 422


@pytest.mark.parametrize(
    "term",
    ["(", "-", "*", "AND", "foo AND", '"', "NEAR(", "%00", "\x00", "a\x00b", "   ", "🙂"],
)
async def test_a_term_that_cannot_search_answers_rather_than_500s(client, auth_headers, term):
    """A term carrying no searchable word is a search that found nothing, not a
    malformed request — only a *missing* term is refused. `%00` matters
    because that is all a URL needs to carry a NUL, which FTS5 reads as the
    end of the string."""
    await _seed(client, auth_headers, ["book the lisbon flights"])
    r = await client.get("/v1/search", params={"q": term}, headers=auth_headers)
    assert r.status_code == 200, f"{term!r} gave {r.status_code}: {r.text}"
    assert r.json()["has_more"] is False


async def test_a_half_typed_word_still_finds_its_message(client, auth_headers):
    ids = await _seed(client, auth_headers, ["book the lisbon flights"])
    for partial in ["l", "lis", "lisb"]:
        r = await client.get("/v1/search", params={"q": partial}, headers=auth_headers)
        assert [m["id"] for m in r.json()["items"]] == [ids[0]], partial


async def test_the_term_matches_a_block_summary_too(client, auth_headers, db_path):
    """A message whose words live in its block rather than its text."""
    conn = db.connect(db_path)
    try:
        conn.execute(
            "INSERT INTO messages (role, text, blocks, meta, created_at, updated_at) "
            "VALUES ('assistant', NULL, ?, ?, '2026-07-15T12:00:00+00:00', "
            "'2026-07-15T12:00:00+00:00')",
            (
                '[{"kind": "confirmation", "summary": "Deadlift 5x5 logged", '
                '"state": null, "payload": {"callback_id": "c1", "body": "Confirm?"}}]',
                '{"source": "agent"}',
            ),
        )
        conn.commit()
    finally:
        conn.close()

    r = await client.get("/v1/search", params={"q": "deadlift"}, headers=auth_headers)
    assert r.status_code == 200
    assert len(r.json()["items"]) == 1
