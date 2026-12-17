"""The `/v1/*` client wire contract, generated: `docs/contracts/CLIENT_CONTRACT.md`
is JSON Schema plus the client endpoint list, rendered from this module by
`hub/scripts/export_contract.py`.

Two registries feed it, deliberately different shapes:

- **Models** are opt-in (`@contract_model`), scoped strictly to client-facing
  `/v1/*` payloads. Bot-only models (`/bot/v1/*`) live in `packages/bot-contract`
  and are hashed independently under `BOT_CONTRACT_VERSION`.
- **Endpoints** are read straight off the mounted FastAPI app, filtered to
  exclude `/bot/*` routes so bot-surface changes never trip Android's client
  contract check.

`contract_version` is a **structural** hash (`compute_structural_contract_version`):
prose-only schema metadata (`description`, `title`, `examples`) and route
summaries are excluded from the hash so docstring edits never change
`contract_version`, while any wire-shape or client-route change does.
"""

from __future__ import annotations

import json
from typing import TypeVar

from jarvis_bot_contract import compute_structural_contract_version
from pydantic import BaseModel
from starlette.routing import WebSocketRoute

_ModelT = TypeVar("_ModelT", bound=type[BaseModel])

_MODELS: dict[str, type[BaseModel]] = {}


def contract_model(cls: _ModelT) -> _ModelT:
    """Mark a Pydantic model as part of the `/v1/*` client wire contract."""
    _MODELS[cls.__name__] = cls
    return cls


def iter_websocket_routes(app) -> list[tuple[str, str]]:
    """Return `(path, name)` for every mounted WebSocket route on `app`,
    traversing FastAPI's included-router tree."""
    found: list[tuple[str, str]] = []

    def _walk(routes, prefix: str) -> None:
        for route in routes:
            if isinstance(route, WebSocketRoute):
                found.append((prefix + route.path, route.name or ""))
            else:
                nested = getattr(route, "original_router", None)
                if nested is not None:
                    ctx = getattr(route, "include_context", None)
                    sub_prefix = prefix + (getattr(ctx, "prefix", "") or "")
                    _walk(nested.routes, sub_prefix)

    _walk(app.routes, "")
    return found


def _discover_endpoints() -> list[tuple[str, str, str]]:
    """(method, path, summary) for every client (`/v1/*`) route on the live app,
    sorted for a stable diff. Excludes `/bot/*` routes, which belong to
    `packages/bot-contract`."""
    try:
        from jarvis_app_backend.app import app
    except ModuleNotFoundError:
        return []

    http_endpoints: list[tuple[str, str, str]] = []
    for path, operations in app.openapi().get("paths", {}).items():
        if path.startswith("/bot/"):
            continue
        for method, operation in operations.items():
            if method.upper() in {"HEAD", "OPTIONS"}:
                continue
            summary = operation.get("summary") or operation.get("operationId") or ""
            http_endpoints.append((method.upper(), path, summary))
    if not http_endpoints and app.routes:
        raise RuntimeError(
            "endpoint discovery found zero client endpoints but the app has routes "
            "mounted — this is a discovery bug, not an empty app"
        )
    ws_endpoints = [
        ("WS", path, name)
        for path, name in iter_websocket_routes(app)
        if not path.startswith("/bot/")
    ]
    return sorted(http_endpoints + ws_endpoints)


def _render_body() -> str:
    """Render the human-readable `/v1/*` endpoints and JSON Schemas."""
    endpoints = _discover_endpoints()
    if not endpoints:
        raise RuntimeError(
            "contract render found zero mounted client endpoints — refusing to write "
            "a stub contract. Check that this interpreter can actually import "
            "jarvis_app_backend.app (a missing dependency import-errors "
            "silently into '0 endpoints' here)."
        )
    if not _MODELS:
        raise RuntimeError(
            "contract render found zero contract models — refusing to write a stub contract."
        )

    lines: list[str] = ["## Endpoints", ""]
    for method, path, summary in endpoints:
        lines.append(f"- `{method} {path}`" + (f" — {summary}" if summary else ""))
    lines.append("")
    lines.extend(["## Models", ""])
    for name in sorted(_MODELS):
        schema = json.dumps(_MODELS[name].model_json_schema(), indent=2, sort_keys=True)
        lines.append(f"### {name}")
        lines.append("")
        lines.append("```json")
        lines.append(schema)
        lines.append("```")
        lines.append("")
    return "\n".join(lines) + "\n"


def contract_version() -> str:
    """Structural 16-char tripwire hash for the `/v1/*` client contract.

    Excludes prose-only JSON Schema metadata (`description`, `title`, `examples`)
    and route summaries so docstring edits never change the hash."""
    endpoints = _discover_endpoints()
    if not endpoints:
        raise RuntimeError(
            "contract_version found zero mounted client endpoints — check app import."
        )
    if not _MODELS:
        raise RuntimeError("contract_version found zero contract models.")
    return compute_structural_contract_version(
        models=_MODELS,
        endpoints=[(method, path) for method, path, _ in endpoints],
    )


def render_contract() -> str:
    body = _render_body()
    version = contract_version()
    header = (
        "<!-- GENERATED FILE. Run `python hub/scripts/export_contract.py` to refresh;\n"
        "     `--check` verifies it is current (used in CI). Never hand-edited. -->\n\n"
        "# jarvis-app client wire contract (`/v1/*`)\n\n"
        "JSON Schema plus the client endpoint list, generated from the `/v1/*` routes\n"
        "and models under `hub/jarvis_app_backend`. Bot endpoints (`/bot/v1/*`) live in\n"
        "`docs/contracts/BOT_CONTRACT.md`. The structural hash excludes prose-only\n"
        "metadata (`description`, `title`, `examples`).\n\n"
        f"`contract_version`: `{version}`\n\n"
    )
    return header + body
