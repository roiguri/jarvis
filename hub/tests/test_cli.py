"""Admin CLI. Exercised against a temp storage dir, never the real one."""

from __future__ import annotations

import base64
import re

import pytest
from argon2 import PasswordHasher

from jarvis_app_backend import cli, db
from jarvis_app_backend.auth import db as auth_db
from jarvis_app_backend.auth import passwords
from jarvis_app_backend.auth.tokens import hash_token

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


NEW_PASSWORD = "an even longer new password"


def test_reset_password_replaces_the_credential(storage, monkeypatch):
    run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch)
    assert (
        run(storage, "reset-password", "testuser", password=NEW_PASSWORD, monkeypatch=monkeypatch)
        == 0
    )
    conn = db.connect(f"{storage}/jarvis.sqlite")
    user = auth_db.get_user(conn, "testuser")
    conn.close()
    # The new password authenticates and the old one no longer does — the hash
    # was genuinely re-derived, not left in place.
    assert passwords.verify_password(user["password_hash"], NEW_PASSWORD)
    assert not passwords.verify_password(user["password_hash"], PASSWORD)


def test_reset_password_unknown_user_errors(storage, monkeypatch):
    with pytest.raises(SystemExit, match="no user"):
        run(storage, "reset-password", "nobody", password=NEW_PASSWORD, monkeypatch=monkeypatch)


def test_reset_password_weak_rejected(storage, monkeypatch):
    run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch)
    with pytest.raises(SystemExit, match="at least"):
        run(storage, "reset-password", "testuser", password="short", monkeypatch=monkeypatch)


def test_reset_password_on_the_command_line_warns(storage, capsys, monkeypatch):
    run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch)
    run(storage, "reset-password", "testuser", "--password", NEW_PASSWORD)
    assert "shell history" in capsys.readouterr().err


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


# ---------------------------------------------------------------- list-devices


def test_list_devices_reports_none_for_a_fresh_user(storage, monkeypatch, capsys):
    run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch)
    assert run(storage, "list-devices", "testuser") == 0
    assert "(no devices)" in capsys.readouterr().out


def test_list_devices_shows_a_device_and_its_last_seen(storage, monkeypatch, capsys):
    run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch)
    conn = db.connect(f"{storage}/jarvis.sqlite")
    device_id = auth_db.create_device(conn, "testuser", hash_token("tok-1"), "Pixel 10 Pro")
    conn.close()

    assert run(storage, "list-devices", "testuser") == 0
    out = capsys.readouterr().out
    assert device_id in out
    assert "Pixel 10 Pro" in out
    assert "active" in out
    assert "never" in out  # last_seen_at is unset until the guard touches it

    conn = db.connect(f"{storage}/jarvis.sqlite")
    auth_db.touch_device(conn, device_id)
    conn.close()

    assert run(storage, "list-devices", "testuser") == 0
    out = capsys.readouterr().out
    assert "never" not in out


# ------------------------------------------------------------ generate-agent-token


def _revealed_token(out: str) -> str:
    """The one token line in the command's output: 32 random bytes as unpadded
    url-safe base64 is exactly 43 chars from this alphabet."""
    tokens = [
        w
        for line in out.splitlines()
        for w in [line.strip()]
        if re.fullmatch(r"[A-Za-z0-9_-]{43}", w)
    ]
    assert len(tokens) == 1, f"expected exactly one token line, got {tokens!r}\n{out}"
    return tokens[0]


def test_generate_agent_token_reveals_a_32_byte_token(capsys):
    assert cli.main(["generate-agent-token"]) == 0
    token = _revealed_token(capsys.readouterr().out)
    assert len(base64.urlsafe_b64decode(token + "=")) == 32


def test_generate_agent_token_is_random_each_time(capsys):
    assert cli.main(["generate-agent-token"]) == 0
    first = _revealed_token(capsys.readouterr().out)
    assert cli.main(["generate-agent-token"]) == 0
    second = _revealed_token(capsys.readouterr().out)
    assert first != second


# ---------------------------------------------------------------- revoke-device


def test_revoke_device_marks_it_revoked(storage, monkeypatch, capsys):
    run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch)
    conn = db.connect(f"{storage}/jarvis.sqlite")
    device_id = auth_db.create_device(conn, "testuser", hash_token("tok-1"), None)
    conn.close()

    assert run(storage, "revoke-device", device_id) == 0
    assert f"revoked {device_id}" in capsys.readouterr().out

    conn = db.connect(f"{storage}/jarvis.sqlite")
    row = auth_db.get_device_by_token_hash(conn, hash_token("tok-1"))
    conn.close()
    assert row["revoked_at"] is not None


def test_revoke_unknown_device_errors(storage, monkeypatch):
    run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch)
    with pytest.raises(SystemExit, match="no active device"):
        run(storage, "revoke-device", "d_doesnotexist")


def test_revoking_twice_is_rejected_the_second_time(storage, monkeypatch):
    run(storage, "create-user", "testuser", password=PASSWORD, monkeypatch=monkeypatch)
    conn = db.connect(f"{storage}/jarvis.sqlite")
    device_id = auth_db.create_device(conn, "testuser", hash_token("tok-1"), None)
    conn.close()

    assert run(storage, "revoke-device", device_id) == 0
    with pytest.raises(SystemExit, match="no active device"):
        run(storage, "revoke-device", device_id)


# ---------------------------------------------------------------- print-qr


@pytest.fixture
def configured(storage, monkeypatch):
    """A config.yaml next to `storage`, with a public_base_url set."""
    import pathlib

    storage_path = pathlib.Path(storage)
    storage_path.mkdir(parents=True, exist_ok=True)
    config_file = storage_path.parent / "config.yaml"
    config_file.write_text(
        f"storage_dir: {storage_path}\npublic_base_url: https://box.example.ts.net\n"
    )
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))
    return storage


def test_print_qr_prints_a_scannable_block_and_the_url(configured, capsys):
    assert cli.main(["print-qr"]) == 0
    out = capsys.readouterr().out
    assert "jarvisapp://connect?base_url=https%3A%2F%2Fbox.example.ts.net" in out
    # The QR render is ANSI block art — full-block or half-block characters,
    # not prose. Its presence (not its exact pixels) is what a terminal test
    # can pin.
    assert "█" in out or "▀" in out


def test_print_qr_base_url_override_wins_over_config(configured, capsys):
    assert cli.main(["print-qr", "--base-url", "https://override.example.ts.net"]) == 0
    assert "base_url=https%3A%2F%2Foverride.example.ts.net" in capsys.readouterr().out


def test_print_qr_without_a_config_file_errors(storage, monkeypatch):
    monkeypatch.setenv("JARVIS_APP_CONFIG", f"{storage}/does-not-exist.yaml")
    with pytest.raises(SystemExit, match="config not found"):
        cli.main(["print-qr"])


def test_print_qr_without_a_public_base_url_errors(storage, monkeypatch):
    import pathlib

    storage_path = pathlib.Path(storage)
    storage_path.mkdir(parents=True, exist_ok=True)
    config_file = storage_path.parent / "config.yaml"
    config_file.write_text(f"storage_dir: {storage_path}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))

    with pytest.raises(SystemExit, match="does not know its own public address"):
        cli.main(["print-qr"])
