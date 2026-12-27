"""Ambient per-turn context shared between the runtime layer and tool bodies.

Tool functions receive only their own (model-filled) arguments, so anything a
tool must know about the turn it runs in — and must not trust the model to
declare — is published here by ``ask_jarvis`` via ContextVars. Each
``asyncio.to_thread(ask_jarvis, ...)`` call runs in its own context copy, so
concurrent user and heartbeat turns never see each other's values.

This module deliberately imports nothing from the app: it must be importable
by ``agent.py`` (which sets values) and by any tool module (which reads them)
without creating a cycle.
"""

from contextvars import ContextVar

# "user" | "heartbeat" for the running turn; None outside a turn. Readers
# should treat None as "user" — the most conservative default for guards
# that restrict what background turns may do.
CURRENT_SCOPE: ContextVar[str | None] = ContextVar("current_scope", default=None)

# The running turn's conversation thread id (e.g. "owner"); None outside a
# turn. Lets tool bodies discover which channel a turn originated on without the
# model declaring it — e.g. a destructive tool's confirmation resolves to the
# origin channel's handler. Set by ask_jarvis alongside CURRENT_SCOPE.
CURRENT_THREAD_ID: ContextVar[str | None] = ContextVar("current_thread_id", default=None)


# The running turn's origin channel name; None on origin-less turns
# (heartbeat). Router-stamped, set by ask_jarvis — the thread id no longer
# implies the channel once every channel shares the owner thread.
CURRENT_CHANNEL: ContextVar[str | None] = ContextVar("current_channel", default=None)


# The trigger whose firing started the running turn (a triggers.model.Trigger,
# typed loosely to keep this module import-free); None for chat turns and
# hourly ticks. Set by ask_jarvis. Lets manage_trigger enforce the
# self-scheduling limits from the turn itself, never from model arguments.
CURRENT_TRIGGER: ContextVar[object | None] = ContextVar("current_trigger", default=None)

# The running turn's source tag (e.g. "chat", "live", "live_pipeline"); None
# outside a turn. Lets build_system_prompt and _client_for adapt framing and
# thinking profile for direct-voice turns without forking the graph.
CURRENT_SOURCE: ContextVar[str | None] = ContextVar("current_source", default=None)

# The resolved Caller for the running turn (principals.Caller, typed loosely
# to keep this module import-free); None outside a turn or on system turns.
CURRENT_CALLER: ContextVar[object | None] = ContextVar("current_caller", default=None)

# The channel-native reply target (e.g. Telegram chat_id string) for the
# running turn; None when replies default to the owner's thread/chat.
CURRENT_REPLY_TARGET: ContextVar[str | None] = ContextVar("current_reply_target", default=None)


def current_scope() -> str:
    """The running turn's scope, defaulting to 'user' outside a turn."""
    return CURRENT_SCOPE.get() or "user"


def current_thread_id() -> str | None:
    """The running turn's thread id, or None outside a turn."""
    return CURRENT_THREAD_ID.get()


def current_channel() -> str | None:
    """The running turn's origin channel name, or None for origin-less turns."""
    return CURRENT_CHANNEL.get()


def current_trigger():
    """The trigger that started the running turn, or None."""
    return CURRENT_TRIGGER.get()


def current_source() -> str | None:
    """The running turn's source tag, or None outside a turn."""
    return CURRENT_SOURCE.get()


def current_caller():
    """The resolved Caller for the running turn, or None."""
    return CURRENT_CALLER.get()


def current_reply_target() -> str | None:
    """The channel-native reply target for the running turn, or None."""
    return CURRENT_REPLY_TARGET.get()
