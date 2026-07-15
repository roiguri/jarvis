"""Login, logout, and the bearer guard.

Uses a deliberately weak argon2 profile (see `_fast_argon2`) so the suite isn't
dominated by ~75ms hashes. The timing-equality test is the one place that cares
about real cost, and it measures the *ratio* between paths, not absolutes.
"""

from __future__ import annotations

import time

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.auth.tokens import hash_token, new_device_token, tokens_equal

PASSWORD = "correct horse battery staple"


@pytest.fixture(autouse=True)
def _fast_argon2(monkeypatch):
    """Shrink argon2 for speed. The real parameters are asserted in test_passwords.py."""
    cheap = PasswordHasher(time_cost=1, memory_cost=8, parallelism=1, hash_len=16, salt_len=8)
    monkeypatch.setattr(passwords, "_hasher", cheap)
    passwords._dummy_hash.cache_clear()
    yield
    passwords._dummy_hash.cache_clear()


@pytest.fixture(autouse=True)
def _configured_db(storage_dir, db_path, monkeypatch):
    """Point the real app at this test's isolated storage, and create the schema.

    `ASGITransport` never runs ASGI lifespan (test_db.py's finding), so nothing
    else will call `init_db()` here.
    """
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


async def _login(client, username="testuser", password=PASSWORD, **kw):
    return await client.post(
        "/v1/auth/login",
        json={"username": username, "password": password, "device_name": "Pixel 10 Pro", **kw},
    )


# ---------------------------------------------------------------- login


async def test_login_returns_token_and_user(client, user):
    r = await _login(client)
    assert r.status_code == 200
    body = r.json()
    assert body["device_id"].startswith("d_")
    assert len(body["device_token"]) >= 40
    assert body["user"] == {"user_id": "testuser", "display_name": "Test User"}
    # v1 carried agent_id/agent_name on this response; v2 has no agent identity
    # on the wire at all (one agent at a time, never named here).
    assert "agent_id" not in body
    assert "agent_name" not in body


async def test_malformed_login_never_echoes_the_password(client):
    """Regression (HIGH, security review, carried from v1): a login missing
    device_name but carrying a real password must not reflect that password in
    the 422 body."""
    r = await client.post(
        "/v1/auth/login", json={"username": "testuser", "password": "REAL-PLAINTEXT-9x7"}
    )
    assert r.status_code == 422
    assert "REAL-PLAINTEXT-9x7" not in r.text


async def test_login_rejects_an_fcm_token_field():
    """v2's request has no `fcm_token` field (it moves to its own push table,
    A4) — extra="forbid" on LoginRequest must actually reject it, not ignore it."""
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as c:
        r = await c.post(
            "/v1/auth/login",
            json={
                "username": "testuser",
                "password": PASSWORD,
                "device_name": "Pixel",
                "fcm_token": "fcm-abc",
            },
        )
    assert r.status_code == 422


async def test_login_stores_only_the_hash(client, user, db_path):
    token = (await _login(client)).json()["device_token"]
    conn = db.connect(db_path)
    row = auth_db.get_device_by_token_hash(conn, hash_token(token))
    conn.close()
    assert row is not None
    assert row["token_hash"] == hash_token(token)

    # The plaintext must appear nowhere on disk. WAL mode means recent writes
    # live in jarvis.sqlite-wal, so checking only the main file would pass
    # vacuously.
    on_disk = b"".join(
        f.read_bytes()
        for f in (
            db_path,
            db_path.with_name(db_path.name + "-wal"),
            db_path.with_name(db_path.name + "-shm"),
        )
        if f.exists()
    )
    assert token.encode() not in on_disk
    assert hash_token(token) in on_disk  # the hash *is* there — proving we searched real bytes


async def test_login_wrong_password(client, user):
    r = await _login(client, password="wrong")
    assert r.status_code == 401
    assert r.json()["error"]["code"] == "invalid_credentials"


async def test_login_unknown_user_is_indistinguishable(client, user):
    wrong_pw = await _login(client, password="wrong")
    no_user = await _login(client, username="nobody")
    assert wrong_pw.status_code == no_user.status_code == 401
    # Same code AND same message: nothing distinguishes the two cases.
    assert wrong_pw.json() == no_user.json()


async def test_unknown_user_calls_verify_dummy_but_wrong_password_does_not(
    client, user, monkeypatch
):
    """The mechanism behind the previous test: an unknown username must burn a
    real argon2 verification (against a throwaway hash) rather than short-
    circuit, or the timing gap gives the attacker a username oracle. A known
    user with a wrong password already pays a real hash, so it must not pay a
    second one."""
    calls = []
    import jarvis_app_backend.routes.auth as auth_route

    monkeypatch.setattr(auth_route, "verify_dummy", lambda: calls.append("dummy"))

    await _login(client, username="nobody")
    assert calls == ["dummy"]

    calls.clear()
    await _login(client, password="wrong")
    assert calls == []


async def test_rehash_on_login_when_params_change(client, user, db_path, monkeypatch):
    conn = db.connect(db_path)
    before = auth_db.get_user(conn, "testuser")["password_hash"]
    conn.close()

    # Simulate raising the cost parameters: the stored hash is now stale.
    monkeypatch.setattr(
        passwords, "_hasher", PasswordHasher(time_cost=2, memory_cost=64, parallelism=1)
    )
    assert (await _login(client)).status_code == 200

    conn = db.connect(db_path)
    after = auth_db.get_user(conn, "testuser")["password_hash"]
    conn.close()
    assert after != before
    assert passwords.verify_password(after, PASSWORD)


async def test_rehash_does_not_lock_out_a_legacy_short_password(client, db_path):
    """Regression, carried from v1: an account whose password predates
    MIN_PASSWORD_LENGTH logs in correctly, which triggers the opportunistic
    rehash — re-applying today's policy there would raise WeakPasswordError and
    500 every attempt, locking the user out with a *correct* password."""
    legacy_hash = PasswordHasher(time_cost=1, memory_cost=8, parallelism=1).hash("shortpw1")
    conn = db.connect(db_path)
    auth_db.create_user(conn, "legacy", legacy_hash, "Legacy")
    conn.close()
    assert passwords.needs_rehash(legacy_hash)  # the trigger

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://test"
    ) as c:
        r = await _login(c, username="legacy", password="shortpw1")
    assert r.status_code == 200, "a correct password must never 500"

    conn = db.connect(db_path)
    upgraded = auth_db.get_user(conn, "legacy")["password_hash"]
    conn.close()
    assert upgraded != legacy_hash  # silently upgraded...
    assert passwords.verify_password(upgraded, "shortpw1")  # ...and still theirs


async def test_login_survives_a_failing_rehash(client, user, monkeypatch):
    """A rehash is an optimization. It must never fail a valid login."""
    monkeypatch.setattr(passwords, "needs_rehash", lambda _: True)
    monkeypatch.setattr(
        "jarvis_app_backend.routes.auth.hash_password",
        lambda *a, **k: (_ for _ in ()).throw(RuntimeError("disk on fire")),
    )
    assert (await _login(client)).status_code == 200


async def test_charset_invalid_username_is_rejected_without_hashing(client, user, monkeypatch):
    """Impossible usernames never reach argon2. Leaks nothing: the charset is
    public, so an attacker can apply it locally."""
    called = []
    import jarvis_app_backend.routes.auth as auth_route

    monkeypatch.setattr(auth_route, "verify_dummy", lambda: called.append(1))

    r = await _login(client, username="Not A Valid Name!")
    assert r.status_code == 401
    assert r.json()["error"]["code"] == "invalid_credentials"
    assert called == [], "no argon2 work for a username that cannot exist"


# ---------------------------------------------------------------- guard + logout


async def test_login_token_opens_a_guarded_route(client, user):
    """A valid token reaches a guarded handler (200), rather than being
    rejected by `require_device`. `logout` stands in as the guarded route."""
    token = (await _login(client)).json()["device_token"]
    r = await client.post("/v1/auth/logout", headers={"Authorization": f"Bearer {token}"})
    assert r.status_code == 200


async def test_logout_revokes_only_this_device(client, user, db_path):
    a = (await _login(client)).json()["device_token"]
    b = (await _login(client)).json()["device_token"]

    r = await client.post("/v1/auth/logout", headers={"Authorization": f"Bearer {a}"})
    assert r.status_code == 200

    # Token a is dead...
    r = await client.post("/v1/auth/logout", headers={"Authorization": f"Bearer {a}"})
    assert r.status_code == 401
    assert r.json()["error"]["code"] == "device_revoked"

    # ...and token b still works.
    conn = db.connect(db_path)
    row_b = auth_db.get_device_by_token_hash(conn, hash_token(b))
    conn.close()
    assert row_b["revoked_at"] is None


@pytest.mark.parametrize(
    "header",
    ["", "Bearer", "Basic abc", "Bearer ", "bearer not-a-real-token"],
)
async def test_malformed_or_unknown_tokens_rejected(client, user, header):
    r = await client.post("/v1/auth/logout", headers={"Authorization": header})
    assert r.status_code == 401
    assert r.json()["error"]["code"] == "invalid_token"


async def test_last_seen_at_updates_on_a_guarded_request(client, user, db_path):
    token = (await _login(client)).json()["device_token"]
    conn = db.connect(db_path)
    row = auth_db.get_device_by_token_hash(conn, hash_token(token))
    conn.close()
    assert row["last_seen_at"] is None

    await client.post("/v1/auth/logout", headers={"Authorization": f"Bearer {token}"})

    # The device is now revoked, but touch_device ran before the revocation
    # check failed the request — so last_seen_at ticked on this same call.
    conn = db.connect(db_path)
    row = auth_db.get_device_by_token_hash(conn, hash_token(token))
    conn.close()
    assert row["last_seen_at"] is not None


# ---------------------------------------------------------------- token primitives


def test_tokens_are_unique_and_high_entropy():
    tokens = {new_device_token() for _ in range(500)}
    assert len(tokens) == 500
    assert all(len(t) >= 40 for t in tokens)


def test_hash_token_is_stable_and_compare_is_constant_time():
    t = new_device_token()
    assert hash_token(t) == hash_token(t)
    assert len(hash_token(t)) == 32
    assert tokens_equal(hash_token(t), hash_token(t))
    assert not tokens_equal(hash_token(t), hash_token(new_device_token()))


# ---------------------------------------------------------------- timing equality


async def test_unknown_user_costs_the_same_as_wrong_password(client, user, db_path, monkeypatch):
    """The dummy-verify guard: login must not leak which usernames exist.

    Needs a hasher slow enough to dominate DB and HTTP noise, and — crucially —
    the *stored* hash must use the same parameters as the dummy hash, exactly
    as in production. Mismatched params make this test measure the wrong
    thing.
    """
    slow = PasswordHasher(time_cost=2, memory_cost=8192, parallelism=1)
    monkeypatch.setattr(passwords, "_hasher", slow)
    passwords._dummy_hash.cache_clear()

    conn = db.connect(db_path)
    auth_db.set_password_hash(conn, "testuser", passwords.hash_password(PASSWORD))
    conn.close()

    await _login(client, username="nobody")  # warm the lru_cache'd dummy hash

    async def timed(**kw):
        best = float("inf")
        for _ in range(3):
            start = time.perf_counter()
            await _login(client, **kw)
            best = min(best, time.perf_counter() - start)
        return best

    wrong_password = await timed(password="wrong")
    unknown_user = await timed(username="ghost")

    ratio = max(wrong_password, unknown_user) / min(wrong_password, unknown_user)
    assert ratio < 2.0, f"timing leak: wrong_pw={wrong_password:.4f}s unknown={unknown_user:.4f}s"
