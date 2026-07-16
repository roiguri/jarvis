"""Brute-force throttle for POST /v1/auth/login.

Two independent limiters of this class run at login, plus the argon2
concurrency cap in `throttle.py`. A guesser must beat all three.

- **Per username** (primary, `MAX_FAILURES`/min). Catches guessing against one
  account regardless of where it comes from. This is the real brute-force
  defense.
- **Per client IP** (secondary, `MAX_IP_FAILURES`/min). Catches spraying many
  usernames from one source. The IP here is the *derived* client IP — trusted
  from `X-Forwarded-For` only when the request arrived over the Funnel edge,
  and the raw peer address otherwise. How that derivation stays forge-proof is
  `_client_ip`'s job to explain; this file only consumes its result. It is deliberately the *secondary* limiter, not the primary: the
  same device keys differently on cellular vs Tailscale, and NAT-shared
  devices share a key — so it is coarse abuse-detection, and its limit is set
  well above a household's honest fat-fingering.

There is deliberately **no global ceiling**. An earlier version had one; it
bounded the wrong quantity (attempts, not concurrent work) and, shared across
every key, let one client sending ~1 request/second put every real user into 429
indefinitely. Concurrency is bounded in `throttle.py`; guessing is bounded here.

**Memory.** Each limiter's dict is keyed by username or IP, and an attacker can
invent usernames freely. It stays bounded because every attempt that reaches
`record_failure` has already paid for an argon2 verify behind the concurrency
throttle, and `_prune` drops each key as its window expires. Sign-in also rejects
charset-invalid usernames *before* hashing and does not record them, so that path
can't grow the dict for free.

In-memory, so it resets on restart and is per-process. Fine for one backend
serving one household; Redis if that ever stops being true.
"""

from __future__ import annotations

import threading
import time
from collections import defaultdict, deque

MAX_FAILURES = 5  # per username, per window — the primary brute-force defense
WINDOW_SECONDS = 60.0

# Per client IP, per window. Well above a household's honest retries (a shared
# NAT IP may front several devices), low enough to bite a single-source spray.
MAX_IP_FAILURES = 20


class RateLimiter:
    def __init__(
        self,
        max_failures: int = MAX_FAILURES,
        window_seconds: float = WINDOW_SECONDS,
        clock=time.monotonic,
    ) -> None:
        self._max = max_failures
        self._window = window_seconds
        self._clock = clock
        self._lock = threading.Lock()
        self._failures: dict[str, deque[float]] = defaultdict(deque)

    def _prune(self, now: float) -> None:
        cutoff = now - self._window
        for key in list(self._failures):
            bucket = self._failures[key]
            while bucket and bucket[0] <= cutoff:
                bucket.popleft()
            # Drop the key entirely once it's expired, so a name-enumeration
            # sweep can't grow this dict without bound.
            if not bucket:
                del self._failures[key]

    def retry_after(self, key: str) -> int | None:
        """Seconds the caller must wait, or None when the attempt is allowed."""
        with self._lock:
            now = self._clock()
            self._prune(now)
            bucket = self._failures.get(key)
            if not bucket or len(bucket) < self._max:
                return None
            return max(1, int(bucket[0] + self._window - now) + 1)

    def record_failure(self, key: str) -> None:
        with self._lock:
            now = self._clock()
            self._prune(now)
            self._failures[key].append(now)

    def reset(self, key: str) -> None:
        """Called on a correct password: a legitimate user clears their own bucket."""
        with self._lock:
            self._failures.pop(key, None)
