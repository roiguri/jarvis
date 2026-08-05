package com.jarvis.app.ui.apps.memory

import java.time.Instant
import java.time.format.DateTimeParseException
import kotlin.math.roundToInt

/**
 * A file's size, at the precision a reader can actually use.
 *
 * Byte counts are shown to a person, not to a disk: the difference between 34,201 and
 * 34,255 bytes is noise, and one decimal place past a kilobyte is where it stops mattering.
 */
fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> {
        val kb = bytes / 1024.0
        if (kb < 10) "${(kb * 10).roundToInt() / 10.0} KB" else "${kb.roundToInt()} KB"
    }
    else -> {
        val mb = bytes / (1024.0 * 1024.0)
        "${(mb * 10).roundToInt() / 10.0} MB"
    }
}

/**
 * How long ago a file was written, in the coarsest true unit.
 *
 * **Parsed tolerantly on purpose.** Nothing validates these timestamps — the hub relays
 * the agent's payload without looking inside it — so a value that will not parse is
 * treated as "no time known" rather than as a reason to fail the row.
 */
fun formatModified(modified: String?, now: Instant = Instant.now()): String {
    val instant = modified?.let {
        try {
            Instant.parse(it)
        } catch (_: DateTimeParseException) {
            null
        }
    } ?: return ""

    val seconds = (now.epochSecond - instant.epochSecond).coerceAtLeast(0)
    return when {
        seconds < 60 -> "just now"
        seconds < 3600 -> "${seconds / 60} min ago"
        seconds < 86_400 -> "${seconds / 3600} h ago"
        seconds < 172_800 -> "yesterday"
        seconds < 2_592_000 -> "${seconds / 86_400} days ago"
        else -> "${(seconds / 2_592_000).coerceAtLeast(1)} months ago"
    }
}

/** The meta line under a file's name: what it costs, and when it last changed. */
fun fileMeta(size: Long?, modified: String?, now: Instant = Instant.now()): String {
    val parts = listOfNotNull(
        size?.let(::formatSize),
        formatModified(modified, now).takeIf { it.isNotEmpty() }?.let { "updated $it" },
    )
    return parts.joinToString(" · ")
}
