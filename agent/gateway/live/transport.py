"""Channel-agnostic Live voice session contracts and wire framing constants.

Gateway boundary rule: this package NEVER imports `agent.py`, `episodes`, `main.py`,
or any concrete channel under `gateway/channels/`. Channels implement `LiveTransport`
(a 3-method socket adapter) and optionally pass `on_timeline` / `fetch_attachment`
hooks if they have a persistent chat feed or attachment store.
"""

from __future__ import annotations

import asyncio
import re
from collections.abc import AsyncIterator, Awaitable, Callable
from typing import Any, Protocol, runtime_checkable

# Binary frame prefixes shared across Live transports.
FRAME_MIC_PCM_16K = 0x01
FRAME_VOICE_PCM_24K = 0x02

# Spoken when Jarvis's own turn fails. Internal exception details stay in logs only.
TOOL_FAILURE_ANSWER = "I couldn't finish that one — something went wrong on my side."

# ULID attachment id format (prevents path-traversal on WS attachment_id).
ATT_ID_RE = re.compile(r"^att_[0-9A-HJKMNP-TV-Z]{26}$")

# Optional channel hooks for surfaces that also maintain a persistent chat timeline
# or mid-call attachment store. Voice-only channels omit both.
TimelinePoster = Callable[[str, str | None, list[str] | None], Awaitable[None]]
AttachmentFetcher = Callable[[str], Awaitable[bytes | None]]


@runtime_checkable
class LiveTransport(Protocol):
    """Minimal socket I/O contract for one Live voice session."""

    def receive(self) -> AsyncIterator[bytes | str]:
        """Yield inbound binary or JSON-text frames until the socket closes."""
        ...

    async def send_json(self, payload: dict[str, Any]) -> None:
        """Send one JSON control/transcript/state event to the client."""
        ...

    async def send_bytes(self, data: bytes) -> None:
        """Send one binary audio frame to the client."""
        ...


@runtime_checkable
class LiveEngine(Protocol):
    """Transport-facing voice engine run for one Live session."""

    closed: asyncio.Event

    async def run(self) -> None: ...

    async def inject_proactive(self, text: str, *, event: str | None = None) -> bool: ...

    async def inject_typed(self, text: str, image_ids: list[str], quoted: str | None) -> bool: ...
