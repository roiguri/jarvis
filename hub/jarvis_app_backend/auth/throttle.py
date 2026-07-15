"""Bound the *concurrency* of password hashing, not the count of attempts.

argon2id is memory-hard on purpose: each verify allocates 64 MiB. Starlette runs
sync handlers in a 40-thread pool, so 40 simultaneous sign-ins would allocate
~2.5 GiB — RAM the LXC does not have to spare. Counting failures per minute
never bounded this: it doesn't see concurrency, and successful sign-ins never
increment it.

So we bound the real quantity. At most MAX_CONCURRENT_HASHES verifies run at
once; the rest queue. A request that waits longer than ACQUIRE_TIMEOUT gets a
503 and can retry.

This replaces a global failure ceiling, which bounded the wrong thing and,
because it was shared across every username, let one unauthenticated client
sending ~1 request/second lock every real user out of sign-in indefinitely. A
queue degrades under load; a shared counter locks you out. Brute-force guessing
is bounded separately by the per-username and per-IP limiters (see ratelimit.py).
"""

from __future__ import annotations

import threading
from contextlib import contextmanager

# 2 x 64 MiB = 128 MiB worst-case transient. Two slots still serve ~26
# sign-ins/second at ~75ms each, and a sign-in happens once per device — this
# is a DoS bound, not a throughput target, so keeping it small costs nothing
# user-visible. Do not raise it: memory_cost x max concurrent hashes is RAM
# the LXC must actually own.
MAX_CONCURRENT_HASHES = 2

# Long enough to ride out a burst, short enough that the client isn't left
# hanging. A 503 here is transient: it clears the moment the flood stops.
ACQUIRE_TIMEOUT_SECONDS = 10.0


class HashCapacityError(RuntimeError):
    """No hashing slot became free before the timeout."""


class HashThrottle:
    def __init__(
        self,
        max_concurrent: int = MAX_CONCURRENT_HASHES,
        timeout: float = ACQUIRE_TIMEOUT_SECONDS,
    ) -> None:
        self._sem = threading.BoundedSemaphore(max_concurrent)
        self._timeout = timeout

    @contextmanager
    def slot(self):
        if not self._sem.acquire(timeout=self._timeout):
            raise HashCapacityError("no argon2 slot available")
        try:
            yield
        finally:
            self._sem.release()
