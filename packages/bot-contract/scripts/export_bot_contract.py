#!/usr/bin/env python3
"""Export or drift-check `docs/contracts/BOT_CONTRACT.md`."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

from jarvis_bot_contract import render_bot_contract_markdown

REPO_ROOT = Path(__file__).resolve().parents[3]
TARGET_PATH = REPO_ROOT / "docs" / "contracts" / "BOT_CONTRACT.md"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--check",
        action="store_true",
        help="Verify docs/contracts/BOT_CONTRACT.md matches the current models and routes.",
    )
    args = parser.parse_args()

    rendered = render_bot_contract_markdown()
    if args.check:
        if not TARGET_PATH.is_file():
            print(f"MISSING: {TARGET_PATH.relative_to(REPO_ROOT)}", file=sys.stderr)
            return 1
        current = TARGET_PATH.read_text(encoding="utf-8")
        if current != rendered:
            print(
                f"DRIFT: {TARGET_PATH.relative_to(REPO_ROOT)} is out of date. "
                "Run `python packages/bot-contract/scripts/export_bot_contract.py`.",
                file=sys.stderr,
            )
            return 1
        print(f"OK: {TARGET_PATH.relative_to(REPO_ROOT)} is current.")
        return 0

    TARGET_PATH.parent.mkdir(parents=True, exist_ok=True)
    TARGET_PATH.write_text(rendered, encoding="utf-8")
    print(f"Wrote {TARGET_PATH.relative_to(REPO_ROOT)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
