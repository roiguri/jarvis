"""Bot API wire models — re-exported from `jarvis_bot_contract`.

None of these are registered on the `/v1/*` client contract: changes to
`/bot/v1/*` models affect `BOT_CONTRACT_VERSION` only and never change the
Android client's `contract_version`."""

from __future__ import annotations

from jarvis_bot_contract import (
    ActionUpdate,
    AppQueryUpdate,
    BotEvent,
    BotMessageMeta,
    BotPatchRequest,
    BotSendRequest,
    BotUpdate,
    DeviceSignalUpdate,
    LiveSessionRequestedUpdate,
    MessageUpdate,
)

__all__ = [
    "ActionUpdate",
    "AppQueryUpdate",
    "BotEvent",
    "BotMessageMeta",
    "BotPatchRequest",
    "BotSendRequest",
    "BotUpdate",
    "DeviceSignalUpdate",
    "LiveSessionRequestedUpdate",
    "MessageUpdate",
]
