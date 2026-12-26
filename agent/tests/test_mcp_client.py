"""Unit tests for the generic MCP client layer (tools/mcp/client.py)."""

from __future__ import annotations

import asyncio
from pathlib import Path
from typing import Any

import pytest
from langchain_core.tools import StructuredTool

import agent  # noqa: F401
from gateway import factory as gateway_factory
from tools import registry
from tools.core.activate_skill import activate_skill
from tools.mcp import client as mcp_client


def _make_async_mcp_tool(
    name: str,
    description: str = "Fake MCP tool",
    *,
    return_value: Any = "ok",
    destructive_hint: bool | None = None,
    read_only_hint: bool | None = None,
    call_log: list[tuple[str, dict]] | None = None,
) -> StructuredTool:
    """Build an async-only StructuredTool shaped like langchain-mcp-adapters output."""

    async def _coro(**kwargs: Any) -> Any:
        if call_log is not None:
            call_log.append((name, kwargs))
        return return_value

    metadata: dict[str, Any] = {}
    if destructive_hint is not None:
        metadata["destructiveHint"] = destructive_hint
    if read_only_hint is not None:
        metadata["readOnlyHint"] = read_only_hint
    return StructuredTool(
        name=name,
        description=description,
        args_schema={
            "type": "object",
            "properties": {"entity": {"type": "string"}},
        },
        coroutine=_coro,
        metadata=metadata or None,
    )


class _FakeMCPClient:
    """Mock replacement for MultiServerMCPClient."""

    def __init__(self, tools_by_server: dict[str, list[StructuredTool]] | Exception):
        self.tools_by_server = tools_by_server
        self.calls: list[dict[str, Any]] = []

    def factory(self, connections: dict[str, Any]):
        self.calls.append(connections)
        parent = self

        class _Instance:
            async def get_tools(self, *, server_name: str | None = None):
                if isinstance(parent.tools_by_server, Exception):
                    raise parent.tools_by_server
                assert server_name is not None
                return list(parent.tools_by_server.get(server_name, []))

        return _Instance()


@pytest.fixture
def isolated_registry(monkeypatch):
    monkeypatch.setattr(registry, "_REGISTRY", dict(registry._REGISTRY))
    monkeypatch.setattr(registry, "_DYNAMIC_SKILL_META", dict(registry._DYNAMIC_SKILL_META))
    monkeypatch.setattr(registry, "_DYNAMIC_LOADERS", dict(registry._DYNAMIC_LOADERS))
    return registry


def _write_yaml(tmp_path: Path, text: str) -> Path:
    p = tmp_path / "servers.yaml"
    p.write_text(text, encoding="utf-8")
    return p


# --- servers.yaml parsing -------------------------------------------------------


def test_default_servers_yaml_skips_when_env_unset():
    specs = mcp_client.load_server_specs(environ={})
    assert specs == {}


def test_default_servers_yaml_loads_home_assistant_with_bearer_token():
    specs = mcp_client.load_server_specs(
        environ={
            "HA_MCP_URL": "http://homeassistant.local:8123/mcp_server/sse",
            "JARVIS_HA_TOKEN": "secret-token",
        }
    )
    assert list(specs.keys()) == ["home_assistant"]
    ha = specs["home_assistant"]
    assert ha.transport == "sse"
    assert ha.tool_prefix == "ha__"
    assert ha.scopes == ("user",)
    assert ha.confirm_tools == frozenset({"script__confirm_*"})
    assert ha.confirm_destructive_hint is False
    assert ha.to_connection() == {
        "transport": "sse",
        "url": "http://homeassistant.local:8123/mcp_server/sse",
        "headers": {"Authorization": "Bearer secret-token"},
    }


def test_servers_yaml_omits_auth_header_when_token_unset(tmp_path):
    cfg = _write_yaml(
        tmp_path,
        """
servers:
  demo:
    transport: streamable_http
    url_env: DEMO_URL
    token_env: DEMO_TOKEN
    description: "Demo server"
""",
    )
    specs = mcp_client.load_server_specs(cfg, environ={"DEMO_URL": "http://localhost:9000/mcp"})
    assert specs["demo"].tool_prefix == "demo__"
    assert specs["demo"].to_connection() == {
        "transport": "streamable_http",
        "url": "http://localhost:9000/mcp",
    }


@pytest.mark.parametrize("bad_prefix", ["", "   "])
def test_servers_yaml_rejects_empty_tool_prefix(tmp_path, bad_prefix):
    cfg = _write_yaml(
        tmp_path,
        f"""
servers:
  demo:
    transport: sse
    url_env: DEMO_URL
    tool_prefix: "{bad_prefix}"
    description: "Demo server"
""",
    )
    with pytest.raises(ValueError, match="non-empty tool_prefix"):
        mcp_client.load_server_specs(cfg, environ={"DEMO_URL": "http://localhost:9000/sse"})


# --- boot failure isolation & lazy connect --------------------------------------


def test_boot_failure_isolates_and_keeps_dynamic_skill(tmp_path, isolated_registry):
    cfg = _write_yaml(
        tmp_path,
        """
servers:
  home_assistant:
    transport: sse
    url_env: HA_MCP_URL
    description: "Smart home via HA"
    scopes: ["user"]
""",
    )
    fake = _FakeMCPClient(ConnectionError("HA offline"))
    mgr = mcp_client.MCPManager(cfg, client_factory=fake.factory, boot_timeout=1.0)

    status = asyncio.run(mgr.astartup(environ={"HA_MCP_URL": "http://ha.local/sse"}))

    assert status == {"home_assistant": False}
    assert "home_assistant" in registry.skill_namespaces()
    assert "- home_assistant: Smart home via HA" in registry.compact_skill_list("user", set())
    assert "- Smart home via HA" in registry.capability_lines()
    assert not registry.has_namespace_tools("home_assistant")


def test_lazy_connect_and_self_healing(tmp_path, isolated_registry):
    cfg = _write_yaml(
        tmp_path,
        """
servers:
  home_assistant:
    transport: sse
    url_env: HA_MCP_URL
    description: "Smart home via HA"
    scopes: ["user"]
    refresh_ttl_s: 120
    retry_backoff_s: 0
""",
    )
    fake = _FakeMCPClient(ConnectionError("offline at boot"))
    mgr = mcp_client.MCPManager(cfg, client_factory=fake.factory)

    # Boot fails cleanly
    asyncio.run(mgr.astartup(environ={"HA_MCP_URL": "http://ha.local/sse"}))
    assert not registry.has_namespace_tools("home_assistant")
    assert registry._DYNAMIC_LOADERS["home_assistant"].refresh_ttl_s == 120.0

    # Lazy connect via registry.ensure_loaded while still offline returns False without raising
    assert registry.ensure_loaded("home_assistant") is False

    # Server comes back up: next registry.ensure_loaded connects and loads tools
    call_log: list[tuple[str, dict]] = []
    fake.tools_by_server = {
        "home_assistant": [
            _make_async_mcp_tool(
                "homeassistant__GetLiveContext",
                "Get live smart home context",
                return_value=[{"type": "text", "text": "Boiler: off"}],
                call_log=call_log,
            )
        ]
    }
    assert registry.ensure_loaded("home_assistant") is True
    assert registry.has_namespace_tools("home_assistant")

    # Subsequent ensure_loaded is cached (no extra network fetch)
    before = len(fake.calls)
    assert mgr.ensure_loaded("home_assistant") is True
    assert len(fake.calls) == before

    # Sync invocation works via prefixed name and calls raw MCP tool underneath
    tool = registry.find(
        "home_assistant__homeassistant__GetLiveContext", "user", {"home_assistant"}
    )
    assert tool is not None
    assert tool.invoke({"entity": "boiler"}) == "Boiler: off"
    assert call_log == [("homeassistant__GetLiveContext", {"entity": "boiler"})]


def test_activate_skill_triggers_mcp_lazy_connect(tmp_path, isolated_registry):
    cfg = _write_yaml(
        tmp_path,
        """
servers:
  home_assistant:
    transport: sse
    url_env: HA_MCP_URL
    description: "Smart home via HA"
    scopes: ["user"]
    retry_backoff_s: 0
""",
    )
    fake = _FakeMCPClient(ConnectionError("offline at boot"))
    mgr = mcp_client.MCPManager(cfg, client_factory=fake.factory)

    asyncio.run(mgr.astartup(environ={"HA_MCP_URL": "http://ha.local/sse"}))

    res_offline = activate_skill.invoke({"namespaces": ["home_assistant"]})
    assert "unreachable" in res_offline["content"].lower()
    assert res_offline["_activate"] == []

    fake.tools_by_server = {
        "home_assistant": [_make_async_mcp_tool("homeassistant__GetLiveContext")]
    }
    res_online = activate_skill.invoke({"namespaces": ["home_assistant"]})
    assert "Activated: home_assistant" in res_online["content"]
    assert res_online["_activate"] == ["home_assistant"]
    assert registry.has_namespace_tools("home_assistant")


def test_llm_node_ensures_active_dynamic_skill_loaded(tmp_path, isolated_registry, use_llm):
    import datetime as dt

    from langchain_core.messages import AIMessage

    from tests.fakes import FakeLLM

    class _RecordingLLM(FakeLLM):
        def __init__(self, script):
            super().__init__(script)
            self.bound_tools: list[list[str]] = []

        def bind_tools(self, tools):
            self.bound_tools.append([t.name for t in tools])
            return self

    cfg = _write_yaml(
        tmp_path,
        """
servers:
  home_assistant:
    transport: sse
    url_env: HA_MCP_URL
    tool_prefix: "ha__"
    description: "Smart home via HA"
    scopes: ["user"]
""",
    )
    fake = _FakeMCPClient(
        {"home_assistant": [_make_async_mcp_tool("homeassistant__GetLiveContext")]}
    )
    mgr = mcp_client.MCPManager(cfg, client_factory=fake.factory)
    # Register skill metadata + loader without preloading tools
    mgr.register_configured_skills(environ={"HA_MCP_URL": "http://ha.local/sse"})
    assert not registry.has_namespace_tools("home_assistant")

    llm = use_llm(_RecordingLLM([AIMessage(content="Boiler is off.")]))
    agent.agent_executor.update_state(
        {"configurable": {"thread_id": "thread-mcp-active"}},
        {
            "active_skills": {"home_assistant"},
            "last_user_turn_at": dt.datetime.now(dt.UTC).isoformat(),
        },
    )
    outcome = agent.ask_jarvis("Status?", "thread-mcp-active", scope="user")
    assert outcome.text == "Boiler is off."
    assert registry.has_namespace_tools("home_assistant")
    assert "ha__homeassistant__GetLiveContext" in llm.bound_tools[-1]


# --- scopes filtering -----------------------------------------------------------


def test_scopes_filter_mcp_tools(tmp_path, isolated_registry):
    cfg = _write_yaml(
        tmp_path,
        """
servers:
  home_assistant:
    transport: sse
    url_env: HA_MCP_URL
    description: "Smart home"
    scopes: ["user"]
""",
    )
    fake = _FakeMCPClient({"home_assistant": [_make_async_mcp_tool("intent__HassTurnOn")]})
    mgr = mcp_client.MCPManager(cfg, client_factory=fake.factory)
    asyncio.run(mgr.astartup(environ={"HA_MCP_URL": "http://ha.local/sse"}))

    # Not bound when inactive
    assert registry.find("home_assistant__intent__HassTurnOn", "user", set()) is None
    # Bound in user scope when active
    assert (
        registry.find("home_assistant__intent__HassTurnOn", "user", {"home_assistant"}) is not None
    )
    # Excluded in heartbeat scope even if active
    assert (
        registry.find("home_assistant__intent__HassTurnOn", "heartbeat", {"home_assistant"}) is None
    )


# --- confirm_tools & destructiveHint gating -------------------------------------


def test_confirm_tools_and_destructive_hint_gating(tmp_path, isolated_registry, monkeypatch):
    cfg = _write_yaml(
        tmp_path,
        """
servers:
  home_assistant:
    transport: sse
    url_env: HA_MCP_URL
    tool_prefix: "ha__"
    description: "Smart home"
    scopes: ["user"]
    confirm_tools: ["explicit_gate", "ha__prefixed_gate"]
    confirm_destructive_hint: true
""",
    )
    call_log: list[tuple[str, dict]] = []
    fake = _FakeMCPClient(
        {
            "home_assistant": [
                _make_async_mcp_tool("safe_tool", return_value="safe-ok", call_log=call_log),
                _make_async_mcp_tool("explicit_gate", return_value="gated-ok", call_log=call_log),
                _make_async_mcp_tool(
                    "prefixed_gate", return_value="prefixed-ok", call_log=call_log
                ),
                _make_async_mcp_tool(
                    "hint_gate",
                    return_value="hint-ok",
                    destructive_hint=True,
                    call_log=call_log,
                ),
            ]
        }
    )
    mgr = mcp_client.MCPManager(cfg, client_factory=fake.factory)
    asyncio.run(mgr.astartup(environ={"HA_MCP_URL": "http://ha.local/sse"}))

    assert not registry.is_destructive("ha__safe_tool")
    assert registry.is_destructive("ha__explicit_gate")
    assert registry.is_destructive("ha__prefixed_gate")
    assert registry.is_destructive("ha__hint_gate")

    confirm_requests: list[dict[str, Any]] = []

    class _FakeConfirmation:
        def request_confirmation_sync(self, **kwargs):
            confirm_requests.append(kwargs)
            return "confirmation-pending"

    monkeypatch.setattr(gateway_factory, "get_confirmation", lambda: _FakeConfirmation())

    # Safe tool executes directly (underlying MCP call receives raw name)
    safe = registry.find("ha__safe_tool", "user", {"home_assistant"})
    assert safe.invoke({"entity": "lamp"}) == "safe-ok"
    assert call_log == [("safe_tool", {"entity": "lamp"})]
    assert len(confirm_requests) == 0

    # Explicitly gated tool matched by raw name requests confirmation
    explicit = registry.find("ha__explicit_gate", "user", {"home_assistant"})
    assert explicit.invoke({"entity": "boiler"}) == "confirmation-pending"
    assert len(confirm_requests) == 1
    assert "ha__explicit_gate" in confirm_requests[0]["description"]
    # Running the queued action_fn executes the underlying MCP tool
    assert asyncio.run(confirm_requests[0]["action_fn"]()) == "gated-ok"

    # Explicitly gated tool matched by prefixed name requests confirmation
    prefixed = registry.find("ha__prefixed_gate", "user", {"home_assistant"})
    assert prefixed.invoke({"entity": "tv"}) == "confirmation-pending"
    assert len(confirm_requests) == 2
    assert "ha__prefixed_gate" in confirm_requests[1]["description"]
    assert asyncio.run(confirm_requests[1]["action_fn"]()) == "prefixed-ok"

    # Destructive-hint tool requests confirmation
    hinted = registry.find("ha__hint_gate", "user", {"home_assistant"})
    assert hinted.invoke({"entity": "lock"}) == "confirmation-pending"
    assert len(confirm_requests) == 3
    assert "ha__hint_gate" in confirm_requests[2]["description"]


def test_destructive_hint_ignored_when_disabled(tmp_path, isolated_registry):
    cfg = _write_yaml(
        tmp_path,
        """
servers:
  home_assistant:
    transport: sse
    url_env: HA_MCP_URL
    description: "Smart home"
    confirm_destructive_hint: false
""",
    )
    fake = _FakeMCPClient(
        {
            "home_assistant": [
                _make_async_mcp_tool("hint_tool", return_value="ran", destructive_hint=True)
            ]
        }
    )
    mgr = mcp_client.MCPManager(cfg, client_factory=fake.factory)
    asyncio.run(mgr.astartup(environ={"HA_MCP_URL": "http://ha.local/sse"}))

    assert not registry.is_destructive("home_assistant__hint_tool")
    tool = registry.find("home_assistant__hint_tool", "user", {"home_assistant"})
    assert tool.invoke({"entity": "x"}) == "ran"


def test_read_only_hint_overrides_destructive_hint(tmp_path, isolated_registry):
    cfg = _write_yaml(
        tmp_path,
        """
servers:
  home_assistant:
    transport: sse
    url_env: HA_MCP_URL
    tool_prefix: "ha__"
    description: "Smart home"
    confirm_destructive_hint: true
""",
    )
    fake = _FakeMCPClient(
        {
            "home_assistant": [
                _make_async_mcp_tool(
                    "GetLiveContext",
                    return_value="ctx",
                    destructive_hint=True,
                    read_only_hint=True,
                ),
                _make_async_mcp_tool(
                    "TurnOff",
                    return_value="off",
                    destructive_hint=True,
                    read_only_hint=False,
                ),
            ]
        }
    )
    mgr = mcp_client.MCPManager(cfg, client_factory=fake.factory)
    asyncio.run(mgr.astartup(environ={"HA_MCP_URL": "http://ha.local/sse"}))

    assert not registry.is_destructive("ha__GetLiveContext")
    assert registry.is_destructive("ha__TurnOff")
    assert registry.find("ha__GetLiveContext", "user", {"home_assistant"}).invoke({}) == "ctx"


def test_confirm_tools_supports_globs(tmp_path, isolated_registry):
    cfg = _write_yaml(
        tmp_path,
        """
servers:
  home_assistant:
    transport: sse
    url_env: HA_MCP_URL
    tool_prefix: "ha__"
    description: "Smart home"
    confirm_tools: ["script__confirm_*", "ha__delete_*"]
    confirm_destructive_hint: false
""",
    )
    fake = _FakeMCPClient(
        {
            "home_assistant": [
                _make_async_mcp_tool("script__confirm_unlock"),
                _make_async_mcp_tool("script__pixelboard_push_message"),
                _make_async_mcp_tool("delete_scene"),
            ]
        }
    )
    mgr = mcp_client.MCPManager(cfg, client_factory=fake.factory)
    asyncio.run(mgr.astartup(environ={"HA_MCP_URL": "http://ha.local/sse"}))

    assert registry.is_destructive("ha__script__confirm_unlock")
    assert not registry.is_destructive("ha__script__pixelboard_push_message")
    assert registry.is_destructive("ha__delete_scene")
