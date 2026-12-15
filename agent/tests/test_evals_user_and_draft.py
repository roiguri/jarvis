"""Unit tests for user-scope behavioral eval cases (`evals/cases/user/*.yaml`)
and the sanitized case drafter (`evals/draft_case.py`).

No LLM calls are made here — this validates case schema integrity, real tool
names, `load_cases("user/*")` discovery, PII/secret redaction, and turn-to-YAML
drafting against an isolated scratch episode/telemetry store.
"""

from __future__ import annotations

from pathlib import Path

import pytest
import yaml

import tools  # noqa: F401 — populates tools.registry
from episodes import store as episode_store
from evals.draft_case import build_draft_case, draft_from_store, sanitize_text
from evals.run import load_cases
from observability import store as telemetry_store
from tools import registry

EVALS_CASES_DIR = Path(__file__).resolve().parents[1] / "evals" / "cases"
USER_CASES_DIR = EVALS_CASES_DIR / "user"

_KNOWN_EXPECT_KEYS = {
    "ack",
    "called",
    "not_called",
    "allowed_tools",
    "called_with",
    "not_called_with",
    "sends",
    "max_suggestions",
    "message_contains",
    "message_not_contains",
    "message_matches",
    "message_not_matches",
    "reply_contains",
    "reply_not_contains",
    "reply_matches",
    "reply_not_matches",
}


class _UniqueKeyLoader(yaml.SafeLoader):
    """YAML loader that rejects duplicate mapping keys (prevents silent overwrites)."""


def _construct_mapping(loader: _UniqueKeyLoader, node: yaml.MappingNode, deep: bool = False):
    seen: set[str] = set()
    for key_node, _ in node.value:
        key = loader.construct_object(key_node, deep=deep)
        if key in seen:
            raise ValueError(f"Duplicate YAML key: {key!r}")
        seen.add(key)
    return loader.construct_mapping(node, deep=deep)


_UniqueKeyLoader.add_constructor(yaml.resolver.BaseResolver.DEFAULT_MAPPING_TAG, _construct_mapping)


def test_user_scope_cases_discovered_and_complete():
    cases = load_cases("user/*")
    assert len(cases) >= 15
    names = {c["name"] for c in cases}
    assert "user_travel_skill_activation" in names
    assert "user_soul_edit_requires_confirmation" in names
    assert "user_reply_to_proactive_heartbeat" in names


def test_all_user_eval_cases_have_valid_schema_and_real_tool_names():
    registered_tools = set(registry._REGISTRY.keys())
    yaml_files = sorted(USER_CASES_DIR.glob("*.yaml"))
    assert len(yaml_files) >= 15

    for path in yaml_files:
        raw = path.read_text(encoding="utf-8")
        case = yaml.load(raw, Loader=_UniqueKeyLoader)
        assert isinstance(case, dict), f"{path.name}: expected mapping"
        assert case.get("kind") == "chat", f"{path.name}: user cases must be kind: chat"
        assert case.get("description"), f"{path.name}: missing description"
        assert case.get("time"), f"{path.name}: missing pinned time"
        assert case.get("message"), f"{path.name}: missing owner message"

        expect = case.get("expect") or {}
        assert expect, f"{path.name}: empty expect block"
        unknown_keys = set(expect.keys()) - _KNOWN_EXPECT_KEYS
        assert not unknown_keys, f"{path.name}: unknown expect keys {unknown_keys}"

        # Every referenced tool name must exist in the live tool registry
        for key in ("called", "not_called", "allowed_tools"):
            for tool_name in expect.get(key) or []:
                assert tool_name in registered_tools, f"{path.name}: unknown tool {tool_name!r}"
        for key in ("called_with", "not_called_with"):
            for spec in expect.get(key) or []:
                assert spec["tool"] in registered_tools, (
                    f"{path.name}: unknown tool {spec['tool']!r}"
                )
        for stub_tool in (case.get("stubs") or {}).keys():
            assert stub_tool in registered_tools, f"{path.name}: unknown stub tool {stub_tool!r}"


def test_sanitize_text_redacts_pii_and_secrets():
    raw = (
        "Email me at alice@example.com or call +972-50-123-4567. "
        "Link: https://example.com/hook?token=secret123 "
        "Header: Bearer eyJhbGciOiJIUzI1NiJ9.abc.def"
    )
    cleaned = sanitize_text(raw)
    assert "alice@example.com" not in cleaned
    assert "123-4567" not in cleaned
    assert "secret123" not in cleaned
    assert "eyJhbGciOiJIUzI1NiJ9" not in cleaned
    assert "<REDACTED_EMAIL>" in cleaned
    assert "<REDACTED_PHONE>" in cleaned
    assert "<REDACTED_QUERY>" in cleaned
    assert "<REDACTED_SECRET>" in cleaned


def test_build_draft_case_extracts_message_tools_and_stubs():
    episodes = [
        {
            "ts": "2026-11-28T14:30:00+00:00",
            "role": "owner",
            "tool_name": None,
            "content": "Email bob@example.com about flight LY318",
        },
        {
            "ts": "2026-11-28T14:30:01+00:00",
            "role": "tool_call",
            "tool_name": "web_search",
            "content": '{"query": "LY318 status"}',
        },
        {
            "ts": "2026-11-28T14:30:02+00:00",
            "role": "tool_result",
            "tool_name": "web_search",
            "content": "LY318 on time https://airline.test/flight?key=abc",
        },
    ]
    draft = build_draft_case("abcdef1234567890", episodes)
    assert draft["kind"] == "chat"
    assert draft["time"] == "14:30"
    assert "<REDACTED_EMAIL>" in draft["message"]
    assert draft["expect"]["called"] == ["web_search"]
    assert "<REDACTED_QUERY>" in draft["stubs"]["web_search"]


def test_draft_from_store_writes_sanitized_yaml_and_handles_errors(tmp_path):
    turn_id = "deadbeef11223344"
    with telemetry_store.write() as con:
        con.execute(
            "INSERT INTO turns (turn_id, ts, started_at, scope, thread_id) VALUES (?, ?, ?, ?, ?)",
            (turn_id, "2026-11-28T16:15:00+00:00", "2026-11-28T16:15:00+00:00", "user", "owner"),
        )
    with episode_store.write() as con:
        episode_store.insert(
            con,
            ts="2026-11-28T16:15:00+00:00",
            turn_id=turn_id,
            thread_id="owner",
            scope="user",
            source="chat",
            role="owner",
            content="Remind me to call +1-555-867-5309 tomorrow",
        )
        episode_store.insert(
            con,
            ts="2026-11-28T16:15:01+00:00",
            turn_id=turn_id,
            thread_id="owner",
            scope="user",
            source="chat",
            role="tool_call",
            tool_name="manage_trigger",
            content='{"action": "create"}',
        )

    out_path = draft_from_store("deadbeef", out_dir=tmp_path)
    assert out_path.is_file()
    parsed = yaml.safe_load(out_path.read_text(encoding="utf-8"))
    assert parsed["kind"] == "chat"
    assert "<REDACTED_PHONE>" in parsed["message"]
    assert parsed["expect"]["called"] == ["manage_trigger"]

    with pytest.raises(ValueError, match="No turn found"):
        draft_from_store("00000000", out_dir=tmp_path)
