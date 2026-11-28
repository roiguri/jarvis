"""Wire shape for an uploaded attachment blob."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, ConfigDict

from .ids import AttachmentId

AttachmentKind = Literal["image", "audio", "file"]


class Attachment(BaseModel):
    """One uploaded blob, as it rides `attachments[]` on a `Message` or upload response."""

    model_config = ConfigDict(extra="forbid")

    id: AttachmentId
    kind: AttachmentKind
    mime_type: str
    size: int
    filename: str | None = None
    duration_ms: int | None = None
    width: int | None = None
    height: int | None = None
    blur_preview: str | None = None
