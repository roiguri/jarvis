"""Wakes hanging `GET /bot/v1/updates` polls the instant an update is enqueued.

One uvicorn worker, so this is a single process-lifetime `asyncio.Condition` on
`app.state` — like the `EventHub` it has no sibling to synchronize with, and it
is touched only from the event loop: a poll awaits it, and the send notifies it
*after* its threadpool write has committed and returned onto the loop. Handing
an asyncio primitive to a worker thread is the one thing that breaks it.

A monotonic sequence closes the lost-wakeup window. A poll reads the sequence
before it checks the queue (and that check runs off-loop, in a threadpool); if a
send enqueues and notifies in the gap before the poll starts waiting, the
sequence has already moved, so `wait` returns at once instead of sleeping
through a notify that has already fired. Without it, that poll would hang to its
full timeout while an update sat waiting — a 25-second ✓✓ on a message that was
right there.
"""

from __future__ import annotations

import asyncio


class UpdateNotifier:
    def __init__(self) -> None:
        self._cond = asyncio.Condition()
        self._seq = 0

    def sequence(self) -> int:
        """The current notify count. Read (no `await`, so atomic on the loop)
        before a queue check and passed back to `wait`, so a notify that lands
        in between is seen, not missed."""
        return self._seq

    async def notify(self) -> None:
        async with self._cond:
            self._seq += 1
            self._cond.notify_all()

    async def wait(self, since: int, timeout: float) -> None:
        """Block until the next notify or `timeout` seconds, whichever comes
        first — returning immediately if a notify has already moved the sequence
        past `since`. Either way the caller re-checks the queue: a wake is a hint
        to look again, never a promise there is something to find.
        """
        async with self._cond:
            if self._seq != since:
                return
            try:
                await asyncio.wait_for(self._cond.wait(), timeout)
            except TimeoutError:
                pass
