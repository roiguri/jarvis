"""The SSE hub: an in-process fan-out of persistent events (`message_created`
/ `message_updated`, architecture §5) to every connected `GET /v1/events`
stream.

Lives on `app.state`, process-lifetime, like the rate limiters — one uvicorn
worker means this registry has no sibling to synchronize with, and the
in-memory fan-out is exactly what breaks under a second one (architecture §4).

Neither method here is thread-safe, and none needs to be: `asyncio.Queue` is
built for single-loop use, and every caller in this codebase reaches it from
the event loop itself — `subscribe()` from the `async def` route, and
`publish()` from `POST /v1/messages` only *after* its blocking database write
has returned from `run_in_threadpool` back onto the loop. A caller that
publishes from a worker thread instead would be handing an asyncio primitive
to a thread it was never built to handle.
"""

from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from typing import Any

# Bounded so one stalled subscriber cannot hold unbounded memory. A queue
# this deep only fills when a client has stopped reading altogether — the
# publish side treats that as a dead connection, not a backlog to protect.
QUEUE_MAXSIZE = 32


class EventHub:
    """A registry of per-connection queues. Nothing here resumes a dropped
    connection — reconnect is refetch-then-attach (architecture §6), so a
    subscriber that goes away is simply gone, not indexed for later replay.

    A missed `message_updated` is recovered only because every one is a
    one-way step out of a state the client can see (`delivered_at` NULL →
    stamped, a block `state` null → terminal): the client re-reads exactly its
    rows still in such a state. A new kind of update that can change any row
    at any time would be lost for good to a detached client — architecture §5.
    """

    def __init__(self) -> None:
        self._subscribers: set[asyncio.Queue[dict[str, Any]]] = set()

    @asynccontextmanager
    async def subscribe(self) -> AsyncIterator[asyncio.Queue[dict[str, Any]]]:
        """Register a queue for the life of the `async with` block, and
        remove it on the way out unconditionally — cancellation included, so
        a client that disconnects mid-stream cannot leak its queue forever.
        """
        queue: asyncio.Queue[dict[str, Any]] = asyncio.Queue(maxsize=QUEUE_MAXSIZE)
        self._subscribers.add(queue)
        try:
            yield queue
        finally:
            # `discard`, not `remove`: `publish` may already have evicted this
            # same queue on overflow, and a second removal must not raise.
            self._subscribers.discard(queue)

    def publish(self, event: dict[str, Any]) -> None:
        """Push `event` to every subscriber. Never blocks and never raises on
        a full queue: a publisher is a request handler (`POST /v1/messages`)
        and the event loop is the whole server (architecture §4), so one
        stuck client backing up its queue must cost that client its stream,
        not stall every other one waiting on this call to return.
        """
        for queue in list(self._subscribers):
            try:
                queue.put_nowait(event)
            except asyncio.QueueFull:
                self._subscribers.discard(queue)

    def subscriber_count(self) -> int:
        return len(self._subscribers)
