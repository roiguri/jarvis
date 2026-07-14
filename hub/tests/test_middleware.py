"""`MaxRequestSizeMiddleware`: a body over `MAX_REQUEST_BYTES` is refused by
its declared `Content-Length` alone.

Driven at the raw ASGI level rather than through httpx: httpx always sends a
`Content-Length` matching the bytes it actually transmits, so it cannot
produce the one case that matters here — a header that lies large without
the bytes behind it. The `receive` passed to a rejected request raises if
awaited even once, which is what pins "never reads the body to decide."
"""

from __future__ import annotations

import json

from jarvis_app_backend.middleware import MaxRequestSizeMiddleware


def _http_scope(method: str = "POST", content_length: int | None = None) -> dict:
    headers = []
    if content_length is not None:
        headers.append((b"content-length", str(content_length).encode()))
    return {"type": "http", "method": method, "headers": headers}


class _RecordingSend:
    def __init__(self) -> None:
        self.messages: list[dict] = []

    async def __call__(self, message: dict) -> None:
        self.messages.append(message)

    def status(self) -> int:
        start = next(m for m in self.messages if m["type"] == "http.response.start")
        return start["status"]

    def body(self) -> bytes:
        chunk = next(m for m in self.messages if m["type"] == "http.response.body")
        return chunk["body"]


async def _unread_receive() -> dict:
    raise AssertionError("the body must not be read to decide whether to reject it")


async def _downstream_app(scope, receive, send) -> None:
    await send({"type": "http.response.start", "status": 200, "headers": []})
    await send({"type": "http.response.body", "body": b"ok"})


async def test_oversized_content_length_is_rejected_without_reading_the_body():
    middleware = MaxRequestSizeMiddleware(_downstream_app, max_bytes=100)
    send = _RecordingSend()

    await middleware(_http_scope(content_length=101), _unread_receive, send)

    assert send.status() == 413
    envelope = json.loads(send.body())["error"]
    assert envelope["code"] == "payload_too_large"


async def test_content_length_at_the_cap_is_let_through():
    middleware = MaxRequestSizeMiddleware(_downstream_app, max_bytes=100)
    send = _RecordingSend()

    await middleware(_http_scope(content_length=100), _unread_receive, send)

    assert send.status() == 200


async def test_a_body_bearing_request_with_no_content_length_is_rejected():
    middleware = MaxRequestSizeMiddleware(_downstream_app, max_bytes=100)
    send = _RecordingSend()

    await middleware(_http_scope(content_length=None), _unread_receive, send)

    assert send.status() == 413


async def test_get_requests_pass_through_with_no_content_length_to_check():
    middleware = MaxRequestSizeMiddleware(_downstream_app, max_bytes=100)
    send = _RecordingSend()

    await middleware(_http_scope(method="GET", content_length=None), _unread_receive, send)

    assert send.status() == 200


async def test_non_http_scopes_pass_through_untouched():
    """The lifespan scope has no `Content-Length` and no `method` key at all —
    indexing `scope["method"]` unconditionally would crash startup itself."""
    middleware = MaxRequestSizeMiddleware(_downstream_app, max_bytes=100)
    send = _RecordingSend()

    await middleware({"type": "lifespan"}, _unread_receive, send)

    assert send.status() == 200
