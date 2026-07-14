"""Test fixtures for the hub.

Written fresh, and the reason is structural rather than stylistic. Every fixture
in the previous app's suite built an `AgentClient` against a stub agent that
*served* HTTP — the backend dialled out to the agent, so a test could not exist
without one. This design inverts that boundary: the hub never holds an agent
address and never initiates a connection. The agent connects *out* and polls
(architecture §2). So there is no agent client to build, and the fixtures that
matter later are a hub with a database and — from A2 — a fake bot holding a
long-poll open against it.

What survives from the old harness is one habit, not one line: **a test's
storage is a temp directory, created per test.** The old suite needed that
because `create_app()` initialises its database eagerly and a test must never
touch the real `backend/storage/`. That is still true, and it is still the
first thing a hub fixture has to get right.
"""

from pathlib import Path

import pytest


@pytest.fixture
def storage_dir(tmp_path: Path) -> Path:
    """The hub's storage root, isolated per test.

    The real one is a directory on the LXC holding the SQLite file and, from A3,
    the attachment blobs. Nothing in a test may reach it.
    """
    path = tmp_path / "storage"
    path.mkdir()
    return path


@pytest.fixture
def db_path(storage_dir: Path) -> Path:
    """Where this test's database would live. Nothing creates it yet — A1 does."""
    return storage_dir / "jarvis.sqlite"
