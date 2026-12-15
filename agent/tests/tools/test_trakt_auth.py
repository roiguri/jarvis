"""Unit tests for Trakt OAuth2 token store, rotation, and API v2 HTTP client."""

from __future__ import annotations

import json
import os
import stat
import time

import httpx
import pytest

import config
from tools.media.trakt import _auth, _client


@pytest.fixture(autouse=True)
def isolated_trakt_env(tmp_path, monkeypatch):
    """Isolate config.DATA_DIR, env vars, and in-memory token cache per test."""
    monkeypatch.setattr(config, "DATA_DIR", str(tmp_path))
    monkeypatch.delenv("TRAKT_CLIENT_ID", raising=False)
    monkeypatch.delenv("TRAKT_CLIENT_SECRET", raising=False)
    _auth.clear_cache()
    yield
    _auth.clear_cache()


def _write_tokens(tmp_path, *, access="tok_1", refresh="ref_1", expires_at=None):
    if expires_at is None:
        expires_at = int(time.time()) + 3600
    path = tmp_path / "trakt_tokens.json"
    path.write_text(
        json.dumps(
            {
                "access_token": access,
                "refresh_token": refresh,
                "expires_at": expires_at,
            }
        ),
        encoding="utf-8",
    )
    return path


def _fake_httpx_client(responses: list[httpx.Response], recorded: list[tuple] | None = None):
    """Return a drop-in httpx.Client factory backed by httpx.MockTransport."""
    it = iter(responses)

    def handler(request: httpx.Request) -> httpx.Response:
        if recorded is not None:
            recorded.append(
                (request.method, str(request.url), dict(request.headers), request.content)
            )
        return next(it)

    transport = httpx.MockTransport(handler)
    real_client = httpx.Client

    def factory(*args, **kwargs):
        kwargs["transport"] = transport
        return real_client(*args, **kwargs)

    return factory


# --- _auth --------------------------------------------------------------------


def test_missing_client_id_raises_not_configured():
    with pytest.raises(_auth.TraktNotConfigured, match="TRAKT_CLIENT_ID"):
        _auth.get_client_id()


def test_missing_token_file_raises_not_configured(monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "cid")
    monkeypatch.setenv("TRAKT_CLIENT_SECRET", "csec")
    with pytest.raises(_auth.TraktNotConfigured, match="no token file"):
        _auth.get_access_token()


def test_valid_cached_token_returned_without_network(tmp_path, monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "cid")
    monkeypatch.setenv("TRAKT_CLIENT_SECRET", "csec")
    _write_tokens(tmp_path, access="fresh_tok", expires_at=int(time.time()) + 7200)

    def boom(*a, **kw):
        raise AssertionError("network should not be called for valid token")

    monkeypatch.setattr(_auth.httpx, "Client", boom)
    assert _auth.get_access_token() == "fresh_tok"


def test_near_expiry_triggers_refresh_and_rotates_tokens_on_disk(tmp_path, monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "cid")
    path = _write_tokens(
        tmp_path, access="old_tok", refresh="old_ref", expires_at=int(time.time()) + 60
    )

    recorded: list[tuple] = []
    now = int(time.time())
    resp = httpx.Response(
        200,
        json={
            "access_token": "new_tok",
            "refresh_token": "new_ref",
            "expires_in": 86400,
            "created_at": now,
        },
    )
    monkeypatch.setattr(_auth.httpx, "Client", _fake_httpx_client([resp], recorded))

    tok = _auth.get_access_token()
    assert tok == "new_tok"
    assert len(recorded) == 1
    assert recorded[0][1] == "https://auth.trakt.tv/oauth/token"
    body = json.loads(recorded[0][3].decode())
    assert body["grant_type"] == "refresh_token"
    assert body["refresh_token"] == "old_ref"
    assert body["client_id"] == "cid"
    assert "client_secret" not in body

    saved = json.loads(path.read_text(encoding="utf-8"))
    assert saved["access_token"] == "new_tok"
    assert saved["refresh_token"] == "new_ref"
    assert saved["expires_at"] == now + 86400
    assert stat.S_IMODE(os.stat(path).st_mode) == 0o600


def test_pkce_exchange_and_code_extraction(tmp_path, monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "cid")
    verifier, challenge = _auth.generate_pkce_pair()
    url = _auth.build_pkce_authorize_url("cid", challenge)
    assert "https://auth.trakt.tv/oauth/authorize?" in url
    assert f"code_challenge={challenge}" in url
    assert "code_challenge_method=S256" in url
    assert _auth._extract_code("http://127.0.0.1:8765/cb?code=abc123&state=x") == "abc123"
    assert _auth._extract_code("  rawcode  ") == "rawcode"

    recorded: list[tuple] = []
    resp = httpx.Response(
        200,
        json={
            "access_token": "pkce_tok",
            "refresh_token": "pkce_ref",
            "expires_in": 86400,
            "created_at": int(time.time()),
        },
    )
    monkeypatch.setattr(_auth.httpx, "Client", _fake_httpx_client([resp], recorded))
    tokens = _auth.exchange_pkce_code("abc123", verifier)
    assert tokens["access_token"] == "pkce_tok"
    body = json.loads(recorded[0][3].decode())
    assert body["grant_type"] == "authorization_code"
    assert body["code_verifier"] == verifier
    assert "client_secret" not in body


def test_revoked_refresh_token_raises_actionable_auth_error(tmp_path, monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "cid")
    monkeypatch.setenv("TRAKT_CLIENT_SECRET", "csec")
    _write_tokens(tmp_path, access="old_tok", refresh="revoked_ref", expires_at=0)

    resp = httpx.Response(400, json={"error": "invalid_grant"})
    monkeypatch.setattr(_auth.httpx, "Client", _fake_httpx_client([resp]))

    with pytest.raises(_auth.TraktAuthError, match="trakt_authorize"):
        _auth.get_access_token()


def test_mtime_change_reloads_tokens_from_disk_without_restart(tmp_path, monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "cid")
    path = _write_tokens(tmp_path, access="first_tok", expires_at=int(time.time()) + 7200)
    assert _auth.get_access_token() == "first_tok"

    # Simulate external CLI re-auth overwriting the file with a newer mtime
    _write_tokens(tmp_path, access="reauthed_tok", expires_at=int(time.time()) + 7200)
    st = os.stat(path)
    os.utime(path, ns=(st.st_atime_ns, st.st_mtime_ns + 1_000_000_000))

    assert _auth.get_access_token() == "reauthed_tok"


def test_poll_device_auth_saves_tokens_and_notifies(tmp_path, monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "cid")
    now = int(time.time())
    responses = [
        httpx.Response(400),  # pending
        httpx.Response(
            200,
            json={
                "access_token": "dev_tok",
                "refresh_token": "dev_ref",
                "expires_in": 604800,
                "created_at": now,
            },
        ),
    ]
    monkeypatch.setattr(_auth.httpx, "Client", _fake_httpx_client(responses))
    monkeypatch.setattr(_auth.time, "sleep", lambda _: None)

    seen: list[tuple[bool, str]] = []
    ok, msg = _auth.poll_device_auth("dcode", 60, 0, on_complete=lambda o, m: seen.append((o, m)))
    assert ok is True
    assert "connected" in msg.lower()
    assert seen == [(True, msg)]
    assert _auth.get_access_token() == "dev_tok"


def test_poll_device_auth_handles_denial(monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "cid")
    monkeypatch.setattr(_auth.httpx, "Client", _fake_httpx_client([httpx.Response(418)]))
    monkeypatch.setattr(_auth.time, "sleep", lambda _: None)

    ok, msg = _auth.poll_device_auth("dcode", 60, 0)
    assert ok is False
    assert "denied" in msg.lower()


def test_corrupt_token_file_raises_auth_error(tmp_path, monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "cid")
    monkeypatch.setenv("TRAKT_CLIENT_SECRET", "csec")
    (tmp_path / "trakt_tokens.json").write_text("{not json", encoding="utf-8")

    with pytest.raises(_auth.TraktAuthError, match="unreadable"):
        _auth.get_access_token()


# --- _client ------------------------------------------------------------------


def test_public_get_sends_api_key_without_bearer(monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "my_client_id")
    recorded: list[tuple] = []
    resp = httpx.Response(200, json=[{"watchers": 100}])
    monkeypatch.setattr(_client.httpx, "Client", _fake_httpx_client([resp], recorded))

    data = _client.trakt_get("/movies/trending", params={"limit": 5}, auth=False)
    assert data == [{"watchers": 100}]
    method, url, headers, _ = recorded[0]
    assert method == "GET"
    assert url == "https://api.trakt.tv/movies/trending?limit=5"
    assert headers["trakt-api-version"] == "2"
    assert headers["trakt-api-key"] == "my_client_id"
    assert "authorization" not in headers


def test_authenticated_request_retries_once_on_401(tmp_path, monkeypatch):
    monkeypatch.setenv("TRAKT_CLIENT_ID", "cid")
    monkeypatch.setenv("TRAKT_CLIENT_SECRET", "csec")
    _write_tokens(tmp_path, access="stale_tok", refresh="ref_1", expires_at=int(time.time()) + 3600)

    recorded: list[tuple] = []
    responses = [
        httpx.Response(401, json={"error": "invalid_token"}),
        httpx.Response(
            200,
            json={
                "access_token": "refreshed_tok",
                "refresh_token": "ref_2",
                "expires_in": 86400,
                "created_at": int(time.time()),
            },
        ),
        httpx.Response(200, json={"ok": True}),
    ]
    monkeypatch.setattr(httpx, "Client", _fake_httpx_client(responses, recorded))

    data = _client.trakt_get("/sync/watchlist", auth=True)
    assert data == {"ok": True}
    assert len(recorded) == 3
    assert recorded[0][1].endswith("/sync/watchlist")
    assert recorded[0][2]["authorization"] == "Bearer stale_tok"
    assert recorded[1][1].endswith("/oauth/token")
    assert recorded[2][1].endswith("/sync/watchlist")
    assert recorded[2][2]["authorization"] == "Bearer refreshed_tok"


def test_format_trakt_error_cases():
    assert "not configured" in _client.format_trakt_error(
        _auth.TraktNotConfigured("not configured")
    )
    assert "unreachable" in _client.format_trakt_error(httpx.ConnectError("boom"))

    r429 = httpx.Response(
        429, headers={"Retry-After": "12"}, request=httpx.Request("GET", "https://api.trakt.tv/x")
    )
    msg429 = _client.format_trakt_error(
        httpx.HTTPStatusError("429", request=r429.request, response=r429)
    )
    assert "429" in msg429 and "12s" in msg429

    r420 = httpx.Response(420, request=httpx.Request("POST", "https://api.trakt.tv/x"))
    msg420 = _client.format_trakt_error(
        httpx.HTTPStatusError("420", request=r420.request, response=r420)
    )
    assert "420" in msg420 and "VIP" in msg420
