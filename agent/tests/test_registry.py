"""The tool registry's rules: which tools bind for a scope and active skills,
how sub-skills are discovered, and SKILL.md parsing. The real tool surface
itself is pinned by the golden files (test_tool_surface.py)."""

import pytest
from langchain_core.tools import tool

import agent  # noqa: F401  (importing the agent registers every tool)
from tools import registry


def make_tool(name):
    @tool(name)
    def t(x: str) -> str:
        """A fake tool."""
        return x

    return t


@pytest.fixture
def fake_registry(monkeypatch):
    """An empty private registry, and SKILL.md metadata from a dict; returns the dict."""
    monkeypatch.setattr(registry, "_REGISTRY", {})
    monkeypatch.setattr(registry, "_DYNAMIC_SKILL_META", {})
    monkeypatch.setattr(registry, "_DYNAMIC_LOADERS", {})
    meta = {}
    monkeypatch.setattr(
        registry,
        "_skill_meta",
        lambda ns: registry._DYNAMIC_SKILL_META.get(ns) or meta.get(ns, ("", "")),
    )
    reg = registry.tool_register
    reg(namespace="core")(make_tool("core_tool"))
    reg(namespace="core", scopes=("heartbeat",))(make_tool("tick_only"))
    reg(namespace="travel")(make_tool("trip_tool"))
    reg(namespace="media/radarr", destructive=True)(make_tool("radarr_tool"))
    reg(namespace="media/sonarr")(make_tool("sonarr_tool"))
    meta.update(
        {
            "travel": ("Trips.", "Travel rules."),
            "media": ("Media index.", ""),
            "media/radarr": ("Movies.", "Radarr rules."),
            "media/sonarr": ("Series.", ""),
        }
    )
    return meta


def names(tools):
    return sorted(t.name for t in tools)


# --- registration ---------------------------------------------------------------


def test_reregistering_with_same_metadata_is_idempotent(fake_registry):
    t = registry._REGISTRY["trip_tool"].tool
    assert registry.tool_register(namespace="travel")(t) is t


def test_reregistering_with_different_metadata_fails(fake_registry):
    t = registry._REGISTRY["trip_tool"].tool
    with pytest.raises(ValueError, match="different metadata"):
        registry.tool_register(namespace="travel", destructive=True)(t)


def test_register_must_wrap_a_tool(fake_registry):
    with pytest.raises(TypeError, match="ABOVE @tool"):
        registry.tool_register(namespace="travel")(lambda x: x)


# --- binding --------------------------------------------------------------------


def test_core_always_bound_skills_only_when_active(fake_registry):
    assert names(registry.get_tools("user", set())) == ["core_tool"]
    assert names(registry.get_tools("user", {"travel"})) == ["core_tool", "trip_tool"]


def test_scoped_tool_binds_only_in_its_scope(fake_registry):
    assert "tick_only" not in names(registry.get_tools("user", set()))
    assert "tick_only" in names(registry.get_tools("heartbeat", set()))


def test_activating_a_parent_binds_none_of_its_children(fake_registry):
    assert names(registry.get_tools("user", {"media"})) == ["core_tool"]
    assert names(registry.get_tools("user", {"media/radarr"})) == ["core_tool", "radarr_tool"]


def test_find_honors_activation_and_scope(fake_registry):
    assert registry.find("trip_tool", "user", set()) is None
    assert registry.find("trip_tool", "user", {"travel"}).name == "trip_tool"
    assert registry.find("tick_only", "user", set()) is None
    assert registry.find("nope", "user", {"travel"}) is None
    assert registry.namespace_of("trip_tool") == "travel", "named even when inactive"


def test_destructive_flag(fake_registry):
    assert registry.is_destructive("radarr_tool")
    assert not registry.is_destructive("trip_tool")
    assert not registry.is_destructive("nope")


def test_skill_namespaces_include_derived_parents(fake_registry):
    assert registry.skill_namespaces() == {"travel", "media", "media/radarr", "media/sonarr"}


# --- the prompt's skill block ---------------------------------------------------


def test_children_hidden_until_the_parent_is_active(fake_registry):
    idle = registry.compact_skill_list("user", set())
    assert "- media: Media index." in idle and "media/radarr" not in idle
    assert "Currently active in this conversation: none" in idle
    opened = registry.compact_skill_list("user", {"media"})
    assert "  - media/radarr: Movies." in opened and "  - media/sonarr: Series." in opened


def test_rules_only_for_active_skills(fake_registry):
    assert "Travel rules." not in registry.compact_skill_list("user", set())
    block = registry.compact_skill_list("user", {"travel"})
    assert "## travel — rules\nTravel rules." in block
    assert "Currently active in this conversation: travel" in block


def test_active_child_keeps_its_rules_without_its_parent(fake_registry):
    block = registry.compact_skill_list("user", {"media/radarr"})
    assert "## media/radarr — rules\nRadarr rules." in block
    assert "  - media/radarr" not in block, "still not listed under an inactive parent"


def test_missing_description_is_marked(fake_registry):
    fake_registry.pop("travel")
    assert "- travel: (no description)" in registry.compact_skill_list("user", set())


# --- SKILL.md frontmatter -------------------------------------------------------


@pytest.mark.parametrize(
    "text, meta, body",
    [
        (
            "---\nname: x\ndescription: Does X.\n---\nRule one.\n",
            {"name": "x", "description": "Does X."},
            "Rule one.",
        ),
        ("---\ndescription: Only a header.\n---\n", {"description": "Only a header."}, ""),
        ("No frontmatter at all.\n", {}, "No frontmatter at all."),
        ("---\ndescription: never closed\nbody\n", {}, "---\ndescription: never closed\nbody"),
        ("---\n: : bad yaml [\n---\nBody.\n", {}, "Body."),
        ("---\n- a list\n---\nBody.\n", {}, "Body."),
    ],
)
def test_parse_frontmatter(text, meta, body):
    assert registry._parse_frontmatter(text) == (meta, body)


# --- the real repo --------------------------------------------------------------


@pytest.mark.parametrize("ns", sorted(registry.skill_namespaces()))
def test_every_skill_has_a_description(ns):
    desc, _ = registry._skill_meta(ns)
    assert desc, f"tools/{ns}/SKILL.md is missing or has no description"


def test_every_tool_has_a_docstring():
    bare = [n for n, e in registry._REGISTRY.items() if not (e.tool.description or "").strip()]
    assert bare == []


# --- dynamic skills -------------------------------------------------------------


def test_dynamic_skill_visible_without_tools(fake_registry):
    registry.register_dynamic_skill(
        "home_assistant", "Smart home control.", "Check state before toggling."
    )
    assert "home_assistant" in registry.skill_namespaces()
    idle = registry.compact_skill_list("user", set())
    assert "- home_assistant: Smart home control." in idle
    assert "Check state before toggling." not in idle
    assert "- Smart home control." in registry.capability_lines()
    active = registry.compact_skill_list("user", {"home_assistant"})
    assert "## home_assistant — rules\nCheck state before toggling." in active


def test_replace_namespace_tools_swaps_atomically(fake_registry):
    t1 = registry.RegisteredTool(make_tool("ha_a"), "home_assistant", False, ("user",))
    t2 = registry.RegisteredTool(make_tool("ha_b"), "home_assistant", True, ("user",))
    registry.replace_namespace_tools("home_assistant", [t1, t2])
    assert names(registry.get_tools("user", {"home_assistant"})) == ["core_tool", "ha_a", "ha_b"]
    assert registry.has_namespace_tools("home_assistant")

    t3 = registry.RegisteredTool(make_tool("ha_c"), "home_assistant", False, ("user",))
    registry.replace_namespace_tools("home_assistant", [t3])
    assert names(registry.get_tools("user", {"home_assistant"})) == ["core_tool", "ha_c"]
    assert registry.namespace_of("ha_a") is None

    with pytest.raises(ValueError, match="expected 'home_assistant'"):
        registry.replace_namespace_tools(
            "home_assistant",
            [registry.RegisteredTool(make_tool("wrong"), "other", False)],
        )


def test_ensure_loaded_static_skill_always_true(fake_registry):
    assert not registry.is_dynamic_skill("travel")
    assert registry.ensure_loaded("travel") is True


def test_ensure_loaded_lazy_caches_within_ttl_and_refreshes_on_expiry(fake_registry, monkeypatch):
    now = [1000.0]
    monkeypatch.setattr(registry.time, "monotonic", lambda: now[0])

    batches = [
        [registry.RegisteredTool(make_tool("ha_a"), "home_assistant", False, ("user",))],
        [registry.RegisteredTool(make_tool("ha_b"), "home_assistant", False, ("user",))],
    ]
    calls = 0

    def loader():
        nonlocal calls
        calls += 1
        return batches[calls - 1]

    registry.register_dynamic_skill(
        "home_assistant",
        "Smart home.",
        loader=loader,
        refresh_ttl_s=60.0,
        retry_backoff_s=10.0,
    )
    assert registry.is_dynamic_skill("home_assistant")
    assert calls == 0

    # First ensure_loaded triggers lazy load
    assert registry.ensure_loaded("home_assistant") is True
    assert calls == 1
    assert names(registry.get_tools("user", {"home_assistant"})) == ["core_tool", "ha_a"]

    # Within TTL: cached hit, loader not called again
    now[0] += 30.0
    assert registry.ensure_loaded("home_assistant") is True
    assert calls == 1

    # Past TTL: re-fetches and atomically swaps tools (removes stale ha_a, adds ha_b)
    now[0] += 31.0
    assert registry.ensure_loaded("home_assistant") is True
    assert calls == 2
    assert names(registry.get_tools("user", {"home_assistant"})) == ["core_tool", "ha_b"]
    assert registry.namespace_of("ha_a") is None


def test_ensure_loaded_stale_while_error_and_retry_backoff(fake_registry, monkeypatch):
    now = [1000.0]
    monkeypatch.setattr(registry.time, "monotonic", lambda: now[0])

    should_fail = [False]
    calls = 0

    def loader():
        nonlocal calls
        calls += 1
        if should_fail[0]:
            raise ConnectionError("HA down")
        return [registry.RegisteredTool(make_tool("ha_a"), "home_assistant", False, ("user",))]

    registry.register_dynamic_skill(
        "home_assistant",
        "Smart home.",
        loader=loader,
        refresh_ttl_s=60.0,
        retry_backoff_s=15.0,
    )
    assert registry.ensure_loaded("home_assistant") is True
    assert calls == 1

    # Expire TTL and fail refresh: keeps existing cached tools and returns True
    now[0] += 61.0
    should_fail[0] = True
    assert registry.ensure_loaded("home_assistant") is True
    assert calls == 2
    assert names(registry.get_tools("user", {"home_assistant"})) == ["core_tool", "ha_a"]

    # Within retry_backoff_s: does not re-invoke loader
    now[0] += 5.0
    assert registry.ensure_loaded("home_assistant") is True
    assert calls == 2

    # Past retry_backoff_s and server back up: refreshes cleanly
    now[0] += 11.0
    should_fail[0] = False
    assert registry.ensure_loaded("home_assistant") is True
    assert calls == 3


def test_ensure_loaded_initial_failure_and_recovery(fake_registry, monkeypatch):
    now = [1000.0]
    monkeypatch.setattr(registry.time, "monotonic", lambda: now[0])

    should_fail = [True]
    calls = 0

    def loader():
        nonlocal calls
        calls += 1
        if should_fail[0]:
            raise ConnectionError("offline")
        return [registry.RegisteredTool(make_tool("ha_a"), "home_assistant", False, ("user",))]

    registry.register_dynamic_skill(
        "home_assistant",
        "Smart home.",
        loader=loader,
        refresh_ttl_s=60.0,
        retry_backoff_s=20.0,
    )

    # Initial load fails -> False
    assert registry.ensure_loaded("home_assistant") is False
    assert calls == 1
    assert not registry.has_namespace_tools("home_assistant")

    # Within backoff -> skips loader, still False
    now[0] += 5.0
    should_fail[0] = False
    assert registry.ensure_loaded("home_assistant") is False
    assert calls == 1

    # force=True bypasses backoff and recovers immediately
    assert registry.ensure_loaded("home_assistant", force=True) is True
    assert calls == 2
    assert registry.has_namespace_tools("home_assistant")


def test_register_dynamic_skill_rejects_static_namespace(fake_registry):
    with pytest.raises(ValueError, match="collides with static skill namespace"):
        registry.register_dynamic_skill("travel", "Shadowing static travel.")
    # Tool-less static parent namespaces (like media) are also protected
    with pytest.raises(ValueError, match="collides with static skill namespace"):
        registry.register_dynamic_skill("media", "Shadowing static parent media.")


def test_ensure_loaded_caches_empty_tool_list_within_ttl(fake_registry, monkeypatch):
    now = [1000.0]
    monkeypatch.setattr(registry.time, "monotonic", lambda: now[0])
    calls = 0

    def loader():
        nonlocal calls
        calls += 1
        return []

    registry.register_dynamic_skill("empty_mcp", "Empty server.", loader=loader, refresh_ttl_s=60.0)
    assert registry.ensure_loaded("empty_mcp") is True
    assert calls == 1
    now[0] += 30.0
    assert registry.ensure_loaded("empty_mcp") is True
    assert calls == 1


def test_replace_namespace_tools_rejects_cross_namespace_collision(fake_registry):
    ha_good = registry.RegisteredTool(make_tool("ha__ok"), "home_assistant", False, ("user",))
    registry.replace_namespace_tools("home_assistant", [ha_good])

    colliding = [
        registry.RegisteredTool(make_tool("ha__new"), "home_assistant", False, ("user",)),
        registry.RegisteredTool(make_tool("trip_tool"), "home_assistant", False, ("user",)),
    ]
    with pytest.raises(ValueError, match="collides with existing tool in 'travel'"):
        registry.replace_namespace_tools("home_assistant", colliding)

    # Atomic rejection: neither existing HA tools nor static travel tools were mutated
    assert names(registry.get_tools("user", {"home_assistant"})) == ["core_tool", "ha__ok"]
    assert registry.namespace_of("ha__new") is None
    assert registry.namespace_of("trip_tool") == "travel"


def test_ensure_loaded_handles_collision_error_and_preserves_existing_tools(
    fake_registry, monkeypatch
):
    now = [1000.0]
    monkeypatch.setattr(registry.time, "monotonic", lambda: now[0])

    batches = [
        [registry.RegisteredTool(make_tool("ha__ok"), "home_assistant", False, ("user",))],
        [registry.RegisteredTool(make_tool("trip_tool"), "home_assistant", False, ("user",))],
    ]
    idx = [0]

    def loader():
        batch = batches[idx[0]]
        idx[0] += 1
        return batch

    registry.register_dynamic_skill(
        "home_assistant", "Smart home.", loader=loader, refresh_ttl_s=60.0
    )
    assert registry.ensure_loaded("home_assistant") is True
    assert names(registry.get_tools("user", {"home_assistant"})) == ["core_tool", "ha__ok"]

    # After TTL expiry, loader returns a colliding tool name; ensure_loaded catches it
    # and preserves previously cached tools (stale-while-error)
    now[0] += 61.0
    assert registry.ensure_loaded("home_assistant") is True
    assert names(registry.get_tools("user", {"home_assistant"})) == ["core_tool", "ha__ok"]
    assert registry.namespace_of("trip_tool") == "travel"
