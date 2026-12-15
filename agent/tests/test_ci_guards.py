"""Unit tests for agent/scripts/ci/check_tool_contracts.py."""

from __future__ import annotations

import importlib.util
from pathlib import Path

_SCRIPT = Path(__file__).resolve().parents[1] / "scripts" / "ci" / "check_tool_contracts.py"
_SPEC = importlib.util.spec_from_file_location("check_tool_contracts", _SCRIPT)
assert _SPEC and _SPEC.loader
_MOD = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(_MOD)


def _write(root: Path, rel: str, code: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(code, encoding="utf-8")


def test_sync_and_confirmed_destructive_tool_passes(tmp_path: Path) -> None:
    _write(
        tmp_path,
        "tools/demo/mod.py",
        """
@tool_register(namespace="demo", destructive=True)
@tool
def wipe() -> str:
    return get_confirmation().request_confirmation_sync("wipe", lambda: "ok")
""",
    )
    assert _MOD.check_sync_and_destructive_tools(tmp_path) == []


def test_destructive_tool_via_same_module_helper_passes(tmp_path: Path) -> None:
    _write(
        tmp_path,
        "tools/demo/mod.py",
        """
def _confirm_wipe() -> str:
    return get_confirmation().request_confirmation_sync("wipe", lambda: "ok")

@tool_register(namespace="demo", destructive=True)
@tool
def wipe() -> str:
    return _confirm_wipe()
""",
    )
    assert _MOD.check_sync_and_destructive_tools(tmp_path) == []


def test_async_tool_and_unconfirmed_destructive_tool_fail(tmp_path: Path) -> None:
    _write(
        tmp_path,
        "tools/demo/bad.py",
        """
@tool_register(namespace="demo")
@tool
async def slow() -> str:
    return "no"

@tool_register(namespace="demo", destructive=True)
@tool
def nuke() -> str:
    return "boom"
""",
    )
    violations = _MOD.check_sync_and_destructive_tools(tmp_path)
    assert any("async def slow()" in v for v in violations)
    assert any("nuke() is registered destructive=True" in v for v in violations)


def test_stamp_isolation_blocks_unlisted_tool_and_disallowed_attr(tmp_path: Path) -> None:
    _write(
        tmp_path,
        "tools/demo/rogue.py",
        """
import heartbeat_state
""",
    )
    _write(
        tmp_path,
        "tools/core/heartbeat.py",
        """
import heartbeat_state

def bad():
    return heartbeat_state.stamp(["x"], None)
""",
    )
    _write(
        tmp_path,
        "tools/core/scheduling.py",
        """
from triggers import store

def ok():
    return store.all_triggers()

def bad():
    return store.commit_gate("x", True)
""",
    )
    violations = _MOD.check_stamp_isolation(tmp_path)
    assert len(violations) == 3
    assert any("tools/demo/rogue.py" in v for v in violations)
    assert any("heartbeat_state.stamp" in v for v in violations)
    assert any("triggers.store.commit_gate" in v for v in violations)
    assert not any("triggers.store.all_triggers" in v for v in violations)
