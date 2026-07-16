"""The CI drift gate, exercised in-process: `docs/CONTRACT.md` must equal
what `render_contract()` produces right now. Red here means someone changed a
model or a route without running `python scripts/export_contract.py` and
committing the result — the same check `--check` runs in CI.
"""

from __future__ import annotations

from pathlib import Path

import pytest

from jarvis_app_backend.contract import _discover_endpoints, render_contract

CONTRACT_PATH = Path(__file__).resolve().parents[2] / "docs" / "CONTRACT.md"


def test_contract_md_is_current():
    assert CONTRACT_PATH.exists(), "run `python scripts/export_contract.py`"
    assert CONTRACT_PATH.read_text() == render_contract()


def test_discover_endpoints_finds_the_real_apps_routes():
    """Pins the discovery mechanism itself, not just its rendered output —
    this is what a fresh install with a newer FastAPI silently lost: the app
    had routes, but `app.routes` duck-typing found none of them."""
    endpoints = _discover_endpoints()
    assert ("GET", "/v1/health", "Health") in endpoints


def test_discover_endpoints_raises_rather_than_silently_emptying(monkeypatch):
    """A mounted app whose schema yields no paths is a discovery bug, not an
    honestly-empty app — this must fail loudly instead of handing the CI gate
    an empty contract to rubber-stamp."""
    from jarvis_app_backend.app import app

    monkeypatch.setattr(app, "openapi", lambda: {"paths": {}})
    with pytest.raises(RuntimeError):
        _discover_endpoints()
