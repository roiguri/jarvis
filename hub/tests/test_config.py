"""`Config`'s own discipline — `extra="forbid"`, and the two behaviours its
fields carry (`public_base_url`'s trailing slash, `db_path`'s derivation).

`extra="forbid"` is the load-bearing one: a typo in a config key must be a
startup error, never a silently ignored line that leaves the default in place.
"""

from __future__ import annotations

import pytest
from pydantic import ValidationError

from jarvis_app_backend.config import Config, load_config


def test_unknown_key_is_rejected():
    with pytest.raises(ValidationError):
        Config(not_a_real_field="anything")


def test_public_base_url_trailing_slash_is_stripped():
    assert Config(public_base_url="https://example.ts.net/").public_base_url == (
        "https://example.ts.net"
    )


def test_public_base_url_defaults_to_none():
    assert Config().public_base_url is None


def test_agent_token_defaults_to_none():
    assert Config().agent_token is None


def test_agent_token_round_trips_from_yaml(tmp_path):
    config_file = tmp_path / "config.yaml"
    config_file.write_text(f"storage_dir: {tmp_path / 'storage'}\nagent_token: a-placed-token\n")
    assert load_config(config_file).agent_token == "a-placed-token"


def test_push_backend_defaults_to_noop():
    assert Config().push_backend == "noop"


def test_push_backend_rejects_a_backend_that_does_not_exist_yet():
    # `ntfy` is deferred (D48): no sender exists behind it, so `Config`
    # must not accept it either.
    with pytest.raises(ValidationError):
        Config(push_backend="ntfy")


def test_push_backend_accepts_fcm():
    assert Config(push_backend="fcm").push_backend == "fcm"


def test_fcm_project_id_and_credentials_path_default_to_none():
    cfg = Config()
    assert cfg.fcm_project_id is None
    assert cfg.fcm_credentials_path is None


def test_db_path_is_derived_from_storage_dir():
    cfg = Config(storage_dir="/tmp/somewhere")
    assert cfg.db_path == cfg.storage_dir / "jarvis.sqlite"


def test_load_config_reads_the_path_given_directly(tmp_path):
    config_file = tmp_path / "config.yaml"
    config_file.write_text(f"storage_dir: {tmp_path / 'storage'}\n")

    cfg = load_config(config_file)
    assert cfg.storage_dir == tmp_path / "storage"


def test_load_config_honors_the_env_var_override(tmp_path, monkeypatch):
    config_file = tmp_path / "elsewhere.yaml"
    config_file.write_text(f"storage_dir: {tmp_path / 'storage'}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))

    cfg = load_config()
    assert cfg.storage_dir == tmp_path / "storage"


def test_load_config_raises_when_the_file_is_missing(tmp_path):
    missing = tmp_path / "does-not-exist.yaml"
    with pytest.raises(FileNotFoundError):
        load_config(missing)
