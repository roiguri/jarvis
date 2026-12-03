"""Trakt API v2 OAuth2 token store and Device Code setup flow.

Trakt access tokens expire in 24 hours and refresh tokens rotate (single-use)
on every refresh. Static app credentials live in ``/app/secrets/.env``:

    TRAKT_CLIENT_ID
    TRAKT_CLIENT_SECRET

The rotating OAuth token pair is persisted atomically under
``config.DATA_DIR / "trakt_tokens.json"`` so each instance (prod / staging)
keeps its own token state and rotated refresh tokens survive restarts.

Run ``python -m tools.media.trakt._auth`` once on the host to authorize via
Trakt's Device Code flow (see ``tools/media/trakt/SETUP.md``).
"""

from __future__ import annotations

import json
import os
import tempfile
import threading
import time

import httpx

import config

TRAKT_API_BASE = "https://api.trakt.tv"
EXPIRY_MARGIN_SECONDS = 300  # refresh 5 minutes before actual expiry

_REAUTH_MSG = (
    "Trakt authorization expired or was revoked. Re-run the Device Code setup "
    "(see tools/media/trakt/SETUP.md: python -m tools.media.trakt._auth) and "
    "try again."
)


class TraktNotConfigured(RuntimeError):
    """Required Trakt credentials or OAuth token file are missing."""


class TraktAuthError(RuntimeError):
    """Trakt OAuth refresh failed (revoked/expired refresh token)."""


_lock = threading.Lock()
_cached_tokens: dict | None = None


def _token_file_path() -> str:
    return os.path.join(config.DATA_DIR, "trakt_tokens.json")


def clear_cache() -> None:
    """Reset the in-memory token cache (for tests)."""
    global _cached_tokens
    with _lock:
        _cached_tokens = None


def get_client_id() -> str:
    """Return TRAKT_CLIENT_ID or raise TraktNotConfigured."""
    client_id = os.environ.get("TRAKT_CLIENT_ID", "").strip()
    if not client_id:
        raise TraktNotConfigured(
            "Trakt is not configured (missing TRAKT_CLIENT_ID in secrets/.env)."
        )
    return client_id


def _get_client_credentials() -> tuple[str, str]:
    client_id = get_client_id()
    client_secret = os.environ.get("TRAKT_CLIENT_SECRET", "").strip()
    if not client_secret:
        raise TraktNotConfigured(
            "Trakt OAuth is not configured (missing TRAKT_CLIENT_SECRET in secrets/.env)."
        )
    return client_id, client_secret


def _load_tokens_from_disk() -> dict:
    path = _token_file_path()
    if not os.path.exists(path):
        raise TraktNotConfigured(
            "Trakt is not authorized yet (no token file found). "
            "Run `python -m tools.media.trakt._auth` (see tools/media/trakt/SETUP.md)."
        )
    try:
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
    except (OSError, json.JSONDecodeError) as exc:
        raise TraktAuthError(
            f"Trakt token file is unreadable ({exc}). {_REAUTH_MSG}"
        ) from exc
    if not isinstance(data, dict) or not data.get("access_token") or not data.get("refresh_token"):
        raise TraktAuthError(f"Trakt token file is incomplete. {_REAUTH_MSG}")
    return data


def _save_tokens_to_disk(tokens: dict) -> None:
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
    client_id, client_secret = _get_client_credentials()
    try:
        with httpx.Client(timeout=15) as client:
            r = client.post(
                f"{TRAKT_API_BASE}/oauth/token",
                json={
                    "refresh_token": refresh_token,
                    "client_id": client_id,
                    "client_secret": client_secret,
                    "redirect_uri": "urn:ietf:wg:oauth:2.0:oob",
                    "grant_type": "refresh_token",
                },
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

    Automatically refreshes and atomically persists the rotated refresh token
    when within ``EXPIRY_MARGIN_SECONDS`` of expiry or when ``force_refresh``
    is True.
    """
    global _cached_tokens
    with _lock:
        if _cached_tokens is None:
            _cached_tokens = _load_tokens_from_disk()
        now = time.time()
        expires_at = _cached_tokens.get("expires_at", 0)
        if force_refresh or now >= (expires_at - EXPIRY_MARGIN_SECONDS):
            try:
                refreshed = _refresh_tokens(_cached_tokens["refresh_token"])
            except TraktAuthError:
                _cached_tokens = None
                raise
            _save_tokens_to_disk(refreshed)
            _cached_tokens = refreshed
        return _cached_tokens["access_token"]


def run_device_auth() -> None:
    """Interactive OAuth2 Device Code flow for headless setup."""
    client_id, client_secret = _get_client_credentials()
    with httpx.Client(timeout=15) as client:
        r = client.post(
            f"{TRAKT_API_BASE}/oauth/device/code",
            json={"client_id": client_id},
            headers={"Content-Type": "application/json"},
        )
        r.raise_for_status()
        data = r.json()

        device_code = data["device_code"]
        user_code = data["user_code"]
        verification_url = data["verification_url"]
        expires_in = int(data.get("expires_in", 600))
        interval = max(int(data.get("interval", 5)), 1)

        print(f"\n1. Open: {verification_url}")
        print(f"2. Enter code: {user_code}")
        print(f"\nWaiting up to {expires_in}s for authorization...")

        deadline = time.time() + expires_in
        while time.time() < deadline:
            time.sleep(interval)
            poll = client.post(
                f"{TRAKT_API_BASE}/oauth/device/token",
                json={
                    "code": device_code,
                    "client_id": client_id,
                    "client_secret": client_secret,
                },
                headers={"Content-Type": "application/json"},
            )
            if poll.status_code == 200:
                tokens = _parse_token_response(poll.json(), time.time())
                _save_tokens_to_disk(tokens)
                print(f"Authorized! Tokens saved to {_token_file_path()}")
                return
            if poll.status_code == 400:
                continue  # pending user approval
            if poll.status_code == 429:
                interval += 2
                continue
            if poll.status_code == 418:
                raise SystemExit("Authorization denied by user.")
            if poll.status_code == 410:
                raise SystemExit("Device code expired. Run again.")
            if poll.status_code in (404, 409):
                raise SystemExit(f"Device code invalid or already used (HTTP {poll.status_code}).")
            poll.raise_for_status()

        raise SystemExit("Timed out waiting for authorization.")


if __name__ == "__main__":
    from dotenv import load_dotenv

    load_dotenv(config.ENV_FILE)
    run_device_auth()
