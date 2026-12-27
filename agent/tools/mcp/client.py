"""Generic MCP client layer backed by ``langchain-mcp-adapters``.

Reads declarative server definitions from ``servers.yaml``, registers each
configured server as a dynamic skill with a lazy loader in ``tools.registry``,
and connects via ``MultiServerMCPClient`` (stateless per-call sessions so
server restarts self-heal without a fragile 24/7 socket).
"""

from __future__ import annotations

import asyncio
import fnmatch
import json
import logging
import os
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml
from langchain_core.tools import BaseTool, StructuredTool
from langchain_mcp_adapters.client import MultiServerMCPClient

from tools import registry

logger = logging.getLogger(__name__)

DEFAULT_CONFIG_PATH = Path(__file__).with_name("servers.yaml")
DEFAULT_BOOT_TIMEOUT_S = 5.0
DEFAULT_CONNECT_TIMEOUT_S = 10.0
DEFAULT_TOOL_TIMEOUT_S = 30.0
DEFAULT_REFRESH_TTL_S = 3600.0
DEFAULT_RETRY_BACKOFF_S = 60.0


@dataclass(frozen=True)
class MCPServerSpec:
    namespace: str
    transport: str
    description: str
    tool_prefix: str
    instructions: str = ""
    url: str | None = None
    headers: dict[str, str] = field(default_factory=dict)
    command: str | None = None
    args: tuple[str, ...] = ()
    scopes: tuple[str, ...] | None = None
    owner_only: bool = False
    confirm_tools: frozenset[str] = field(default_factory=frozenset)
    confirm_destructive_hint: bool = True
    refresh_ttl_s: float = DEFAULT_REFRESH_TTL_S
    retry_backoff_s: float = DEFAULT_RETRY_BACKOFF_S

    def __post_init__(self) -> None:
        if not self.tool_prefix or not self.tool_prefix.strip():
            raise ValueError(f"MCP server {self.namespace!r} must have a non-empty tool_prefix")

    def to_connection(self) -> dict[str, Any]:
        """Build a ``MultiServerMCPClient`` connection dict."""
        if self.transport == "stdio":
            if not self.command:
                raise ValueError(
                    f"MCP server {self.namespace!r} with stdio transport requires command"
                )
            return {
                "transport": "stdio",
                "command": self.command,
                "args": list(self.args),
            }
        if not self.url:
            raise ValueError(f"MCP server {self.namespace!r} requires a URL")
        conn: dict[str, Any] = {
            "transport": self.transport,
            "url": self.url,
        }
        if self.headers:
            conn["headers"] = dict(self.headers)
        return conn


def load_server_specs(
    config_path: Path | str = DEFAULT_CONFIG_PATH,
    environ: dict[str, str] | os._Environ[str] | None = None,
) -> dict[str, MCPServerSpec]:
    """Parse ``servers.yaml`` and resolve environment variables.

    Servers whose ``url_env`` is unset or empty (and have no ``command``) are
    skipped cleanly so tests and minimal deployments stay deterministic.
    """
    env = os.environ if environ is None else environ
    path = Path(config_path)
    if not path.is_file():
        return {}
    raw = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
    servers_cfg = raw.get("servers") or {}
    if not isinstance(servers_cfg, dict):
        return {}

    specs: dict[str, MCPServerSpec] = {}
    for ns, cfg in servers_cfg.items():
        if not isinstance(cfg, dict):
            continue
        transport = str(cfg.get("transport") or "sse").strip()
        command = cfg.get("command")
        url: str | None = None
        if transport != "stdio":
            url_env = str(cfg.get("url_env") or "").strip()
            url = (env.get(url_env, "") if url_env else str(cfg.get("url") or "")).strip()
            if not url:
                continue
        elif not command:
            continue

        headers: dict[str, str] = {}
        token_env = str(cfg.get("token_env") or "").strip()
        if token_env:
            token = env.get(token_env, "").strip()
            if token:
                headers["Authorization"] = f"Bearer {token}"

        raw_scopes = cfg.get("scopes")
        scopes = tuple(str(s) for s in raw_scopes) if raw_scopes else None
        confirm_tools = frozenset(str(t) for t in (cfg.get("confirm_tools") or []))
        raw_prefix = cfg.get("tool_prefix")
        tool_prefix = f"{ns}__" if raw_prefix is None else str(raw_prefix).strip()
        if not tool_prefix:
            raise ValueError(f"MCP server {ns!r} must have a non-empty tool_prefix")

        specs[str(ns)] = MCPServerSpec(
            namespace=str(ns),
            transport=transport,
            description=str(cfg.get("description") or "").strip() or f"MCP server {ns}",
            tool_prefix=tool_prefix,
            instructions=str(cfg.get("instructions") or "").strip(),
            url=url,
            headers=headers,
            command=str(command) if command else None,
            args=tuple(str(a) for a in (cfg.get("args") or [])),
            scopes=scopes,
            owner_only=bool(cfg.get("owner_only", False)),
            confirm_tools=confirm_tools,
            confirm_destructive_hint=bool(cfg.get("confirm_destructive_hint", True)),
            refresh_ttl_s=float(cfg.get("refresh_ttl_s", DEFAULT_REFRESH_TTL_S)),
            retry_backoff_s=float(cfg.get("retry_backoff_s", DEFAULT_RETRY_BACKOFF_S)),
        )
    return specs


def _format_mcp_result(result: Any) -> str:
    """Normalize MCP tool output (string or content-block list) to plain text."""
    if result is None:
        return ""
    if isinstance(result, str):
        return result
    if isinstance(result, list):
        parts: list[str] = []
        for item in result:
            if isinstance(item, dict) and item.get("type") == "text":
                parts.append(str(item.get("text", "")))
            elif isinstance(item, str):
                parts.append(item)
            else:
                parts.append(json.dumps(item, ensure_ascii=False, default=str))
        return "\n".join(p for p in parts if p)
    return str(result)


def _needs_confirmation(mcp_tool: BaseTool, spec: MCPServerSpec, exposed_name: str) -> bool:
    for pattern in spec.confirm_tools:
        if fnmatch.fnmatch(mcp_tool.name, pattern) or fnmatch.fnmatch(exposed_name, pattern):
            return True
    if spec.confirm_destructive_hint:
        meta = mcp_tool.metadata or {}
        if meta.get("readOnlyHint") is not True and meta.get("destructiveHint") is True:
            return True
    return False


async def _invoke_mcp_tool(mcp_tool: BaseTool, kwargs: dict[str, Any], timeout: float) -> str:
    result = await asyncio.wait_for(mcp_tool.ainvoke(kwargs), timeout=timeout)
    return _format_mcp_result(result)


def _wrap_mcp_tool(
    mcp_tool: BaseTool,
    spec: MCPServerSpec,
    *,
    tool_timeout: float = DEFAULT_TOOL_TIMEOUT_S,
) -> registry.RegisteredTool:
    """Wrap an async ``langchain-mcp-adapters`` tool for Jarvis's sync runtime."""
    exposed_name = f"{spec.tool_prefix}{mcp_tool.name}"
    destructive = _needs_confirmation(mcp_tool, spec, exposed_name)
    description = (
        mcp_tool.description or ""
    ).strip() or f"MCP tool {exposed_name} ({spec.namespace})"

    def _run_sync(**kwargs: Any) -> str:
        if destructive:
            from gateway.factory import get_confirmation

            args_preview = json.dumps(kwargs, ensure_ascii=False, default=str) if kwargs else "{}"
            detail = f"Run {spec.namespace} tool `{exposed_name}`\nArguments: {args_preview}"

            async def _do_call() -> str:
                return await _invoke_mcp_tool(mcp_tool, kwargs, tool_timeout)

            try:
                return get_confirmation().request_confirmation_sync(
                    description=detail,
                    action_fn=_do_call,
                    result_ok_text=f"Executed `{exposed_name}`.",
                    result_cancel_text=f"Cancelled `{exposed_name}`.",
                )
            except Exception as e:
                return f"Error requesting confirmation for {exposed_name}: {e}"

        return asyncio.run(_invoke_mcp_tool(mcp_tool, kwargs, tool_timeout))

    wrapped = StructuredTool(
        name=exposed_name,
        description=description,
        args_schema=mcp_tool.args_schema,
        func=_run_sync,
        metadata=mcp_tool.metadata,
    )
    return registry.RegisteredTool(
        tool=wrapped,
        namespace=spec.namespace,
        destructive=destructive,
        scopes=spec.scopes,
        owner_only=spec.owner_only,
    )


class MCPManager:
    """Loads MCP server configs and registers dynamic skill loaders with ``tools.registry``."""

    def __init__(
        self,
        config_path: Path | str = DEFAULT_CONFIG_PATH,
        *,
        client_factory=MultiServerMCPClient,
        boot_timeout: float = DEFAULT_BOOT_TIMEOUT_S,
        connect_timeout: float = DEFAULT_CONNECT_TIMEOUT_S,
        tool_timeout: float = DEFAULT_TOOL_TIMEOUT_S,
    ) -> None:
        self.config_path = Path(config_path)
        self._client_factory = client_factory
        self.boot_timeout = boot_timeout
        self.connect_timeout = connect_timeout
        self.tool_timeout = tool_timeout
        self._specs: dict[str, MCPServerSpec] = {}
        self._booting = False

    def configured_namespaces(self) -> set[str]:
        return set(self._specs.keys())

    def is_mcp_namespace(self, namespace: str) -> bool:
        return namespace in self._specs

    async def _load_entries(
        self, spec: MCPServerSpec, timeout: float
    ) -> list[registry.RegisteredTool]:
        client = self._client_factory({spec.namespace: spec.to_connection()})
        raw_tools = await asyncio.wait_for(
            client.get_tools(server_name=spec.namespace), timeout=timeout
        )
        return [_wrap_mcp_tool(t, spec, tool_timeout=self.tool_timeout) for t in raw_tools]

    def register_configured_skills(
        self, environ: dict[str, str] | os._Environ[str] | None = None
    ) -> list[str]:
        """Load ``servers.yaml`` and register every configured server as a dynamic skill."""
        self._specs = load_server_specs(self.config_path, environ=environ)
        for ns, spec in self._specs.items():

            def _loader(s: MCPServerSpec = spec) -> list[registry.RegisteredTool]:
                timeout = self.boot_timeout if self._booting else self.connect_timeout
                return asyncio.run(self._load_entries(s, timeout))

            registry.register_dynamic_skill(
                ns,
                spec.description,
                spec.instructions,
                loader=_loader,
                refresh_ttl_s=spec.refresh_ttl_s,
                retry_backoff_s=spec.retry_backoff_s,
                owner_only=spec.owner_only,
            )
        return sorted(self._specs.keys())

    def ensure_loaded(self, namespace: str, *, force: bool = False) -> bool:
        """Delegate loading and TTL refresh to ``tools.registry.ensure_loaded``."""
        if namespace not in self._specs:
            return False
        return registry.ensure_loaded(namespace, force=force)

    async def astartup(
        self, environ: dict[str, str] | os._Environ[str] | None = None
    ) -> dict[str, bool]:
        """Boot hook: register dynamic skills and attempt a fast initial tool load."""
        namespaces = self.register_configured_skills(environ=environ)
        results: dict[str, bool] = {}
        self._booting = True
        try:
            for ns in namespaces:
                results[ns] = await asyncio.to_thread(registry.ensure_loaded, ns, force=True)
        finally:
            self._booting = False
        return results


_DEFAULT_MANAGER = MCPManager()


def default_manager() -> MCPManager:
    return _DEFAULT_MANAGER


def is_mcp_namespace(namespace: str) -> bool:
    return _DEFAULT_MANAGER.is_mcp_namespace(namespace)


def ensure_loaded(namespace: str, *, force: bool = False) -> bool:
    return _DEFAULT_MANAGER.ensure_loaded(namespace, force=force)


async def astartup() -> dict[str, bool]:
    return await _DEFAULT_MANAGER.astartup()
