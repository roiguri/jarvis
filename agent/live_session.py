"""Live voice session domain helpers: prompt assembly and thread/episode recording.

Kept separate from `agent.py` (like `compaction.py`, `daily_log.py`, and
`heartbeat.py`) so the core turn runtime stays untouched by Live-specific
prompting and transcript persistence. One-way dependency: imports from
`agent`; `agent.py` imports nothing from here.
"""

from __future__ import annotations

import datetime as _dt
import logging
from pathlib import Path
from uuid import uuid4

from langchain_core.messages import AIMessage, HumanMessage

import agent as _agent
import tools.registry as registry
from episodes import record as episodes_record
from episodes import today as episodes_today
from gateway.base import OWNER_THREAD_ID

logger = logging.getLogger(__name__)

_VOICE_PROMPT_PATH = Path(__file__).parent / "prompts" / "voice.md"
_LIVE_GEMINI_PROMPT_PATH = Path(__file__).parent / "prompts" / "live_gemini.md"


def load_voice_prompt() -> str:
    """Return the shared voice-conversation rules loaded fresh from disk."""
    return _agent.load_or_blank(_VOICE_PROMPT_PATH)


# What `ask_jarvis` reaches beyond the skills: the core tools every turn has.
_LIVE_CORE_CAPABILITIES = [
    "- memory: remember, recall, and forget things about Roi",
    "- reminders and scheduled checks",
    "- search earlier conversations",
    "- forms Roi fills in on screen",
]


def _live_capabilities() -> str:
    """What `ask_jarvis` can do, in plain words and without tool or skill names (the voice
    model binds none of them). Generated from the skills, so it never goes stale."""
    return "--- What ask_jarvis can do ---\n" + "\n".join(
        _LIVE_CORE_CAPABILITIES + registry.capability_lines()
    )


def _recent_thread_excerpt(thread_id: str, limit: int = 12) -> str:
    """Compact recent Human/AI exchange slice from `thread_id` for seeding Live."""
    try:
        snap = _agent.agent_executor.get_state({"configurable": {"thread_id": thread_id}})
        messages = (snap.values or {}).get("messages", [])
    except Exception:
        logger.exception("Failed to read recent thread state for live seed")
        return ""
    lines: list[str] = []
    for msg in messages:
        if isinstance(msg, HumanMessage):
            if (getattr(msg, "id", "") or "").startswith("compaction-summary"):
                continue
            text = _agent._ai_text(msg).replace("\n", " ").strip()
            if text:
                lines.append(f"Roi: {text[:240]}")
        elif isinstance(msg, AIMessage):
            text = _agent._ai_text(msg).replace("\n", " ").strip()
            if text:
                lines.append(f"Jarvis: {text[:240]}")
    if not lines:
        return ""
    return "--- Recent conversation ---\n" + "\n".join(lines[-limit:])


def format_live_turn_input(request_text: str, spoken: str) -> str:
    """The owner's own words are what the thread keeps; Gemini's self-contained rewrite rides
    along so the turn still has the context a bare spoken fragment ("and tomorrow?") lacks."""
    if not spoken or spoken.strip() == request_text.strip():
        return request_text
    return f"{spoken}\n\n[Live voice request, as understood: {request_text}]"


def build_live_system_prompt(
    thread_id: str = OWNER_THREAD_ID,
    *,
    recent_turns: int = 12,
    channel: str | None = None,
) -> str:
    """Assemble the thin-shell system prompt for Gemini Live.

    Deliberately excludes `AGENTS.md` and `registry.compact_skill_list()` so the
    voice model (which only binds `ask_jarvis`) does not hallucinate LangGraph
    skill/tool names; what Jarvis can do comes in plain words instead.
    """
    now = _dt.datetime.now(_dt.UTC)
    lines = [
        _agent._turn_stamp(now),
        "[Active scope: user]",
        f"[Channel: {channel} (live)]" if channel else "[Channel: live]",
    ]
    away = _agent.owner_tz_name()
    if away:
        lines.insert(1, f"[Owner timezone: {away} — times the owner speaks are local to them]")
    parts = [
        "\n".join(lines),
        _agent.load_or_blank(_agent._SOUL_PATH),
        _agent._core_file("USER.md", _agent._USER_PATH),
        _agent._memory_index(),
        episodes_today.background_today(now),
        _recent_thread_excerpt(thread_id, limit=recent_turns),
        _live_capabilities(),
        "\n".join(
            p for p in (load_voice_prompt(), _agent.load_or_blank(_LIVE_GEMINI_PROMPT_PATH)) if p
        ),
    ]
    return "\n\n".join(p for p in parts if p)


def flush_live_turns(
    thread_id: str,
    turns: list[tuple[str, str]],
    *,
    channel: str | None = None,
    caller=None,
) -> int:
    """Persist voice-only Live exchanges into both the episode store and the
    LangGraph SQLite checkpointer (`as_node="llm"`).

    Must be called under the thread lock (via `asyncio.to_thread`) so writes
    never race with `ask_jarvis()` or compaction. Returns the number of turns
    flushed.
    """
    cleaned = [(u.strip(), a.strip()) for u, a in turns if u and u.strip() and a and a.strip()]
    if not cleaned:
        return 0
    now = _dt.datetime.now(_dt.UTC)
    stamp = _agent._turn_stamp(now)
    actor_id = getattr(caller, "id", None)
    tier = getattr(caller, "tier", None)
    batch: list = []
    for user_text, assistant_text in cleaned:
        turn_id = uuid4().hex
        episodes_record.turn_input(
            turn_id=turn_id,
            thread_id=thread_id,
            scope="user",
            channel=channel,
            role="owner",
            source="live",
            content=user_text,
            ts=now.isoformat(),
            actor_id=actor_id,
            tier=tier,
        )
        ai_msg = AIMessage(content=assistant_text)
        episodes_record.turn_steps(
            turn_id=turn_id,
            thread_id=thread_id,
            scope="user",
            channel=channel,
            source="live",
            messages=[ai_msg],
            actor_id=actor_id,
            tier=tier,
        )
        batch.append(HumanMessage(content=f"{stamp} {user_text}"))
        batch.append(ai_msg)

    _agent.agent_executor.update_state(
        {"configurable": {"thread_id": thread_id}},
        {"messages": batch, "last_user_turn_at": now.isoformat()},
        as_node="llm",
    )
    return len(cleaned)
