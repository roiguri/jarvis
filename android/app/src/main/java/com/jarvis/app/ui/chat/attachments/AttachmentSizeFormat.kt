package com.jarvis.app.ui.chat.attachments

import java.util.Locale

private const val BYTES_PER_KB = 1024
private const val BYTES_PER_MB = 1024 * 1024

/**
 * The file chip's `size · TYPE` meta line, human-scale (design "G · document"): under 1 KB
 * shows raw bytes, under 1 MB rounds to a whole kilobyte, and everything at or above 1 MB
 * shows one decimal place of megabytes. [Locale.ROOT] pins the decimal point regardless of
 * device locale — a comma-decimal locale would otherwise read "1,2 MB" as a different number.
 */
internal fun formatAttachmentSize(bytes: Int): String = when {
    bytes < BYTES_PER_KB -> "$bytes B"
    bytes < BYTES_PER_MB -> "${Math.round(bytes / BYTES_PER_KB.toDouble())} KB"
    else -> String.format(Locale.ROOT, "%.1f MB", bytes / BYTES_PER_MB.toDouble())
}
