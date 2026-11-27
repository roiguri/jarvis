#!/usr/bin/env python3
"""Enforce monorepo component boundaries across manifests, Ruff configs, and paths.

Checks:
1. Dependency manifests:
   - agent/requirements*.txt never references hub or jarvis-app-backend
   - hub/pyproject.toml never references agent
   - packages/bot-contract/pyproject.toml (when present) depends only on pydantic
2. Ruff TID251 completeness:
   - Every top-level Python module/package in agent/ is listed in hub/ruff.toml's banned-api
   - Every top-level Python module/package in hub/ (plus 'hub') is listed in agent/ruff.toml's banned-api
   - Both subtree ruff.toml files enable TID251
3. Android cross-directory path guard:
   - android/ Gradle/script files never reference agent/ or hub/ Python internals
     (only the contract version text file is allowed across the boundary)
"""

from __future__ import annotations

import re
import sys
import tomllib
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]

_NON_MODULE_DIRS = {
    "tests",
    "scripts",
    "deploy",
    "docs",
    "prompts",
    "venv",
    ".venv",
    "__pycache__",
    "build",
    "dist",
}


def _discover_top_level_modules(root: Path) -> set[str]:
    """Return all top-level importable Python module and package names under root."""
    modules: set[str] = set()
    for entry in root.iterdir():
        name = entry.name
        if name.startswith(".") or name in _NON_MODULE_DIRS or name.endswith(".egg-info"):
            continue
        if entry.is_file() and entry.suffix == ".py" and entry.stem != "__init__":
            modules.add(entry.stem)
        elif entry.is_dir():
            if (entry / "__init__.py").is_file() or any(entry.rglob("*.py")):
                modules.add(name)
    return modules


def _check_manifests(failures: list[str]) -> None:
    agent_dir = REPO_ROOT / "agent"
    for req_file in sorted(agent_dir.glob("requirements*.txt")):
        for lineno, raw in enumerate(req_file.read_text(encoding="utf-8").splitlines(), 1):
            line = raw.split("#", 1)[0].strip()
            if not line:
                continue
            lowered = line.lower()
            if (
                re.search(r"(^|[\s/\\])(\.\./)?hub($|[\s/\\\[])", lowered)
                or "jarvis-app-backend" in lowered
                or "jarvis_app_backend" in lowered
            ):
                rel = req_file.relative_to(REPO_ROOT)
                failures.append(f"{rel}:{lineno}: forbidden cross-dependency on hub: {raw.strip()}")

    hub_pyproject = REPO_ROOT / "hub" / "pyproject.toml"
    hub_data = tomllib.loads(hub_pyproject.read_text(encoding="utf-8"))
    project = hub_data.get("project", {})
    all_deps: list[str] = list(project.get("dependencies", []))
    for group_deps in project.get("optional-dependencies", {}).values():
        all_deps.extend(group_deps)
    for dep in all_deps:
        lowered = dep.lower()
        if (
            re.search(r"(^|[\s/\\])(\.\./)?agent($|[\s/\\\[])", lowered)
            or "jarvis-agent" in lowered
            or "jarvis_agent" in lowered
        ):
            failures.append(f"hub/pyproject.toml: forbidden cross-dependency on agent: {dep}")

    bot_contract_pyproject = REPO_ROOT / "packages" / "bot-contract" / "pyproject.toml"
    if bot_contract_pyproject.is_file():
        bc_data = tomllib.loads(bot_contract_pyproject.read_text(encoding="utf-8"))
        bc_deps = bc_data.get("project", {}).get("dependencies", [])
        for dep in bc_deps:
            pkg = re.split(r"[<>=!~;\[\s]", dep.strip(), maxsplit=1)[0].lower()
            if pkg != "pydantic":
                failures.append(
                    f"packages/bot-contract/pyproject.toml: only pydantic is allowed, found {dep!r}"
                )


def _check_ruff_completeness(failures: list[str]) -> None:
    agent_modules = _discover_top_level_modules(REPO_ROOT / "agent")
    hub_modules = _discover_top_level_modules(REPO_ROOT / "hub") | {"hub"}

    checks = [
        (REPO_ROOT / "hub" / "ruff.toml", agent_modules, "agent/"),
        (REPO_ROOT / "agent" / "ruff.toml", hub_modules, "hub/"),
    ]
    for ruff_path, expected_banned, source_label in checks:
        rel = ruff_path.relative_to(REPO_ROOT)
        if not ruff_path.is_file():
            failures.append(f"{rel}: missing Ruff boundary config")
            continue
        data = tomllib.loads(ruff_path.read_text(encoding="utf-8"))
        lint = data.get("lint", {})
        select = set(lint.get("select", []))
        if "TID251" not in select and "TID" not in select:
            failures.append(f"{rel}: lint.select must include 'TID251'")
        banned = set(
            lint.get("flake8-tidy-imports", {}).get("banned-api", {}).keys()
        )
        missing = sorted(expected_banned - banned)
        if missing:
            failures.append(
                f"{rel}: missing {source_label} top-level modules in TID251 banned-api: "
                + ", ".join(missing)
            )
        stale = sorted(banned - expected_banned)
        if stale:
            failures.append(
                f"{rel}: stale entries in TID251 banned-api no longer present in {source_label}: "
                + ", ".join(stale)
            )


def _check_android_paths(failures: list[str]) -> None:
    android_dir = REPO_ROOT / "android"
    allowed_hub_refs = (
        "hub/docs/contract_version.txt",
        "hub/docs/client_contract_version.txt",
    )
    scan_suffixes = {".kts", ".gradle", ".py", ".sh", ".kt"}
    for path in sorted(android_dir.rglob("*")):
        if not path.is_file() or path.suffix not in scan_suffixes:
            continue
        if any(part in {"build", ".gradle", ".kotlin"} for part in path.parts):
            continue
        rel = path.relative_to(REPO_ROOT)
        for lineno, line in enumerate(path.read_text(encoding="utf-8", errors="ignore").splitlines(), 1):
            if re.search(r"""['"](?:\.\./)*agent(?:/|['"])""", line):
                failures.append(f"{rel}:{lineno}: android/ must not reference agent/: {line.strip()}")
            if re.search(r"""['"](?:\.\./)*hub/""", line):
                if not any(allowed in line for allowed in allowed_hub_refs):
                    failures.append(
                        f"{rel}:{lineno}: android/ may only reference hub contract version file: {line.strip()}"
                    )


def main() -> int:
    failures: list[str] = []
    _check_manifests(failures)
    _check_ruff_completeness(failures)
    _check_android_paths(failures)

    if failures:
        print("FAIL: monorepo boundary violations detected:", file=sys.stderr)
        for item in failures:
            print(f"  - {item}", file=sys.stderr)
        return 1

    agent_count = len(_discover_top_level_modules(REPO_ROOT / "agent"))
    hub_count = len(_discover_top_level_modules(REPO_ROOT / "hub") | {"hub"})
    print(
        f"OK: monorepo boundaries clean "
        f"(manifests isolated, {agent_count} agent modules + {hub_count} hub modules fenced via TID251, android paths clean)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
