"""Unit tests for scripts/ci/check_android_theme.py."""
from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from check_android_theme import check_android_theme


def _write(root: Path, rel: str, content: str) -> None:
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding="utf-8")


class TestCheckAndroidTheme(unittest.TestCase):
    def test_allows_theme_dir_and_comments(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(
                root,
                "android/app/src/main/java/com/jarvis/app/ui/theme/Color.kt",
                "val Ink = Color(0xFF1C1815)\n",
            )
            _write(
                root,
                "android/app/src/main/java/com/jarvis/app/ui/chat/Chat.kt",
                "// Never write Color(0xFF000000) here\nval c = colors.ink\n",
            )
            self.assertEqual(check_android_theme(root), [])

    def test_catches_hardcoded_color_outside_theme_dir(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(
                root,
                "android/app/src/main/java/com/jarvis/app/ui/apps/Widget.kt",
                "val bad = Color(0x88141210)\n",
            )
            violations = check_android_theme(root)
            self.assertEqual(len(violations), 1)
            self.assertIn("Widget.kt:1", violations[0])


if __name__ == "__main__":
    unittest.main()
