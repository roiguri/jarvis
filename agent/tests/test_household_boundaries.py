"""Household Mode boundaries: slash commands, owner_only tools/skills, memory writes, triggers, confirmations."""

import asyncio
import os
from datetime import UTC, datetime, timedelta

from langchain_core.messages import AIMessage

import agent
import config
import principals
import turn_context
from episodes import today as episodes_today
from gateway import factory as gw_factory
from gateway import outbox as outbox_mod
from gateway.base import InboundMessage
from gateway.commands import try_handle_command
from gateway.confirmation.base import ConfirmationOutcome, ConfirmationUI
from gateway.confirmation.store import InMemoryConfirmationStore
from gateway.outbox import SendOutcome
from tests.fakes import FakeLLM, tool_call
from tools import registry
from tools.core.activate_skill import activate_skill
from tools.core.memory import delete_memory, write_memory
from tools.core.scheduling import manage_trigger
from triggers import runner as trigger_runner
from triggers import store as trigger_store

KITCHEN = principals.Caller(
    id="household_kitchen",
    tier="household",
    display_name="Household",
    room="kitchen",
)


def test_slash_commands_are_strictly_owner_only():
    owner_msg = InboundMessage(
        user_id=1,
        chat_id=1,
        thread_id="owner",
        user_text="/help@mybot",
        caller=principals.OWNER_CALLER,
    )
    assert "Available commands" in asyncio.run(try_handle_command(owner_msg))

    hh_msg = InboundMessage(
        user_id=2, chat_id=-100, thread_id="household:kitchen", user_text="/help", caller=KITCHEN
    )
    assert "owner only" in asyncio.run(try_handle_command(hh_msg)).lower()

    # Fail-closed when caller is None
    none_msg = InboundMessage(user_id=3, chat_id=3, thread_id="owner", user_text="/help")
    assert "owner only" in asyncio.run(try_handle_command(none_msg)).lower()


def test_owner_only_tools_and_skills_hidden_and_blocked_for_household(use_llm):
    # Visibility in skill_namespaces & compact_skill_list
    assert "github" in registry.skill_namespaces(scope="user", caller_tier="owner")
    assert "github" not in registry.skill_namespaces(scope="user", caller_tier="household")
    assert "- github:" not in registry.compact_skill_list("user", set(), caller_tier="household")

    # Dynamic owner_only MCP skill hidden BEFORE lazy load
    registry.register_dynamic_skill("private_mcp", "Private MCP", owner_only=True)
    try:
        assert "private_mcp" in registry.skill_namespaces(scope="user", caller_tier="owner")
        assert "private_mcp" not in registry.skill_namespaces(scope="user", caller_tier="household")
    finally:
        registry._DYNAMIC_SKILL_META.pop("private_mcp", None)
        registry._DYNAMIC_SKILL_OWNER_ONLY.discard("private_mcp")

    # Core owner_only tools hidden from household, fitness writes allowed
    hh_core = {t.name for t in registry.get_tools("user", set(), caller_tier="household")}
    for blocked in ("manage_heartbeat_task", "send_form"):
        assert blocked not in hh_core
    hh_files = {t.name for t in registry.get_tools("user", {"files"}, caller_tier="household")}
    assert "delete_file" not in hh_files
    assert "send_file" in hh_files
    hh_trakt = {
        t.name for t in registry.get_tools("user", {"media/trakt"}, caller_tier="household")
    }
    assert "trakt_authorize" not in hh_trakt
    hh_fitness = {
        t.name for t in registry.get_tools("user", {"fitness/logging"}, caller_tier="household")
    }
    assert "log_workout" in hh_fitness

    # activate_skill refuses github on household turn
    tok = turn_context.CURRENT_CALLER.set(KITCHEN)
    try:
        res = activate_skill.invoke({"namespaces": ["github"]})
        assert res["_activate"] == []
        assert "Unknown skill" in res["content"]
    finally:
        turn_context.CURRENT_CALLER.reset(tok)

    # Hallucinated call to owner_only tool in _tool_node is structurally refused
    llm = FakeLLM(
        [
            AIMessage(
                content="", tool_calls=[tool_call("manage_heartbeat_task", {"action": "list"}, 1)]
            ),
            AIMessage(content="I cannot manage heartbeat tasks from here."),
        ]
    )
    use_llm(llm)
    out = agent.ask_jarvis("list heartbeat tasks", KITCHEN.thread_id, caller=KITCHEN)
    assert out.finished
    tool_msgs = [m for m in llm.sent[1] if getattr(m, "type", None) == "tool"]
    assert any(
        "does not exist" in str(m.content) or "not available" in str(m.content) for m in tool_msgs
    )


def test_household_memory_write_boundary_and_prompt_labels(use_llm):
    import shutil

    user_path = os.path.join(config.MEMORY_DIR, "USER.md")
    hh_path = os.path.join(config.MEMORY_DIR, "HOUSEHOLD.md")
    shared_dir = os.path.join(config.MEMORY_DIR, "shared")
    old_user = open(user_path, encoding="utf-8").read() if os.path.exists(user_path) else None
    try:
        with open(user_path, "w", encoding="utf-8") as f:
            f.write("Roi likes coffee.")
        with open(hh_path, "w", encoding="utf-8") as f:
            f.write("Trash day is Tuesday.")

        tok = turn_context.CURRENT_CALLER.set(KITCHEN)
        try:
            assert "Successfully saved" in write_memory.invoke(
                {"filename": "HOUSEHOLD.md", "content": "Trash day is Wednesday."}
            )
            assert "Successfully saved" in write_memory.invoke(
                {"filename": "shared/groceries.md", "content": "- Milk"}
            )
            # Blocked personal & sneaky prefix paths
            for bad in (
                "USER.md",
                "MEMORY.md",
                "SOUL.md",
                "shared_evil.md",
                "daily/daily_2026-05-01.md",
            ):
                res = write_memory.invoke({"filename": bad, "content": "nope"})
                assert res.startswith("Error:"), f"expected refusal for {bad}, got {res}"

            # HOUSEHOLD.md is protected from deletion
            assert "protected" in delete_memory.invoke({"filename": "HOUSEHOLD.md"}).lower()
            assert delete_memory.invoke({"filename": "USER.md"}).startswith("Error:")
        finally:
            turn_context.CURRENT_CALLER.reset(tok)

        # Prompt labels USER.md/MEMORY.md read-only and HOUSEHOLD.md writable on household turns
        llm = FakeLLM([AIMessage(content="noted")])
        use_llm(llm)
        agent.ask_jarvis("trash day?", KITCHEN.thread_id, caller=KITCHEN)
        sys_prompt = llm.sent[0][0].content
        assert "--- USER.md (read-only) ---" in sys_prompt
        assert "--- HOUSEHOLD.md (writable) ---" in sys_prompt
    finally:
        if old_user is None:
            if os.path.exists(user_path):
                os.remove(user_path)
        else:
            with open(user_path, "w", encoding="utf-8") as f:
                f.write(old_user)
        if os.path.exists(hh_path):
            os.remove(hh_path)
        if os.path.isdir(shared_dir):
            shutil.rmtree(shared_dir)


def test_household_triggers_scoped_and_routed_to_origin_target(monkeypatch):
    future = (datetime.now(UTC) + timedelta(hours=1)).isoformat()
    monkeypatch.setattr("triggers.scheduler.arm", lambda t: None)
    monkeypatch.setattr("triggers.scheduler.disarm", lambda tid: None)

    # Owner creates a private reminder
    t_owner = turn_context.CURRENT_CALLER.set(principals.OWNER_CALLER)
    try:
        owner_out = manage_trigger.invoke(
            {"action": "create", "at": future, "message": "owner secret"}
        )
        assert "Reminder [" in owner_out
        owner_tid = owner_out.split("[", 1)[1].split("]", 1)[0]
    finally:
        turn_context.CURRENT_CALLER.reset(t_owner)

    # Household cannot create a Turn wake, cannot list/cancel owner trigger, CAN create Send reminder
    t_hh = turn_context.CURRENT_CALLER.set(KITCHEN)
    t_ch = turn_context.CURRENT_CHANNEL.set("telegram")
    t_rt = turn_context.CURRENT_REPLY_TARGET.set("-100999")
    try:
        wake_err = manage_trigger.invoke(
            {"action": "create", "at": future, "instruction": "do background task"}
        )
        assert "owner only" in wake_err.lower()

        assert manage_trigger.invoke({"action": "list"}) == "Nothing scheduled."
        assert (
            "cannot cancel owner"
            in manage_trigger.invoke({"action": "cancel", "trigger_id": owner_tid}).lower()
        )

        hh_out = manage_trigger.invoke({"action": "create", "at": future, "message": "check oven"})
        assert "Reminder [" in hh_out
        hh_tid = hh_out.split("[", 1)[1].split("]", 1)[0]
        assert "check oven" in manage_trigger.invoke({"action": "list"})
    finally:
        turn_context.CURRENT_CALLER.reset(t_hh)
        turn_context.CURRENT_CHANNEL.reset(t_ch)
        turn_context.CURRENT_REPLY_TARGET.reset(t_rt)

    # Firing household reminder routes to send_to_target (NOT notify_owner) and surfaces in home_today()
    sent_targets: list[tuple[str, str]] = []
    owner_notifs: list[str] = []

    class _FakeOutbox:
        async def send_to_target(self, target, text):
            sent_targets.append((target, text))
            return SendOutcome(ok=True)

        async def notify_owner(self, text, **kw):
            owner_notifs.append(text)
            return SendOutcome(ok=True)

    monkeypatch.setattr(gw_factory, "outbox_for", lambda name: _FakeOutbox())
    monkeypatch.setattr(gw_factory, "default_outbox", lambda: _FakeOutbox())

    trig = trigger_store.get(hh_tid)
    assert trig is not None and trig.tier == "household"
    assert trig.action.channel == "telegram" and trig.action.reply_target == "-100999"

    asyncio.run(trigger_runner.run(trig))
    assert sent_targets == [("-100999", "check oven")]
    assert owner_notifs == []
    assert trigger_store.get(hh_tid) is None
    assert "check oven" in episodes_today.home_today()


def test_household_confirmation_escalates_to_owner_and_blocks_non_owner_tap():
    prompts: list[tuple[str, str]] = []
    outcomes_ui: list[tuple[str, ConfirmationOutcome, str]] = []
    followups: list[dict] = []
    executed = []

    class _FakeUI(ConfirmationUI):
        async def send_prompt(self, callback_id: str, description: str) -> None:
            prompts.append((callback_id, description))

        async def apply_outcome(
            self, callback_id: str, outcome: ConfirmationOutcome, outcome_text: str
        ) -> None:
            outcomes_ui.append((callback_id, outcome, outcome_text))

    class _FakeOutbox:
        async def notify_owner(self, text, **kw):
            return SendOutcome(ok=True)

        async def send_to_target(self, target, text):
            return SendOutcome(ok=True)

    async def _on_outcome(
        system_text, thread_id, outbox, *, caller=None, reply_target=None, channel=None
    ):
        followups.append(
            {
                "text": system_text,
                "thread_id": thread_id,
                "caller": caller,
                "reply_target": reply_target,
                "channel": channel,
            }
        )

    async def _run():
        outbox_mod.bind_loop(asyncio.get_running_loop())
        store = InMemoryConfirmationStore(_FakeUI(), _FakeOutbox(), "owner", _on_outcome)

        t_caller = turn_context.CURRENT_CALLER.set(KITCHEN)
        t_thread = turn_context.CURRENT_THREAD_ID.set(KITCHEN.thread_id)
        t_chan = turn_context.CURRENT_CHANNEL.set("telegram")
        t_rt = turn_context.CURRENT_REPLY_TARGET.set("-100999")
        try:

            async def _act():
                executed.append("ran")
                return "done"

            msg = store.request_confirmation_sync("Delete item X", _act)
            assert "owner" in msg.lower()
        finally:
            turn_context.CURRENT_CALLER.reset(t_caller)
            turn_context.CURRENT_THREAD_ID.reset(t_thread)
            turn_context.CURRENT_CHANNEL.reset(t_chan)
            turn_context.CURRENT_REPLY_TARGET.reset(t_rt)

        await asyncio.sleep(0.05)
        assert len(prompts) == 1
        cid, desc = prompts[0]
        assert desc.startswith("Household (kitchen) wants to:\nDelete item X")

        # Non-owner tap is rejected WITHOUT removing the pending action or calling apply_outcome
        ok_non_owner = await store.resolve(cid, True, resolver_is_owner=False)
        assert ok_non_owner is False
        assert executed == []
        assert cid in store._pending
        assert outcomes_ui == []

        # Non-owner tap on unknown/expired callback_id must NOT trigger apply_outcome (no DM spam)
        assert await store.resolve("deadbeef", True, resolver_is_owner=False) is False
        assert outcomes_ui == []

        # Owner tap succeeds and passes household caller + origin target + channel to follow-up
        ok_owner = await store.resolve(cid, True, resolver_is_owner=True)
        assert ok_owner is True
        assert executed == ["ran"]
        assert len(followups) == 1
        assert followups[0]["thread_id"] == "household:kitchen"
        assert followups[0]["caller"] == KITCHEN
        assert followups[0]["reply_target"] == "-100999"
        assert followups[0]["channel"] == "telegram"

        # Heartbeat-originated confirmation must resolve onto "owner" (never "heartbeat")
        # and still reject non-owner resolver taps
        t_hb_thread = turn_context.CURRENT_THREAD_ID.set("heartbeat")
        t_hb_caller = turn_context.CURRENT_CALLER.set(None)
        try:

            async def _hb_act():
                executed.append("hb")
                return "cleaned"

            store.request_confirmation_sync("Delete stale note", _hb_act)
        finally:
            turn_context.CURRENT_THREAD_ID.reset(t_hb_thread)
            turn_context.CURRENT_CALLER.reset(t_hb_caller)

        await asyncio.sleep(0.05)
        hb_cid, _ = prompts[1]
        assert await store.resolve(hb_cid, True) is False  # fail-closed default
        assert hb_cid in store._pending
        assert await store.resolve(hb_cid, True, resolver_is_owner=True) is True
        assert followups[-1]["thread_id"] == "owner"

    asyncio.run(_run())


def test_household_send_file_and_reminder_fail_closed_without_reply_target(monkeypatch):
    from files import store as file_store
    from tools.files.library import send_file

    rec = file_store.add(b"hello world", source="test", filename="note.txt")
    future = (datetime.now(UTC) + timedelta(hours=1)).isoformat()

    t_caller = turn_context.CURRENT_CALLER.set(KITCHEN)
    t_ch = turn_context.CURRENT_CHANNEL.set("telegram")
    t_rt = turn_context.CURRENT_REPLY_TARGET.set(None)
    try:
        assert send_file.invoke({"file_id": rec.id}).startswith("Error:")
        assert manage_trigger.invoke(
            {"action": "create", "at": future, "message": "oven"}
        ).startswith("Error:")
    finally:
        turn_context.CURRENT_CALLER.reset(t_caller)
        turn_context.CURRENT_CHANNEL.reset(t_ch)
        turn_context.CURRENT_REPLY_TARGET.reset(t_rt)


def test_trigger_runner_retries_when_target_channel_unavailable(monkeypatch):
    from triggers.model import At, Send, Trigger

    retried = []
    monkeypatch.setattr(
        gw_factory, "outbox_for", lambda name: (_ for _ in ()).throw(RuntimeError("offline"))
    )
    monkeypatch.setattr(trigger_runner, "retry", lambda trig, attempt, err: retried.append(trig.id))

    trig = Trigger(
        id="t_unavail",
        when=At(datetime.now(UTC)),
        action=Send("hi", channel="missing_chan", reply_target="-100"),
        tier="household",
    )
    asyncio.run(trigger_runner.run(trig, attempt=0))
    assert retried == ["t_unavail"]


def test_inactive_owner_only_skill_tool_does_not_auto_activate(use_llm):
    llm = FakeLLM(
        [
            AIMessage(
                content="",
                tool_calls=[tool_call("list_repo_issues", {"repo_name": "roiguri/jarvis"}, 1)],
            ),
            AIMessage(content="GitHub is not available from here."),
        ]
    )
    use_llm(llm)
    out = agent.ask_jarvis("show github issues", KITCHEN.thread_id, caller=KITCHEN)
    assert out.finished
    assert "github" not in out.active_skills
    tool_msgs = [m for m in llm.sent[1] if getattr(m, "type", None) == "tool"]
    assert any("not available" in str(m.content) for m in tool_msgs)
