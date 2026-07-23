"""The attachment contract: `Attachment`, the wire shape for one uploaded
blob (architecture §5, *Composing a message* / *Blocks*).

`kind` is the hub's own classification, derived from the declared mime type
at upload — never sent by the caller — and it is what the client switches on
to pick a render path: `image` inline, `audio` an inline player, everything
else (video, PDF, ...) a file chip. There is no `video` or `document` kind:
a file arriving two different ways would leave the client with no rule for
choosing (architecture §5).

`duration_ms` (audio) and `width`/`height`/`blur_preview` (image) are
uploader-computed passthrough: the hub carries them and decodes nothing
(architecture §4). All four are optional — an uploader that omits them
degrades the client to placeholder-then-measure, never a hard error.

`filename` differs from those four: the hub itself captures it, off the
multipart part header, rather than trusting an uploader-supplied field —
see `routes/attachments.py`'s `upload_attachment_core`. Optional, since a
part can arrive with no filename; the client falls back to a type label.
"""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, ConfigDict

from ..contract import contract_model
from ..ids import AttachmentId

AttachmentKind = Literal["image", "audio", "file"]


@contract_model
class Attachment(BaseModel):
    """One uploaded blob, as it rides `attachments[]` on a `Message` or the
    response of `POST /v1/attachments`."""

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
