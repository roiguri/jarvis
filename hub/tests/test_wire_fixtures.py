"""Pin that the committed Hub -> Android golden wire fixtures in
`docs/contracts/fixtures/` match live Hub output byte-for-byte."""

from __future__ import annotations

import importlib.util
from pathlib import Path

_SCRIPT = Path(__file__).resolve().parents[1] / "scripts" / "export_wire_fixtures.py"
_spec = importlib.util.spec_from_file_location("export_wire_fixtures", _SCRIPT)
_exporter = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(_exporter)


def test_committed_wire_fixtures_match_live_hub() -> None:
    assert _exporter.main(["--check"]) == 0
