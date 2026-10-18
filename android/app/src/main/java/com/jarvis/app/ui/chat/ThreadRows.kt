package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The furniture carried by one message: the day header and the unread band drawn above it.
 * The thread has exactly one list item per message, so this rides on the message instead of
 * being an item of its own.
 *
 * [epochDay] is carried rather than re-derived by the sticky pill, which needs it on every
 * frame of a scroll; null when the timestamp could not be read.
 */
internal data class Decoration(
    val epochDay: Long?,
    /** The day header's text, or null when this message opens no day (or cannot yet tell). */
    val dayLabel: String?,
    val unreadHeader: Boolean,
) {
    val hasHeader: Boolean get() = dayLabel != null || unreadHeader
}

/**
 * Decide the headers of the message at [index] in [slots] (newest-first, null = unloaded), against
 * its **older** neighbour — the next position.
 *
 * A day header means the day changed against what is older, so while that neighbour is still an
 * unloaded slot there is nothing to compare against and none is drawn: showing one would put up a
 * date break that vanishes when the page loads. The oldest message in the cache has no slot after
 * it and opens its day unconditionally. A message whose `created_at` cannot be read gets no day
 * header rather than one labelled with a guess; if only the neighbour's cannot be read, the day is
 * treated as changed. It still renders — an unreadable timestamp is not a reason to hide what
 * somebody said.
 *
 * The unread band is drawn on the one message whose server id is [unreadBoundaryId]. Waiting
 * on a neighbour is not needed for it: the boundary is already a specific message.
 */
internal fun decorate(
    item: CachedMessage,
    slots: List<CachedMessage?>,
    index: Int,
    unreadBoundaryId: Int?,
    today: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): Decoration {
    val day = messageDay(item.createdAt, zone)
    val nothingOlder = index + 1 >= slots.size
    val older = slots.getOrNull(index + 1)
    val opensDay = day != null &&
        (nothingOlder || (older != null && messageDay(older.createdAt, zone) != day))
    return Decoration(
        epochDay = day?.toEpochDay(),
        dayLabel = if (opensDay) dayLabel(day!!, today, locale) else null,
        unreadHeader = unreadBoundaryId != null && item.serverId == unreadBoundaryId,
    )
}

/** Whether the message at [index] carries a header; an unloaded slot carries none. */
internal fun headerAt(
    slots: List<CachedMessage?>,
    index: Int,
    unreadBoundaryId: Int?,
    today: LocalDate,
    zone: ZoneId,
): Boolean = slots[index]?.let { decorate(it, slots, index, unreadBoundaryId, today, zone).hasHeader } ?: false

/**
 * The server id of the oldest unread message in [slots] (newest-first, null = unloaded), or null
 * when the band must not show yet.
 *
 * It shows only once a READ message is also loaded (some serverId <= [snapshot]), which proves
 * the boundary is inside what is loaded. Until backfill crosses it — while everything loaded is
 * still unread — the true first-unread may be older than anything on hand, so a band on the
 * oldest loaded message would be a guess that jumps upward as older pages arrive. Unsent rows
 * (no serverId) are never unread, nor is a synced row that is the user's own: only a received
 * message can be unread.
 */
internal fun unreadBoundaryId(slots: List<CachedMessage?>, snapshot: Int?): Int? {
    if (snapshot == null) return null
    val firstUnread = slots.lastOrNull {
        it != null && ReadSession.isUnread(it.serverId, it.role, snapshot)
    } ?: return null
    val hasReadAnchor = slots.any { it?.serverId != null && it.serverId <= snapshot }
    return if (hasReadAnchor) firstUnread.serverId else null
}

/**
 * Which edge of a selected message borders an ALSO-selected neighbour — what `MessageRow`'s
 * tint reads to bridge a run into one band instead of drawing the isolated shape on every row.
 */
internal data class RunEdges(val mergeAbove: Boolean, val mergeBelow: Boolean)

/**
 * Run edges for every selected message, keyed by `localId`. [items] is the list as drawn,
 * newest-first, with null for an unloaded slot.
 *
 * A run is broken by anything drawn between two messages: an unloaded slot (its message is
 * unknown) and a header, which sits above the message that carries it, between that message
 * and its older neighbour. [headerOf] answers whether the message at an index carries one.
 */
internal fun runEdges(
    items: List<CachedMessage?>,
    selectedIds: Set<Long>,
    headerOf: (index: Int) -> Boolean,
): Map<Long, RunEdges> {
    if (selectedIds.isEmpty()) return emptyMap()
    return buildMap {
        for (i in items.indices) {
            val message = items[i] ?: continue
            if (message.localId !in selectedIds) continue
            // Older neighbour is the next index; the header between the two is carried by `i`.
            val older = items.getOrNull(i + 1)
            val olderSelected = older != null && older.localId in selectedIds && !headerOf(i)
            // Newer neighbour is the previous index; the header between the two is carried by it.
            val newer = items.getOrNull(i - 1)
            val newerSelected = newer != null && newer.localId in selectedIds && !headerOf(i - 1)
            put(message.localId, RunEdges(mergeAbove = olderSelected, mergeBelow = newerSelected))
        }
    }
}

/**
 * Which calendar day a message belongs to, **in the reader's zone**.
 *
 * `created_at` is UTC. Bucketing on it directly is the bug that looks completely correct:
 * a message sent at 01:30 in Israel (UTC+3) carries a UTC date of *the previous day*, so it
 * files itself under yesterday's divider. It is wrong for three hours out of every
 * twenty-four and invisible to anyone who tests during the working day.
 */
internal fun messageDay(createdAt: String, zone: ZoneId): LocalDate? =
    parseInstant(createdAt)?.atZone(zone)?.toLocalDate()

/**
 * Today / Yesterday / a date.
 *
 * **No weekday tier**: a "day name within the last week" tier can render "Wednesday" for a
 * message three days old *and* for one ten days old, and the label cannot tell you which. A
 * date never lies about that. The two tiers it keeps — "Mar 15" within the year, "Mar 15,
 * 2025" outside it — cover the rest.
 *
 * The words are English, permanently — Hebrew support means Hebrew *content*, not a Hebrew
 * *app*. The month and number order still follow the device's locale.
 */
internal fun dayLabel(day: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): String =
    when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        // The year is dropped only when it is the CURRENT year — not when it merely matches
        // the message before it. A thread spanning a new year would otherwise render two
        // Decembers and two Januaries with nothing to tell them apart.
        else -> {
            val pattern = if (day.year == today.year) "MMM d" else "MMM d, yyyy"
            DateTimeFormatter.ofPattern(pattern, locale).format(day)
        }
    }
