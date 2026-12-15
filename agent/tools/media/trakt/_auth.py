"""Trakt API v2 OAuth2 (PKCE) token store and setup CLI.

Trakt access tokens expire in 24 hours and refresh tokens rotate (single-use)
on every refresh. Static app credentials live in ``/app/secrets/.env``:

    TRAKT_CLIENT_ID
    # TRAKT_CLIENT_SECRET  (optional — omitted for modern PKCE public apps)

The rotating OAuth token pair is persisted atomically under
``config.DATA_DIR / "trakt_tokens.json"`` so each instance (prod / staging)
keeps its own token state and rotated refresh tokens survive restarts.

Run ``python -m tools.media.trakt._auth`` once to authorize via Trakt's
PKCE Authorization Code flow (or ``--device`` for Device Code flow) — see
``tools/media/trakt/SETUP.md``.
"""

from __future__ import annotations

import base64
import hashlib
import json
import logging
import os
import secrets
import sys
import tempfile
import threading
import time
from collections.abc import Callable
from urllib.parse import parse_qs, urlencode, urlparse

import httpx

import config

logger = logging.getLogger(__name__)

TRAKT_API_BASE = "https://api.trakt.tv"
TRAKT_AUTH_BASE = "https://auth.trakt.tv"
DEFAULT_REDIRECT_URI = "urn:ietf:wg:oauth:2.0:oob"
EXPIRY_MARGIN_SECONDS = 300  # refresh 5 minutes before actual expiry

_REAUTH_MSG = (
    "Trakt authorization expired or was revoked. Call `trakt_authorize` to "
    "reconnect from chat (or run `python -m tools.media.trakt._auth` on the "
    "host; see tools/media/trakt/SETUP.md)."
)


class TraktNotConfigured(RuntimeError):
    """Required Trakt credentials or OAuth token file are missing."""


class TraktAuthError(RuntimeError):
    """Trakt OAuth refresh failed (revoked/expired refresh token)."""


_lock = threading.Lock()
_cached_tokens: dict | None = None
_cached_mtime_ns: int | None = None
_poll_cancel: threading.Event | None = None


def _token_file_path() -> str:
    return os.path.join(config.DATA_DIR, "trakt_tokens.json")


def clear_cache() -> None:
    """Reset the in-memory token cache (for tests)."""
    global _cached_tokens, _cached_mtime_ns
    with _lock:
        _cached_tokens = None
        _cached_mtime_ns = None


def get_client_id() -> str:
    """Return TRAKT_CLIENT_ID or raise TraktNotConfigured."""
    client_id = os.environ.get("TRAKT_CLIENT_ID", "").strip()
    if not client_id:
        raise TraktNotConfigured(
            "Trakt is not configured (missing TRAKT_CLIENT_ID in secrets/.env)."
        )
    return client_id


def _optional_client_secret() -> str | None:
    secret = os.environ.get("TRAKT_CLIENT_SECRET", "").strip()
    return secret or None


def _load_tokens_from_disk() -> dict:
    path = _token_file_path()
    if not os.path.exists(path):
        raise TraktNotConfigured(
            "Trakt is not authorized yet (no token file found). "
            "Run `python -m tools.media.trakt._auth` (see tools/media/trakt/SETUP.md)."
        )
    try:
        with open(path, encoding="utf-8") as f:
            data = json.load(f)
    except (OSError, json.JSONDecodeError) as exc:
        raise TraktAuthError(f"Trakt token file is unreadable ({exc}). {_REAUTH_MSG}") from exc
    if not isinstance(data, dict) or not data.get("access_token") or not data.get("refresh_token"):
        raise TraktAuthError(f"Trakt token file is incomplete. {_REAUTH_MSG}")
    return data


def _save_tokens_to_disk(tokens: dict) -> int:
    path = _token_file_path()
    parent = os.path.dirname(path)
    os.makedirs(parent, exist_ok=True)
    fd, tmp_path = tempfile.mkstemp(prefix=".trakt_tokens_", suffix=".tmp", dir=parent)
    try:
        os.fchmod(fd, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(tokens, f, indent=2)
            f.write("\n")
        os.replace(tmp_path, path)
    except Exception:
        try:
            os.unlink(tmp_path)
        except OSError:
            pass
        raise
    return os.stat(path).st_mtime_ns


def _parse_token_response(payload: dict, now: float) -> dict:
    access_token = payload.get("access_token")
    refresh_token = payload.get("refresh_token")
    expires_in = payload.get("expires_in")
    if not access_token or not refresh_token or expires_in is None:
        raise TraktAuthError(f"Unexpected Trakt token payload. {_REAUTH_MSG}")
    created_at = payload.get("created_at")
    base_ts = float(created_at) if isinstance(created_at, (int, float)) else now
    return {
        "access_token": str(access_token),
        "refresh_token": str(refresh_token),
        "expires_at": int(base_ts + float(expires_in)),
    }


def _refresh_tokens(refresh_token: str) -> dict:
    client_id = get_client_id()
    body: dict[str, str] = {
        "refresh_token": refresh_token,
        "client_id": client_id,
        "grant_type": "refresh_token",
    }
    client_secret = _optional_client_secret()
    if client_secret:
        body["client_secret"] = client_secret
    try:
        with httpx.Client(timeout=15) as client:
            r = client.post(
                f"{TRAKT_AUTH_BASE}/oauth/token",
                json=body,
                headers={"Content-Type": "application/json"},
            )
            r.raise_for_status()
            payload = r.json()
    except httpx.HTTPStatusError as exc:
        if exc.response.status_code in (400, 401, 403):
            raise TraktAuthError(_REAUTH_MSG) from exc
        raise
    return _parse_token_response(payload, time.time())


def get_access_token(force_refresh: bool = False) -> str:
    """Return a valid Trakt OAuth Bearer access token.

    Automatically reloads from disk if ``trakt_tokens.json`` was updated
    externally (e.g. CLI or in-chat re-auth), and refreshes + atomically
    persists the rotated refresh token when within ``EXPIRY_MARGIN_SECONDS``
    of expiry or when ``force_refresh`` is True.
    """
    global _cached_tokens, _cached_mtime_ns
    with _lock:
        path = _token_file_path()
        disk_mtime_ns: int | None = None
        try:
            disk_mtime_ns = os.stat(path).st_mtime_ns
        except FileNotFoundError:
            _cached_tokens = None
            _cached_mtime_ns = None

        if _cached_tokens is None or disk_mtime_ns != _cached_mtime_ns:
            _cached_tokens = _load_tokens_from_disk()
            _cached_mtime_ns = os.stat(path).st_mtime_ns

        now = time.time()
        expires_at = _cached_tokens.get("expires_at", 0)
        if force_refresh or now >= (expires_at - EXPIRY_MARGIN_SECONDS):
            try:
                refreshed = _refresh_tokens(_cached_tokens["refresh_token"])
            except TraktAuthError:
                _cached_tokens = None
                _cached_mtime_ns = None
                raise
            _cached_mtime_ns = _save_tokens_to_disk(refreshed)
            _cached_tokens = refreshed
        return _cached_tokens["access_token"]


def generate_pkce_pair() -> tuple[str, str]:
    """Return ``(code_verifier, code_challenge)`` for OAuth2 PKCE (S256)."""
    verifier = secrets.token_urlsafe(64)
    digest = hashlib.sha256(verifier.encode("ascii")).digest()
    challenge = base64.urlsafe_b64encode(digest).rstrip(b"=").decode("ascii")
    return verifier, challenge


def build_pkce_authorize_url(
    client_id: str, code_challenge: str, redirect_uri: str = DEFAULT_REDIRECT_URI
) -> str:
    qs = urlencode(
        {
            "response_type": "code",
            "client_id": client_id,
            "redirect_uri": redirect_uri,
            "code_challenge": code_challenge,
            "code_challenge_method": "S256",
        }
    )
    return f"{TRAKT_AUTH_BASE}/oauth/authorize?{qs}"


def exchange_pkce_code(
    code: str, code_verifier: str, redirect_uri: str = DEFAULT_REDIRECT_URI
) -> dict:
    """Exchange an authorization code + PKCE verifier for a token pair and save it."""
    client_id = get_client_id()
    body: dict[str, str] = {
        "code": code.strip(),
        "client_id": client_id,
        "code_verifier": code_verifier,
        "redirect_uri": redirect_uri,
        "grant_type": "authorization_code",
    }
    client_secret = _optional_client_secret()
    if client_secret:
        body["client_secret"] = client_secret
    with httpx.Client(timeout=15) as client:
        r = client.post(
            f"{TRAKT_AUTH_BASE}/oauth/token",
            json=body,
            headers={"Content-Type": "application/json"},
        )
        r.raise_for_status()
        tokens = _parse_token_response(r.json(), time.time())
    _save_tokens_to_disk(tokens)
    return tokens


def _extract_code(raw: str) -> str:
    """Accept either a bare authorization code or a full redirect URL containing ?code=..."""
    text = raw.strip()
    if "code=" in text:
        parsed = urlparse(text)
        vals = parse_qs(parsed.query).get("code")
        if vals:
            return vals[0].strip()
    return text


def run_pkce_auth(redirect_uri: str | None = None) -> None:
    """Interactive OAuth2 PKCE Authorization Code flow (works headless via paste)."""
    client_id = get_client_id()
    redir = (redirect_uri or os.environ.get("TRAKT_REDIRECT_URI") or DEFAULT_REDIRECT_URI).strip()
    verifier, challenge = generate_pkce_pair()
    url = build_pkce_authorize_url(client_id, challenge, redir)

    print("\n1. Open this URL in any browser and approve access:")
    print(f"   {url}\n")
    print("2. Paste the authorization code (or the full redirect URL containing ?code=...):")
    raw = input("Code / URL: ")
    code = _extract_code(raw)
    if not code:
        raise SystemExit("No authorization code provided.")
    exchange_pkce_code(code, verifier, redir)
    print(f"Authorized! Tokens saved to {_token_file_path()}")


def start_device_auth() -> dict:
    """Request a new Trakt OAuth Device Code pair."""
    client_id = get_client_id()
    with httpx.Client(timeout=15) as client:
        r = client.post(
            f"{TRAKT_AUTH_BASE}/oauth/device/code",
            json={"client_id": client_id},
            headers={"Content-Type": "application/json"},
        )
        r.raise_for_status()
        data = r.json()
    return {
        "device_code": data["device_code"],
        "user_code": data["user_code"],
        "verification_url": data["verification_url"],
        "expires_in": int(data.get("expires_in", 600)),
        "interval": max(int(data.get("interval", 5)), 1),
    }


def poll_device_auth(
    device_code: str,
    expires_in: int,
    interval: int,
    *,
    cancel_event: threading.Event | None = None,
    on_complete: Callable[[bool, str], None] | None = None,
) -> tuple[bool, str]:
    """Poll Trakt until the user approves, denies, expires, or is cancelled."""
    global _cached_tokens, _cached_mtime_ns
    client_id = get_client_id()
    client_secret = _optional_client_secret()
    poll_body: dict[str, str] = {"code": device_code, "client_id": client_id}
    if client_secret:
        poll_body["client_secret"] = client_secret

    deadline = time.time() + expires_in
    ok = False
    msg = "Trakt authorization timed out. Call `trakt_authorize` to try again."

    with httpx.Client(timeout=15) as client:
        while time.time() < deadline:
            if cancel_event is not None:
                if cancel_event.wait(interval):
                    return False, "Trakt authorization superseded by a newer request."
            else:
                time.sleep(interval)

            try:
                poll = client.post(
                    f"{TRAKT_AUTH_BASE}/oauth/device/token",
                    json=poll_body,
                    headers={"Content-Type": "application/json"},
                )
            except httpx.HTTPError as exc:
                logger.warning("Trakt device-token poll error: %s", exc)
                continue

            if poll.status_code == 200:
                tokens = _parse_token_response(poll.json(), time.time())
                with _lock:
                    _cached_mtime_ns = _save_tokens_to_disk(tokens)
                    _cached_tokens = tokens
                ok, msg = True, "Trakt connected! OAuth tokens saved and ready to use."
                break
            if poll.status_code == 400:
                continue  # pending user approval
            if poll.status_code == 429:
                interval += 2
                continue
            if poll.status_code == 418:
                ok, msg = False, "Trakt authorization was denied."
                break
            if poll.status_code == 410:
                ok, msg = (
                    False,
                    "Trakt authorization code expired. Call `trakt_authorize` to try again.",
                )
                break
            if poll.status_code in (404, 409):
                ok, msg = (
                    False,
                    f"Trakt device code invalid or already used (HTTP {poll.status_code}).",
                )
                break
            ok, msg = False, f"Trakt authorization failed (HTTP {poll.status_code})."
            break

    if on_complete is not None:
        try:
            on_complete(ok, msg)
        except Exception:
            logger.exception("Trakt auth completion callback failed")
    return ok, msg


def start_background_device_auth(
    on_complete: Callable[[bool, str], None] | None = None,
) -> dict:
    """Start Device Code auth and poll in a daemon thread (cancelling any prior poller)."""
    global _poll_cancel
    info = start_device_auth()
    with _lock:
        if _poll_cancel is not None:
            _poll_cancel.set()
        cancel = threading.Event()
        _poll_cancel = cancel

    thread = threading.Thread(
        target=poll_device_auth,
        args=(info["device_code"], info["expires_in"], info["interval"]),
        kwargs={"cancel_event": cancel, "on_complete": on_complete},
        name="trakt-device-auth",
        daemon=True,
    )
    thread.start()
    return info


def run_device_auth() -> None:
    """Interactive OAuth2 Device Code flow (CLI)."""
    info = start_device_auth()
    print(f"\n1. Open: {info['verification_url']}")
    print(f"2. Enter code: {info['user_code']}")
    print(f"\nWaiting up to {info['expires_in']}s for authorization...")
    ok, msg = poll_device_auth(info["device_code"], info["expires_in"], info["interval"])
    if ok:
        print(f"Authorized! Tokens saved to {_token_file_path()}")
    else:
        raise SystemExit(msg)


if __name__ == "__main__":
    from dotenv import load_dotenv

    load_dotenv(config.ENV_FILE)
    if "--pkce" in sys.argv:
        redir_arg = None
        for i, arg in enumerate(sys.argv[1:], start=1):
            if arg == "--redirect-uri" and i + 1 < len(sys.argv):
                redir_arg = sys.argv[i + 1]
        run_pkce_auth(redirect_uri=redir_arg)
    else:
        run_device_auth()
