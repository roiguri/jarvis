"""App manifest and query-result wire shapes imported from `jarvis_bot_contract`.

Only `AppEntry` and `AppManifest` are registered on the `/v1/*` client contract
(`GET /v1/apps`). `AppQueryError` and `AppQueryResult` travel exclusively on
`POST /bot/v1/apps/{query_id}/results` and are governed by `BOT_CONTRACT_VERSION`."""

from __future__ import annotations

from jarvis_bot_contract import (
    AppEntry,
    AppManifest,
    AppManifests,
    AppQueryError,
    AppQueryResult,
    Identifier,
)

from ..contract import contract_model

contract_model(AppEntry)
contract_model(AppManifest)

__all__ = [
    "AppEntry",
    "AppManifest",
    "AppManifests",
    "AppQueryError",
    "AppQueryResult",
    "Identifier",
]
