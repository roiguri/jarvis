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
