package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.Attachment

/** Which tint family a file chip's type icon paints from (design "G · document"). */
internal enum class FileTypeTint { PDF, VIDEO, GENERIC }

/** The chip's type label (e.g. "PDF", "MP4") and which [FileTypeTint] its icon draws. */
internal data class FileTypeInfo(val label: String, val tint: FileTypeTint)

private val VIDEO_EXTENSIONS = setOf("mp4", "mov", "mkv", "webm", "avi", "m4v")

/**
 * The icon label's ceiling — it reads "PDF"/"MP4"/"DOCX" inside a 42dp square, not a sentence;
 * an unusual multi-segment mime subtype (`vnd.openxmlformats-officedocument...`) gets clipped
 * to this rather than overflowing the icon.
 */
private const val MAX_TYPE_LABEL_LENGTH = 4

/**
 * The filename's extension, verbatim — no dot, `null` when there is none. Shared by
 * [fileTypeInfo] (labels the icon) and `attachmentCacheFile` (names the cached copy on disk),
 * so there is exactly one reading of "what's the extension", not two that could drift.
 * **Unsanitized** — a caller that writes this to the filesystem (unlike a caller that only
 * ever renders it as text) must sanitize it itself; a filename is uploader-supplied and
 * untrusted.
 */
internal fun fileExtension(filename: String?): String? =
    filename?.substringAfterLast('.', missingDelimiterValue = "")?.takeIf { it.isNotBlank() }

/**
 * Derives the chip's type label + tint from a `mime_type` and, when present, a real filename's
 * extension. The extension wins when both are available — it is what the filename itself
 * already shows the user (a "Lease-2026.pdf" reads as a PDF regardless of what the uploader
 * declared as `mime_type`); a missing filename falls back to the mime subtype
 * (`application/zip` → "ZIP"), and a subtype that says nothing (`octet-stream`) falls back once
 * more, to the generic "FILE" — never a blank label. Capped to [MAX_TYPE_LABEL_LENGTH]: the
 * label only ever needs to render inside the icon square, not survive whatever length a
 * `mime_type` or `filename` happens to carry.
 *
 * Takes the two raw fields rather than an [Attachment] so a local pick — staged before it has
 * one — reads off the same derivation as a hub-confirmed attachment (see the [Attachment]
 * overload below); there is exactly one reading of "what type is this", not two that could drift.
 */
internal fun fileTypeInfo(mimeType: String, filename: String?): FileTypeInfo {
    val normalizedMimeType = mimeType.substringBefore(';').trim()
    val extension = fileExtension(filename)

    val label = (extension ?: mimeSubtypeLabel(normalizedMimeType)).uppercase().take(MAX_TYPE_LABEL_LENGTH)

    val tint = when {
        normalizedMimeType.equals("application/pdf", ignoreCase = true) || extension.equals("pdf", ignoreCase = true) ->
            FileTypeTint.PDF
        normalizedMimeType.startsWith("video/", ignoreCase = true) ||
            (extension != null && extension.lowercase() in VIDEO_EXTENSIONS) -> FileTypeTint.VIDEO
        else -> FileTypeTint.GENERIC
    }
    return FileTypeInfo(label, tint)
}

/** [fileTypeInfo] off a hub-confirmed [Attachment]'s own `mime_type`/`filename`. */
internal fun fileTypeInfo(attachment: Attachment): FileTypeInfo = fileTypeInfo(attachment.mimeType, attachment.filename)

private fun mimeSubtypeLabel(mimeType: String): String {
    val subtype = mimeType.substringAfter('/', missingDelimiterValue = mimeType).substringBefore('+')
    return if (subtype.isBlank() || subtype.equals("octet-stream", ignoreCase = true)) "FILE" else subtype
}

/**
 * The chip's filename line — the real filename when one is known, or a type-based fallback
 * ("PDF file") when it is not (§7b honest UX: never blank, never a name that was never given).
 * Takes the raw filename for the same reason [fileTypeInfo] does — a local pick reads off the
 * same derivation a hub-confirmed [Attachment] gets (see the overload below).
 */
internal fun displayFileName(filename: String?, typeLabel: String): String = filename ?: "$typeLabel file"

/** [displayFileName] off a hub-confirmed [Attachment]'s own `filename`. */
internal fun displayFileName(attachment: Attachment, typeLabel: String): String =
    displayFileName(attachment.filename, typeLabel)
