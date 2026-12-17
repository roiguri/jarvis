"""Structural hashing and Markdown rendering for the `/bot/v1/*` contract.

`strip_schema_docs` strips prose-only JSON Schema keys (`description`, `title`,
`examples`) before hashing so docstring and comment edits never change the wire
version hash, while any structural field, type, constraint, or route change does.
"""

from __future__ import annotations

import hashlib
import json
from collections.abc import Mapping, Sequence
from typing import Any

from pydantic import BaseModel

from .apps import AppEntry, AppManifest, AppQueryError, AppQueryResult
from .attachments import Attachment
from .bot import (
    ActionUpdate,
    AppQueryUpdate,
    BotEvent,
    BotMessageMeta,
    BotPatchRequest,
    BotSendRequest,
    DeviceSignalUpdate,
    LiveSessionRequestedUpdate,
    MessageUpdate,
)
from .commands import Command
from .errors import ApiError
from .messages import (
    ButtonsBlock,
    CardBlock,
    ConfirmationBlock,
    FormBlock,
    Message,
    MessageMeta,
    ReplyQuote,
    ReplyThumbnail,
)
from .routes import BOT_ENDPOINTS
from .signals import DeviceSignal, DeviceSignalsResponse, NextAlarmPayload

_DOC_KEYS: frozenset[str] = frozenset({"description", "title", "examples"})

BOT_CONTRACT_MODELS: dict[str, type[BaseModel]] = {
    cls.__name__: cls
    for cls in (
        ActionUpdate,
        ApiError,
        AppEntry,
        AppManifest,
        AppQueryError,
        AppQueryResult,
        AppQueryUpdate,
        Attachment,
        BotEvent,
        BotMessageMeta,
        BotPatchRequest,
        BotSendRequest,
        ButtonsBlock,
        CardBlock,
        Command,
        ConfirmationBlock,
        DeviceSignal,
        DeviceSignalsResponse,
        DeviceSignalUpdate,
        FormBlock,
        LiveSessionRequestedUpdate,
        Message,
        MessageMeta,
        MessageUpdate,
        NextAlarmPayload,
        ReplyQuote,
        ReplyThumbnail,
    )
}


def strip_schema_docs(obj: Any) -> Any:
    """Recursively remove prose-only JSON Schema metadata (`description`, `title`, `examples`).

    Only strips keys inside schema object dicts — never touches property names
    inside a `"properties"` mapping (e.g. a real wire field literally named
    `"title"` or `"description"` on `CardPayload` or `Command` is preserved!).
    """
    if isinstance(obj, dict):
        result: dict[str, Any] = {}
        for key, value in obj.items():
            if key == "properties" and isinstance(value, dict):
                result[key] = {
                    prop_name: strip_schema_docs(prop_schema)
                    for prop_name, prop_schema in value.items()
                }
            elif key in _DOC_KEYS:
                continue
            else:
                result[key] = strip_schema_docs(value)
        return result
    if isinstance(obj, list):
        return [strip_schema_docs(item) for item in obj]
    return obj


def compute_structural_contract_version(
    models: Mapping[str, type[BaseModel]],
    endpoints: Sequence[tuple[str, str]],
) -> str:
    """Compute a 16-char structural SHA-256 hash over sorted endpoints and stripped schemas."""
    payload = {
        "endpoints": sorted((method.upper(), path) for method, path in endpoints),
        "models": {
            name: strip_schema_docs(models[name].model_json_schema()) for name in sorted(models)
        },
    }
    canonical = json.dumps(payload, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()[:16]


def compute_bot_contract_version(
    models: Mapping[str, type[BaseModel]] = BOT_CONTRACT_MODELS,
    endpoints: Sequence[tuple[str, str]] = BOT_ENDPOINTS,
) -> str:
    """Compute the 16-char structural hash for the `/bot/v1/*` wire contract."""
    return compute_structural_contract_version(models=models, endpoints=endpoints)


BOT_CONTRACT_VERSION: str = compute_bot_contract_version()


def render_bot_contract_markdown() -> str:
    """Render `docs/contracts/BOT_CONTRACT.md` from `BOT_ENDPOINTS` and `BOT_CONTRACT_MODELS`."""
    version = compute_bot_contract_version()
    lines: list[str] = [
        "<!-- GENERATED FILE. Run `python packages/bot-contract/scripts/export_bot_contract.py` to refresh;",
        "     `--check` verifies it is current (used in CI). Never hand-edited. -->",
        "",
        "# Jarvis Bot API Wire Contract (`/bot/v1/*`)",
        "",
        "Agent-facing HTTP JSON contract shared by `hub/` and `agent/` via `packages/bot-contract`.",
        "The structural hash excludes prose-only schema metadata (`description`, `title`, `examples`).",
        "",
        f"`bot_contract_version`: `{version}`",
        "",
        "## Endpoints",
        "",
    ]
    for method, path in BOT_ENDPOINTS:
        lines.append(f"- `{method} {path}`")
    lines.extend(["", "## Models", ""])
    for name in sorted(BOT_CONTRACT_MODELS):
        schema = json.dumps(BOT_CONTRACT_MODELS[name].model_json_schema(), indent=2, sort_keys=True)
        lines.extend([f"### {name}", "", "```json", schema, "```", ""])
    return "\n".join(lines)
