"""Generate a sanitized local eval case skeleton from a recorded turn ID.

Reads the episode and telemetry stores under the active `JARVIS_ROOT` (never
touching prod unless the operator explicitly points `JARVIS_ROOT` at it) and
writes a YAML draft into gitignored `agent/evals/drafts/<turn_prefix>.yaml`.

Usage:
    JARVIS_ROOT=/path/to/root venv/bin/python -m evals.draft_case --turn 1e42c3
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import yaml

EVALS_DIR = Path(__file__).resolve().parent
DRAFTS_DIR = EVALS_DIR / "drafts"

_EMAIL_RE = re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b")
_PHONE_RE = re.compile(r"(?<!\w)(?:\+?\d[\d\s\-()]{7,}\d)(?!\w)")
_SECRET_RE = re.compile(
    r"(?i)\b(?:bearer\s+[A-Za-z0-9._\-~+/]+=*|AIza[0-9A-Za-z\-_]{20,}|gh[pousr]_[A-Za-z0-9]{20,}|sk-[A-Za-z0-9]{20,})\b"
)
_URL_QUERY_RE = re.compile(r"(https?://[^\s?]+)\?[^\s]+")


def sanitize_text(text: str) -> str:
    """Strip common PII / secret tokens before writing a local draft YAML."""
    out = _SECRET_RE.sub("<REDACTED_SECRET>", text)
    out = _EMAIL_RE.sub("<REDACTED_EMAIL>", out)
    out = _URL_QUERY_RE.sub(r"\1?<REDACTED_QUERY>", out)
    out = _PHONE_RE.sub("<REDACTED_PHONE>", out)
    return out


def sanitize_value(value: Any) -> Any:
    if isinstance(value, str):
        return sanitize_text(value)
    if isinstance(value, list):
        return [sanitize_value(v) for v in value]
    if isinstance(value, dict):
        return {k: sanitize_value(v) for k, v in value.items()}
    return value


def build_draft_case(
    turn_id: str,
    episodes: list[dict[str, Any]],
    *,
    started_at: str | None = None,
) -> dict[str, Any]:
    """Convert episode rows for a single turn into a sanitized eval YAML dict."""
    owner_msgs = [r for r in episodes if r.get("role") == "owner"]
    tool_calls = [r for r in episodes if r.get("role") == "tool_call"]
    tool_results = [r for r in episodes if r.get("role") == "tool_result"]

    ts_str = started_at or (episodes[0].get("ts") if episodes else None)
    hhmm = "14:00"
    if ts_str:
        try:
            dt = datetime.fromisoformat(ts_str)
            if dt.tzinfo is None:
                dt = dt.replace(tzinfo=timezone.utc)
            hhmm = dt.strftime("%H:%M")
        except ValueError:
            pass

    message = sanitize_text(owner_msgs[0]["content"]) if owner_msgs else "<owner message>"
    called_tools: list[str] = []
    stubs: dict[str, str] = {}

    results_by_tool: dict[str, str] = {}
    for tr in tool_results:
        tname = tr.get("tool_name")
        if tname and tname not in results_by_tool:
            results_by_tool[tname] = sanitize_text(str(tr.get("content") or ""))[:400]

    for tc in tool_calls:
        tname = tc.get("tool_name")
        if not tname:
            continue
        if tname not in called_tools:
            called_tools.append(tname)
        if tname in results_by_tool and tname not in stubs:
            stubs[tname] = results_by_tool[tname]

    draft: dict[str, Any] = {
        "description": f"Drafted from turn {turn_id[:12]} — replace with behavioral expectation.",
        "kind": "chat",
        "time": hhmm,
        "message": message,
    }
    if stubs:
        draft["stubs"] = stubs
    draft["expect"] = {
        "called": called_tools,
        "not_called": [],
        "reply_contains": [],
    }
    return draft


def draft_from_store(turn_prefix: str, *, out_dir: Path = DRAFTS_DIR) -> Path:
    """Look up a turn by prefix in the active JARVIS_ROOT stores and write YAML."""
    sys.path.insert(0, str(EVALS_DIR.parent))
    from episodes import store as episode_store
    from observability import store as telemetry_store

    turns = telemetry_store.rows(
        "SELECT turn_id, started_at FROM turns WHERE turn_id LIKE ? ORDER BY started_at DESC LIMIT 2",
        (f"{turn_prefix}%",),
    )
    if not turns:
        raise ValueError(f"No turn found matching prefix {turn_prefix!r}")
    if len(turns) > 1:
        ids = [t["turn_id"][:12] for t in turns]
        raise ValueError(f"Ambiguous turn prefix {turn_prefix!r}: matches {ids}")

    turn_id = turns[0]["turn_id"]
    episodes = episode_store.rows(
        "SELECT ts, role, tool_name, content FROM episodes WHERE turn_id = ? ORDER BY id",
        (turn_id,),
    )
    if not episodes:
        raise ValueError(f"Turn {turn_id[:12]} has no recorded episodes")

    draft = build_draft_case(turn_id, episodes, started_at=turns[0].get("started_at"))
    out_dir.mkdir(parents=True, exist_ok=True)
    out_path = out_dir / f"draft_{turn_id[:12]}.yaml"
    header = (
        f"# Local draft generated from turn {turn_id[:12]} (gitignored under evals/drafts/).\n"
        "# Review, replace any remaining personal details, tighten `expect`, then move to evals/cases/user/.\n"
    )
    out_path.write_text(
        header + yaml.safe_dump(draft, sort_keys=False, allow_unicode=True),
        encoding="utf-8",
    )
    return out_path


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="Draft a sanitized eval case YAML from a turn ID.")
    ap.add_argument("--turn", required=True, help="Turn ID or unique prefix (from scripts/trace.py)")
    ap.add_argument(
        "--out-dir",
        default=str(DRAFTS_DIR),
        help="Output directory (default: agent/evals/drafts, gitignored)",
    )
    args = ap.parse_args(argv)
    try:
        out_path = draft_from_store(args.turn, out_dir=Path(args.out_dir))
    except Exception as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    print(f"Draft written: {out_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
