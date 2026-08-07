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
    .filter { it.role != TravelItemDto.ROLE_CONTINUATION }
    .filter { it.startTime != null || it.endTime != null }
    .sortedBy { scheduleMinutes(it) }
    .toList()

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

/** Whether a day has nothing to draw on its timeline. Reads the schedule alone: a day whose
 * only items are untimed has nothing on this screen to point to yet, so it reads the same as
 * a day with no items at all. */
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

/** The meta line under the day header: the full date, and how many stops the schedule holds
 * — singular at one, "nothing planned" rather than "0 stops" when there are none. */
fun dayMetaText(day: TravelDayDto): String {
    val date = fullDate(day.date)
    val count = stopCount(day)
    return when (count) {
        0 -> "$date · nothing planned"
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
