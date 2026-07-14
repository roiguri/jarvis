"""Admin CLI. Exercised against a temp storage dir, never the real one.

`create-user` only — `print-qr`, `list-devices` and `revoke-device` arrive
with the slices that need a device to operate on.
"""

from __future__ import annotations

import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import cli, db
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords

PASSWORD = "a sufficiently long password"


@pytest.fixture(autouse=True)
def _fast_argon2(monkeypatch):
    monkeypatch.setattr(
        passwords, "_hasher", PasswordHasher(time_cost=1, memory_cost=8, parallelism=1)
    )


@pytest.fixture
def storage(tmp_path):
    return str(tmp_path / "storage")


def run(storage, *args, password=None, monkeypatch=None):
    if password is not None:
        monkeypatch.setattr(cli, "_prompt_password", lambda: password)
    return cli.main(["--storage-dir", storage, *args])


def test_create_user_then_signin_works(storage, monkeypatch):
    assert run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch) == 0
    conn = db.connect(f"{storage}/jarvis.sqlite")
    user = auth_db.get_user(conn, "testuser")
    conn.close()
    assert user["display_name"] == "testuser"
    assert passwords.verify_password(user["password_hash"], PASSWORD)


def test_password_on_the_command_line_warns(storage, capsys):
    """`--password` warns that it is insecure — it cannot be made safe.

    Whether the password reaches argv is an OS-level fact this test cannot
    check: `main()` runs in-process here, so there is no argv to inspect and
    no `ps` to read. All it pins is the warning. The prompt is the safe path;
    the flag exists for scripts and says so out loud.
    """
    run(storage, "create-user", "testuser", "--password", PASSWORD)
    assert "shell history" in capsys.readouterr().err


def test_mismatched_prompt_confirmation_aborts(storage, monkeypatch):
    answers = iter(["one-password-here", "a-different-one"])
    monkeypatch.setattr(cli.getpass, "getpass", lambda _: next(answers))
    with pytest.raises(SystemExit, match="do not match"):
        run(storage, "create-user", "testuser")


def test_prompt_aborts_cleanly_on_eof(storage, monkeypatch):
    """Piped/closed stdin must exit like every other error, not traceback."""

    def eof(_):
        raise EOFError

    monkeypatch.setattr(cli.getpass, "getpass", eof)
    with pytest.raises(SystemExit, match="aborted"):
        run(storage, "create-user", "testuser")


def test_prompt_aborts_cleanly_on_ctrl_c(storage, monkeypatch):
    def interrupt(_):
        raise KeyboardInterrupt

    monkeypatch.setattr(cli.getpass, "getpass", interrupt)
    with pytest.raises(SystemExit, match="aborted"):
        run(storage, "create-user", "testuser")


def test_weak_password_rejected(storage, monkeypatch):
    with pytest.raises(SystemExit, match="at least"):
        run(storage, "create-user", "testuser", password="short", monkeypatch=monkeypatch)


def test_duplicate_user_rejected(storage, monkeypatch):
    run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch)
    with pytest.raises(SystemExit, match="already exists"):
        run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch)


@pytest.mark.parametrize("bad", ["A", "x", "BadUser", "bad!", "a" * 33, "bad user"])
def test_invalid_usernames_rejected(storage, monkeypatch, bad):
    with pytest.raises(SystemExit, match="must match"):
        run(storage, "create-user", bad, password=PASSWORD, monkeypatch=monkeypatch)
