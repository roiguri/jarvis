"""The message contract: shared `Message`/block/quote models imported from
`jarvis_bot_contract` and registered on the `/v1/*` client contract, plus the
client-only request/page models (`MessagesPage`, `SendMessageRequest`,
`ActionRequest`)."""

from __future__ import annotations

from jarvis_bot_contract import (
    Action,
    Block,
    BlockBase,
    ButtonsBlock,
    ButtonsPayload,
    CardBlock,
    CardPayload,
    ConfirmationBlock,
    ConfirmationPayload,
    FormBlock,
    FormField,
    FormFieldBase,
    FormPayload,
    FormRow,
    Message,
    MessageMeta,
    MetaBase,
    NumberField,
    ReplyQuote,
    ReplyThumbnail,
    Role,
    TextField,
)
from pydantic import BaseModel, ConfigDict, Field, model_validator

from ..contract import contract_model
from ..ids import AttachmentId, ClientMsgId

for _cls in (
    ReplyThumbnail,
    ReplyQuote,
    MessageMeta,
    CardBlock,
    FormBlock,
    ButtonsBlock,
    ConfirmationBlock,
    Message,
):
    contract_model(_cls)
del _cls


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
    reply_to: int | None = None

    @model_validator(mode="after")
    def _requires_a_carrier(self) -> SendMessageRequest:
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
    one of the block's declared affordances, or, for `confirmation`, the
    reserved `"confirm"`/`"cancel"` (architecture §5)."""

    model_config = ConfigDict(extra="forbid")

    message_id: int
    action_id: str
    values: dict[str, str | int | float | None] | None = None


__all__ = [
    "Action",
    "ActionRequest",
    "Block",
    "BlockBase",
    "ButtonsBlock",
    "ButtonsPayload",
    "CardBlock",
    "CardPayload",
    "ConfirmationBlock",
    "ConfirmationPayload",
    "FormBlock",
    "FormField",
    "FormFieldBase",
    "FormPayload",
    "FormRow",
    "Message",
    "MessageMeta",
    "MessagesPage",
    "MetaBase",
    "NumberField",
    "ReplyQuote",
    "ReplyThumbnail",
    "Role",
    "SendMessageRequest",
    "TextField",
]
