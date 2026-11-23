"""`/v1/messages`: the send (composition, idempotency, the block taxonomy's
structural rules) and the history (cursor pagination, both directions)."""

from __future__ import annotations

import json

import httpx
import pytest
from argon2 import PasswordHasher
from pydantic import ValidationError

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.messages.db import MAX_PAGE_LIMIT, get_page, insert_message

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


async def test_send_enqueues_a_bot_update_for_the_agent(client, auth_headers, db_path):
    """The send and the agent's copy of it commit together: one new message,
    one `bot_updates` row pointing at it. (What the agent then does with the
    queue is test_bot_updates.py.)"""
    mid = (await _send(client, auth_headers, text="for the agent")).json()["id"]
    conn = db.connect(db_path)
    rows = conn.execute("SELECT type, payload FROM bot_updates").fetchall()
    conn.close()
    assert len(rows) == 1
    assert rows[0]["type"] == "message"
    assert json.loads(rows[0]["payload"])["message"]["id"] == mid


async def test_send_with_only_blocks_is_accepted(client, auth_headers):
    r = await _send(
        client,
        auth_headers,
        blocks=[
            {
                "kind": "buttons",
                "summary": "Yes or no?",
                "payload": {"options": [{"action_id": "yes", "label": "Yes"}]},
            }
        ],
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
    r = await _send(client, auth_headers, blocks=[{"kind": "crad", "payload": {"title": "typo"}}])
    assert r.status_code == 422


async def test_confirmation_with_an_unrecognised_field_is_a_422(client, auth_headers):
    """`confirmation` carries its own prose now (`title`, `body`), but the
    payload is still `extra="forbid"` — a field beyond that declared set is
    an unrecognised field, not a value the model silently accepts. The
    payload is otherwise valid and complete, so the 422 can only be coming
    from the stray field."""
    r = await _send(
        client,
        auth_headers,
        blocks=[
            {
                "kind": "confirmation",
                "summary": "Delete this?",
                "payload": {
                    "callback_id": "del_1",
                    "body": "Delete this?",
                    "prompt": "Delete this?",
                },
            }
        ],
    )
    assert r.status_code == 422


async def test_buttons_with_a_prose_field_is_a_422(client, auth_headers):
    r = await _send(
        client,
        auth_headers,
        blocks=[
            {
                "kind": "buttons",
                "summary": "Pick one",
                "payload": {
                    "prompt": "Pick one",
                    "options": [{"action_id": "a", "label": "A"}],
                },
            }
        ],
    )
    assert r.status_code == 422


async def test_card_keeps_its_own_prose(client, auth_headers):
    """The asymmetry cuts one way: card and form keep their content."""
    r = await _send(
        client,
        auth_headers,
        blocks=[
            {
                "kind": "card",
                "summary": "Workout",
                "payload": {"title": "Workout", "body": "3x5 squat"},
            }
        ],
    )
    assert r.status_code == 201
    assert r.json()["blocks"][0]["payload"]["body"] == "3x5 squat"


# ---------------------------------------------------------------- required `summary`/`body`


async def test_confirmation_without_summary_is_a_422(client, auth_headers):
    """`summary` lives on the base envelope and is required on every kind —
    this is the point of putting it there rather than on one payload."""
    r = await _send(
        client,
        auth_headers,
        blocks=[{"kind": "confirmation", "payload": {"callback_id": "c1", "body": "Delete this?"}}],
    )
    assert r.status_code == 422


async def test_card_without_summary_is_a_422(client, auth_headers):
    """A second kind pinning the same base-level rule as the confirmation
    above, so `summary`'s requiredness is proven structural, not confirmation-
    specific."""
    r = await _send(
        client,
        auth_headers,
        blocks=[{"kind": "card", "payload": {"title": "Workout", "body": "3x5 squat"}}],
    )
    assert r.status_code == 422


async def test_confirmation_without_body_is_a_422(client, auth_headers):
    """`body` carries the question and is required, unlike `title`, which is
    genuinely optional."""
    r = await _send(
        client,
        auth_headers,
        blocks=[
            {"kind": "confirmation", "summary": "Delete this?", "payload": {"callback_id": "c1"}}
        ],
    )
    assert r.status_code == 422


# ---------------------------------------------------------------- at most one interactive block


async def test_two_interactive_blocks_is_a_422(client, auth_headers):
    """Every kind is interactive (architecture §5) — two different kinds
    together are still refused, not just two of the same kind."""
    r = await _send(
        client,
        auth_headers,
        blocks=[
            {
                "kind": "buttons",
                "summary": "Yes or no?",
                "payload": {"options": [{"action_id": "yes", "label": "Yes"}]},
            },
            {
                "kind": "confirmation",
                "summary": "Delete this?",
                "payload": {"callback_id": "c1", "body": "Delete this?"},
            },
        ],
    )
    assert r.status_code == 422


# ---------------------------------------------------------------- strictness at the model


def test_the_model_refuses_an_unrecognised_kind():
    """The strictness the hub is built on, asserted at the model rather than
    only through a route: an unfamiliar kind cannot be constructed, so it can
    never reach storage and no reader downstream has to cope with one."""
    from jarvis_app_backend.messages.models import SendMessageRequest

    with pytest.raises(ValidationError):
        SendMessageRequest(
            client_msg_id="11111111-1111-4111-8111-111111111111",
            client_ts="2026-07-15T12:00:00+00:00",
            blocks=[{"kind": "some_future_kind", "payload": {"anything": "goes"}}],
        )


def test_the_model_refuses_an_unrecognised_field_inside_a_known_kind():
    """The other half, and the reason `payload` is a tagged union rather than
    an open bag: an unrecognised field *inside* a recognised kind is caught
    here too, not carried to the phone to fail at render time.

    The payload is otherwise **valid and complete** on purpose. Given a
    misspelled `callback_id` alone, this would pass whether the payload
    forbade extras or ignored them — the required field would simply be
    missing — and would then be pinning the wrong rule under this name.
    """
    from jarvis_app_backend.messages.models import SendMessageRequest

    with pytest.raises(ValidationError):
        SendMessageRequest(
            client_msg_id="11111111-1111-4111-8111-111111111111",
            client_ts="2026-07-15T12:00:00+00:00",
            blocks=[
                {
                    "kind": "confirmation",
                    "summary": "Delete?",
                    "payload": {"callback_id": "c1", "body": "Delete?", "prompt": "Delete?"},
                }
            ],
        )


def test_the_model_refuses_two_blocks_of_the_same_kind():
    """Two `buttons` blocks are refused too — the rule counts blocks, not
    distinct kinds."""
    from jarvis_app_backend.messages.models import SendMessageRequest

    one_buttons_block = {
        "kind": "buttons",
        "summary": "Yes or no?",
        "payload": {"options": [{"action_id": "yes", "label": "Yes"}]},
    }
    with pytest.raises(ValidationError):
        SendMessageRequest(
            client_msg_id="11111111-1111-4111-8111-111111111111",
            client_ts="2026-07-15T12:00:00+00:00",
            blocks=[one_buttons_block, one_buttons_block],
        )


def test_a_confirmation_state_outside_its_vocabulary_is_refused():
    """`state` is wide on the envelope so generic code can read it, and narrow
    on the kinds that have a vocabulary. This is the narrowing: the schema
    itself refuses a nonsense outcome, with no validator switching on `kind`."""
    from jarvis_app_backend.messages.models import ConfirmationBlock

    with pytest.raises(ValidationError):
        ConfirmationBlock(state="maybe", summary="s", payload={"callback_id": "c1", "body": "b"})

    assert (
        ConfirmationBlock(
            state="confirmed", summary="s", payload={"callback_id": "c1", "body": "b"}
        ).state
        == "confirmed"
    )


def test_state_is_readable_off_the_envelope_without_knowing_the_kind():
    """What the shared envelope buys: one resolved-or-not test that holds for
    every kind, which is what lets the action path re-validate without a
    per-kind branch."""
    from jarvis_app_backend.messages.models import BlockBase, ButtonsBlock, ConfirmationBlock

    live: list[BlockBase] = [
        ConfirmationBlock(summary="s", payload={"callback_id": "c1", "body": "b"}),
        ButtonsBlock(summary="s", payload={"options": [{"action_id": "a", "label": "A"}]}),
    ]
    assert [b.state is None for b in live] == [True, True]

    resolved: list[BlockBase] = [
        ConfirmationBlock(
            state="cancelled", summary="s", payload={"callback_id": "c1", "body": "b"}
        ),
        ButtonsBlock(
            state="a", summary="s", payload={"options": [{"action_id": "a", "label": "A"}]}
        ),
    ]
    assert all(b.state is not None for b in resolved)


# ---------------------------------------------------------------- history: get_page (direct)


def _seed(conn, n: int) -> list[int]:
    """Insert `n` rows directly, bypassing HTTP — the has_more/limit tests
    need row counts an argon2 login per message would make slow."""
    return [
        insert_message(
            conn,
            client_msg_id=None,
            role="user",
            text=f"msg {i}",
            blocks=None,
            meta={"source": "user"},
            client_ts=None,
        )["id"]
        for i in range(n)
    ]


def test_get_page_empty_history_returns_no_rows_and_no_more(db_path):
    conn = db.connect(db_path)
    rows, has_more = get_page(conn)
    assert rows == []
    assert has_more is False


def test_get_page_no_cursor_returns_the_newest_page_oldest_first(db_path):
    conn = db.connect(db_path)
    ids = _seed(conn, 3)
    rows, has_more = get_page(conn, limit=3)
    assert [r["id"] for r in rows] == ids
    assert has_more is False


def test_get_page_no_cursor_has_more_true_when_older_rows_exist(db_path):
    conn = db.connect(db_path)
    ids = _seed(conn, 5)
    rows, has_more = get_page(conn, limit=3)
    assert [r["id"] for r in rows] == ids[-3:]
    assert has_more is True


def test_get_page_since_id_pages_forward_in_order(db_path):
    conn = db.connect(db_path)
    ids = _seed(conn, 5)
    rows, has_more = get_page(conn, since_id=ids[1], limit=10)
    assert [r["id"] for r in rows] == ids[2:]
    assert has_more is False


def test_get_page_since_id_has_more_means_more_newer_history_above(db_path):
    """For `since_id`, `has_more` says the caller is still behind — there is
    newer history above them — not that there is more below them."""
    conn = db.connect(db_path)
    ids = _seed(conn, 5)
    rows, has_more = get_page(conn, since_id=ids[0], limit=2)
    assert [r["id"] for r in rows] == ids[1:3]
    assert has_more is True  # ids[3], ids[4] are still ahead


def test_get_page_since_id_has_more_false_once_caught_up(db_path):
    conn = db.connect(db_path)
    ids = _seed(conn, 3)
    rows, has_more = get_page(conn, since_id=ids[0], limit=10)
    assert [r["id"] for r in rows] == ids[1:]
    assert has_more is False


def test_get_page_before_id_pages_backward_in_order(db_path):
    conn = db.connect(db_path)
    ids = _seed(conn, 5)
    rows, has_more = get_page(conn, before_id=ids[-1], limit=10)
    assert [r["id"] for r in rows] == ids[:-1]
    assert has_more is False


def test_get_page_before_id_has_more_true_when_older_rows_remain(db_path):
    conn = db.connect(db_path)
    ids = _seed(conn, 5)
    rows, has_more = get_page(conn, before_id=ids[-1], limit=2)
    assert [r["id"] for r in rows] == ids[2:4]
    assert has_more is True  # ids[0], ids[1] are still older


def test_get_page_before_id_has_more_false_at_the_oldest_row(db_path):
    conn = db.connect(db_path)
    ids = _seed(conn, 3)
    rows, has_more = get_page(conn, before_id=ids[1], limit=10)
    assert [r["id"] for r in rows] == ids[:1]
    assert has_more is False


def test_get_page_limit_is_honoured(db_path):
    conn = db.connect(db_path)
    _seed(conn, 10)
    rows, has_more = get_page(conn, limit=4)
    assert len(rows) == 4
    assert has_more is True


def test_get_page_limit_is_capped_at_the_max(db_path):
    conn = db.connect(db_path)
    _seed(conn, MAX_PAGE_LIMIT + 5)
    rows, has_more = get_page(conn, limit=MAX_PAGE_LIMIT + 100)
    assert len(rows) == MAX_PAGE_LIMIT
    assert has_more is True


# ---------------------------------------------------------------- GET /v1/messages (route)


async def test_get_messages_requires_a_device_token(client):
    r = await client.get("/v1/messages")
    assert r.status_code == 401


async def test_get_messages_empty_history_returns_an_empty_page(client, auth_headers):
    r = await client.get("/v1/messages", headers=auth_headers)
    assert r.status_code == 200
    assert r.json() == {"items": [], "has_more": False}


async def test_get_messages_since_id_and_before_id_together_is_422(client, auth_headers):
    r = await client.get(
        "/v1/messages", params={"since_id": 1, "before_id": 2}, headers=auth_headers
    )
    assert r.status_code == 422


async def test_get_messages_a_non_integer_cursor_is_a_422(client, auth_headers):
    r = await client.get("/v1/messages", params={"since_id": "not-an-int"}, headers=auth_headers)
    assert r.status_code == 422


async def test_get_messages_a_limit_below_one_is_a_422(client, auth_headers):
    r = await client.get("/v1/messages", params={"limit": 0}, headers=auth_headers)
    assert r.status_code == 422


async def test_get_messages_an_oversized_limit_is_clamped_not_refused(client, auth_headers):
    """A caller asking for far more than the cap gets the cap's worth, not an
    error — the bound is the hub's protection, not a rule the caller broke."""
    for i in range(3):
        await _send(
            client,
            auth_headers,
            client_msg_id=f"44444444-1111-4111-8111-11111111111{i}",
            text=f"m{i}",
        )
    r = await client.get("/v1/messages", params={"limit": 999999}, headers=auth_headers)
    assert r.status_code == 200
    assert len(r.json()["items"]) == 3


async def test_get_messages_no_cursor_returns_the_newest_page(client, auth_headers):
    for i in range(3):
        await _send(
            client,
            auth_headers,
            client_msg_id=f"33333333-1111-4111-8111-11111111111{i}",
            text=f"msg {i}",
        )
    r = await client.get("/v1/messages", headers=auth_headers)
    body = r.json()
    assert [m["text"] for m in body["items"]] == ["msg 0", "msg 1", "msg 2"]
    assert body["has_more"] is False


async def test_get_messages_pages_forward_with_since_id(client, auth_headers):
    ids = []
    for i in range(3):
        r = await _send(
            client,
            auth_headers,
            client_msg_id=f"11111111-1111-4111-8111-11111111111{i}",
            text=f"msg {i}",
        )
        ids.append(r.json()["id"])

    r = await client.get("/v1/messages", params={"since_id": ids[0]}, headers=auth_headers)
    body = r.json()
    assert [m["id"] for m in body["items"]] == ids[1:]
    assert body["has_more"] is False


async def test_get_messages_pages_backward_with_before_id(client, auth_headers):
    ids = []
    for i in range(3):
        r = await _send(
            client,
            auth_headers,
            client_msg_id=f"22222222-1111-4111-8111-11111111111{i}",
            text=f"msg {i}",
        )
        ids.append(r.json()["id"])

    r = await client.get("/v1/messages", params={"before_id": ids[-1]}, headers=auth_headers)
    body = r.json()
    assert [m["id"] for m in body["items"]] == ids[:-1]
    assert body["has_more"] is False


# ---------------------------------------------------------------- the form taxonomy

FORM_ROWS = [
    {
        "label": "Bench press",
        "fields": [
            {"field_id": "bench_reps", "type": "number", "unit": "reps", "default": 8},
            {"field_id": "bench_weight", "type": "number", "unit": "kg", "default": 60},
        ],
    },
    {
        "label": "Core finisher",
        "fields": [{"field_id": "core", "type": "text", "default": "plank 3x45s"}],
    },
]


def _form(**payload_overrides):
    payload = {
        "callback_id": "w1",
        "title": "Push day",
        "subtitle": "4 exercises",
        "submit_label": "Log workout",
        "rows": FORM_ROWS,
    }
    payload.update(payload_overrides)
    return {"kind": "form", "summary": "Push day - 4 exercises to log", "payload": payload}


async def test_a_form_with_rows_round_trips(client, auth_headers):
    r = await _send(client, auth_headers, blocks=[_form()])
    assert r.status_code == 201
    block = r.json()["blocks"][0]
    assert block["kind"] == "form"
    assert block["state"] is None
    assert [row["label"] for row in block["payload"]["rows"]] == ["Bench press", "Core finisher"]
    assert block["payload"]["rows"][0]["fields"][0]["unit"] == "reps"


async def test_a_default_disagreeing_with_its_field_type_is_a_422(client, auth_headers):
    """Not caught by a check — no member of the field union accepts it. The tag
    picks the model and the model fixes what `default` may hold, so this shape
    cannot be expressed rather than being noticed."""
    rows = [
        {
            "label": "Bench press",
            "fields": [{"field_id": "w", "type": "number", "default": "sixty"}],
        }
    ]
    r = await _send(client, auth_headers, blocks=[_form(rows=rows)])
    assert r.status_code == 422


async def test_a_text_field_accepts_the_default_a_number_field_refuses(client, auth_headers):
    """The mirror of the test above, so it pins the union rather than a blanket
    refusal of strings: the same value is fine once the tag says `text`."""
    rows = [
        {
            "label": "Core finisher",
            "fields": [{"field_id": "c", "type": "text", "default": "sixty"}],
        }
    ]
    r = await _send(client, auth_headers, blocks=[_form(rows=rows)])
    assert r.status_code == 201


async def test_an_unknown_field_type_is_a_422(client, auth_headers):
    """`select`/`toggle`/`date`/`time` are deliberately not in the vocabulary
    until something can draw them."""
    rows = [{"label": "When", "fields": [{"field_id": "d", "type": "date"}]}]
    r = await _send(client, auth_headers, blocks=[_form(rows=rows)])
    assert r.status_code == 422


async def test_a_multi_field_row_with_a_unit_less_field_is_a_422(client, auth_headers):
    """Two boxes on one row with nothing to tell them apart — identical on
    screen, and the row's label names neither of them."""
    rows = [
        {
            "label": "Warmup",
            "fields": [
                {"field_id": "a", "type": "number", "unit": "reps"},
                {"field_id": "b", "type": "number"},
            ],
        }
    ]
    r = await _send(client, auth_headers, blocks=[_form(rows=rows)])
    assert r.status_code == 422


async def test_a_single_field_row_needs_no_unit(client, auth_headers):
    """The rule is about siblings, not about fields — one box has nothing to be
    confused with, and the mock's own free-text row carries no unit."""
    rows = [{"label": "Core finisher", "fields": [{"field_id": "c", "type": "text"}]}]
    r = await _send(client, auth_headers, blocks=[_form(rows=rows)])
    assert r.status_code == 201


async def test_a_row_with_no_fields_is_a_422(client, auth_headers):
    r = await _send(client, auth_headers, blocks=[_form(rows=[{"label": "Nothing", "fields": []}])])
    assert r.status_code == 422


async def test_a_form_state_outside_its_own_vocabulary_is_a_422(client, auth_headers):
    """A form has nothing to decline, so `cancelled` is not one of its outcomes
    even though a confirmation's vocabulary has it."""
    block = _form()
    block["state"] = "cancelled"
    r = await _send(client, auth_headers, blocks=[block])
    assert r.status_code == 422


async def test_a_form_may_be_expired_or_logged(client, auth_headers):
    for state in ("logged", "expired"):
        block = _form()
        block["state"] = state
        r = await _send(client, auth_headers, blocks=[block])
        assert r.status_code == 201, state


async def test_a_form_carrying_the_old_fields_key_is_a_422(client, auth_headers):
    """`rows` replaced `fields` outright rather than joining it — nothing
    produced a form, so there was nothing to keep working."""
    r = await _send(
        client,
        auth_headers,
        blocks=[
            {
                "kind": "form",
                "summary": "s",
                "payload": {"callback_id": "w", "title": "t", "fields": []},
            }
        ],
    )
    assert r.status_code == 422


async def test_a_second_interactive_block_on_one_message_is_a_422(client, auth_headers):
    """The address for a tap is `{message_id, action_id}`, so two blocks on one
    message would leave "which block?" unanswerable."""
    r = await _send(client, auth_headers, blocks=[_form(), _form(callback_id="w2")])
    assert r.status_code == 422
