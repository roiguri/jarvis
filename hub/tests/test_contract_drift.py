"""Contract drift, structural-hashing, and `/bot/v1/*` parity checks.

Verifies:
1. `docs/contracts/CLIENT_CONTRACT.md` and `docs/contracts/client_contract_version.txt`
   match the live `/v1/*` routes and models.
2. No `/bot/*` routes leak into `CLIENT_CONTRACT.md` (bot changes never trip Android).
3. Docstring/description edits produce zero `contract_version()` hash change.
4. Every live FastAPI `/bot/*` route matches `jarvis_bot_contract.BOT_ENDPOINTS`.
5. Broken endpoint/model discovery fails loudly instead of writing a stub contract.
"""

from __future__ import annotations

from pathlib import Path

import pytest
from jarvis_bot_contract import BOT_ENDPOINTS
from pydantic import BaseModel, Field

from jarvis_app_backend.app import app
from jarvis_app_backend.contract import (
    _discover_endpoints,
    contract_version,
    iter_websocket_routes,
    render_contract,
)

CONTRACTS_DIR = Path(__file__).resolve().parents[2] / "docs" / "contracts"
CONTRACT_PATH = CONTRACTS_DIR / "CLIENT_CONTRACT.md"
VERSION_PATH = CONTRACTS_DIR / "client_contract_version.txt"


def test_client_contract_artifacts_are_current():
    assert CONTRACT_PATH.exists(), "run `python hub/scripts/export_contract.py`"
    assert VERSION_PATH.exists(), "run `python hub/scripts/export_contract.py`"
    assert CONTRACT_PATH.read_text() == render_contract()
    assert VERSION_PATH.read_text() == contract_version() + "\n"


def test_client_contract_excludes_bot_routes():
    from jarvis_app_backend.contract import _render_body

    endpoints = _discover_endpoints()
    assert all(not path.startswith("/bot/") for _, path, _ in endpoints)
    body = _render_body()
    assert "/bot/v1/" not in body
    for bot_only in ("BotSendRequest", "MessageUpdate", "AppQueryResult"):
        assert f"### {bot_only}" not in body


def test_bot_routes_match_shared_bot_contract():
    """Guard against adding or removing a `/bot/*` route on Hub without updating
    `packages/bot-contract`."""
    mounted_bot_endpoints = sorted(
        [
            *(
                (method.upper(), path)
                for path, ops in app.openapi().get("paths", {}).items()
                if path.startswith("/bot/")
                for method in ops
                if method.upper() not in {"HEAD", "OPTIONS"}
            ),
            *(("WS", path) for path, _ in iter_websocket_routes(app) if path.startswith("/bot/")),
        ]
    )
    assert mounted_bot_endpoints == sorted(BOT_ENDPOINTS)


def test_docstring_edit_produces_zero_client_contract_hash_change(monkeypatch):
    import jarvis_app_backend.contract as contract_module

    class Original(BaseModel):
        """Original docstring."""

        value: str = Field(description="Original field description")

    class Reworded(BaseModel):
        """Completely different docstring."""

        value: str = Field(
            description="Rewritten description",
            title="Different Title",
            examples=["demo"],
        )

    monkeypatch.setattr(contract_module, "_MODELS", {"Probe": Original})
    monkeypatch.setattr(
        contract_module,
        "_discover_endpoints",
        lambda: [("GET", "/v1/probe", "Original summary")],
    )
    v1 = contract_version()

    monkeypatch.setattr(contract_module, "_MODELS", {"Probe": Reworded})
    monkeypatch.setattr(
        contract_module,
        "_discover_endpoints",
        lambda: [("GET", "/v1/probe", "Completely different route summary")],
    )
    v2 = contract_version()

    assert v1 == v2


def test_render_refuses_to_produce_a_zero_endpoint_stub(monkeypatch):
    import jarvis_app_backend.contract as contract_module

    monkeypatch.setattr(contract_module, "_discover_endpoints", lambda: [])
    with pytest.raises(RuntimeError, match="zero mounted client endpoints"):
        render_contract()


def test_render_refuses_to_produce_a_zero_model_stub(monkeypatch):
    import jarvis_app_backend.contract as contract_module

    monkeypatch.setattr(contract_module, "_MODELS", {})
    with pytest.raises(RuntimeError, match="zero contract models"):
        render_contract()


def test_discover_endpoints_finds_the_real_apps_routes():
    endpoints = _discover_endpoints()
    assert ("GET", "/v1/health", "Health") in endpoints


def test_discover_endpoints_raises_rather_than_silently_emptying(monkeypatch):
    monkeypatch.setattr(app, "openapi", lambda: {"paths": {}})
    with pytest.raises(RuntimeError):
        _discover_endpoints()
