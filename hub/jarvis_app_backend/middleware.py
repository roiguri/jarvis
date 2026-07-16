"""Bounds the size of a request body before anything downstream reads it.

`MAX_REQUEST_BYTES` is a safety valve, not a restriction: sized just above
the per-attachment upload cap, so it never touches a legitimate upload and
only ever catches the body that comes from a bug or an attacker. It does not
make large uploads safe — streaming an upload to disk instead of buffering
it does that — it only stops one that never should have started.

The check is against the declared `Content-Length`, never the body itself.
Reading the body to measure it would be the exact failure this exists to
prevent: the event loop is the whole server (architecture §4), and an
unbounded read on it stalls every SSE stream and every long-poll parked on
the same loop. A body-bearing request with no declared length is refused for
the same reason — this app has nothing that streams a request body, so an
undeclared length has no honest use here.
"""

from __future__ import annotations

import json

from starlette.datastructures import Headers
from starlette.types import ASGIApp, Receive, Scope, Send

# Just above the 50 MB per-attachment cap. A flat, unrelated round number
# would carry no reasoning about the cap it sits above; this one is derived
# from it.
MAX_REQUEST_BYTES = 60 * 1024 * 1024

# Only these carry a request body on this contract (architecture §5's client
# API); a GET/DELETE with no body has no Content-Length to check.
_BODY_BEARING_METHODS = frozenset({"POST", "PUT", "PATCH"})

_REJECTION_BODY = json.dumps(
    {
        "error": {
            "code": "payload_too_large",
            "message": "Request body exceeds the size limit.",
        }
    }
).encode()


class MaxRequestSizeMiddleware:
    """Rejects a request whose declared `Content-Length` exceeds `max_bytes`,
    read from the ASGI scope's headers alone — `self.app` is never invoked,
    so nothing downstream ever calls `receive()` for a rejected request."""

    def __init__(self, app: ASGIApp, max_bytes: int = MAX_REQUEST_BYTES) -> None:
        self.app = app
        self.max_bytes = max_bytes

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http" or scope["method"] not in _BODY_BEARING_METHODS:
            await self.app(scope, receive, send)
            return

        content_length = Headers(scope=scope).get("content-length")
        declared = None
        if content_length is not None:
            try:
                declared = int(content_length)
            except ValueError:
                declared = None

        if declared is None or declared > self.max_bytes:
            await self._reject(send)
            return

        await self.app(scope, receive, send)

    @staticmethod
    async def _reject(send: Send) -> None:
        await send(
            {
                "type": "http.response.start",
                "status": 413,
                "headers": [(b"content-type", b"application/json")],
            }
        )
        await send({"type": "http.response.body", "body": _REJECTION_BODY})
