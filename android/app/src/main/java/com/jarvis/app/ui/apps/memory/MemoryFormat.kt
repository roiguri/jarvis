package com.jarvis.app.ui.apps.memory

import com.jarvis.app.ui.apps.formatAgo
import java.time.Instant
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

/** The meta line under a file's name: what it costs, and when it last changed. */
fun fileMeta(size: Long?, modified: String?, now: Instant = Instant.now()): String {
    val parts = listOfNotNull(
        size?.let(::formatSize),
        formatAgo(modified, now).takeIf { it.isNotEmpty() }?.let { "updated $it" },
    )
    return parts.joinToString(" · ")
}
