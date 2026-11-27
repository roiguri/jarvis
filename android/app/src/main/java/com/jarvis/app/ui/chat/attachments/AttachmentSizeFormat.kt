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

/**
 * Same formatting, for a locally picked file's own [Long] byte count — a provider's `SIZE`
 * column reads as a `Long`, and a pick this app never uploaded has no wire `Int` to read
 * instead. Null (a provider that never reported one) stays null rather than a guessed size;
 * coerced into `Int` range first since nothing this app handles approaches it in practice (the
 * hub's own upload cap is 50 MB) and [formatAttachmentSize] already takes an `Int`.
 */
internal fun formatAttachmentSize(bytes: Long?): String? =
    bytes?.let { formatAttachmentSize(it.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()) }
