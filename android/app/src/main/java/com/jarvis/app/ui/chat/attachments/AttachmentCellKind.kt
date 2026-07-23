package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.Attachment

/** Which cell an attachment's wire `kind` renders as. */
internal enum class AttachmentCellKind { IMAGE, UNSUPPORTED }

/**
 * The kind→cell mapping. Only `"image"` has a real cell today; every other kind — `"audio"`,
 * `"file"`, and any kind a future hub sends that this build doesn't know yet — falls through
 * to [UNSUPPORTED], the same seam a real per-kind cell will replace one at a time.
 */
internal fun cellKindFor(attachment: Attachment): AttachmentCellKind =
    if (attachment.kind == "image") AttachmentCellKind.IMAGE else AttachmentCellKind.UNSUPPORTED
