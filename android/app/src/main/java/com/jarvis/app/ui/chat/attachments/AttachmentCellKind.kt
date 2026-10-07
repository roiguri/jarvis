package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.isVideoMime

/** Which cell an attachment's wire `kind` renders as. */
internal enum class AttachmentCellKind { IMAGE, VIDEO, FILE, AUDIO, UNSUPPORTED }

/**
 * The kind→cell mapping. `"image"` gets the inline cell, a `"file"` whose type is a video gets
 * the video cell — video is a file on the wire and media in the app (ARCH §5) — any other
 * `"file"` (PDF, and everything else non-image/non-audio) gets the named chip, `"audio"` gets the inline player; any kind a
 * future hub sends that this build doesn't know yet falls through to [UNSUPPORTED], the same
 * seam [FILE] and [AUDIO] each replaced for their own kind.
 */
internal fun cellKindFor(attachment: Attachment): AttachmentCellKind = when (attachment.kind) {
    "image" -> AttachmentCellKind.IMAGE
    "file" -> if (isVideoMime(attachment.mimeType)) AttachmentCellKind.VIDEO else AttachmentCellKind.FILE
    "audio" -> AttachmentCellKind.AUDIO
    else -> AttachmentCellKind.UNSUPPORTED
}

/** Photos and videos — the kinds a message's grid and full-screen viewer page through together. */
internal fun isMediaCell(kind: AttachmentCellKind): Boolean = kind == AttachmentCellKind.IMAGE || kind == AttachmentCellKind.VIDEO
