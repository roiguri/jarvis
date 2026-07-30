"""The message contract: `Message`, its four block kinds, and the inbound
send body.

A message carries `text`, `blocks`, and `attachments`, each optional on send
— `SendMessageRequest` validates that at least one is present, so a message
with none of the three is a 422 rather than an empty bubble (architecture §5,
*Composing a message*). `attachments` on `Message` is not optional on read:
every message reports the list it has, empty or not.

`buttons` alone carries no prose field — no `title`, no `prompt` — so a
question asked through it has exactly one place to live (the message's own
`text`) and cannot be asked twice. `extra="forbid"` is what makes that
structural rather than a convention: a `buttons` block naming a prose field
fails validation, it does not silently accept and ignore it. `card` and
`confirmation` carry their own prose instead — `confirmation`'s `body` is
required, its `title` optional — so there is no such ambiguity to guard
against there.

Every kind shares one envelope — `{kind, summary, state, payload}` — with
`payload` a union discriminated on `kind`. `summary` is the block's own
plain-text representation, required on every kind: the fallback wherever the
block itself cannot be shown (an old client's chip, a notification, a search
snippet). `state` sits on the envelope rather than inside each kind, so the
mechanisms built over it (is this resolved? may this action still be
accepted?) are written once and hold for kinds that do not exist yet.
`payload` is a *tagged* union and never an open bag: an unrecognised `kind`,
and an unrecognised field inside a recognised one, are both validation
errors. That is deliberate and it is one-directional — the hub is strict so
an agent's typo is a loud 422 rather than a silent degradation, and leniency
toward an unfamiliar kind belongs to the client, which is the only side that
can meet one (architecture §5).

There is no version field on the message or on any block — a `v` would be a
field nothing reads, since nothing here ever runs two versions of a shape at
once (architecture §5, §7c).
"""

from __future__ import annotations

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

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


# ---------------------------------------------------------------- payloads


class CardPayload(BaseModel):
    model_config = ConfigDict(extra="forbid")

    title: str
    subtitle: str | None = None
    body: str | None = None
    actions: list[Action] = Field(default_factory=list)


class FormField(BaseModel):
    model_config = ConfigDict(extra="forbid")

    field_id: str
    label: str


class FormPayload(BaseModel):
    """`fields` carries a label and an id and nothing else — there is no field
    *type*, no required flag, no default. That is the whole taxonomy, and it
    stays this small until a renderer forces the question: a type nothing can
    draw is a promise the system cannot keep."""

    model_config = ConfigDict(extra="forbid")

    fields: list[FormField]
    submit_label: str = "Submit"


class ButtonsPayload(BaseModel):
    """No prose field exists here — see the module docstring. `options`
    absorbs what a separate `choice` kind would otherwise do."""

    model_config = ConfigDict(extra="forbid")

    options: list[Action]


class ConfirmationPayload(BaseModel):
    """`body` carries the question this block asks — required, since nothing
    else on the block carries it. `title` is optional and renders no row at
    all when absent; it exists for the rarer confirmation whose question
    needs a heading above detail. The two labels are what vary the button
    wording between one confirmation and another."""

    model_config = ConfigDict(extra="forbid")

    callback_id: str
    title: str | None = None
    body: str
    confirm_label: str | None = None
    cancel_label: str | None = None


# ---------------------------------------------------------------- block kinds


class BlockBase(BaseModel):
    """The envelope every kind shares: `kind` selects the payload's shape,
    `summary` is the block's plain-text representation, `state` is the
    resolution, `payload` is the kind's own content.

    `summary` is required on every kind, not only the ones that happen to
    carry prose of their own — it is the one thing every block can be reduced
    to wherever the block itself cannot be shown (an old client's chip, a
    notification, a search snippet), and putting it on the base rather than
    per-payload is what makes that guarantee structural instead of four
    separate promises.

    `state` is declared wide here and **narrowed by the kinds that have a
    vocabulary** — `confirmation` to its three outcomes. Both halves are
    load-bearing. Wide on the base is what lets a caller ask *is this
    resolved?* (`state is not None`) without knowing the kind, so one
    re-validation serves every kind that will ever exist. Narrow on the
    subclass is what keeps the schema refusing a nonsense value, which a
    validator switching on `kind` would have turned into code that has to be
    right. Pydantic enforces the subclass's type when it builds that subclass,
    which the discriminated union below always does.
    """

    model_config = ConfigDict(extra="forbid")

    kind: str
    summary: str
    state: str | None = None


class CardBlock(BlockBase):
    kind: Literal["card"] = "card"
    payload: CardPayload


class FormBlock(BlockBase):
    kind: Literal["form"] = "form"
    payload: FormPayload


class ButtonsBlock(BlockBase):
    """`state` is the selected `action_id` once resolved — an open string
    rather than an enum, because the values are whatever the author of this
    block's `options` chose."""

    kind: Literal["buttons"] = "buttons"
    payload: ButtonsPayload


class ConfirmationBlock(BlockBase):
    kind: Literal["confirmation"] = "confirmation"
    state: Literal["confirmed", "cancelled", "expired"] | None = None
    payload: ConfirmationPayload


for _cls in (CardBlock, FormBlock, ButtonsBlock, ConfirmationBlock):
    contract_model(_cls)
del _cls


# ---------------------------------------------------------------- strict

Block = Annotated[
    CardBlock | FormBlock | ButtonsBlock | ConfirmationBlock,
    Field(discriminator="kind"),
]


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
    a replay returns the row it already produced rather than a new one.

    `blocks` carries at most one entry — every kind is interactive
    (architecture §5), and `{message_id, action_id}` is only an unambiguous
    address for a tap when a message carries at most one block. A second
    block goes out as a second message.
    """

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

    @model_validator(mode="after")
    def _at_most_one_interactive_block(self) -> SendMessageRequest:
        if self.blocks and len(self.blocks) > 1:
            raise ValueError("A message may carry at most one interactive block.")
        return self


@contract_model
class ActionRequest(BaseModel):
    """`POST /v1/actions`'s body — a tap on a live block. `action_id` names
    one of the block's declared affordances, or, for `confirmation` (which
    declares none of its own — it has exactly two outcomes), the reserved
    `"confirm"`/`"cancel"` (architecture §5). No `values` field here: it
    exists for submitted form data, and nothing reads it until a `form`
    renderer exists."""

    model_config = ConfigDict(extra="forbid")

    message_id: int
    action_id: str
