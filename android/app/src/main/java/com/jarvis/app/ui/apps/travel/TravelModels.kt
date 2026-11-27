package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
import com.jarvis.app.data.apps.TravelTripDto
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** The two halves of the trip screen. */
enum class TravelTab { ITINERARY, WISHLIST }

/**
 * How the itinerary half is being read: a day at a time, or the trip's weeks at once.
 *
 * Both draw the same tile, which is why this is a lens rather than a destination — nothing is
 * fetched when it changes, and the two can never disagree about the trip.
 */
enum class TravelLens { ITINERARY, OVERVIEW }

/**
 * Which half the screen opens on. A trip with no dates has no days either — a day span is
 * seeded from the trip's start date, and nothing may be scheduled into a trip that has none —
 * so the wishlist is the only half it can fill. Takes the position rather than the trip for
 * the same reason [defaultDayIndex] does: it is the only field the answer turns on.
 */
fun defaultTravelTab(position: String?): TravelTab =
    if (position == TravelTripDto.POSITION_UNDATED) TravelTab.WISHLIST else TravelTab.ITINERARY

/** The days a trip actually shows. Days outside the trip window still carry the items that
 * touch them, but are never drawn themselves, so every other function here takes this list
 * rather than [TravelTileDto]'s raw one. */
fun inWindowDays(days: List<TravelDayDto>): List<TravelDayDto> = days.filterNot { it.outsideWindow }

/**
 * Which day the strip opens on: the trip's own `is_today` day while the trip is under way,
 * the first day otherwise. Falls back to the first day if a `during` trip's `is_today` day
 * was itself filtered out as out-of-window, which the payload should never produce but which
 * this function has no way to rule out on its own.
 */
fun defaultDayIndex(days: List<TravelDayDto>, position: String): Int {
    if (position == TravelTripDto.POSITION_DURING) {
        val todayIndex = days.indexOfFirst { it.isToday }
        if (todayIndex >= 0) return todayIndex
    }
    return 0
}

/**
 * A day's items, ordered as a schedule rather than as the payload sent them — the clock
 * position each occupies *on this day*, not the item's own start time overall. An item
 * arriving on this day sorts by when it lands; one departing sorts by when it leaves.
 * `continuation` has no moment of its own — it belongs to the day's frame, not a slot on the
 * timeline — and an item with neither time set is not late in the day, it is off the clock
 * entirely, so both are left out here rather than sorted to an edge.
 *
 * Pure and independent of Compose so the ordering is provable without a screen to draw it on.
 */
fun scheduleOrder(items: List<TravelItemDto>): List<TravelItemDto> = items
    .asSequence()
    .filter(::isScheduled)
    .sortedBy { scheduleMinutes(it) }
    .toList()

/** Whether an item holds a clock position on the day it is drawn on, which is what a timeline
 * row is. Extracted so [untimedItems] can be defined as what this and [isFrameEvent] leave. */
private fun isScheduled(item: TravelItemDto): Boolean =
    item.role != TravelItemDto.ROLE_CONTINUATION && (item.startTime != null || item.endTime != null)

/**
 * A day's items that are on no clock at all — an errand nobody has scheduled, rather than
 * something late in the day.
 *
 * **Defined as what the other two readings leave**, never by a role test of its own. A day's
 * items are read three times — the timeline, the frame, the drawer — and the day those three
 * are written independently is the day one item is drawn twice and another nowhere. Stated as
 * a complement, the three partition the day by construction: [isFrameEvent] is true only where
 * [isScheduled] is false, so nothing can fall into both and nothing can fall out of all three.
 */
fun untimedItems(day: TravelDayDto): List<TravelItemDto> =
    day.items.filterNot { isScheduled(it) || isFrameEvent(it) }

/** The pill beside the day-meta line. **The count is the whole of it** — the meta line it sits on
 * has just said how many stops the day holds, so "more" is read against that number and needs no
 * second explanation of what these items are. The drawer's own heading is where that is said. */
fun untimedPillText(count: Int): String = "$count more"

/**
 * The single instant an item occupies on the day it is drawn on. `end` reads its arrival
 * first, since that is the moment this day sees; every other role reads its departure first.
 * Each falls back to the other field only if its own is missing, which the payload's own
 * nullability allows even though the ordinary case never needs it.
 */
private fun scheduleMinutes(item: TravelItemDto): Int {
    val primary = if (item.role == TravelItemDto.ROLE_END) item.endTime else item.startTime
    val fallback = if (item.role == TravelItemDto.ROLE_END) item.startTime else item.endTime
    return minutesOfDay(primary ?: fallback)
}

/** `"HH:mm"` to minutes past midnight. Malformed input has no honest position on a
 * schedule, so it sorts first rather than throwing and taking the whole day down with it. */
private fun minutesOfDay(time: String?): Int {
    if (time == null) return Int.MIN_VALUE
    val parts = time.split(":")
    val hour = parts.getOrNull(0)?.toIntOrNull() ?: return Int.MIN_VALUE
    val minute = parts.getOrNull(1)?.toIntOrNull() ?: return Int.MIN_VALUE
    return hour * 60 + minute
}

/** How many stops a day counts for its meta line — the schedule, not the raw item list, so
 * an all-day continuation pinned to the frame is never counted as one. */
fun stopCount(day: TravelDayDto): Int = scheduleOrder(day.items).size

/**
 * Whether a day has nothing to draw on its timeline. **Reads the schedule alone** — untimed
 * items do not save a day from this, because the panel is what stands in for the timeline and
 * the timeline is exactly what such a day has none of.
 *
 * The panel says *nothing planned*, which stays true beside a drawer: those items are on this
 * day and are not planned *for an hour of it*. The pill on the line above is what keeps the
 * pairing honest — it is drawn from the same list, so the panel never appears alone on a day
 * that has something.
 */
fun isDayEmpty(day: TravelDayDto): Boolean = stopCount(day) == 0

private val WEEKDAY_DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** `"14 Apr"` — the weekday stripped, for the day chip and the empty-day copy, both of which
 * say which day it is by position or by title rather than by name. */
fun shortDate(isoDate: String): String = LocalDate.parse(isoDate).format(WEEKDAY_DAY_MONTH)

/** `"Tue 14 Apr"` — the full date, for the meta line under the day header, which has nothing
 * else on screen naming the weekday the way the strip's own selection already does. */
fun fullDate(isoDate: String): String {
    val date = LocalDate.parse(isoDate)
    val weekday = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
    return "$weekday ${date.format(WEEKDAY_DAY_MONTH)}"
}

/** The day strip chip's first line. `day_number` is read here rather than the day's index in
 * the list, since the list is already filtered to in-window days and an index would silently
 * renumber around a payload gap. Falls back to the date alone on the guard case where a
 * number is missing from an in-window day. */
fun dayChipLabel(day: TravelDayDto): String = day.dayNumber?.let { "Day $it" } ?: shortDate(day.date)

/**
 * The meta line under the day header: the full date, and how many stops the schedule holds —
 * singular at one.
 *
 * **A day whose only items are untimed drops the clause entirely** and is the date alone. It has
 * no stops, so there is no honest count to give: "nothing planned" is already said by the panel
 * below, and saying it twice on one screen makes the line look like a caption for the pill
 * beside it. "0 stops" reads as a figure that failed to arrive rather than as a fact.
 *
 * **So this does not read [isDayEmpty]**, though both turn on the same count. The panel is about
 * the timeline; this line is about what the day holds, and the untimed drawer is part of that.
 */
fun dayMetaText(day: TravelDayDto): String {
    val date = fullDate(day.date)
    return when (val count = stopCount(day)) {
        0 -> if (untimedItems(day).isEmpty()) "$date · nothing planned" else date
        1 -> "$date · 1 stop"
        else -> "$date · $count stops"
    }
}

/** The empty-day panel's title: today reads as an open day, not an absence. */
fun emptyDayTitle(day: TravelDayDto): String =
    if (day.isToday) "Nothing planned for today" else "Nothing planned for ${shortDate(day.date)}"

/** The empty-day panel's subtitle, paired with [emptyDayTitle]. */
fun emptyDaySubtitle(day: TravelDayDto): String =
    if (day.isToday) "The day is wide open." else "A free day. Ask Jarvis to fill it in."
