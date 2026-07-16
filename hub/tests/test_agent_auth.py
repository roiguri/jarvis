"""`require_agent` (`jarvis_app_backend.auth.agent`) — the bot API's single
static-token guard.

Pins: a valid token passes · a wrong token, and every malformed or missing
`Authorization` header, are 401 · an **unconfigured** hub refuses even a
well-formed bearer, so the bot surface is closed rather than open when no token
is set (architecture §7b).

The guard is exercised directly rather than through a mounted route: A2.1 ships
no `/bot/v1/*` endpoint yet (A2.2 mounts the first), and `require_agent` reads
only the request headers and config, so a hand-built `Request` is the whole
input it needs — the same technique `test_events.py` uses for the stream.
"""

from __future__ import annotations

import pytest
from starlette.requests import Request

from jarvis_app_backend.auth.agent import require_agent
from jarvis_app_backend.errors import ApiException

TOKEN = "the-configured-agent-token"


def _request(authorization: str | None) -> Request:
    headers = [(b"authorization", authorization.encode())] if authorization is not None else []
    return Request({"type": "http", "method": "GET", "path": "/bot/v1/updates", "headers": headers})


@pytest.fixture
def configured(tmp_path, monkeypatch):
    config_file = tmp_path / "config.yaml"
    config_file.write_text(f"storage_dir: {tmp_path / 'storage'}\nagent_token: {TOKEN}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))


@pytest.fixture
def unconfigured(tmp_path, monkeypatch):
    config_file = tmp_path / "config.yaml"
    config_file.write_text(f"storage_dir: {tmp_path / 'storage'}\n")
    monkeypatch.setenv("JARVIS_APP_CONFIG", str(config_file))


def test_valid_token_passes(configured):
    # No identity to return — the guard admits by not raising.
    assert require_agent(_request(f"Bearer {TOKEN}")) is None


def test_wrong_token_is_401(configured):
    with pytest.raises(ApiException) as exc:
        require_agent(_request("Bearer not-the-token"))
    assert exc.value.status_code == 401


@pytest.mark.parametrize(
    "header",
    [
        None,  # no Authorization header at all
        "",  # empty header
        "Bearer ",  # scheme, no token
        "Basic something",  # wrong scheme
        TOKEN,  # bare token, no "Bearer " prefix
    ],
)
def test_malformed_or_missing_header_is_401(configured, header):
    with pytest.raises(ApiException) as exc:
        require_agent(_request(header))
    assert exc.value.status_code == 401


def test_unconfigured_surface_refuses_even_a_bearer(unconfigured):
    """No `agent_token` set ⇒ closed, not open: a syntactically valid bearer
    still 401s, because there is no configured credential to match."""
    with pytest.raises(ApiException) as exc:
        require_agent(_request("Bearer anything-at-all"))
    assert exc.value.status_code == 401
