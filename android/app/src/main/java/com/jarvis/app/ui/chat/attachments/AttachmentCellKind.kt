package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.Attachment

/** Which cell an attachment's wire `kind` renders as. */
internal enum class AttachmentCellKind { IMAGE, FILE, AUDIO, UNSUPPORTED }

/**
 * The kind→cell mapping. `"image"` gets the inline cell, `"file"` (video, PDF, and everything
 * else non-image/non-audio) gets the named chip, `"audio"` gets the inline player; any kind a
 * future hub sends that this build doesn't know yet falls through to [UNSUPPORTED], the same
 * seam [FILE] and [AUDIO] each replaced for their own kind.
 */
internal fun cellKindFor(attachment: Attachment): AttachmentCellKind = when (attachment.kind) {
    "image" -> AttachmentCellKind.IMAGE
    "file" -> AttachmentCellKind.FILE
    "audio" -> AttachmentCellKind.AUDIO
    else -> AttachmentCellKind.UNSUPPORTED
}
