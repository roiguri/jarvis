"""Test fixtures for the hub.

The hub never holds an agent address and never dials out: the agent connects in
and polls. So a test never builds a client for it — the double that matters is a
fake bot polling the hub, not a stub agent serving HTTP.

A test's storage is a temp directory, created per test. Nothing may reach the
real storage directory, and the hub initialises its database eagerly, so an
un-isolated fixture writes to it on the first test that starts an app.
"""

from pathlib import Path

import pytest


@pytest.fixture(autouse=True)
def _reset_login_limiters():
    """`app` (`jarvis_app_backend.app`) is a module-level singleton created
    once at import, so its rate limiters and hash throttle are process
    lifetime — which is exactly what a real deployment needs (a login flood
    must be seen as one attacker across every request) and exactly what a test
    session must not inherit (one test's failed logins would otherwise trip
    another test's limiter). Give every test a clean bucket.
    """
    from jarvis_app_backend.app import app
    from jarvis_app_backend.auth.ratelimit import MAX_IP_FAILURES, RateLimiter
    from jarvis_app_backend.auth.throttle import HashThrottle

    app.state.rate_limiter = RateLimiter()
    app.state.ip_rate_limiter = RateLimiter(max_failures=MAX_IP_FAILURES)
    app.state.hash_throttle = HashThrottle()
    yield


@pytest.fixture
def storage_dir(tmp_path: Path) -> Path:
    """The hub's storage root: the SQLite file, and the attachment blobs."""
    path = tmp_path / "storage"
    path.mkdir()
    return path


@pytest.fixture
def db_path(storage_dir: Path) -> Path:
    """Where this test's database lives. Nothing creates the file itself."""
    return storage_dir / "jarvis.sqlite"
