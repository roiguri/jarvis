package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the list actually renders: messages, and the day dividers between them.
 *
 * The thread is a list of messages; the *screen* is a list of messages **and furniture**.
 * Keeping them different types is what stops the furniture from being smuggled into the
 * cache, the sync policy, or a cursor — none of which have any business knowing that a
 * Tuesday exists.
 */
sealed interface ThreadRow {
    /**
     * [epochDay] is carried rather than derived. The sticky pill has to know, on every frame
     * of a scroll, which day the topmost visible message belongs to — and re-parsing an
     * ISO-8601 string to answer that would put a date parser in the scroll loop. Null when the
     * timestamp could not be read.
     */
    data class Message(val message: CachedMessage, val epochDay: Long?) : ThreadRow

    data class DayDivider(val epochDay: Long, val label: String) : ThreadRow

    /**
     * The "N unread messages" band, above the first message newer than the read-cursor snapshot.
     * [count] is frozen at entry (§6c) — the divider holds its place and its number for the visit,
     * not sliding or recounting as you read past it or as new messages arrive.
     */
    data class UnreadDivider(val count: Int) : ThreadRow
}

/**
 * Insert a divider above the first message of each day.
 *
 * **Built in natural order — oldest first — and reversed by the caller for render.**
 * The list is `reverseLayout`, so a divider must sit at a HIGHER index than the messages it
 * introduces. Reasoning about that per-divider is precisely how it ends up backwards (this
 * file's own screen has two derivations that would be, and says so). So the inversion is
 * never reasoned about here: the rows are built the way a human reads them, and the screen
 * reverses them for the list. (The cache is newest-first, so the screen also feeds this a
 * reversed *view* to restore reading order — see `ChatScreen`; the walk below is unaffected.)
 *
 * A message whose `created_at` we cannot parse gets **no divider**, rather than a divider
 * labelled with a guess. It still renders — an unreadable timestamp is not a reason to hide
 * what somebody said.
 */
internal fun buildThreadRows(
    messages: List<CachedMessage>,
    today: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
    readSnapshot: Int? = null,
): List<ThreadRow> {
    // The unread divider sits directly above the first message the hub has seen that is newer than
    // the read-cursor snapshot. It shows only once a READ message is also loaded (some serverId
    // <= snapshot), which proves the boundary is inside the loaded window. Until backfill crosses
    // it — while the whole loaded window is still unread — the true first-unread may be older than
    // anything on hand, so a divider at the top of the window would be a guess that jumps upward as
    // older pages arrive. Suppress it until the mark is reached. Unsent rows (no serverId) are
    // never unread, so the divider never lands above one — nor above a synced row that is the
    // user's own (`role == "user"`): only a received message can be unread.
    //
    // The COUNT is computed from the loaded rows, not frozen at entry: the snapshot BOUNDARY is
    // frozen, so the count holds steady as you read past the divider, but reading it live off the
    // rows means it reflects the messages that were actually synced (a count captured before the
    // entry refresh would read a stale zero). A mid-visit arrival — rarer — does bump it.
    var unreadDividerAt = -1
    var unreadCount = 0
    if (readSnapshot != null) {
        val firstUnread = messages.indexOfFirst {
            it.serverId != null && it.serverId > readSnapshot && it.role != "user"
        }
        val hasReadAnchor = messages.any { it.serverId != null && it.serverId <= readSnapshot }
        if (firstUnread >= 0 && hasReadAnchor) {
            unreadDividerAt = firstUnread
            unreadCount = messages.count {
                it.serverId != null && it.serverId > readSnapshot && it.role != "user"
            }
        }
    }

    val rows = ArrayList<ThreadRow>(messages.size + 5)
    var lastDay: LocalDate? = null

    for ((i, message) in messages.withIndex()) {
        val day = messageDay(message.createdAt, zone)
        if (day != null && day != lastDay) {
            rows.add(ThreadRow.DayDivider(day.toEpochDay(), dayLabel(day, today, locale)))
            lastDay = day
        }
        // Below the day divider, directly above the first unread message.
        if (i == unreadDividerAt) rows.add(ThreadRow.UnreadDivider(unreadCount))
        rows.add(ThreadRow.Message(message, day?.toEpochDay()))
    }
    return rows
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
