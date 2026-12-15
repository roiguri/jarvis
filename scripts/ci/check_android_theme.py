#!/usr/bin/env python3
"""CI guard: Android UI uses theme tokens only (no hardcoded Color(0x...) outside ui/theme/).

Scans ``android/app/src/main/**/*.kt`` excluding ``ui/theme/`` for literal
``Color(0x...)`` calls (ignoring single-line ``//`` comments). Every color
outside the theme package must come from ``LocalJarvisColors`` or
``MaterialTheme.colorScheme`` so light and dark modes stay coherent.

Run:  python3 scripts/ci/check_android_theme.py   (exit 0 = clean, 1 = violation)
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
ANDROID_MAIN_REL = Path("android/app/src/main")
THEME_DIR_MARKER = "/ui/theme/"
HARDCODED_COLOR_RE = re.compile(r"\bColor\s*\(\s*0x[0-9A-Fa-f_]+")


def check_android_theme(repo_root: Path = REPO_ROOT) -> list[str]:
    """Return violations for hardcoded ``Color(0x...)`` outside ``ui/theme/``."""
    main_root = repo_root / ANDROID_MAIN_REL
    if not main_root.is_dir():
        return []

    violations: list[str] = []
    for path in sorted(main_root.rglob("*.kt")):
        rel = path.relative_to(repo_root).as_posix()
        if THEME_DIR_MARKER in rel:
            continue
        for lineno, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            code = raw.split("//", 1)[0]
            if HARDCODED_COLOR_RE.search(code):
                violations.append(
                    f"{rel}:{lineno}: hardcoded Color(0x...) outside ui/theme/ — "
                    f"use LocalJarvisColors or MaterialTheme.colorScheme: {raw.strip()[:80]}"
                )
    return violations


def main() -> int:
    violations = check_android_theme(REPO_ROOT)
    if violations:
        print("FAIL: Android theme-token guard failed:", file=sys.stderr)
        for v in violations:
            print(f"  - {v}", file=sys.stderr)
        return 1
    print("OK: Android theme-token guard clean (no hardcoded Color(0x...) outside ui/theme/)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
