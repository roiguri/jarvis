"""Unit & anti-drift tests for scripts/app_verify.py.

Verifies:
1. ``scripts/app_verify.py`` DEBUG_ROUTES stays in 1:1 sync with
   ``android/.../ui/navigation/DebugRoute.kt``.
2. Every debug route is documented in ``docs/android/ENTRY_POINTS.md``.
3. Config generation, nav command construction, and StrictMode log detection work cleanly.
"""
from __future__ import annotations

import importlib.util
import re
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
APP_VERIFY_PATH = REPO_ROOT / "scripts" / "app_verify.py"
DEBUG_ROUTE_KT = (
    REPO_ROOT
    / "android"
    / "app"
    / "src"
    / "main"
    / "java"
    / "com"
    / "jarvis"
    / "app"
    / "ui"
    / "navigation"
    / "DebugRoute.kt"
)
ENTRY_POINTS_DOC = REPO_ROOT / "docs" / "android" / "ENTRY_POINTS.md"

_SPEC = importlib.util.spec_from_file_location("app_verify", APP_VERIFY_PATH)
assert _SPEC and _SPEC.loader
app_verify = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(app_verify)


def _parse_kotlin_debug_routes(kt_path: Path) -> set[str]:
    text = kt_path.read_text(encoding="utf-8")
    m = re.search(r"val\s+ROUTES\b.*?mapOf\s*\((.*?)\n\s*\)", text, re.DOTALL)
    if not m:
        raise AssertionError(f"Could not find ROUTES mapOf(...) in {kt_path}")
    return set(re.findall(r'"([a-z0-9_-]+)"\s+to\b', m.group(1)))


class TestAppVerify(unittest.TestCase):
    def test_debug_routes_match_kotlin_source_of_truth(self) -> None:
        kotlin_routes = _parse_kotlin_debug_routes(DEBUG_ROUTE_KT)
        cli_routes = set(app_verify.DEBUG_ROUTES)
        self.assertEqual(
            cli_routes,
            kotlin_routes,
            f"Drift between scripts/app_verify.py ({sorted(cli_routes)}) "
            f"and DebugRoute.kt ({sorted(kotlin_routes)})",
        )

    def test_entry_points_doc_lists_every_debug_route(self) -> None:
        doc_text = ENTRY_POINTS_DOC.read_text(encoding="utf-8")
        for route in app_verify.DEBUG_ROUTES:
            self.assertIn(
                f"`{route}`",
                doc_text,
                f"Route `{route}` missing from docs/android/ENTRY_POINTS.md",
            )

    def test_build_nav_command_and_reject_unknown_route(self) -> None:
        cmd = app_verify.build_nav_command("emulator-5554", "collections", adb="adb")
        self.assertEqual(
            cmd,
            [
                "adb",
                "-s",
                "emulator-5554",
                "shell",
                "am",
                "start",
                "-n",
                "com.jarvis.app.debug/com.jarvis.app.MainActivity",
                "--es",
                "com.jarvis.app.extra.DEBUG_ROUTE",
                "collections",
            ],
        )
        with self.assertRaises(ValueError):
            app_verify.build_nav_command("emulator-5554", "nonexistent")

    def test_build_config_yaml_and_strictmode_check(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state_dir = Path(tmp)
            cfg = app_verify.build_config_yaml(state_dir, port=8123)
            self.assertIn(f"storage_dir: {state_dir / 'storage'}", cfg)
            self.assertIn("public_base_url: http://localhost:8123", cfg)
            self.assertNotIn("push_backend: fcm", cfg)

        self.assertEqual(app_verify.check_strictmode_log("I/Activity: ok\n"), [])
        hits = app_verify.check_strictmode_log("W/StrictMode: StrictMode policy violation: DiskRead\n")
        self.assertEqual(len(hits), 1)


if __name__ == "__main__":
    unittest.main()
