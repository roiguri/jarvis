"""Bot-specific update, send, patch, and ephemeral event wire models."""

from __future__ import annotations

from typing import Annotated, Any, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from .ids import AttachmentId, ClientMsgId
from .messages import Block, Message, MetaBase, Role
from .signals import DeviceSignal, SignalKind


class MessageUpdate(BaseModel):
    update_id: int
    type: Literal["message"]
    message: Message
    reply_to_message: Message | None = None


class ActionUpdate(BaseModel):
    """A tap validated by the hub against its target block."""

    update_id: int
    type: Literal["action"]
    message_id: int
    action_id: str
    block_kind: str
    callback_id: str | None = None
    values: dict[str, str | int | float | None] | None = None


class AppQueryUpdate(BaseModel):
    """A client mini-app query relayed to the owning agent."""

    update_id: int
    type: Literal["app_query"]
    query_id: str
    ns: str
    entry_id: str
    params: dict[str, str]


class DeviceSignalUpdate(BaseModel):
    """A device signal publish (`signal` populated) or clear (`signal=None`)."""

    update_id: int
    type: Literal["device_signal"]
    device_id: str
    kind: SignalKind
    signal: DeviceSignal | None = None


class LiveSessionRequestedUpdate(BaseModel):
    """A client Live voice session waiting for the agent to attach via WS."""

    update_id: int
    type: Literal["live_session_requested"]
    session_id: str
    voice: str | None = None
    # The phone's id for the whole call, unchanged across its reconnects; the agent uses it to
    # resume the same Gemini session. `None` from a client that does not send one.
    call_id: str | None = None
    # Optional Live engine mode hint (e.g. "gemini_live" | "pipeline"); Hub forwards verbatim.
    mode: str | None = None


BotUpdate = Annotated[
    MessageUpdate | ActionUpdate | AppQueryUpdate | DeviceSignalUpdate | LiveSessionRequestedUpdate,
    Field(discriminator="type"),
]


class BotMessageMeta(MetaBase):
    """Metadata on an agent-authored message (`source` can never be `"user"`)."""

    source: Literal["agent", "heartbeat", "reminder", "notifier", "live"] = "agent"


class BotSendRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    client_msg_id: ClientMsgId | None = None
    role: Role = "assistant"
    text: str | None = None
    blocks: list[Block] | None = None
    attachment_ids: list[AttachmentId] = Field(default_factory=list)
    meta: BotMessageMeta = Field(default_factory=BotMessageMeta)

    @model_validator(mode="after")
    def _requires_a_carrier(self) -> BotSendRequest:
        if not self.text and not self.blocks and not self.attachment_ids:
            raise ValueError("A message needs text, blocks, or attachments.")
        return self

    @model_validator(mode="after")
    def _at_most_one_interactive_block(self) -> BotSendRequest:
        if self.blocks and len(self.blocks) > 1:
            raise ValueError("A message may carry at most one interactive block.")
        return self

    @model_validator(mode="after")
    def _user_role_only_for_live_without_blocks(self) -> BotSendRequest:
        if self.role == "user":
            if self.meta.source != "live":
                raise ValueError("Bot messages with role='user' require meta.source='live'.")
            if self.blocks:
                raise ValueError("Bot messages with role='user' may not carry interactive blocks.")
        return self


class BotPatchRequest(BaseModel):
    """Resolves a message's single interactive block by setting its `state`."""

    model_config = ConfigDict(extra="forbid")

    state: str


class BotEvent(BaseModel):
    """Ephemeral event relayed by the agent to connected client SSE streams."""

    model_config = ConfigDict(extra="forbid")

    type: Literal[
        "tool_call_started",
        "tool_call_result",
        "agent_stream_delta",
        "agent_message_final",
        "agent_thinking",
    ]
    data: dict[str, Any]
