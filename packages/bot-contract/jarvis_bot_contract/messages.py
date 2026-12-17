"""Message, interactive block, and quote wire shapes shared on `/bot/v1/*`."""

from __future__ import annotations

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, model_serializer, model_validator

from .attachments import Attachment
from .ids import AttachmentId

Role = Literal["user", "assistant"]


class ReplyThumbnail(BaseModel):
    """Picture thumbnail drawn on a reply quote."""

    model_config = ConfigDict(extra="forbid")

    attachment_id: AttachmentId
    kind: Literal["image", "video"]
    blur_preview: str | None = None


class ReplyQuote(BaseModel):
    """Frozen snapshot of the message a reply answers."""

    model_config = ConfigDict(extra="forbid")

    id: int
    role: Role
    excerpt: str = Field(min_length=1)
    thumbnail: ReplyThumbnail | None = None


class MetaBase(BaseModel):
    model_config = ConfigDict(extra="forbid")


class MessageMeta(MetaBase):
    """Message metadata; `reply_to` is omitted when absent."""

    source: Literal["user", "agent", "heartbeat", "reminder", "notifier", "live"]
    reply_to: ReplyQuote | None = None

    @model_serializer(mode="wrap")
    def _omit_absent_reply(self, handler):
        data = handler(self)
        if data.get("reply_to") is None:
            data.pop("reply_to", None)
        return data


class Action(BaseModel):
    """A tappable option on a card or buttons block."""

    model_config = ConfigDict(extra="forbid")

    action_id: str
    label: str


class CardPayload(BaseModel):
    model_config = ConfigDict(extra="forbid")

    title: str
    subtitle: str | None = None
    body: str | None = None
    actions: list[Action] = Field(default_factory=list)


class FormFieldBase(BaseModel):
    model_config = ConfigDict(extra="forbid")

    field_id: str
    unit: str | None = None


class TextField(FormFieldBase):
    type: Literal["text"] = "text"
    default: str | None = None


class NumberField(FormFieldBase):
    type: Literal["number"] = "number"
    default: float | None = None


FormField = Annotated[TextField | NumberField, Field(discriminator="type")]


class FormRow(BaseModel):
    model_config = ConfigDict(extra="forbid")

    label: str
    fields: list[FormField] = Field(min_length=1)

    @model_validator(mode="after")
    def _multi_field_rows_name_every_box(self) -> FormRow:
        if len(self.fields) > 1 and any(field.unit is None for field in self.fields):
            raise ValueError("every field in a row of two or more must carry a `unit`")
        return self


class FormPayload(BaseModel):
    model_config = ConfigDict(extra="forbid")

    callback_id: str
    title: str
    subtitle: str | None = None
    rows: list[FormRow]
    submit_label: str = "Submit"


class ButtonsPayload(BaseModel):
    model_config = ConfigDict(extra="forbid")

    options: list[Action]


class ConfirmationPayload(BaseModel):
    model_config = ConfigDict(extra="forbid")

    callback_id: str
    title: str | None = None
    body: str
    confirm_label: str | None = None
    cancel_label: str | None = None


class BlockBase(BaseModel):
    model_config = ConfigDict(extra="forbid")

    kind: str
    summary: str
    state: str | None = None


class CardBlock(BlockBase):
    kind: Literal["card"] = "card"
    payload: CardPayload


class FormBlock(BlockBase):
    kind: Literal["form"] = "form"
    state: Literal["logged", "expired"] | None = None
    payload: FormPayload
    values: dict[str, str | int | float | None] | None = None


class ButtonsBlock(BlockBase):
    kind: Literal["buttons"] = "buttons"
    payload: ButtonsPayload


class ConfirmationBlock(BlockBase):
    kind: Literal["confirmation"] = "confirmation"
    state: Literal["confirmed", "cancelled", "expired"] | None = None
    payload: ConfirmationPayload


Block = Annotated[
    CardBlock | FormBlock | ButtonsBlock | ConfirmationBlock,
    Field(discriminator="kind"),
]


class Message(BaseModel):
    """Persistent message unit; `id` is the monotonic sync cursor."""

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
