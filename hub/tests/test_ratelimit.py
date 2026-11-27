"""The login rate limiter, the hash throttle, and the client-IP derivation
that decides which bucket a request lands in.

Fixtures mirror `test_auth.py`'s own self-contained setup rather than sharing
it, so this file stands alone.
"""

from __future__ import annotations

import httpx
import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import db
from jarvis_app_backend.app import app
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.auth.ratelimit import MAX_FAILURES, MAX_IP_FAILURES, RateLimiter

PASSWORD = "correct horse battery staple"


@pytest.fixture(autouse=True)
def _fast_argon2(monkeypatch):
    """Shrink argon2 for speed; the real parameters are asserted in test_passwords.py."""
    cheap = PasswordHasher(time_cost=1, memory_cost=8, parallelism=1, hash_len=16, salt_len=8)
    monkeypatch.setattr(passwords, "_hasher", cheap)
    passwords._dummy_hash.cache_clear()
    yield
    passwords._dummy_hash.cache_clear()


@pytest.fixture(autouse=True)
def _configured_db(storage_dir, db_path, monkeypatch):
    """Point the real app at this test's isolated storage, and create the schema."""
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


async def _login(client, username="testuser", password=PASSWORD, headers=None):
    return await client.post(
        "/v1/auth/login",
        json={"username": username, "password": password, "device_name": "Pixel 10 Pro"},
        headers=headers or {},
    )


# ---------------------------------------------------------------- client-IP derivation


async def test_forged_xff_without_funnel_header_shares_the_peer_bucket(client):
    """Pins `_client_ip`'s own rule: without the Funnel header, `X-Forwarded-For`
    is ignored and every request falls back to `request.client`. Every request
    over the test transport shares one fixed peer address, so if a header-less
    XFF were trusted, each of these would buy its own bucket and the limiter
    would never trip.

    This exercises only the function's own branch, under a transport with no
    proxy layer in front of it — `httpx.ASGITransport` never runs a real
    reverse proxy, so it cannot prove what a deployed server does to a
    client-forged header before this function ever sees it. That is a
    deploy-time check, not this test.
    """
    for i in range(MAX_IP_FAILURES):
        r = await _login(
            client, username=f"nobody{i:02d}", headers={"X-Forwarded-For": f"10.0.0.{i}"}
        )
        assert r.status_code == 401

    # A brand-new XFF value, never used above. If it bought its own bucket
    # (the header being trusted), this is a fresh key with zero failures and
    # would 401. It must instead be blocked — proof every prior attempt landed
    # in the one peer-address bucket, not a per-header one.
    r = await _login(client, username="brandnew", headers={"X-Forwarded-For": "10.0.0.99"})
    assert r.status_code == 429
    assert r.json()["error"]["retry_after_s"] > 0


async def test_funnel_header_makes_xff_trusted_and_bucketed_per_ip(client):
    """With the Funnel header present, two different XFF values are two
    different buckets: exhausting one must not touch the other."""
    funnel = {"tailscale-funnel-request": "?1"}

    for i in range(MAX_IP_FAILURES):
        r = await _login(
            client,
            username=f"attacker{i:02d}",
            headers={**funnel, "X-Forwarded-For": "1.1.1.1"},
        )
        assert r.status_code == 401

    blocked = await _login(
        client, username="attacker-next", headers={**funnel, "X-Forwarded-For": "1.1.1.1"}
    )
    assert blocked.status_code == 429

    # A different XFF behind the same Funnel header is a different bucket.
    other = await _login(
        client, username="someone-else", headers={**funnel, "X-Forwarded-For": "2.2.2.2"}
    )
    assert other.status_code == 401  # rejected on credentials, not on rate limit


async def test_rightmost_xff_entry_wins_over_a_forged_leftmost(client):
    """With one trusted proxy in front, the rightmost `X-Forwarded-For` entry
    is the one that proxy itself appended; every entry to its left is
    client-supplied. A client must not be able to buy a fresh bucket, or
    escape one, by varying only what it controls.
    """
    funnel = {"tailscale-funnel-request": "?1"}

    # Same forged leftmost value throughout ("9.9.9.9"), rightmost fixed at
    # 203.0.113.7: this must exhaust ONE bucket, keyed on the rightmost.
    for i in range(MAX_IP_FAILURES):
        r = await _login(
            client,
            username=f"attacker{i:02d}",
            headers={**funnel, "X-Forwarded-For": "9.9.9.9, 203.0.113.7"},
        )
        assert r.status_code == 401

    blocked = await _login(
        client,
        username="attacker-next",
        headers={**funnel, "X-Forwarded-For": "9.9.9.9, 203.0.113.7"},
    )
    assert blocked.status_code == 429

    # The security assertion: changing ONLY the leftmost value (still forged,
    # never seen before) must NOT buy a fresh bucket — the rightmost is
    # unchanged, so this is still blocked.
    same_rightmost_new_leftmost = await _login(
        client,
        username="attacker-alt-leftmost",
        headers={**funnel, "X-Forwarded-For": "203.0.113.99, 203.0.113.7"},
    )
    assert same_rightmost_new_leftmost.status_code == 429

    # A different rightmost, even behind the identical forged leftmost
    # ("9.9.9.9") used above, is a genuinely different bucket.
    different_rightmost = await _login(
        client,
        username="someone-else",
        headers={**funnel, "X-Forwarded-For": "9.9.9.9, 198.51.100.50"},
    )
    assert different_rightmost.status_code == 401  # fresh bucket, not rate-limited


# ---------------------------------------------------------------- ordering: no hash on a blocked request


async def test_limiter_refuses_before_any_hash_is_computed(client, user, monkeypatch):
    """Once the per-username bucket is exhausted, the blocked request must
    reach neither `verify_password` nor `verify_dummy` — the property that
    turns a password flood from slower into pointless, not merely a UX
    nicety."""
    import jarvis_app_backend.routes.auth as auth_route

    dummy_calls = []
    password_calls = []
    monkeypatch.setattr(auth_route, "verify_dummy", lambda: dummy_calls.append(1))
    monkeypatch.setattr(
        auth_route, "verify_password", lambda *a, **k: password_calls.append(1) or False
    )

    for _ in range(MAX_FAILURES):
        r = await _login(client, username=user, password="wrong")
        assert r.status_code == 401
    assert len(password_calls) == MAX_FAILURES, "each of these must still pay the hash"

    dummy_calls.clear()
    password_calls.clear()

    blocked = await _login(client, username=user, password="wrong")
    assert blocked.status_code == 429
    assert dummy_calls == []
    assert password_calls == []


async def test_429_carries_retry_after_s(client, user):
    for _ in range(MAX_FAILURES):
        await _login(client, username=user, password="wrong")

    r = await _login(client, username=user, password="wrong")
    assert r.status_code == 429
    retry_after_s = r.json()["error"]["retry_after_s"]
    assert isinstance(retry_after_s, int)
    assert retry_after_s > 0


# ---------------------------------------------------------------- hash concurrency throttle


async def test_hash_throttle_returns_503_not_a_lockout(client, user):
    """When every hashing slot is busy the request is shed, transiently.

    Drives the real `POST /v1/auth/login` endpoint with a saturated
    `HashThrottle`, so this exercises the route's own `except HashCapacityError`
    wiring, not just the primitive. A 503 with `retry_after_s` is recoverable
    the instant load drops; it does not latch, and it does not block a
    specific user the way a shared counter did.
    """
    from jarvis_app_backend.auth.throttle import HashThrottle

    # Zero-capacity throttle: every acquire times out immediately.
    client._transport.app.state.hash_throttle = HashThrottle(max_concurrent=1, timeout=0.01)
    client._transport.app.state.hash_throttle._sem.acquire()  # occupy the only slot

    r = await _login(client, username=user)
    assert r.status_code == 503
    body = r.json()["error"]
    assert body["code"] == "service_unavailable"
    assert body["retry_after_s"] == 1

    # Release it; the same credentials now work. Nothing latched.
    client._transport.app.state.hash_throttle._sem.release()
    assert (await _login(client, username=user)).status_code == 200


def test_hash_throttle_bounds_concurrency():
    """40 threadpool threads x 64 MiB of argon2 would OOM the box."""
    import threading

    from jarvis_app_backend.auth.throttle import MAX_CONCURRENT_HASHES, HashThrottle

    # Sized for the 1 GiB container: 2 x 64 MiB = 128 MiB peak. Bound is
    # 128, not 512 -- a revert to a larger value must FAIL here.
    assert MAX_CONCURRENT_HASHES * 64 <= 128, "worst-case argon2 memory, in MiB"

    throttle = HashThrottle(max_concurrent=2, timeout=0.05)
    peak, current, lock = 0, 0, threading.Lock()
    barrier = threading.Barrier(2)

    def worker():
        nonlocal peak, current
        with throttle.slot():
            with lock:
                current += 1
                peak = max(peak, current)
            barrier.wait(timeout=1)
            with lock:
                current -= 1

    threads = [threading.Thread(target=worker) for _ in range(2)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    assert peak == 2

    # A third caller, with both slots held, is refused rather than queued forever.
    throttle._sem.acquire()
    throttle._sem.acquire()
    with pytest.raises(Exception, match="no argon2 slot"):
        with throttle.slot():
            pass


# ---------------------------------------------------------------- rate-limiter safety properties


def _client_from_ip(ip: str) -> httpx.AsyncClient:
    """An HTTP client whose requests present a specific peer IP to the backend."""
    return httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app, client=(ip, 40000)),
        base_url="http://test",
    )


async def test_success_does_not_reset_the_ip_bucket(user):
    """A valid login must not clear the IP counter — else one good account
    would let an attacker wipe their per-IP spray count."""
    async with _client_from_ip("203.0.113.7") as c:
        # One below the IP limit, from distinct usernames.
        for i in range(MAX_IP_FAILURES - 1):
            await _login(c, username=f"ghost{i}", password="x")
        # A successful login from the same IP...
        assert (await _login(c, username=user)).status_code == 200
        # ...must not have reset the IP bucket: one more failure trips it.
        await _login(c, username="ghostlast", password="x")
        assert (await _login(c, username=user)).status_code == 429


def test_success_clears_the_user_bucket():
    """The complement: success DOES reset the per-username bucket."""
    limiter = RateLimiter(clock=lambda: 0.0)
    for _ in range(4):
        limiter.record_failure("testuser")
    limiter.reset("testuser")
    assert limiter.retry_after("testuser") is None


def test_no_global_ceiling_so_one_attacker_cannot_lock_everyone_out():
    """Regression: a global failure ceiling shared across all usernames would
    let ~1 request/second of garbage usernames put login into 429 for every
    real user, forever. Concurrency is bounded in throttle.py instead; this
    limiter only stops guessing against a single account."""
    limiter = RateLimiter(clock=lambda: 0.0)
    for i in range(500):  # a sustained enumeration sweep
        limiter.record_failure(f"ghost{i}")
    assert limiter.retry_after("testuser") is None, "a real user must still be able to log in"


def test_failure_dict_does_not_grow_without_bound():
    """Expired buckets are dropped, so a sweep can't exhaust memory."""
    now = 0.0
    limiter = RateLimiter(clock=lambda: now)
    for i in range(200):
        limiter.record_failure(f"ghost{i}")
    assert len(limiter._failures) == 200
    now = 61.0
    limiter.retry_after("anything")  # triggers a prune
    assert len(limiter._failures) == 0


def test_window_expiry_releases_the_limit():
    now = 0.0
    limiter = RateLimiter(clock=lambda: now)
    for _ in range(5):
        limiter.record_failure("testuser")
    assert limiter.retry_after("testuser") is not None
    now = 61.0
    assert limiter.retry_after("testuser") is None


def test_ip_limit_is_looser_than_username_limit():
    """Per-IP must sit well above a household's honest retries."""
    assert MAX_IP_FAILURES > MAX_FAILURES
