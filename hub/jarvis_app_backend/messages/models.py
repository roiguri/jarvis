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

from pydantic import BaseModel, ConfigDict, Field, model_serializer, model_validator

from ..attachments.models import Attachment
from ..contract import contract_model
from ..ids import AttachmentId, ClientMsgId

Role = Literal["user", "assistant"]


@contract_model
class ReplyThumbnail(BaseModel):
    """The one picture a quote draws: the original's first photo or video.
    `blur_preview` is the original attachment's own, carried so a quote of a
    video — which has no image to fetch — still has a still to draw, and so a
    photo has a placeholder before its bytes arrive."""

    model_config = ConfigDict(extra="forbid")

    attachment_id: AttachmentId
    kind: Literal["image", "video"]
    blur_preview: str | None = None


@contract_model
class ReplyQuote(BaseModel):
    """A frozen snapshot of the message a reply answers, built by the hub at
    send time and carrying only what the bubble draws. `excerpt` is plain text,
    never empty (a photo reads `Photo`), and capped; it is not re-derived when
    the original later changes."""

    model_config = ConfigDict(extra="forbid")

    id: int
    role: Role
    excerpt: str = Field(min_length=1)
    thumbnail: ReplyThumbnail | None = None


class MetaBase(BaseModel):
    model_config = ConfigDict(extra="forbid")


@contract_model
class MessageMeta(MetaBase):
    """`source` is informational only — the client must not branch on it
    (architecture §4: `heartbeat`/`reminder`/`notifier` are this agent's
    concepts, not universal ones).

    `reply_to` is set by the hub on a client send that answers a message, and
    nowhere else: `BotMessageMeta` does not inherit it. It is left out of the
    serialised form when absent, so a message that is not a reply reads
    exactly as it did before the field existed."""

    source: Literal["user", "agent", "heartbeat", "reminder", "notifier"]
    reply_to: ReplyQuote | None = None

    @model_serializer(mode="wrap")
    def _omit_absent_reply(self, handler):
        data = handler(self)
        if data.get("reply_to") is None:
            data.pop("reply_to", None)
        return data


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


class FormFieldBase(BaseModel):
    """What every field carries whatever it collects: an id to submit under,
    and the short word that names its box.

    **`unit` sits here rather than on each type because a rule reads it across
    a whole row** — `FormRow` requires one on every field once a row holds more
    than one, and it can only do that if every field has the attribute to read.
    On the base that is structural; repeated per type it would be a convention
    a new type could forget, and forgetting it would fail inside validation
    rather than at the schema.

    `type` and `default` are deliberately *not* here: the tag has to be a
    `Literal` per subclass for the union below to discriminate on it, and
    pinning `default` to that tag is the entire reason these are separate
    models rather than one with an untyped default."""

    model_config = ConfigDict(extra="forbid")

    field_id: str
    unit: str | None = None


class TextField(FormFieldBase):
    """A free-text box. `default` is the *prepopulation*, not a hint: a form
    arrives with the agent's best guess already in the box, to be corrected or
    accepted rather than composed from nothing. There is no placeholder — that
    renders only into an empty box, which is a state nothing draws — and no
    per-field label, because `unit` is what names a box."""

    type: Literal["text"] = "text"
    default: str | None = None


class NumberField(FormFieldBase):
    """A numeric box. Identical to `TextField` but for what `default` may hold,
    which is the whole reason these are two models rather than one with a
    `type` tag beside an untyped default."""

    type: Literal["number"] = "number"
    default: float | None = None


# A `default` whose type disagrees with its field's is *unrepresentable* rather
# than rejected by a check: the tag selects the model, and the model fixes the
# type. `{"type": "number", "default": "sixty"}` fails because no member of this
# union accepts it, not because anything went looking. Same technique as `Block`
# itself, and for the same stated reason — a `model_validator` would move a
# guarantee the type system already makes into code that has to be right.
#
# **One value slips through that framing, and it is written down rather than
# closed:** `bool` subclasses `int` in Python, so `{"type": "number", "default":
# true}` is accepted and widens to `1.0` instead of being refused. Closing it
# needs a hand-written check — precisely the thing this shape exists to avoid —
# to guard a value no field type collects and nothing in the system produces.
# The same coercion applies to a submitted value; `ActionRequest` says so there.
#
# A further type is a subclass of `FormFieldBase` and one more member here, and
# nothing downstream changes: `FormRow`, `FormPayload` and the action route all
# read fields without knowing what any of them collects. The union is also what
# keeps a type's own fields off the others — a choice's `options` would belong
# to that subclass alone, rather than existing on every field as a nullable
# nothing else reads.
FormField = Annotated[TextField | NumberField, Field(discriminator="type")]


class FormRow(BaseModel):
    """One labelled thing being filled in, and the one or two boxes it takes —
    *"Bench press"* with a reps box and a kg box beside it. The grouping lives
    here rather than being inferred from a flat list because the resolved and
    expired renders collapse a **row** to a single value, so it has to exist in
    the payload rather than be re-derived at draw time. A flat list carrying a
    `group` key was rejected for the reason the union above exists: the
    grouping would become a convention the hub cannot check."""

    model_config = ConfigDict(extra="forbid")

    label: str
    fields: list[FormField] = Field(min_length=1)

    @model_validator(mode="after")
    def _multi_field_rows_name_every_box(self) -> FormRow:
        """The one hand-written check in this payload, and it earns that by
        constraining a row's fields *against each other* — no type can say
        "required only when there is a sibling". Two bare boxes on one row are
        indistinguishable, and the unit is what tells them apart."""
        if len(self.fields) > 1 and any(field.unit is None for field in self.fields):
            raise ValueError("every field in a row of two or more must carry a `unit`")
        return self


class FormPayload(BaseModel):
    """`type` opens at `text` and `number` alone — the two a renderer draws.
    The wider set a form could plausibly want (a choice, a toggle, a date, a
    time) is deliberately absent rather than declared and unhandled: a type
    nothing can draw is a promise the system cannot keep, and each of those
    needs a design before it needs a schema.

    `callback_id` sits here because the hub stamps it onto every action update,
    which is what lets an agent resolve the right pending decision without
    keeping a `message_id`→handle map it would lose on each deploy.

    A form declares no actions. It has exactly one, so naming it would be a
    second name for the same thing, and its tap carries the reserved
    `"submit"` — the same shape `confirmation` uses for its own two fixed
    outcomes. `submit_label` is the words on that one control, nothing more."""

    model_config = ConfigDict(extra="forbid")

    callback_id: str
    title: str
    subtitle: str | None = None
    rows: list[FormRow]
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
    """`state` narrows to two values, not three: a form has nothing to decline,
    so there is no `cancelled` to sit beside `logged`. `expired` still applies —
    that is the absence of a decision, which a form can have like any other
    kind.

    **`values` is the one field in this contract a *client* writes onto a row
    the agent authored**, and it is what makes a resolved form a record of what
    was submitted rather than an echo of what was proposed. Everything else
    here came from the agent's send; `state` is agent-written too, through
    `PATCH`, even though a tap is what triggers it. This arrives on
    `POST /v1/actions`, is validated against the fields `payload` declares, and
    is stamped by the hub in that same transaction.

    It sits here rather than inside `FormPayload` because the payload is what
    the agent proposed, and merging the user's own work into it would erase the
    one distinction the field exists to make.

    **The send route refuses it, and that refusal is load-bearing rather than
    tidy.** `values` is *evidence of what the user submitted*, and evidence an
    agent can write is not evidence — without the refusal an agent could send a
    form pre-stamped with a submission that never happened, and a client would
    render it under the word `logged`. Declared optional here because a form is
    sent without it and carries it only after a tap; refused at the door
    rather than by this type, since Pydantic cannot see which direction a
    block is travelling."""

    kind: Literal["form"] = "form"
    state: Literal["logged", "expired"] | None = None
    payload: FormPayload
    values: dict[str, str | int | float | None] | None = None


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
    # The id of the message this one answers. The hub resolves it into the
    # `meta.reply_to` snapshot; an id it does not hold is refused.
    reply_to: int | None = None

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
    `"confirm"`/`"cancel"` (architecture §5).

    `values` carries what was typed into a `form`, and only a `form`: a kind
    that declares no fields may not send it at all. Every declared `field_id`
    must be present and `null` stands for a box left empty, so the agent can
    tell *"seen and left blank"* from *"the app dropped a field"* — an
    ambiguity that would otherwise have no answer.

    `int` sits in the union ahead of `float` so a count stays a count: a reps
    box holding `8` reaches the agent as `8`, not `8.0`, which it would if
    every number widened to the only numeric type on offer. **A `bool` is not
    refused, it is coerced** — Python's `bool` subclasses `int`, so `true`
    arrives as `1`. Nothing this app ships can send one (no field type
    collects a boolean), and refusing it would mean hand-written validation
    guarding against a value our own client cannot produce; it is recorded
    here rather than defended against."""

    model_config = ConfigDict(extra="forbid")

    message_id: int
    action_id: str
    values: dict[str, str | int | float | None] | None = None
