"""Principal registry, YAML validation, fallback owner, and Telegram group ceiling."""

import pytest

import principals


def test_absent_file_uses_fallback_owner_only(tmp_path):
    reg = principals.PrincipalRegistry.from_file(str(tmp_path / "missing.yaml"))
    assert not reg.configured
    assert reg.resolve("telegram", sender_id="123") is None

    reg.register_fallback_owner("telegram", "123")
    reg.register_fallback_owner("jarvis-app", "*")

    owner = reg.resolve("telegram", sender_id="123", chat_id="123")
    assert owner is not None and owner.is_owner and owner.thread_id == "owner"
    assert reg.resolve("telegram", sender_id="999", chat_id="999") is None

    app_owner = reg.resolve("jarvis-app", sender_id="anything")
    assert app_owner is not None and app_owner.is_owner
    assert reg.has_entries("telegram") and reg.has_entries("jarvis-app")
    assert not reg.has_entries("other_channel")


def test_roomless_household_principals_get_distinct_threads():
    a = principals.Caller(id="family_a", tier="household", display_name="A")
    b = principals.Caller(id="family_b", tier="household", display_name="B")
    assert a.thread_id == "household:family_a"
    assert b.thread_id == "household:family_b"
    assert a.thread_id != b.thread_id


def test_yaml_group_chat_id_ceiling_overrides_owner_sender(tmp_path):
    cfg = tmp_path / "principals.yaml"
    cfg.write_text(
        """
principals:
  - id: roi
    tier: owner
    display_name: Roi
    identities:
      - { channel: telegram, sender_id: "508" }
  - id: household_kitchen
    tier: household
    display_name: Household
    room: kitchen
    idle_reset_minutes: 15
    identities:
      - { channel: telegram, chat_id: "-100999" }
""",
        encoding="utf-8",
    )
    reg = principals.PrincipalRegistry.from_file(str(cfg))
    assert reg.configured

    # Owner in DM -> owner
    dm = reg.resolve("telegram", sender_id="508", chat_id="508")
    assert dm is not None and dm.is_owner and dm.thread_id == "owner"

    # Owner speaking inside household group -> ceiling clamps to household:kitchen
    grp = reg.resolve("telegram", sender_id="508", chat_id="-100999")
    assert grp is not None and not grp.is_owner
    assert grp.id == "household_kitchen"
    assert grp.thread_id == "household:kitchen"
    assert grp.idle_reset_minutes == 15
    assert grp.label == "Household (kitchen)"

    # Unknown sender in DM -> denied
    assert reg.resolve("telegram", sender_id="777", chat_id="777") is None


@pytest.mark.parametrize(
    "bad_yaml",
    [
        "principals: []",
        "principals:\n  - id: a\n    tier: contact\n    identities: [{channel: telegram, sender_id: '1'}]",
        "principals:\n  - id: a\n    tier: owner\n    room: kitchen\n    identities: [{channel: telegram, sender_id: '1'}]",
        "principals:\n  - id: a\n    tier: household\n    idle_reset_minutes: 0\n    identities: [{channel: telegram, chat_id: '-1'}]",
        "principals:\n  - id: a\n    tier: owner\n    identities: [{channel: telegram, sender_id: '1', chat_id: '-1'}]",
        "principals:\n  - id: a\n    tier: owner\n    identities: [{channel: telegram, sender_id: '1'}]\n"
        "  - id: b\n    tier: household\n    identities: [{channel: telegram, sender_id: '1'}]",
        "principals:\n  - id: a\n    tier: household\n    initial_skills: home_assistant\n"
        "    identities: [{channel: live_ws, sender_id: 'panel'}]",
        "principals:\n  - id: a\n    tier: household\n    initial_skills: ['']\n"
        "    identities: [{channel: live_ws, sender_id: 'panel'}]",
    ],
)
def test_yaml_validation_rejects_bad_configs(tmp_path, bad_yaml):
    cfg = tmp_path / "principals.yaml"
    cfg.write_text(bad_yaml, encoding="utf-8")
    with pytest.raises(ValueError):
        principals.PrincipalRegistry.from_file(str(cfg))


def test_yaml_parses_initial_skills(tmp_path):
    cfg = tmp_path / "principals.yaml"
    cfg.write_text(
        """
principals:
  - id: panel_living
    tier: household
    display_name: Household
    room: living_room
    initial_skills: [home_assistant, weather]
    identities:
      - { channel: live_ws, sender_id: "ipad_wall" }
""",
        encoding="utf-8",
    )
    reg = principals.PrincipalRegistry.from_file(str(cfg))
    caller = reg.resolve("live_ws", sender_id="ipad_wall")
    assert caller is not None
    assert caller.initial_skills == ("home_assistant", "weather")
