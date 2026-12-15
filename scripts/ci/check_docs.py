#!/usr/bin/env python3
"""Monorepo documentation health guard.

Checks every live Markdown file tracked in git (excluding frozen historical
archives, ephemeral in-flight plans, and test snapshots/fixtures):

1. Relative links & HTML image ``src`` attributes resolve to existing paths.
2. No banned stale pre-monorepo paths (``backend/jarvis_app_backend``,
   ``docs/design/``, ``docs/CONTRACT.md``, ``docs/system/JARVIS_APP_ARCHITECTURE.md``).
3. Every live doc under ``docs/{system,agent,hub,android,contracts}/`` is
   directly linked from ``docs/README.md`` or ``docs/system/ARCHITECTURE.md``
   so no doc becomes an unindexed orphan.
4. Mermaid ``sequenceDiagram`` blocks contain no raw ``;`` statement
   terminators that break GitHub's Mermaid renderer.
"""

from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

EXCLUDED_PREFIXES = (
    "docs/archive/",
    "docs/plans/",
    "agent/tests/golden/",
    "agent/tests/fixtures/",
)

INDEX_DOCS = (
    "docs/README.md",
    "docs/system/ARCHITECTURE.md",
)

INDEXED_DOC_ROOTS = (
    "docs/system/",
    "docs/agent/",
    "docs/hub/",
    "docs/android/",
    "docs/contracts/",
)

BANNED_STALE_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\bbackend/jarvis_app_backend\b"), "use hub/jarvis_app_backend"),
    (re.compile(r"\bdocs/design/"), "moved to docs/{system,hub,android}/"),
    (
        re.compile(r"\bdocs/CONTRACT\.md\b"),
        "split into docs/contracts/CLIENT_CONTRACT.md and docs/contracts/BOT_CONTRACT.md",
    ),
    (
        re.compile(r"\bdocs/system/JARVIS_APP_ARCHITECTURE\.md\b"),
        "archived to docs/archive/app/JARVIS_APP_ARCHITECTURE.md; superseded by docs/system/ARCHITECTURE.md",
    ),
)

# Retired runtime state paths & deleted plan docs that must never reappear in
# live agent instruction files (.claude/skills/*/SKILL.md, CLAUDE.md).
BANNED_INSTRUCTION_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\bturns\.jsonl\b"), "migrated to observability/telemetry.sqlite"),
    (re.compile(r"\btool_calls\.jsonl\b"), "migrated to observability/telemetry.sqlite"),
    (re.compile(r"\bheartbeat/state\.json\b"), "migrated to triggers/triggers.json"),
    (re.compile(r"\bTESTING_AND_FEEDBACK_LOOP_PLAN\.md\b"), "deleted legacy plan reference"),
)

_EXTERNAL_SCHEMES = ("http://", "https://", "mailto:", "file://", "jarvisapp://")
_FENCED_CODE_RE = re.compile(r"```.*?```", re.DOTALL)
_INLINE_CODE_RE = re.compile(r"`[^`\n]+`")
_MD_LINK_RE = re.compile(r"\]\(([^)]+)\)")
_IMG_SRC_RE = re.compile(r'<img\b[^>]*\bsrc="([^"]+)"', re.IGNORECASE)
_MERMAID_BLOCK_RE = re.compile(r"```mermaid\s*\n(.*?)```", re.DOTALL)


def list_live_markdown_files(repo_root: Path) -> list[Path]:
    """Return tracked live markdown files relative to ``repo_root``."""
    try:
        out = subprocess.check_output(
            ["git", "ls-files", "*.md"],
            cwd=repo_root,
            text=True,
            stderr=subprocess.DEVNULL,
        )
        candidates = [Path(line) for line in out.splitlines() if line]
    except (subprocess.CalledProcessError, FileNotFoundError):
        candidates = [p.relative_to(repo_root) for p in repo_root.rglob("*.md")]

    live = [
        p
        for p in sorted(candidates)
        if not p.as_posix().startswith(EXCLUDED_PREFIXES) and (repo_root / p).is_file()
    ]
    return live


def _extract_relative_targets(text: str) -> list[str]:
    """Extract relative link/image targets outside fenced and inline code."""
    cleaned = _FENCED_CODE_RE.sub("", text)
    cleaned = _INLINE_CODE_RE.sub("", cleaned)

    raw_targets = _MD_LINK_RE.findall(cleaned) + _IMG_SRC_RE.findall(cleaned)
    targets: list[str] = []
    for raw in raw_targets:
        # Strip optional markdown link title: path "title"
        target = raw.strip().split()[0].strip("<>")
        if not target or target.startswith("#") or target.startswith(_EXTERNAL_SCHEMES):
            continue
        # Strip fragment and query string
        target = target.split("#", 1)[0].split("?", 1)[0]
        if target:
            targets.append(target)
    return targets


def check_relative_links(repo_root: Path, live_files: list[Path]) -> list[str]:
    """Verify every relative link and image path resolves inside ``repo_root``."""
    errors: list[str] = []
    root_resolved = repo_root.resolve()
    for rel in live_files:
        doc = repo_root / rel
        text = doc.read_text(encoding="utf-8")
        for target in _extract_relative_targets(text):
            resolved = (doc.parent / target).resolve()
            if not resolved.exists():
                errors.append(f"{rel.as_posix()}: broken relative link -> {target}")
            elif not resolved.is_relative_to(root_resolved):
                errors.append(f"{rel.as_posix()}: relative link escapes repo root -> {target}")
    return errors


def check_stale_paths(repo_root: Path, live_files: list[Path]) -> list[str]:
    """Fail if any live markdown file mentions a retired pre-monorepo path."""
    errors: list[str] = []
    for rel in live_files:
        text = (repo_root / rel).read_text(encoding="utf-8")
        for lineno, line in enumerate(text.splitlines(), 1):
            for pattern, hint in BANNED_STALE_PATTERNS:
                if pattern.search(line):
                    errors.append(
                        f"{rel.as_posix()}:{lineno}: stale pre-monorepo path ({hint})"
                    )
    return errors


def check_indexed_docs(repo_root: Path, live_files: list[Path]) -> list[str]:
    """Ensure every live doc under ``docs/{system,agent,hub,android,contracts}/`` is indexed."""
    linked_files: set[Path] = set()
    root_resolved = repo_root.resolve()

    for idx_rel in INDEX_DOCS:
        idx_path = repo_root / idx_rel
        if not idx_path.is_file():
            continue
        linked_files.add(idx_path.resolve())
        for target in _extract_relative_targets(idx_path.read_text(encoding="utf-8")):
            resolved = (idx_path.parent / target).resolve()
            if resolved.is_file() and resolved.is_relative_to(root_resolved):
                linked_files.add(resolved)

    errors: list[str] = []
    for rel in live_files:
        posix = rel.as_posix()
        if not posix.startswith(INDEXED_DOC_ROOTS):
            continue
        if (repo_root / rel).resolve() not in linked_files:
            errors.append(
                f"{posix}: unindexed doc — link it from docs/README.md or docs/system/ARCHITECTURE.md"
            )
    return errors


def check_mermaid_blocks(repo_root: Path, live_files: list[Path]) -> list[str]:
    """Catch Mermaid sequenceDiagram semicolons that break GitHub rendering."""
    errors: list[str] = []
    for rel in live_files:
        text = (repo_root / rel).read_text(encoding="utf-8")
        for match in _MERMAID_BLOCK_RE.finditer(text):
            block = match.group(1)
            lines = block.splitlines()
            first_nonempty = next((ln.strip() for ln in lines if ln.strip()), "")
            if not first_nonempty.startswith("sequenceDiagram"):
                continue
            block_start_line = text[: match.start()].count("\n") + 2
            for offset, line in enumerate(lines):
                stripped = line.strip()
                if stripped.startswith("%%") or not stripped:
                    continue
                if ";" in stripped:
                    errors.append(
                        f"{rel.as_posix()}:{block_start_line + offset}: "
                        f"Mermaid sequenceDiagram line contains ';' (statement terminator) -> {stripped}"
                    )
    return errors


def check_stale_instruction_paths(repo_root: Path, live_files: list[Path]) -> list[str]:
    """Fail if any CLAUDE.md or .claude/skills/ file references a retired runtime path."""
    errors: list[str] = []
    for rel in live_files:
        posix = rel.as_posix()
        if not (posix.startswith(".claude/skills/") or rel.name == "CLAUDE.md"):
            continue
        text = (repo_root / rel).read_text(encoding="utf-8")
        for lineno, line in enumerate(text.splitlines(), 1):
            for pattern, hint in BANNED_INSTRUCTION_PATTERNS:
                if pattern.search(line):
                    errors.append(
                        f"{posix}:{lineno}: stale runtime/plan reference in agent instruction ({hint})"
                    )
    return errors


def run_all_checks(repo_root: Path) -> tuple[int, list[str]]:
    live_files = list_live_markdown_files(repo_root)
    errors = [
        *check_relative_links(repo_root, live_files),
        *check_stale_paths(repo_root, live_files),
        *check_stale_instruction_paths(repo_root, live_files),
        *check_indexed_docs(repo_root, live_files),
        *check_mermaid_blocks(repo_root, live_files),
    ]
    return len(live_files), errors


def main() -> int:
    repo_root = Path(__file__).resolve().parents[2]
    count, errors = run_all_checks(repo_root)
    if errors:
        print("FAIL: documentation health check failed:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1
    print(f"OK: documentation health clean ({count} live markdown files verified)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
