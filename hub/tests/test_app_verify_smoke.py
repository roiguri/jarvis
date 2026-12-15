"""Anti-drift smoke test: scripts/app_verify.py config + seeder work against Hub's real schema."""

from __future__ import annotations

import importlib.util
import sqlite3
from pathlib import Path

from jarvis_app_backend.db import init_db

REPO_ROOT = Path(__file__).resolve().parents[2]
_SPEC = importlib.util.spec_from_file_location(
    "app_verify", REPO_ROOT / "scripts" / "app_verify.py"
)
assert _SPEC and _SPEC.loader
_APP_VERIFY = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(_APP_VERIFY)


def test_app_verify_config_and_seeder_match_hub_schema(tmp_path: Path) -> None:
    cfg_path = _APP_VERIFY.write_dev_config(tmp_path, port=8099, repo_root=REPO_ROOT)
    assert cfg_path.is_file()

    db_path = tmp_path / "storage" / "jarvis.sqlite"
    init_db(db_path)

    inserted = _APP_VERIFY.seed_thread(db_path, days=2)
    assert inserted == 12  # 1 historical + 2*4 daily + 1 late-night + 2 today

    check = sqlite3.connect(str(db_path))
    try:
        roles = {row[0] for row in check.execute("SELECT DISTINCT role FROM messages").fetchall()}
        assert roles == {"user", "assistant"}
    finally:
        check.close()
