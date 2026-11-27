"""`GET /v1/events` — the standing SSE stream (architecture §5, §6).

Foreground-only: reconnect is refetch-then-attach against
`GET /v1/messages?since_id=`, never a mid-stream resume, so this carries no
`Last-Event-ID` handling at all.
"""

from __future__ import annotations

import asyncio
import json
from collections.abc import AsyncIterator
from typing import Any

from fastapi import APIRouter, Depends, Request
from starlette.responses import StreamingResponse

from ..auth.dependencies import AuthContext, require_device
from ..events import EventHub

router = APIRouter()

# A comment frame keeps the connection (and any intermediary) from treating
# an idle stream as dead. Read as a module attribute rather than a default
# argument, so a test can shorten it with `monkeypatch.setattr` without
# waiting 15 real seconds; production takes the default untouched.
KEEPALIVE_INTERVAL_S = 15.0


def _frame(event: dict[str, Any]) -> str:
    # A persistent event carries an `id:` — the message id, which is the SSE
    # resume cursor. An ephemeral one (a tool chip, a stream delta) has none:
    # there is nothing to resume from, so it is framed without an id: line. The
    # presence of an "id" key is what separates the two.
    prefix = f"id: {event['id']}\n" if "id" in event else ""
    return f"{prefix}event: {event['type']}\ndata: {json.dumps(event['data'])}\n\n"


async def _stream(request: Request, hub: EventHub) -> AsyncIterator[str]:
    async with hub.subscribe() as queue:
        while True:
            if await request.is_disconnected():
                return
            try:
                event = await asyncio.wait_for(queue.get(), timeout=KEEPALIVE_INTERVAL_S)
            except TimeoutError:
                yield ": keepalive\n\n"
                continue
            yield _frame(event)


@router.get("/events")
async def events(
    request: Request,
    ctx: AuthContext = Depends(require_device),
) -> StreamingResponse:
    hub: EventHub = request.app.state.event_hub
    return StreamingResponse(_stream(request, hub), media_type="text/event-stream")
