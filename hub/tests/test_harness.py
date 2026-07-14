"""Stage 0's whole backend bar: the harness runs, against nothing.

Two claims, and they are as much as a scaffold honestly has: the package
imports, and `storage_dir` hands each test its own empty directory. The second
is a pin on the *fixture's contract*, not on pytest's `tmp_path` — it fails the
day someone points the fixture at a shared or hardcoded path, which is how a
suite ends up with a test that passes only because an earlier one left a
database behind.
"""

from pathlib import Path

import jarvis_app_backend

_SEEN: set[Path] = set()


def test_the_package_imports():
    assert jarvis_app_backend.__doc__


def test_storage_is_isolated_and_empty(storage_dir: Path, db_path: Path):
    assert storage_dir.is_dir()
    assert list(storage_dir.iterdir()) == []
    assert not db_path.exists()

    # A second test must not see this.
    db_path.write_bytes(b"not a database")
    assert storage_dir not in _SEEN
    _SEEN.add(storage_dir)


def test_storage_is_isolated_and_empty_again(storage_dir: Path, db_path: Path):
    """Same body, deliberately: two tests are what proves isolation, not one."""
    assert list(storage_dir.iterdir()) == []
    assert not db_path.exists()

    db_path.write_bytes(b"not a database")
    assert storage_dir not in _SEEN
    _SEEN.add(storage_dir)
