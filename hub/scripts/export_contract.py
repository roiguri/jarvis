#!/usr/bin/env python3
"""Regenerate `docs/CONTRACT.md` from the Pydantic models and mounted routes
(the source of truth) under `backend/jarvis_app_backend`.

Usage:
    python scripts/export_contract.py            # (re)write docs/CONTRACT.md
    python scripts/export_contract.py --check    # exit 1 if the committed file drifts (CI)

`docs/CONTRACT.md` is a build artifact: never hand-edited.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
CONTRACT_PATH = REPO_ROOT / "docs" / "CONTRACT.md"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="fail on drift instead of writing")
    args = parser.parse_args()

    from jarvis_app_backend.contract import render_contract

    content = render_contract()

    if args.check:
        if not CONTRACT_PATH.exists() or CONTRACT_PATH.read_text() != content:
            print(f"Contract drift detected — run `python {__file__}` and commit:")
            print(f"  {CONTRACT_PATH}")
            return 1
        print("docs/CONTRACT.md is current.")
        return 0

    CONTRACT_PATH.parent.mkdir(parents=True, exist_ok=True)
    CONTRACT_PATH.write_text(content)
    print(f"Wrote {CONTRACT_PATH}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
