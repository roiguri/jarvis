#!/usr/bin/env python3
"""Transfer open issues from roiguri/jarvis-agent and roiguri/jarvis-app into roiguri/jarvis
and remap TODO(#N) + live-doc #N references.

Defaults to --dry-run (strictly read-only). Pass --execute ONLY in Phase 5 after prod cutover.

Usage:
    python3 scripts/migration/transfer_issues.py --dry-run
    python3 scripts/migration/transfer_issues.py --execute --map-out /tmp/issue_map.json
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
TARGET_REPO = "roiguri/jarvis"
SOURCES = [
    ("roiguri/jarvis-agent", "area:agent"),
    ("roiguri/jarvis-app", "area:hub"),
]

# Live docs in jarvis-agent known to contain bare `#N` issue references.
LIVE_DOC_REF_FILES = [
    "docs/agent/architecture/GATEWAY.md",
    "docs/agent/architecture/RUNTIME.md",
    "agent/DEVELOPMENT.md",
    "docs/plans/EMAIL_CHANNEL_PLAN.md",
    "docs/plans/TESTING_AND_EVALS_PLAN.md",
]

LABEL_REMAP = {
    "bug": "type:bug",
    "enhancement": "type:enhancement",
    "refactor": "type:refactor",
    "chore": "type:chore",
    "urgent": "priority:urgent",
    "high": "priority:high",
    "medium": "priority:medium",
    "low": "priority:low",
}

# Explicit per-issue label sets for issues that lacked type:* labels or span
# multiple components (verified against each issue body prior to transfer).
EXACT_AREA_OVERRIDES: dict[tuple[str, int], list[str]] = {
    ("roiguri/jarvis-app", 2): ["area:android", "type:enhancement"],
    ("roiguri/jarvis-app", 34): ["area:agent", "type:enhancement"],
    ("roiguri/jarvis-app", 36): [
        "area:agent",
        "area:hub",
        "area:android",
        "area:contract",
        "type:enhancement",
    ],
    ("roiguri/jarvis-app", 40): ["area:agent", "area:hub", "area:android", "type:enhancement"],
}

EXTRA_LABELS: dict[tuple[str, int], list[str]] = {
    ("roiguri/jarvis-agent", 31): ["type:enhancement"],
    ("roiguri/jarvis-agent", 67): ["type:chore"],
    ("roiguri/jarvis-agent", 94): ["area:hub"],
    ("roiguri/jarvis-agent", 101): ["area:hub", "type:enhancement"],
    ("roiguri/jarvis-agent", 121): ["area:android"],
    ("roiguri/jarvis-agent", 130): ["type:bug"],
    ("roiguri/jarvis-agent", 131): ["type:enhancement"],
    ("roiguri/jarvis-agent", 186): ["area:hub", "area:android", "type:enhancement"],
    ("roiguri/jarvis-agent", 187): ["type:chore"],
    ("roiguri/jarvis-agent", 193): ["type:chore"],
    ("roiguri/jarvis-agent", 198): ["type:enhancement"],
    ("roiguri/jarvis-agent", 207): ["type:refactor"],
    ("roiguri/jarvis-agent", 210): ["type:chore"],
}

# Cross-repo bare #N refs where the original issue referenced a sibling repo.
CROSS_REPO_BODY_REFS: dict[tuple[str, int, int], str] = {
    ("roiguri/jarvis-app", 36, 81): "roiguri/jarvis-agent#81",
}


def _gh_json(*args: str):
    out = subprocess.check_output(["gh", *args], text=True)
    return json.loads(out)


def _list_open_issues(repo: str) -> list[dict]:
    return _gh_json(
        "issue",
        "list",
        "--repo",
        repo,
        "--state",
        "open",
        "--limit",
        "200",
        "--json",
        "number,title,labels,url,body",
    )


def _compute_labels(source_repo: str, default_area: str, issue: dict) -> list[str]:
    key = (source_repo, issue["number"])
    if key in EXACT_AREA_OVERRIDES:
        labels = set(EXACT_AREA_OVERRIDES[key])
    else:
        labels = set()
        title_lower = issue["title"].lower()
        if source_repo == "roiguri/jarvis-app":
            if any(k in title_lower for k in ("android", "compose", "apk", "screen", "ui", "notification")):
                labels.add("area:android")
            if any(k in title_lower for k in ("hub", "backend", "api", "sqlite", "migration", "push")):
                labels.add("area:hub")
            if not labels:
                labels.add(default_area)
        else:
            labels.add(default_area)

    for lbl in issue.get("labels", []):
        normalized = re.sub(r"^(area|type|priority):\s+", r"\1:", lbl["name"].lower())
        if normalized in LABEL_REMAP:
            labels.add(LABEL_REMAP[normalized])
        elif normalized.startswith(("area:", "type:", "priority:")):
            labels.add(normalized)

    labels.update(EXTRA_LABELS.get(key, []))
    return sorted(labels)


def _rewrite_body_refs(
    source_repo: str,
    old_num: int,
    body: str,
    mapping: dict[str, dict[str, int]],
) -> str:
    """Rewrite bare #N issue/PR refs in a transferred body so none silently point to the wrong issue."""
    source_map = mapping.get(source_repo, {})

    def _repl(match: re.Match[str]) -> str:
        ref = int(match.group(1))
        if (source_repo, old_num, ref) in CROSS_REPO_BODY_REFS:
            return CROSS_REPO_BODY_REFS[(source_repo, old_num, ref)]
        if str(ref) in source_map:
            return f"#{source_map[str(ref)]}"
        return f"{source_repo}#{ref}"

    return re.sub(r"(?<![A-Za-z0-9_/])#([0-9]+)\b", _repl, body)


def _scan_code_todos() -> list[tuple[str, int, int, str]]:
    """Return (path, lineno, issue_num, line) for all TODO(#N) markers in tracked files."""
    hits: list[tuple[str, int, int, str]] = []
    out = subprocess.run(
        [
            "git",
            "-C",
            str(REPO_ROOT),
            "grep",
            "-n",
            "-E",
            r"TODO\(#[0-9]+\)",
            "--",
            ".",
            ":!.github/workflows/todo-issues.yml",
            ":!scripts/migration/transfer_issues.py",
            ":!docs/plans/MONOREPO_MIGRATION_PLAN.md",
        ],
        capture_output=True,
        text=True,
    ).stdout
    for raw in out.splitlines():
        parts = raw.split(":", 2)
        if len(parts) != 3:
            continue
        path, ln, text = parts[0], int(parts[1]), parts[2]
        for m in re.finditer(r"TODO\(#([0-9]+)\)", text):
            hits.append((path, ln, int(m.group(1)), text.strip()))
    return hits


def _scan_live_doc_refs(open_agent_nums: set[int]) -> list[tuple[str, int, int, str]]:
    """Return (path, lineno, issue_num, line) for #N refs in live docs pointing to open agent issues."""
    hits: list[tuple[str, int, int, str]] = []
    for rel in LIVE_DOC_REF_FILES:
        p = REPO_ROOT / rel
        if not p.is_file():
            continue
        for lineno, line in enumerate(p.read_text(encoding="utf-8").splitlines(), 1):
            for m in re.finditer(r"(?<![A-Za-z0-9_])#([0-9]+)\b", line):
                num = int(m.group(1))
                if num in open_agent_nums:
                    hits.append((rel, lineno, num, line.strip()))
    return hits


def main() -> int:
    parser = argparse.ArgumentParser()
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true", default=True, help="Preview only (default)")
    mode.add_argument("--execute", action="store_true", help="Actually transfer issues via gh CLI")
    parser.add_argument("--map-out", type=Path, help="Write old->new issue mapping JSON here")
    args = parser.parse_args()

    execute = bool(args.execute)
    all_plans: list[tuple[str, dict, list[str]]] = []
    open_agent_nums: set[int] = set()

    for repo, default_area in SOURCES:
        issues = sorted(_list_open_issues(repo), key=lambda i: i["number"])
        print(f"=== {repo}: {len(issues)} open issues ===")
        for issue in issues:
            if repo == "roiguri/jarvis-agent":
                open_agent_nums.add(issue["number"])
            target_labels = _compute_labels(repo, default_area, issue)
            all_plans.append((repo, issue, target_labels))
            print(f"  #{issue['number']:<4} [{', '.join(target_labels)}]  {issue['title']}")

    todos = _scan_code_todos()
    print(f"\n=== Tracked TODO(#N) markers to remap ({len(todos)}) ===")
    for path, ln, num, snippet in todos:
        status = "OPEN" if num in open_agent_nums else "closed/other"
        print(f"  {path}:{ln}  TODO(#{num}) [{status}]  |  {snippet[:90]}")

    doc_refs = _scan_live_doc_refs(open_agent_nums)
    print(f"\n=== Live-doc #N refs matching open agent issues ({len(doc_refs)}) ===")
    for path, ln, num, snippet in doc_refs:
        print(f"  {path}:{ln}  #{num}  |  {snippet[:90]}")

    if not execute:
        print(
            f"\nDRY RUN COMPLETE: {len(all_plans)} total open issues ready to transfer into {TARGET_REPO}. "
            "No changes were made."
        )
        return 0

    mapping: dict[str, dict[str, int]] = {repo: {} for repo, _ in SOURCES}
    for repo, issue, target_labels in all_plans:
        old_num = issue["number"]
        print(f"Transferring {repo}#{old_num} -> {TARGET_REPO} ...")
        out = subprocess.check_output(
            ["gh", "issue", "transfer", str(old_num), TARGET_REPO, "--repo", repo],
            text=True,
        ).strip()
        m = re.search(r"/issues/([0-9]+)", out)
        if not m:
            raise RuntimeError(f"Could not parse new issue number from gh output: {out!r}")
        new_num = int(m.group(1))
        mapping[repo][str(old_num)] = new_num
        if target_labels:
            cmd = ["gh", "issue", "edit", str(new_num), "--repo", TARGET_REPO]
            for lbl in target_labels:
                cmd.extend(["--add-label", lbl])
            subprocess.run(cmd, check=True)
        print(f"  -> {TARGET_REPO}#{new_num} ({', '.join(target_labels)})")

    if args.map_out:
        args.map_out.write_text(json.dumps(mapping, indent=2) + "\n", encoding="utf-8")
        print(f"Wrote mapping to {args.map_out}")

    # Rewrite bare #N cross-references inside transferred issue bodies
    rewritten_bodies = 0
    for repo, issue, _ in all_plans:
        old_num = issue["number"]
        new_num = mapping[repo][str(old_num)]
        body = issue.get("body") or ""
        new_body = _rewrite_body_refs(repo, old_num, body, mapping)
        if new_body != body:
            subprocess.run(
                ["gh", "issue", "edit", str(new_num), "--repo", TARGET_REPO, "--body-file", "-"],
                input=new_body,
                text=True,
                check=True,
            )
            rewritten_bodies += 1
            print(f"Rewrote #N cross-refs in {TARGET_REPO}#{new_num} (was {repo}#{old_num})")
    print(f"Updated {rewritten_bodies} transferred issue bodies with remapped #N refs.")

    # Remap TODO(#N) markers and live doc refs for transferred agent issues
    agent_map = {int(k): v for k, v in mapping["roiguri/jarvis-agent"].items()}
    touched_files: set[Path] = set()
    for path, _, num, _ in todos:
        if num in agent_map:
            touched_files.add(REPO_ROOT / path)
    for path, _, num, _ in doc_refs:
        if num in agent_map:
            touched_files.add(REPO_ROOT / path)

    for fpath in sorted(touched_files):
        text = fpath.read_text(encoding="utf-8")
        def _repl_todo(match: re.Match[str]) -> str:
            old = int(match.group(1))
            return f"TODO(#{agent_map[old]})" if old in agent_map else match.group(0)
        new_text = re.sub(r"TODO\(#([0-9]+)\)", _repl_todo, text)
        if fpath.relative_to(REPO_ROOT).as_posix() in LIVE_DOC_REF_FILES:
            def _repl_ref(match: re.Match[str]) -> str:
                old = int(match.group(1))
                return f"#{agent_map[old]}" if old in agent_map else match.group(0)
            new_text = re.sub(r"(?<![A-Za-z0-9_])#([0-9]+)\b", _repl_ref, new_text)
        if new_text != text:
            fpath.write_text(new_text, encoding="utf-8")
            print(f"Remapped issue refs in {fpath.relative_to(REPO_ROOT)}")

    print("TRANSFER COMPLETE.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
