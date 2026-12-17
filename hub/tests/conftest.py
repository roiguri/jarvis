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
def _reset_process_state():
    """`app` (`jarvis_app_backend.app`) is a module-level singleton created
    once at import, so everything on `app.state` is process lifetime — the
    rate limiters, the hash throttle, and the SSE hub. That is exactly what a
    real deployment needs (a login flood is one attacker across every request;
    a subscriber outlives one request) and exactly what a test session must not
    inherit (one test's failed logins tripping another's limiter, or a stale
    subscriber receiving another test's events). Give every test clean state.
    """
    from jarvis_app_backend.app import app
    from jarvis_app_backend.apps.registry import AppRegistry
    from jarvis_app_backend.apps.relay import QueryRelay
    from jarvis_app_backend.auth.ratelimit import MAX_IP_FAILURES, RateLimiter
    from jarvis_app_backend.auth.throttle import HashThrottle
    from jarvis_app_backend.bot.notifier import UpdateNotifier
    from jarvis_app_backend.commands import CommandRegistry
    from jarvis_app_backend.events import EventHub
    from jarvis_app_backend.live import LiveRelay
    from jarvis_app_backend.push.sender import NoopSender

    app.state.rate_limiter = RateLimiter()
    app.state.ip_rate_limiter = RateLimiter(max_failures=MAX_IP_FAILURES)
    app.state.hash_throttle = HashThrottle()
    # Same module-level-singleton reasoning as the limiters above: a
    # subscriber left over from a previous test must not receive this test's
    # events, or be counted against this test's own leak check.
    app.state.event_hub = EventHub()
    # And a fresh waiter, so a previous test's notify sequence cannot leak into
    # this one's lost-wakeup guard.
    app.state.update_notifier = UpdateNotifier()
    # And an empty menu, so one test's declared commands do not show up in
    # another's `GET /v1/commands`.
    app.state.command_registry = CommandRegistry()
    # And clean app manifest / query relay state between tests.
    app.state.app_registry = AppRegistry()
    app.state.query_relay = QueryRelay()
    app.state.live_relay = LiveRelay()
    # And a fresh no-op sender, so a `RecordingSender` a previous test swapped
    # in cannot leak its recorded calls into this one.
    app.state.push_sender = NoopSender()
    # And an empty task set, so a fire-and-forget push notify still pending
    # from a previous test cannot be mistaken for one this test scheduled.
    app.state.push_tasks = set()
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
