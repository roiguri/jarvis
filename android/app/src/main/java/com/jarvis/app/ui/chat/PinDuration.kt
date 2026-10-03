package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val HOUR_MILLIS = 60L * 60L * 1000L
private const val DAY_MILLIS = 24L * HOUR_MILLIS

/** How long a pin lasts, as the duration drawer offers it. [lifetimeMillis] null is "until unpinned". */
enum class PinDuration(val label: String, val lifetimeMillis: Long?) {
    HOURS_24("24 hours", DAY_MILLIS),
    DAYS_7("7 days", 7 * DAY_MILLIS),
    DAYS_30("30 days", 30 * DAY_MILLIS),
    UNTIL_UNPINNED("Until I unpin it", null),
    ;

    /** What the toast says once this duration is chosen. */
    val toastText: String get() = if (lifetimeMillis == null) "Pinned" else "Pinned for $label"

    /** The instant this duration runs out when chosen at [now], or null when it never does. */
    fun expiresAt(now: Long): Long? = lifetimeMillis?.let { now + it }
}

/**
 * The right-hand detail on a duration option — when the pin would lapse if chosen at [now] — or
 * null for a duration that never lapses.
 *
 * The 24 hour option names a time of day ("Until tomorrow, 10:14 AM"), because that is the one
 * whose answer is not obvious; the longer ones name only the date. The day word is compared on
 * calendar dates in [zone], not by counting 24-hour spans, so a day with a clock change still
 * reads "tomorrow" when that is what the wall calendar says. Pure, like [formatMessageTime], so a
 * test can hand it a zone and a locale.
 */
internal fun pinUntilDetail(
    duration: PinDuration,
    now: Long,
    is24Hour: Boolean,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String? {
    val expiresAt = duration.expiresAt(now) ?: return null
    val expiry = Instant.ofEpochMilli(expiresAt).atZone(zone)
    if (duration != PinDuration.HOURS_24) {
        return "Until " + DateTimeFormatter.ofPattern("EEE, MMM d", locale).format(expiry)
    }
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day = when (expiry.toLocalDate()) {
        today -> "today"
        today.plusDays(1) -> "tomorrow"
        else -> DateTimeFormatter.ofPattern("EEE, MMM d", locale).format(expiry)
    }
    val time = DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a", locale).format(expiry)
    return "Until $day, $time"
}

/**
 * Whether Pin is offered for [selected]: exactly one message, already synced (a pin is keyed by
 * the hub's id, which an unsent row does not have), and not already pinned. [pinnedServerIds] is
 * the set of pins live right now.
 */
internal fun selectionCanPin(selected: List<CachedMessage>, pinnedServerIds: Set<Int>): Boolean {
    val serverId = selected.singleOrNull()?.serverId ?: return false
    return serverId !in pinnedServerIds
}

/**
 * Whether Unpin is offered for [selected]: exactly one synced message with a live pin. It is the
 * exact complement of [selectionCanPin] on a single synced message, so the two take the one slot
 * by turns and never both show.
 */
internal fun selectionCanUnpin(selected: List<CachedMessage>, pinnedServerIds: Set<Int>): Boolean {
    val serverId = selected.singleOrNull()?.serverId ?: return false
    return serverId in pinnedServerIds
}

/**
 * The messages [selectedIds] names, from the loaded page window plus [pinned]. A message selected
 * from the pinned bar can lie outside the window, and Copy, Share and the pin actions read the
 * selection from here rather than from the window alone, so they act on it all the same. A message
 * in both is taken from the window.
 */
internal fun resolveSelected(
    selectedIds: Set<Long>,
    window: List<CachedMessage>,
    pinned: List<CachedMessage>,
): List<CachedMessage> {
    if (selectedIds.isEmpty()) return emptyList()
    val inWindow = window.filter { it.localId in selectedIds }
    val found = inWindow.mapTo(HashSet()) { it.localId }
    return inWindow + pinned.filter { it.localId in selectedIds && it.localId !in found }
}

/** Whether a selection names ids but [resolved] found no message for any of them. */
internal fun selectionResolvedToNothing(selectedIds: Set<Long>, resolved: List<CachedMessage>): Boolean =
    selectedIds.isNotEmpty() && resolved.isEmpty()
