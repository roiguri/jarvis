#!/usr/bin/env python3
"""CI guard: tool execution, confirmation, and heartbeat-stamp contracts.

Pure AST scan over ``agent/tools/`` (no app imports, no external deps):
  1. Sync-only tools — every ``@tool_register``-decorated function must be a
     synchronous ``def`` (not ``async def``), because tools run on a worker
     thread via ``asyncio.to_thread`` and confirmation is synchronous.
  2. Destructive tools confirm inline — every ``@tool_register(..., destructive=True)``
     function must invoke ``request_confirmation_sync`` (directly or through a
     same-module helper it calls). ``destructive=True`` is metadata only and
     does not auto-wrap the tool.
     TODO: remove this per-function request_confirmation_sync check if
     confirmation ever becomes auto-applied by the tool registry/wrapper.
  3. Heartbeat/trigger stamp isolation (fail-closed) — agent-facing tools must
     not read or mutate machine-owned scheduling stamps or gate state. Only
     explicitly allow-listed files/symbols may touch ``heartbeat_state`` or
     ``triggers.store``.

Run:  python3 scripts/ci/check_tool_contracts.py   (exit 0 = clean, 1 = violation)
"""

from __future__ import annotations

import ast
import os
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
_SKIP_DIRS = {"__pycache__", ".git", "venv", ".venv", "node_modules", ".claude"}

# Fail-closed allow-lists for modules that mix pure parsing / user-trigger
# reads with machine-owned heartbeat stamps and gate state.
HEARTBEAT_STATE_ALLOW: dict[str, frozenset[str]] = {
    "tools/core/heartbeat.py": frozenset(
        {"HEARTBEAT_PATH", "parse_tasks", "parse_tasks_text", "parse_window", "split_blocks"}
    ),
}
TRIGGERS_STORE_ALLOW: dict[str, frozenset[str]] = {
    "tools/core/scheduling.py": frozenset({"all_triggers", "add", "get", "remove"}),
}


def _iter_tool_files(repo_root: Path) -> list[Path]:
    tools_dir = repo_root / "tools"
    if not tools_dir.is_dir():
        return []
    out: list[Path] = []
    for root, dirs, files in os.walk(tools_dir):
        dirs[:] = sorted(d for d in dirs if d not in _SKIP_DIRS)
        for name in sorted(files):
            if name.endswith(".py"):
                out.append(Path(root) / name)
    return out


def _tool_register_decorator(fn: ast.FunctionDef | ast.AsyncFunctionDef) -> ast.Call | None:
    for dec in fn.decorator_list:
        if isinstance(dec, ast.Call):
            target = dec.func
            if isinstance(target, ast.Name) and target.id == "tool_register":
                return dec
            if isinstance(target, ast.Attribute) and target.attr == "tool_register":
                return dec
    return None


def _is_destructive(dec: ast.Call) -> bool:
    for kw in dec.keywords:
        if kw.arg == "destructive" and isinstance(kw.value, ast.Constant):
            return bool(kw.value.value)
    return False


def _calls_in_function(fn: ast.AST) -> tuple[bool, set[str]]:
    """Return (calls_request_confirmation_sync, local_callee_names) for ``fn``."""
    direct = False
    callees: set[str] = set()
    for node in ast.walk(fn):
        if isinstance(node, ast.Call):
            target = node.func
            if isinstance(target, ast.Attribute) and target.attr == "request_confirmation_sync":
                direct = True
            elif isinstance(target, ast.Name):
                if target.id == "request_confirmation_sync":
                    direct = True
                else:
                    callees.add(target.id)
    return direct, callees


def _reaches_confirmation(
    fn_name: str,
    direct_map: dict[str, bool],
    callee_map: dict[str, set[str]],
) -> bool:
    seen: set[str] = set()
    stack = [fn_name]
    while stack:
        cur = stack.pop()
        if cur in seen:
            continue
        seen.add(cur)
        if direct_map.get(cur, False):
            return True
        for nxt in callee_map.get(cur, ()):
            if nxt in direct_map and nxt not in seen:
                stack.append(nxt)
    return False


def check_sync_and_destructive_tools(repo_root: Path = REPO_ROOT) -> list[str]:
    """Check #1 (sync-only tools) and #2 (destructive=True calls request_confirmation_sync)."""
    violations: list[str] = []
    for path in _iter_tool_files(repo_root):
        rel = path.relative_to(repo_root).as_posix()
        tree = ast.parse(path.read_text(encoding="utf-8"), filename=rel)

        top_fns: dict[str, ast.FunctionDef | ast.AsyncFunctionDef] = {}
        direct_map: dict[str, bool] = {}
        callee_map: dict[str, set[str]] = {}
        for node in tree.body:
            if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
                top_fns[node.name] = node
                direct, callees = _calls_in_function(node)
                direct_map[node.name] = direct
                callee_map[node.name] = callees

        for fn in top_fns.values():
            dec = _tool_register_decorator(fn)
            if dec is None:
                continue
            if isinstance(fn, ast.AsyncFunctionDef):
                violations.append(
                    f"{rel}:{fn.lineno} async def {fn.name}() is decorated with @tool_register — "
                    "tools must be synchronous def"
                )
            if _is_destructive(dec) and not _reaches_confirmation(fn.name, direct_map, callee_map):
                violations.append(
                    f"{rel}:{fn.lineno} {fn.name}() is registered destructive=True but does not "
                    "call request_confirmation_sync()"
                )
    return violations


def _check_module_allowlist(
    rel: str,
    tree: ast.Module,
    module_name: str,
    allow_map: dict[str, frozenset[str]],
) -> list[str]:
    """Enforce fail-closed import + attribute access for ``module_name`` in ``rel``."""
    violations: list[str] = []
    allowed = allow_map.get(rel)
    aliases: set[str] = set()
    parts = module_name.split(".")

    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                if alias.name == module_name or alias.name.startswith(module_name + "."):
                    if allowed is None:
                        violations.append(
                            f"{rel}:{node.lineno} imports {alias.name} — tools must not access "
                            "machine-owned heartbeat/trigger stamp state"
                        )
                    else:
                        aliases.add(alias.asname or alias.name)
        elif isinstance(node, ast.ImportFrom) and node.level == 0 and node.module:
            # Matches `from heartbeat_state import ...` or `from triggers.store import ...`
            if node.module == module_name:
                if allowed is None:
                    violations.append(
                        f"{rel}:{node.lineno} imports from {node.module} — tools must not access "
                        "machine-owned heartbeat/trigger stamp state"
                    )
                else:
                    for alias in node.names:
                        if alias.name == "*" or alias.name not in allowed:
                            violations.append(
                                f"{rel}:{node.lineno} imports disallowed symbol {alias.name!r} "
                                f"from {module_name} (allowed: {sorted(allowed)})"
                            )
            # Matches `from triggers import store` when module_name == "triggers.store"
            elif len(parts) == 2 and node.module == parts[0]:
                for alias in node.names:
                    if alias.name == parts[1]:
                        if allowed is None:
                            violations.append(
                                f"{rel}:{node.lineno} imports {module_name} — tools must not "
                                "access machine-owned heartbeat/trigger stamp state"
                            )
                        else:
                            aliases.add(alias.asname or alias.name)

    if allowed is not None and aliases:
        for node in ast.walk(tree):
            if isinstance(node, ast.Attribute) and isinstance(node.value, ast.Name):
                if node.value.id in aliases and node.attr not in allowed:
                    violations.append(
                        f"{rel}:{node.lineno} accesses disallowed {module_name}.{node.attr} "
                        f"(allowed: {sorted(allowed)})"
                    )
    return violations


def check_stamp_isolation(repo_root: Path = REPO_ROOT) -> list[str]:
    """Check #3 — fail-closed stamp/gate-state isolation in agent/tools/."""
    violations: list[str] = []
    for path in _iter_tool_files(repo_root):
        rel = path.relative_to(repo_root).as_posix()
        tree = ast.parse(path.read_text(encoding="utf-8"), filename=rel)
        violations.extend(
            _check_module_allowlist(rel, tree, "heartbeat_state", HEARTBEAT_STATE_ALLOW)
        )
        violations.extend(
            _check_module_allowlist(rel, tree, "triggers.store", TRIGGERS_STORE_ALLOW)
        )
    return violations


def main() -> int:
    checks = (
        ("tool sync & destructive-confirmation contracts", check_sync_and_destructive_tools),
        ("heartbeat/trigger stamp isolation in tools/", check_stamp_isolation),
    )
    failed = False
    for label, fn in checks:
        violations = fn()
        if violations:
            failed = True
            print(f"FAIL: {label}:")
            for v in violations:
                print("   ", v)
    if failed:
        return 1
    print(
        "OK: tool contracts — all tools sync, destructive tools confirm inline, stamp state isolated"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
