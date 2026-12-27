"""Tool registry — the per-turn tool surface for the runtime layer.

Tools decorate themselves with ``@tool_register(namespace=..., destructive=...)``
so the catalog is populated at import time. ``get_tools`` / ``find`` resolve the
tool set for a turn — core tools are always bound; a skill's tools are bound
only when its namespace is in ``active_skills``. ``compact_skill_list`` renders
the available/active skill block for the system prompt. See
docs/architecture/RUNTIME.md.
"""

from __future__ import annotations

import importlib
import logging
import os
import pkgutil
import threading
import time
from collections.abc import Callable
from dataclasses import dataclass, field

import yaml
from langchain_core.tools import BaseTool

logger = logging.getLogger(__name__)

CORE_NAMESPACE = "core"


@dataclass(frozen=True)
class RegisteredTool:
    tool: BaseTool
    namespace: str
    destructive: bool
    scopes: tuple[str, ...] | None = None  # None = any scope
    owner_only: bool = False


# name -> RegisteredTool. Populated by @tool_register side-effects at import
# and by dynamic skill loaders (e.g. MCP servers) at runtime.
_REGISTRY: dict[str, RegisteredTool] = {}
_REGISTRY_LOCK = threading.Lock()

# namespace -> (description, instructions) for dynamic skills registered without
# a static tools/<namespace>/SKILL.md file.
_DYNAMIC_SKILL_META: dict[str, tuple[str, str]] = {}
# Dynamic skill namespaces restricted to owner turns (evaluated even before lazy load).
_DYNAMIC_SKILL_OWNER_ONLY: set[str] = set()


@dataclass
class _DynamicLoader:
    loader: Callable[[], list[RegisteredTool]]
    refresh_ttl_s: float
    retry_backoff_s: float
    loaded_at: float | None = None
    failed_at: float | None = None
    lock: threading.Lock = field(default_factory=threading.Lock)


# namespace -> _DynamicLoader for dynamic skills that fetch tools on demand.
_DYNAMIC_LOADERS: dict[str, _DynamicLoader] = {}


def register_dynamic_skill(
    namespace: str,
    description: str,
    instructions: str = "",
    *,
    loader: Callable[[], list[RegisteredTool]] | None = None,
    refresh_ttl_s: float = 3600.0,
    retry_backoff_s: float = 60.0,
    owner_only: bool = False,
) -> None:
    """Register metadata (and optional lazy loader) for a dynamic skill namespace.

    Makes the namespace visible in ``skill_namespaces()``, ``compact_skill_list()``,
    and ``capability_lines()`` even before its tools are fetched. When ``loader``
    is provided, ``ensure_loaded(namespace)`` handles lazy loading, TTL refresh,
    stale-while-error fallback, and retry backoff.
    """
    if not namespace or namespace == CORE_NAMESPACE:
        raise ValueError(f"Invalid dynamic skill namespace: {namespace!r}")
    if namespace in skill_namespaces() and namespace not in _DYNAMIC_SKILL_META:
        raise ValueError(
            f"Cannot register dynamic skill {namespace!r}: collides with static skill namespace"
        )
    _DYNAMIC_SKILL_META[namespace] = (description.strip(), instructions.strip())
    if owner_only:
        _DYNAMIC_SKILL_OWNER_ONLY.add(namespace)
    else:
        _DYNAMIC_SKILL_OWNER_ONLY.discard(namespace)
    if loader is not None:
        _DYNAMIC_LOADERS[namespace] = _DynamicLoader(
            loader=loader,
            refresh_ttl_s=refresh_ttl_s,
            retry_backoff_s=retry_backoff_s,
        )
    else:
        _DYNAMIC_LOADERS.pop(namespace, None)


def is_dynamic_skill(namespace: str) -> bool:
    """Whether ``namespace`` was registered via ``register_dynamic_skill``."""
    return namespace in _DYNAMIC_SKILL_META


def _cached_load_status(entry: _DynamicLoader, namespace: str, now: float) -> bool | None:
    """Return cached readiness if fresh or within failure backoff, else None."""
    if entry.loaded_at is not None and (
        entry.refresh_ttl_s <= 0 or (now - entry.loaded_at) < entry.refresh_ttl_s
    ):
        return True
    if (
        entry.failed_at is not None
        and entry.retry_backoff_s > 0
        and (now - entry.failed_at) < entry.retry_backoff_s
    ):
        return has_namespace_tools(namespace)
    return None


def ensure_loaded(namespace: str, *, force: bool = False) -> bool:
    """Ensure ``namespace``'s tools are loaded and fresh.

    Static skills (no dynamic loader) always return True. Dynamic skills with a
    loader run it lazily on first use, re-run after ``refresh_ttl_s``, keep any
    previously cached tools on refresh error (stale-while-error), and honor
    ``retry_backoff_s`` so a down server is not hammered on every turn.
    """
    entry = _DYNAMIC_LOADERS.get(namespace)
    if entry is None:
        return True
    if not force:
        cached = _cached_load_status(entry, namespace, time.monotonic())
        if cached is not None:
            return cached
    with entry.lock:
        if not force:
            cached = _cached_load_status(entry, namespace, time.monotonic())
            if cached is not None:
                return cached
        try:
            entries = entry.loader()
            replace_namespace_tools(namespace, entries)
        except Exception as exc:
            logger.warning(
                "Dynamic skill %r load failed (%s: %s)", namespace, type(exc).__name__, exc
            )
            entry.failed_at = time.monotonic()
            return has_namespace_tools(namespace)
        entry.loaded_at = time.monotonic()
        entry.failed_at = None
        logger.info("Dynamic skill %r loaded %d tools", namespace, len(entries))
        return True


def replace_namespace_tools(namespace: str, entries: list[RegisteredTool]) -> None:
    """Replace every registered tool under ``namespace`` with ``entries``."""
    with _REGISTRY_LOCK:
        new_by_name: dict[str, RegisteredTool] = {}
        for entry in entries:
            if entry.namespace != namespace:
                raise ValueError(
                    f"Tool {entry.tool.name!r} has namespace {entry.namespace!r}, expected {namespace!r}"
                )
            existing = _REGISTRY.get(entry.tool.name)
            if existing is not None and existing.namespace != namespace:
                raise ValueError(
                    f"Tool {entry.tool.name!r} in {namespace!r} collides with existing tool in "
                    f"{existing.namespace!r}"
                )
            new_by_name[entry.tool.name] = entry
        stale = [
            name
            for name, entry in list(_REGISTRY.items())
            if entry.namespace == namespace and name not in new_by_name
        ]
        _REGISTRY.update(new_by_name)
        for name in stale:
            _REGISTRY.pop(name, None)


def has_namespace_tools(namespace: str) -> bool:
    """Whether at least one tool is currently registered under ``namespace``."""
    return any(e.namespace == namespace for e in list(_REGISTRY.values()))


def tool_register(
    namespace: str,
    destructive: bool = False,
    scopes: tuple[str, ...] | None = None,
    owner_only: bool = False,
):
    """Record a ``@tool``-decorated BaseTool in the registry.

    Apply *above* ``@tool`` so this receives the constructed BaseTool and
    returns it unchanged — the tool is usable normally; registering only
    records its namespace/destructive metadata.

    ``destructive`` is metadata only: confirmation is still the inline
    ``get_confirmation()`` call inside each tool body. Registering does not wrap
    or alter the tool's behavior.

    ``scopes`` restricts which turn scopes may bind the tool: ``None`` (the
    default) means any scope; ``("heartbeat",)`` binds the tool only on
    heartbeat turns. ``owner_only`` hides and blocks the tool on non-owner
    caller turns. Namespace activation still applies on top.
    """

    def _wrap(t: BaseTool) -> BaseTool:
        if not isinstance(t, BaseTool):
            raise TypeError(
                f"@tool_register must wrap a @tool (BaseTool); got {type(t)!r}. "
                "Place @tool_register ABOVE @tool."
            )
        existing = _REGISTRY.get(t.name)
        if existing is not None:
            # Module re-import (idempotent). Guard against conflicting metadata.
            if (existing.namespace, existing.destructive, existing.scopes, existing.owner_only) != (
                namespace,
                destructive,
                scopes,
                owner_only,
            ):
                raise ValueError(
                    f"Tool {t.name!r} re-registered with different metadata: "
                    f"{(existing.namespace, existing.destructive, existing.scopes, existing.owner_only)} != "
                    f"{(namespace, destructive, scopes, owner_only)}"
                )
            return t
        _REGISTRY[t.name] = RegisteredTool(t, namespace, destructive, scopes, owner_only)
        return t

    return _wrap


def _parent_of(ns: str) -> str | None:
    """The parent namespace of a sub-skill (``media/radarr`` → ``media``), or
    None for a top-level namespace."""
    return ns.split("/", 1)[0] if "/" in ns else None


def _is_non_owner(caller_tier: str | None) -> bool:
    return caller_tier is not None and caller_tier != "owner"


def _visible(
    entry: RegisteredTool,
    scope: str | None,
    active_skills: set[str] | None,
    caller_tier: str | None = None,
) -> bool:
    """Core tools are always bound; a skill tool is bound only when its
    namespace is in active_skills. ``scopes`` restricts by turn scope and
    ``owner_only`` hides/blocks the tool for non-owner callers."""
    if entry.scopes is not None and scope not in entry.scopes:
        return False
    if (entry.owner_only or entry.namespace in _DYNAMIC_SKILL_OWNER_ONLY) and _is_non_owner(
        caller_tier
    ):
        return False
    if entry.namespace == CORE_NAMESPACE:
        return True
    return entry.namespace in (active_skills or set())


def get_tools(
    scope: str | None = None,
    active_skills: set[str] | None = None,
    *,
    caller_tier: str | None = None,
) -> list[BaseTool]:
    """Tools to bind for this turn: all core tools plus the tools of every
    currently-active skill, filtered by ``scopes`` and ``owner_only``."""
    return [
        e.tool for e in list(_REGISTRY.values()) if _visible(e, scope, active_skills, caller_tier)
    ]


def find(
    name: str,
    scope: str | None = None,
    active_skills: set[str] | None = None,
    *,
    caller_tier: str | None = None,
) -> BaseTool | None:
    """Resolve a tool call by name, honoring activation, scope, and caller tier.
    Returns None if the tool's skill is not active or disallowed."""
    e = _REGISTRY.get(name)
    if e is None or not _visible(e, scope, active_skills, caller_tier):
        return None
    return e.tool


def namespace_of(name: str) -> str | None:
    """The namespace a tool is registered under, regardless of activation
    (so an 'activate the skill first' message can name the right skill)."""
    e = _REGISTRY.get(name)
    return e.namespace if e else None


def is_destructive(name: str) -> bool:
    """Whether a tool was registered with destructive=True.

    Read-only accessor for telemetry (tools/core/telemetry.py) so that layer
    does not reach into the private `_REGISTRY` to inspect the flag. Returns
    False for unknown tools — a record for a non-existent tool should not
    falsely report destructiveness."""
    e = _REGISTRY.get(name)
    return bool(e.destructive) if e else False


def _parse_frontmatter(text: str) -> tuple[dict, str]:
    """Split a `---`-delimited YAML frontmatter header from the body.

    Returns (metadata_dict, body). Any malformed header degrades to
    ({}, text) — a bad SKILL.md must never crash a turn.
    """
    if not text.startswith("---"):
        return {}, text.strip()
    parts = text.split("\n", 1)
    if len(parts) < 2:
        return {}, ""
    rest = parts[1]
    end = rest.find("\n---")
    if end == -1:
        return {}, text.strip()
    fm_block = rest[:end]
    body = rest[end + 4 :].lstrip("\n").strip()
    try:
        meta = yaml.safe_load(fm_block) or {}
        if not isinstance(meta, dict):
            meta = {}
    except yaml.YAMLError:
        meta = {}
    return meta, body


def _skill_meta(namespace: str) -> tuple[str, str]:
    """(description, instructions) for a skill. Checks dynamic skills first,
    then reads fresh from tools/<namespace>/SKILL.md each call (per-turn,
    hot-reloadable). Missing/unreadable file → ("", "")."""
    if namespace in _DYNAMIC_SKILL_META:
        return _DYNAMIC_SKILL_META[namespace]
    path = os.path.join(os.path.dirname(__file__), namespace, "SKILL.md")
    try:
        with open(path, encoding="utf-8") as f:
            raw = f.read()
    except OSError:
        return "", ""
    meta, body = _parse_frontmatter(raw)
    return str(meta.get("description", "")).strip(), body


def compact_skill_list(
    scope: str | None = None,
    active_skills: set[str] | None = None,
    *,
    caller_tier: str | None = None,
) -> str:
    """The prompt skill block, sourced from each skill's SKILL.md:

    - one ``- <ns>: <description>`` line per top-level skill (always);
    - sub-skills are listed indented under their parent **only when that
      parent is active** (two-step discovery — children are hidden until
      the parent is activated);
    - the currently-active line;
    - for each *active* skill (top-level or sub-skill) that ships an
      instructions body, that body appended under a ``## <ns> — rules``
      heading (inactive skills cost only their one-liner).
    """
    active = sorted(active_skills) if active_skills else []
    all_ns = sorted(skill_namespaces(scope=scope, caller_tier=caller_tier))
    top = [n for n in all_ns if "/" not in n]
    children: dict[str, list[str]] = {}
    for n in all_ns:
        p = _parent_of(n)
        if p:
            children.setdefault(p, []).append(n)

    lines = []
    rule_blocks = []
    for ns in top:
        desc, instructions = _skill_meta(ns)
        lines.append(f"- {ns}: {desc or '(no description)'}")
        if instructions and ns in active:
            rule_blocks.append(f"## {ns} — rules\n{instructions}")
        if ns in children and ns in active:
            for child in children[ns]:
                cdesc, _ = _skill_meta(child)
                lines.append(f"  - {child}: {cdesc or '(no description)'}")
    # Rule bodies for active sub-skills render whenever the sub-skill itself
    # is active, even if its parent is not — guardrails stay attached to the
    # bound tools.
    for ns in all_ns:
        if "/" not in ns:
            continue
        if ns in active:
            _, cinstr = _skill_meta(ns)
            if cinstr:
                rule_blocks.append(f"## {ns} — rules\n{cinstr}")

    block = (
        "## Available skills (call activate_skill to load tools for this conversation):\n"
        + "\n".join(lines)
        + f"\n\n## Currently active in this conversation: {', '.join(active) if active else 'none'}"
    )
    if rule_blocks:
        block += "\n\n" + "\n\n".join(rule_blocks)
    return block


def capability_lines() -> list[str]:
    """One plain-language line per top-level skill: its SKILL.md description, without the
    namespace. For a prompt that must know what Jarvis can do but binds none of its tools
    (Live voice), so it has no tool or skill names to imitate."""
    lines = []
    for ns in sorted(skill_namespaces()):
        if "/" in ns:
            continue
        desc, _ = _skill_meta(ns)
        if desc:
            lines.append(f"- {desc}")
    return lines


def import_all() -> None:
    """Import every ``tools.*`` module so ``@tool_register`` side-effects run.

    Idempotent: Python caches modules, so re-import does not re-run decorators.
    """
    import tools as _tools_pkg

    for mod in pkgutil.iter_modules(_tools_pkg.__path__, "tools."):
        if mod.name == "tools.registry":
            continue
        importlib.import_module(mod.name)


def registered_counts() -> tuple[int, int, int]:
    """(core tool count, skill tool count, distinct skill-namespace count)."""
    entries = list(_REGISTRY.values())
    core = sum(1 for e in entries if e.namespace == CORE_NAMESPACE)
    skill = sum(1 for e in entries if e.namespace != CORE_NAMESPACE)
    namespaces = {e.namespace for e in entries if e.namespace != CORE_NAMESPACE} | set(
        _DYNAMIC_SKILL_META.keys()
    )
    return core, skill, len(namespaces)


def skill_namespaces(*, scope: str | None = None, caller_tier: str | None = None) -> set[str]:
    """All activatable skill namespaces visible to ``(scope, caller_tier)``:
    every static non-core namespace with at least one visible tool, every
    visible dynamic skill namespace, plus every derived parent."""
    non_owner = _is_non_owner(caller_tier)
    leaves = {
        e.namespace
        for e in list(_REGISTRY.values())
        if e.namespace != CORE_NAMESPACE
        and (scope is None or e.scopes is None or scope in e.scopes)
        and not (e.owner_only and non_owner)
    }
    dyn = {ns for ns in _DYNAMIC_SKILL_META if not (non_owner and ns in _DYNAMIC_SKILL_OWNER_ONLY)}
    leaves |= dyn
    parents = {p for ns in leaves if (p := _parent_of(ns))}
    return leaves | parents
