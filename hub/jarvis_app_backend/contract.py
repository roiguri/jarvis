"""The wire contract, generated: `docs/CONTRACT.md` is JSON Schema plus the
endpoint list, rendered from this module by `scripts/export_contract.py`.

Two registries feed it, deliberately different shapes:

- **Models** are opt-in (`@contract_model`), because not every Pydantic model in
  this package is on the wire — `config.Config` never should be. A model
  becomes part of the contract by being decorated, not by existing.
- **Endpoints** are read straight off the mounted FastAPI app once one exists,
  because the app *is* the definitive list — a second, hand-maintained one
  would only drift from it.

`contract_version` hashes the rendered body (models + endpoints), never the
file's own header line, so embedding the hash in the file it describes isn't
circular.
"""

from __future__ import annotations

import hashlib
import json
from typing import TypeVar

from pydantic import BaseModel

_ModelT = TypeVar("_ModelT", bound=type[BaseModel])

_MODELS: dict[str, type[BaseModel]] = {}


def contract_model(cls: _ModelT) -> _ModelT:
    """Mark a Pydantic model as part of the wire contract."""
    _MODELS[cls.__name__] = cls
    return cls


def _discover_endpoints() -> list[tuple[str, str, str]]:
    """(method, path, summary) for every route on the live app, sorted for a
    stable diff. Reads `app.openapi()["paths"]` rather than walking
    `app.routes` by hand: the OpenAPI dict is a public, documented shape,
    where the route objects behind it are framework internals that have
    changed shape across releases without warning.

    Empty is only ever honest when nothing is mounted at all. If the app
    carries routes but the schema yields none, that is this function failing
    silently, not the app being empty — and a silent empty here is worse than
    a crash, because it makes every check downstream of it pass on a
    contract nobody generated. So that case raises instead of returning [].
    """
    try:
        from jarvis_app_backend.app import app
    except ModuleNotFoundError:
        return []

    endpoints: list[tuple[str, str, str]] = []
    for path, operations in app.openapi().get("paths", {}).items():
        for method, operation in operations.items():
            if method.upper() in {"HEAD", "OPTIONS"}:
                continue
            summary = operation.get("summary") or operation.get("operationId") or ""
            endpoints.append((method.upper(), path, summary))
    endpoints = sorted(endpoints)

    if not endpoints and app.routes:
        raise RuntimeError(
            "endpoint discovery found zero endpoints but the app has routes "
            "mounted — this is a discovery bug, not an empty app"
        )
    return endpoints


def _render_body() -> str:
    """Zero endpoints or zero models is never a real state to render past
    this point in the build — every phase since A1 mounts routes and
    registers models at import time, so an empty one here means the render
    itself is broken (most likely: this interpreter's `jarvis_app_backend`
    import failed partway — `_discover_endpoints`'s `ModuleNotFoundError`
    catch reads that the same as "nothing mounted yet"). Writing the empty
    render's stub text to `docs/CONTRACT.md` would silently blow away every
    endpoint and model already documented there, and the drift check would
    then rubber-stamp the wipeout as "current" — so this raises instead of
    ever producing that stub, in either the exporter or the drift test.
    """
    endpoints = _discover_endpoints()
    if not endpoints:
        raise RuntimeError(
            "contract render found zero mounted endpoints — refusing to write "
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
    lines.append("## Models")
    lines.append("")
    for name in sorted(_MODELS):
        schema = json.dumps(_MODELS[name].model_json_schema(), indent=2, sort_keys=True)
        lines.append(f"### {name}")
        lines.append("")
        lines.append("```json")
        lines.append(schema)
        lines.append("```")
        lines.append("")
    return "\n".join(lines) + "\n"


def contract_version(body: str | None = None) -> str:
    """A tripwire, not a version negotiation (architecture §7c) — nobody bumps
    this, and it has no ordering. `body` lets the exporter reuse one render for
    both the hash and the file; omit it to recompute from the live registries."""
    body = _render_body() if body is None else body
    return hashlib.sha256(body.encode()).hexdigest()[:16]


def render_contract() -> str:
    body = _render_body()
    version = contract_version(body)
    header = (
        "<!-- GENERATED FILE. Run `python scripts/export_contract.py` to refresh;\n"
        "     `--check` verifies it is current (used in CI). Never hand-edited. -->\n\n"
        "# jarvis-app wire contract\n\n"
        "JSON Schema plus the endpoint list, generated from the Pydantic models and\n"
        "the mounted routes under `backend/jarvis_app_backend`.\n\n"
        f"`contract_version`: `{version}`\n\n"
    )
    return header + body
