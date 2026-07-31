"""An async access-token provider for FCM HTTP v1, backed by a service
account credential.

`google-auth`'s `Credentials.refresh` is a real, blocking network call —
not just synchronous Python, but I/O on a socket — so it can stall the one
uvicorn worker exactly like any other blocking call this codebase
threadpools (architecture §4). That includes the very first, cold-start
refresh: there is no already-valid cached token to skip it with, so
threadpooling only *later* refreshes would still stall the loop once, on
whichever request happens to trigger it.

`google.auth.transport.requests.Request` would cover the transport
`refresh` needs, but it imports the third-party `requests` package, which
nothing else in this codebase depends on. `_HttpxRequest` below adapts
`google.auth.transport.Request`'s small callable interface onto a
synchronous `httpx.Client` instead, so the refresh needs nothing beyond the
two dependencies this sender is already built on (`httpx` + `google-auth`).
"""

from __future__ import annotations

from collections.abc import Awaitable, Callable
from pathlib import Path

import httpx
from google.auth.transport import Request as _AuthRequest
from google.auth.transport import Response as _AuthResponse
from google.oauth2.service_account import Credentials
from starlette.concurrency import run_in_threadpool

# Firebase Cloud Messaging's own scope for the v1 send API — the only
# capability this credential is ever asked to prove.
FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging"


class _HttpxResponse(_AuthResponse):
    def __init__(self, response: httpx.Response) -> None:
        self._response = response

    @property
    def status(self) -> int:
        return self._response.status_code

    @property
    def headers(self) -> dict:
        return dict(self._response.headers)

    @property
    def data(self) -> bytes:
        return self._response.content


class _HttpxRequest(_AuthRequest):
    """See module docstring: stands in for
    `google.auth.transport.requests.Request` without needing `requests`."""

    def __call__(self, url, method="GET", body=None, headers=None, timeout=None, **kwargs):
        with httpx.Client() as client:
            response = client.request(method, url, content=body, headers=headers, timeout=timeout)
        return _HttpxResponse(response)


def build_token_provider(credentials_path: Path) -> Callable[[], Awaitable[str]]:
    """Load the service-account credential once, and return an async
    callable that mints, caches, and refreshes its access token.

    The credential is loaded eagerly here (a bad path fails at startup, not
    on the first send); each call to the returned callable only refreshes
    when the cached token is missing or expired, so a live sender is not
    hitting Google on every push.
    """
    credentials = Credentials.from_service_account_file(str(credentials_path), scopes=[FCM_SCOPE])
    request = _HttpxRequest()

    async def token() -> str:
        if not credentials.valid:
            await run_in_threadpool(credentials.refresh, request)
        return credentials.token

    return token
