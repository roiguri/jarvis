package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.Attachment

/** Which cell an attachment's wire `kind` renders as. */
internal enum class AttachmentCellKind { IMAGE, FILE, UNSUPPORTED }

/**
 * The kind→cell mapping. `"image"` gets the inline cell, `"file"` (video, PDF, and everything
 * else non-image/non-audio) gets the named chip; `"audio"` — the player is its own later
 * feature — and any kind a future hub sends that this build doesn't know yet both fall through
 * to [UNSUPPORTED], the same seam [FILE] just replaced for its own kind.
 */
internal fun cellKindFor(attachment: Attachment): AttachmentCellKind = when (attachment.kind) {
    "image" -> AttachmentCellKind.IMAGE
    "file" -> AttachmentCellKind.FILE
    else -> AttachmentCellKind.UNSUPPORTED
}
