"""Attachment wire shape — imported from `jarvis_bot_contract` and registered
on the `/v1/*` client contract because `Attachment` also rides `/v1/messages`
and `POST /v1/attachments`."""

from __future__ import annotations

from jarvis_bot_contract import Attachment, AttachmentKind

from ..contract import contract_model

contract_model(Attachment)

__all__ = ["Attachment", "AttachmentKind"]
