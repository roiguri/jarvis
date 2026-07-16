"""The bot API's wire models.

`BotUpdate` is one item the agent fetches from `GET /bot/v1/updates`. It
embeds the whole `Message` — the agent needs the content to run a turn, and
Telegram's `getUpdates` carries the message inline for the same reason. Only
`type: "message"` exists: the literal lists what the hub actually enqueues, so
a value nothing produces yet would be a kind the agent could never receive.

`update_id` is the offset key (`bot_updates.id`): the agent's next poll at
`offset = update_id + 1` acks this update and everything below it (architecture
§5). It is a receipt of receipt, not of processing — the ack means the agent
*has* the update, never that it finished the turn (§7).
"""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel

from ..contract import contract_model
from ..messages.models import Message


@contract_model
class BotUpdate(BaseModel):
    update_id: int
    type: Literal["message"]
    message: Message
