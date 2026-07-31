"""The `PushSender` seam: one interface, several backends behind it.

`send` is `async` so a real backend can await its HTTP call without ever
blocking the loop (architecture §4) — a synchronous send would stall every
SSE stream and every long-poll on the one uvicorn worker. Data values are
strings because FCM's data payload is string-valued; keeping that at the
seam means every backend receives the same already-stringified shape.

`PushResult` has one member because that is the only outcome either backend
below can produce: a send either went out (or was recorded) or it didn't
matter — this is best-effort (architecture §6b), so there is no failure a
caller needs to branch on yet.
"""

from __future__ import annotations

import enum
import logging
from typing import Protocol

_log = logging.getLogger(__name__)


class PushResult(enum.Enum):
    OK = "ok"


class PushSender(Protocol):
    async def send(
        self, token: str, data: dict[str, str], *, high_priority: bool
    ) -> PushResult: ...


class NoopSender:
    """Sends nothing. The default backend, and what every test gets unless
    it swaps in `RecordingSender` — a push send must never depend on a
    device actually receiving anything for the rest of the hub to work."""

    async def send(self, token: str, data: dict[str, str], *, high_priority: bool) -> PushResult:
        return PushResult.OK


class RecordingSender:
    """Records every call instead of sending it, so a test — or a hub log —
    can see what would have gone out without a network or a phone."""

    def __init__(self) -> None:
        self.calls: list[tuple[str, dict[str, str], bool]] = []

    async def send(self, token: str, data: dict[str, str], *, high_priority: bool) -> PushResult:
        self.calls.append((token, data, high_priority))
        _log.info(
            "push send recorded: token=%s data=%s high_priority=%s", token, data, high_priority
        )
        return PushResult.OK


def build_push_sender(config) -> PushSender:
    """Map `config.push_backend` to the sender it names."""
    if config.push_backend == "noop":
        return NoopSender()
    if config.push_backend == "recording":
        return RecordingSender()
    raise ValueError(f"unknown push_backend: {config.push_backend!r}")
