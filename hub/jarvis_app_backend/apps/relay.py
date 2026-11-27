"""Queries parked mid-flight, waiting for the agent to answer them.

A client's request for app data cannot be served by the hub — the data is the
agent's — and the hub cannot call the agent either: the agent connects *out*
over its long-poll (architecture §6), which is the only channel between them.
So the request parks here on a `Future`, the question goes out on the queue the
agent is already polling, and the agent's answer resolves the future the parked
request is suspended on.

Two bounds, both from the single event loop the hub runs on (§4). A park is an
`await` and costs the loop nothing while it waits — but an agent that has
stopped answering would otherwise accumulate parked requests until the process
dies, so the number of them is capped. And every park has a hard deadline: a
request that hangs forever is the failure §7b exists to forbid, since the phone
would show a spinner that can never resolve.

The queue outlives the park, and that asymmetry is deliberate. The question is
written to the durable update queue (one integer offset is the agent's whole ack
protocol, so there is nowhere else an `update_id` can come from), while the
future waiting for it lives only in this process. A hub restart, or a query that
already timed out, therefore leaves a question the agent may still fetch and
answer into nothing. `resolve` refusing an unknown id is what makes that
harmless: the work is wasted, and nothing is corrupted by it.
"""

from __future__ import annotations

import asyncio

# How long a parked query waits before it is abandoned. Bounded well under the
# agent's own long-poll cycle so a client hears something definite while it is
# still plausibly waiting, rather than sitting behind a poll that may itself be
# most of a minute from returning.
QUERY_TIMEOUT_S = 20.0

# How many queries may be parked at once. The ceiling is what stops a wedged or
# departed agent from turning every app screen into another suspended request
# held for the timeout's duration.
MAX_IN_FLIGHT = 32


class RelayBusy(Exception):
    """Raised when the in-flight cap is already reached."""


class RelayTimeout(Exception):
    """Raised when the agent did not answer inside `QUERY_TIMEOUT_S`."""


class QueryRelay:
    """Process-lifetime on `app.state`, like the event hub and the update
    notifier — the request that parks and the `results` POST that resolves it
    are two different requests, and they can only meet on one shared object.

    Not thread-safe, and does not need to be: every method runs on the one event
    loop, and none of them awaits between reading and mutating `_waiters`.
    """

    def __init__(
        self, timeout_s: float = QUERY_TIMEOUT_S, max_in_flight: int = MAX_IN_FLIGHT
    ) -> None:
        self._waiters: dict[str, asyncio.Future] = {}
        self._timeout_s = timeout_s
        self._max_in_flight = max_in_flight

    def park(self, query_id: str) -> asyncio.Future:
        """Register `query_id` as awaited. Called before the question is
        enqueued, so an answer can never arrive before there is a future to
        take it."""
        if len(self._waiters) >= self._max_in_flight:
            raise RelayBusy()
        future: asyncio.Future = asyncio.get_running_loop().create_future()
        self._waiters[query_id] = future
        return future

    async def wait(self, query_id: str, future: asyncio.Future):
        """Await the agent's answer, or give up. Either way `query_id` is gone
        from `_waiters` on return — including when the caller is cancelled,
        which is what a client hanging up mid-query looks like."""
        try:
            return await asyncio.wait_for(asyncio.shield(future), self._timeout_s)
        except TimeoutError as exc:
            raise RelayTimeout() from exc
        finally:
            self._waiters.pop(query_id, None)

    def resolve(self, query_id: str, result) -> bool:
        """Hand an answer to whoever is waiting. Returns False when nobody is —
        an id this process never issued, one already answered, or one whose
        request has since timed out or hung up.

        The caller turns that False into a refusal rather than dropping it: an
        agent answering into nothing should be told, not left to believe the
        answer landed.
        """
        future = self._waiters.pop(query_id, None)
        if future is None or future.done():
            return False
        future.set_result(result)
        return True

    def discard(self, query_id: str) -> None:
        """Drop a waiter without answering it — the parked request gave up for
        a reason of its own (the client hung up, the enqueue failed). Distinct
        from `resolve` so releasing a slot never looks like delivering a result,
        and safe to call on an id already gone."""
        self._waiters.pop(query_id, None)

    def in_flight(self) -> int:
        return len(self._waiters)
