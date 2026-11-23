"""The bot API's wire models.

`BotUpdate` is one item the agent fetches from `GET /bot/v1/updates` — a union
discriminated on `type`, so a new update kind costs a new variant rather than
widening a bag every existing reader must re-check. `MessageUpdate` embeds the
whole `Message` — the agent needs the content to run a turn, and Telegram's
`getUpdates` carries the message inline for the same reason. `ActionUpdate` is
a tap the hub has already re-validated (`POST /v1/actions`); `block_kind` and
`callback_id` are stamped from the same current-block-state lookup that did
that validation, so the agent can route by a typed switch and resolve the
right pending decision without keeping its own message-to-handle map, which a
restart would lose.

`update_id` is the offset key (`bot_updates.id`): the agent's next poll at
`offset = update_id + 1` acks this update and everything below it (architecture
§5), regardless of which variant it is — the ack protocol does not distinguish
by `type`. It is a receipt of receipt, not of processing — the ack means the
agent *has* the update, never that it finished the turn (§7).

`BotSendRequest` / `BotPatchRequest` are the agent's write path. Send composes
like the client's `SendMessageRequest` — at least one of `text`/`blocks`/
`attachment_ids`, blocks validated strict so an agent typo is a loud 422, at
most one block per message so a tap always has an unambiguous address — but
carries `meta` and no `client_msg_id` (the agent does not reconcile an
optimistic local row). `attachment_ids` validates and links exactly like the
client send (`routes/messages.py`): each id must already exist and belong to
the caller, and the per-message count cap applies the same way — "belongs to
the caller" for the agent means the row's `device_id` is `None` (a bot
upload, not a device's), since the agent has no per-row identity of its own
to compare against (`routes/bot.py`).
"""

from __future__ import annotations

from typing import Annotated, Any, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from ..contract import contract_model
from ..ids import AttachmentId
from ..messages.models import Block, Message, MetaBase


@contract_model
class MessageUpdate(BaseModel):
    update_id: int
    type: Literal["message"]
    message: Message
    # Full original message when `message` is a reply, one level deep; None otherwise.
    reply_to_message: Message | None = None


@contract_model
class ActionUpdate(BaseModel):
    """A tap the hub already validated against the block it names. `callback_id`
    is `None` when the block that was tapped carries none of its own.

    `values` is what was typed into a `form`, relayed unchanged and `None` for
    every other kind — the hub refuses a tap that carries it on a kind with no
    fields, so its presence here already means the block declared them. Every
    declared `field_id` is present; a `null` is a box the user saw and left
    empty, which is why the agent never has to guess whether a missing key
    means blank or lost."""

    update_id: int
    type: Literal["action"]
    message_id: int
    action_id: str
    block_kind: str
    callback_id: str | None = None
    values: dict[str, str | int | float | None] | None = None


@contract_model
class AppQueryUpdate(BaseModel):
    """A client asking an app for data, relayed to the agent that owns it.

    Unlike the other variants this one has somebody waiting on it: a client
    request is parked on the hub until `POST /bot/v1/apps/{query_id}/results`
    answers it, and it is abandoned after a timeout. So it is the one update
    kind that goes stale — an agent that answers a `query_id` nobody is holding
    is told so rather than silently succeeding.

    It must therefore be answered promptly, and never behind whatever else the
    agent is doing: it names no thread and needs no model, so an agent that
    serialises it behind a conversational turn turns a data read into a wait of
    that turn's length.

    `params` is only what the app's own manifest declared. The **values** are
    uninterpreted — the hub bounds their length and nothing else, because
    judging one would mean knowing what the app means by it. Whatever they
    address, the agent validates.
    """

    update_id: int
    type: Literal["app_query"]
    query_id: str
    ns: str
    entry_id: str
    params: dict[str, str]


BotUpdate = Annotated[MessageUpdate | ActionUpdate | AppQueryUpdate, Field(discriminator="type")]


@contract_model
class BotMessageMeta(MetaBase):
    """A bot cannot author a message that claims to come from the user: its
    `source` is one of the four agent-side origins, never `"user"` — that value
    is the client send path's, hardcoded there. Narrowing `MessageMeta`'s
    `source` makes the incoherent `assistant` + `source: "user"` row
    unrepresentable rather than a rule to remember. It shares `MessageMeta`'s
    base but not its `reply_to`: a quote is built by the hub from a client's
    send, so a bot that names one is a 422."""

    source: Literal["agent", "heartbeat", "reminder", "notifier"] = "agent"


@contract_model
class BotSendRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    text: str | None = None
    blocks: list[Block] | None = None
    attachment_ids: list[AttachmentId] = Field(default_factory=list)
    # Optional on the wire; a bare send is a plain agent reply, source "agent".
    meta: BotMessageMeta = Field(default_factory=BotMessageMeta)

    @model_validator(mode="after")
    def _requires_a_carrier(self) -> BotSendRequest:
        if not self.text and not self.blocks and not self.attachment_ids:
            raise ValueError("A message needs text, blocks, or attachments.")
        return self

    @model_validator(mode="after")
    def _at_most_one_interactive_block(self) -> BotSendRequest:
        # Every kind is interactive (architecture §5) — {message_id, action_id}
        # is only an unambiguous address for a tap when a message carries at
        # most one block.
        if self.blocks and len(self.blocks) > 1:
            raise ValueError("A message may carry at most one interactive block.")
        return self


@contract_model
class BotPatchRequest(BaseModel):
    """Resolves a message's one block by setting its `state` alone — how the
    agent answers a `confirmation` (`confirmed`/`cancelled`/`expired`) or
    names a `buttons` selection. The body carries no block: `message_id` in
    the URL plus "at most one interactive block per message" (architecture
    §5) is already an unambiguous address, and there is no content for the
    agent to send even if it wanted to — an action update carries none, and
    the Bot API has no read.

    This model cannot enforce the terminal-state rule itself — it has no way
    to see what is already stored, only what was sent. That guard, and the
    per-kind check on `state`'s own vocabulary, both live in
    `messages.db.update_message_blocks`, the only place that holds the
    stored block to check against: once a stored block's `state` is
    non-null, a PATCH may change it only to the same value again."""

    model_config = ConfigDict(extra="forbid")

    state: str


@contract_model
class BotEvent(BaseModel):
    """An ephemeral event the agent relays to the client's stream — a tool chip,
    a stream delta, or the "thinking" heartbeat (architecture §5 SSE catalog).
    Never persisted and carries no cursor, so the stream frames it without an
    `id:` line.

    `type` is strict: an unknown one is a 422, not a mystery event relayed to the
    phone. It admits the whole catalog, not only the two tool-chip kinds a first
    agent sends — the agent, not the hub, chooses which to emit, and each is a
    working relay end to end. `data` is opaque: the hub carries the chip's shape,
    it does not interpret it — `agent_thinking`'s own `ttl_ms` included.
    """

    model_config = ConfigDict(extra="forbid")

    type: Literal[
        "tool_call_started",
        "tool_call_result",
        "agent_stream_delta",
        "agent_message_final",
        "agent_thinking",
    ]
    data: dict[str, Any]
