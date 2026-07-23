"""The message contract: `Message`, its four block kinds, and the inbound
send body.

A message carries `text`, `blocks`, and `attachments`, each optional on send
— `SendMessageRequest` validates that at least one is present, so a message
with none of the three is a 422 rather than an empty bubble (architecture §5,
*Composing a message*). `attachments` on `Message` is not optional on read:
every message reports the list it has, empty or not.

`buttons` and `confirmation` carry no prose field at all — no `title`, no
`prompt`, no `body` — so a question has exactly one place to live (the
message's own `text`) and cannot be asked twice. `extra="forbid"` is what
makes that structural rather than a convention: a `confirmation` block naming
a prose field fails validation, it does not silently accept and ignore it.

Two adapters, deliberately, over the same four kinds:

- `Block` (`Field(discriminator="kind")`) — strict. An unrecognised `kind`
  is a validation error, which is what `SendMessageRequest.blocks` uses: the
  inbound hub path is where a typo in an agent-authored kind must be caught
  loudly, not degraded (architecture §5).
- `LenientBlock` (a callable `Discriminator`) — an unrecognised `kind` decodes
  to `UnknownBlock` instead of failing, so one block a reader doesn't
  recognise doesn't sink the message it lives in. This is the read path: a
  block written by a newer agent than this hub's models know about.

There is no version field on the message or on any block — a `v` would be a
field nothing reads, since nothing here ever runs two versions of a shape at
once (architecture §5, §7c).
"""

from __future__ import annotations

from typing import Annotated, Any, Literal

from pydantic import BaseModel, ConfigDict, Discriminator, Field, Tag, TypeAdapter, model_validator

from ..attachments.models import Attachment
from ..contract import contract_model
from ..ids import AttachmentId, ClientMsgId

Role = Literal["user", "assistant"]


@contract_model
class MessageMeta(BaseModel):
    """`source` is informational only — the client must not branch on it
    (architecture §4: `heartbeat`/`reminder`/`notifier` are this agent's
    concepts, not universal ones)."""

    model_config = ConfigDict(extra="forbid")

    source: Literal["user", "agent", "heartbeat", "reminder", "notifier"]


class Action(BaseModel):
    """A tappable option: `card.actions` and `buttons.options` both use this
    shape, so a card's own buttons and a bare `buttons` block behave the same
    way once tapped."""

    model_config = ConfigDict(extra="forbid")

    action_id: str
    label: str


# ---------------------------------------------------------------- block kinds


class CardBlock(BaseModel):
    model_config = ConfigDict(extra="forbid")

    kind: Literal["card"] = "card"
    title: str
    subtitle: str | None = None
    image: str | None = None
    body: str | None = None
    actions: list[Action] = Field(default_factory=list)


class FormField(BaseModel):
    model_config = ConfigDict(extra="forbid")

    field_id: str
    label: str


class FormBlock(BaseModel):
    model_config = ConfigDict(extra="forbid")

    kind: Literal["form"] = "form"
    fields: list[FormField]
    submit_label: str = "Submit"


class ButtonsBlock(BaseModel):
    """No prose field exists here — see the module docstring. `options`
    absorbs what a separate `choice` kind would otherwise do; `state` is the
    selected `action_id` once resolved, or `None` while the block is still
    live."""

    model_config = ConfigDict(extra="forbid")

    kind: Literal["buttons"] = "buttons"
    options: list[Action]
    state: str | None = None


class ConfirmationBlock(BaseModel):
    """No prose field exists here either — the question this block asks
    lives in the message's own `text`, never in the block."""

    model_config = ConfigDict(extra="forbid")

    kind: Literal["confirmation"] = "confirmation"
    callback_id: str
    state: Literal["confirmed", "cancelled", "expired"] | None = None
    confirm_label: str | None = None
    cancel_label: str | None = None


for _cls in (CardBlock, FormBlock, ButtonsBlock, ConfirmationBlock):
    contract_model(_cls)
del _cls


# ---------------------------------------------------------------- strict (inbound)

Block = Annotated[
    CardBlock | FormBlock | ButtonsBlock | ConfirmationBlock,
    Field(discriminator="kind"),
]


# ---------------------------------------------------------------- lenient (read)


class UnknownBlock(BaseModel):
    """A block whose `kind` this hub's models don't recognise.

    Never produced by validating an inbound write — `POST /v1/messages` is
    strict, and an unrecognised `kind` there is a 422 (architecture §5). This
    exists only for the read side, so a block a newer agent wrote does not
    sink the rest of the message it lives in; the client renders it as a
    quiet "Update the app to see this" placeholder.
    """

    model_config = ConfigDict(extra="ignore")

    kind: str


_KNOWN_BLOCK_KINDS = {"card", "form", "buttons", "confirmation"}
_UNKNOWN_TAG = "__unknown__"


def _block_tag(value: Any) -> str:
    kind = value.get("kind") if isinstance(value, dict) else getattr(value, "kind", None)
    return kind if kind in _KNOWN_BLOCK_KINDS else _UNKNOWN_TAG


LenientBlock = Annotated[
    Annotated[CardBlock, Tag("card")]
    | Annotated[FormBlock, Tag("form")]
    | Annotated[ButtonsBlock, Tag("buttons")]
    | Annotated[ConfirmationBlock, Tag("confirmation")]
    | Annotated[UnknownBlock, Tag(_UNKNOWN_TAG)],
    Discriminator(_block_tag),
]

LenientBlockAdapter: TypeAdapter[list[LenientBlock]] = TypeAdapter(list[LenientBlock])


# ---------------------------------------------------------------- the message


@contract_model
class Message(BaseModel):
    """The persistent unit; `id` is the sync cursor (architecture §5)."""

    id: int
    client_msg_id: str | None
    role: Role
    text: str | None
    blocks: list[Block] | None
    attachments: list[Attachment]
    meta: MessageMeta
    client_ts: str | None
    delivered_at: str | None
    created_at: str
    updated_at: str


@contract_model
class MessagesPage(BaseModel):
    """`GET /v1/messages`'s response shape. Cursors are plain integers — the
    message `id` itself — so there is no separate anchor id to carry
    alongside the page; a caller pages on from `items[0].id` /
    `items[-1].id` directly."""

    items: list[Message]
    has_more: bool


@contract_model
class SendMessageRequest(BaseModel):
    """`POST /v1/messages`'s body. `client_msg_id` is the idempotency key —
    a replay returns the row it already produced rather than a new one."""

    model_config = ConfigDict(extra="forbid")

    client_msg_id: ClientMsgId
    client_ts: str
    text: str | None = None
    blocks: list[Block] | None = None
    attachment_ids: list[AttachmentId] = Field(default_factory=list)

    @model_validator(mode="after")
    def _requires_a_carrier(self) -> SendMessageRequest:
        # Empty string / empty list count as absent — a carrier with nothing
        # in it is not really a carrier (architecture §5, Composing a message).
        # A bare-attachment message (an image with no caption) is valid: the
        # rule is "at least one of the three", not "text or blocks".
        if not self.text and not self.blocks and not self.attachment_ids:
            raise ValueError("A message needs text, blocks, or attachments.")
        return self
