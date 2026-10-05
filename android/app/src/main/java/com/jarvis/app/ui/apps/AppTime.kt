package com.jarvis.app.ui.apps

import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * How long ago a timestamp was, in the coarsest true unit.
 *
 * **Parsed tolerantly on purpose.** Nothing validates these timestamps — the hub relays
 * the agent's payload without looking inside it — so a value that will not parse is
 * treated as "no time known" rather than as a reason to fail the row.
 */
fun formatAgo(timestamp: String?, now: Instant = Instant.now()): String {
    val instant = timestamp?.let {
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
