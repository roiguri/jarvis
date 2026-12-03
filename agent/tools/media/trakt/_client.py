"""Trakt API v2 HTTP client helpers (non-tool)."""

from __future__ import annotations

import httpx

from tools.media._shared import _NETWORK_ERRORS
from tools.media.trakt._auth import (
    TRAKT_API_BASE,
    TraktAuthError,
    TraktNotConfigured,
    get_access_token,
    get_client_id,
)


def _headers(client_id: str, access_token: str | None = None) -> dict[str, str]:
    headers = {
        "Content-Type": "application/json",
        "trakt-api-version": "2",
        "trakt-api-key": client_id,
    }
    if access_token:
        headers["Authorization"] = f"Bearer {access_token}"
    return headers


def trakt_request(
    method: str,
    path: str,
    *,
    params: dict | None = None,
    json_body: dict | None = None,
    auth: bool = True,
    timeout: float = 15.0,
) -> list | dict | None:
    """Perform a Trakt API v2 request.

    When ``auth=True``, attaches an OAuth Bearer token and retries once after
    a forced token refresh if Trakt responds with HTTP 401.
    """
    client_id = get_client_id()
    access_token = get_access_token() if auth else None
    url = f"{TRAKT_API_BASE}{path}"

    with httpx.Client(timeout=timeout) as client:
        r = client.request(
            method,
            url,
            headers=_headers(client_id, access_token),
            params=params or None,
            json=json_body,
        )
        if auth and r.status_code == 401:
            access_token = get_access_token(force_refresh=True)
            r = client.request(
                method,
                url,
                headers=_headers(client_id, access_token),
                params=params or None,
                json=json_body,
            )
        r.raise_for_status()
        if r.status_code == 204 or not r.content:
            return None
        return r.json()


def trakt_get(
    path: str,
    *,
    params: dict | None = None,
    auth: bool = True,
    timeout: float = 15.0,
) -> list | dict | None:
    return trakt_request("GET", path, params=params, auth=auth, timeout=timeout)


def trakt_post(
    path: str,
    json_body: dict,
    *,
    params: dict | None = None,
    auth: bool = True,
    timeout: float = 15.0,
) -> list | dict | None:
    return trakt_request(
        "POST", path, params=params, json_body=json_body, auth=auth, timeout=timeout
    )


def trakt_delete(
    path: str,
    *,
    params: dict | None = None,
    auth: bool = True,
    timeout: float = 15.0,
) -> list | dict | None:
    return trakt_request("DELETE", path, params=params, auth=auth, timeout=timeout)


def format_trakt_error(exc: Exception) -> str:
    """Turn Trakt/httpx exceptions into a concise, actionable string for the LLM."""
    if isinstance(exc, (TraktNotConfigured, TraktAuthError)):
        return str(exc)
    if isinstance(exc, _NETWORK_ERRORS):
        return "Error: Trakt API is unreachable."
    if isinstance(exc, httpx.HTTPStatusError):
        status = exc.response.status_code
        if status == 429:
            retry_after = exc.response.headers.get("Retry-After")
            hint = f" Retry after {retry_after}s." if retry_after else ""
            return f"Error: Trakt rate limit exceeded (HTTP 429).{hint}"
        if status == 420:
            return "Error: Trakt account limit exceeded (HTTP 420 — VIP may be required for this list size)."
        body = ""
        try:
            data = exc.response.json()
            if isinstance(data, dict):
                body = data.get("error_description") or data.get("error") or ""
        except Exception:
            body = exc.response.text[:200]
        detail = f" — {body}" if body else ""
        return f"Error: Trakt returned HTTP {status}{detail}."
    return f"Error: Trakt request failed ({exc})."
