"""Unit tests for scripts/ci/check_docs.py."""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from check_docs import (
    check_indexed_docs,
    check_mermaid_blocks,
    check_relative_links,
    check_stale_instruction_paths,
    check_stale_paths,
    list_live_markdown_files,
)


def _write(root: Path, rel: str, content: str) -> Path:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")
    return path


class TestCheckDocs(unittest.TestCase):
    def test_relative_links_pass_and_ignore_code_blocks_and_external(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(root, "docs/a.md", "# A\n")
            _write(
                root,
                "docs/b.md",
                (
                    "See [A](a.md#section), [site](https://example.com), "
                    "inline `[bad](missing.md)`, and:\n"
                    "```markdown\n[also-bad](missing2.md)\n```\n"
                ),
            )
            live = list_live_markdown_files(root)
            self.assertEqual(check_relative_links(root, live), [])

    def test_relative_links_catch_broken_link_and_image(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(
                root,
                "README.md",
                'Broken [link](docs/missing.md) and <img src="docs/missing.png" alt="x">\n',
            )
            live = list_live_markdown_files(root)
            errors = check_relative_links(root, live)
            self.assertEqual(len(errors), 2)
            self.assertIn("docs/missing.md", errors[0])
            self.assertIn("docs/missing.png", errors[1])

    def test_stale_paths_caught_and_archived_files_excluded(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(root, "docs/system/live.md", "Code in backend/jarvis_app_backend and docs/CONTRACT.md\n")
            _write(root, "docs/archive/old.md", "Old backend/jarvis_app_backend and docs/design/foo.md\n")
            live = list_live_markdown_files(root)
            self.assertEqual([p.as_posix() for p in live], ["docs/system/live.md"])
            errors = check_stale_paths(root, live)
            self.assertEqual(len(errors), 2)

    def test_indexed_docs_flags_orphan_and_accepts_architecture_index(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(root, "docs/README.md", "[Arch](system/ARCHITECTURE.md)\n")
            _write(root, "docs/system/ARCHITECTURE.md", "[Known](../hub/known.md)\n")
            _write(root, "docs/hub/known.md", "# Known\n")
            _write(root, "docs/hub/orphan.md", "# Orphan\n")
            live = list_live_markdown_files(root)
            errors = check_indexed_docs(root, live)
            self.assertEqual(len(errors), 1)
            self.assertIn("docs/hub/orphan.md", errors[0])

    def test_mermaid_sequence_diagram_catches_semicolon(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(
                root,
                "docs/system/ARCHITECTURE.md",
                (
                    "```mermaid\n"
                    "sequenceDiagram\n"
                    "    %% comments; are ignored\n"
                    "    A->>B: step one; step two\n"
                    "```\n"
                    "```mermaid\n"
                    "flowchart LR\n"
                    '    A["ok; in flowchart"] --> B\n'
                    "```\n"
                ),
            )
            live = list_live_markdown_files(root)
            errors = check_mermaid_blocks(root, live)
            self.assertEqual(len(errors), 1)
            self.assertIn(":4:", errors[0])

    def test_stale_instruction_paths_caught_in_skills_and_claude_md(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _write(
                root,
                ".claude/skills/demo/SKILL.md",
                "Read /app/jarvis_data/logs/turns.jsonl and heartbeat/state.json\n",
            )
            _write(root, "docs/agent/architecture/OBSERVABILITY.md", "History: turns.jsonl\n")
            live = list_live_markdown_files(root)
            errors = check_stale_instruction_paths(root, live)
            self.assertEqual(len(errors), 2)
            self.assertTrue(all(".claude/skills/demo/SKILL.md" in e for e in errors))


if __name__ == "__main__":
    unittest.main()
