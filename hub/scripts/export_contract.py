#!/usr/bin/env python3
"""Regenerate the wire-contract artifacts from the Pydantic models and mounted
routes (the source of truth) under `backend/jarvis_app_backend`.

Two artifacts, one source: `docs/CONTRACT.md` (the human-readable schema) and
`docs/contract_version.txt` (just the 16-char `contract_version` hash, on one
line). The bare file exists so the Android build can bake the hash it was built
against into `BuildConfig` without parsing markdown.

Usage:
    python scripts/export_contract.py            # (re)write both artifacts
    python scripts/export_contract.py --check    # exit 1 if either drifts (CI)

Both files are build artifacts: never hand-edited.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
CONTRACT_PATH = REPO_ROOT / "docs" / "contracts" / "CONTRACT.md"
VERSION_PATH = REPO_ROOT / "docs" / "contracts" / "contract_version.txt"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="fail on drift instead of writing")
    args = parser.parse_args()

    from jarvis_app_backend.contract import contract_version, render_contract

    # Both artifacts derive from the same source: render_contract() embeds the
    # hash of its own body, and contract_version() re-derives that hash. The
    # render is pure within a process, so the two always agree.
    content = render_contract()
    targets = [(CONTRACT_PATH, content), (VERSION_PATH, contract_version() + "\n")]

    if args.check:
        drifted = [path for path, want in targets if not path.exists() or path.read_text() != want]
        if drifted:
            print("Contract drift detected — run `python scripts/export_contract.py` and commit:")
            for path in drifted:
                print(f"  {path}")
            return 1
        print("docs/contracts/CONTRACT.md and docs/contracts/contract_version.txt are current.")
        return 0

    for path, want in targets:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(want)
        print(f"Wrote {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
