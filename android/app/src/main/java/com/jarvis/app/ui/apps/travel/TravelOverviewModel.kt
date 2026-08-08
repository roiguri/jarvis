package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelDayDto
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * One date in the overview grid, and whether the trip covers it.
 *
 * A week is drawn whole, so a trip starting on a Wednesday still draws the Sunday before it. Those
 * cells are dimmed and answer no touch: the itinerary drops days outside the window entirely, and a
 * cell claiming one would be the two lenses contradicting each other about the same trip.
 */
data class TravelOverviewCell(val date: LocalDate, val inTrip: Boolean)

/** One column of the grid: the Sunday it opens on, and its seven days in order. */
data class TravelOverviewWeek(val start: LocalDate, val cells: List<TravelOverviewCell>)

/**
 * The row rail, Sunday first. Two letters repeat, which a single-letter rail cannot avoid and does
 * not need to: the column headings carry real dates, so the rail only has to say *which row is
 * which* against the row above it.
 */
val TRAVEL_OVERVIEW_WEEKDAYS: List<String> = listOf("S", "M", "T", "W", "T", "F", "S")

/**
 * The trip's weeks, Sunday to Saturday, as grid columns.
 *
 * **Bucketed from the days the payload sent, never from a device clock** — the whole travel screen
 * reads the agent's dates and this is no exception. Only weeks a trip day falls in are produced, so
 * "weeks with nothing in them are hidden" needs no separate filter and a trip with a gap in its
 * days cannot draw an empty column.
 *
 * Takes the in-window list ([inWindowDays]), so an `outside_window` day an item merely touches
 * never pulls an extra week into the grid.
 */
fun overviewWeeks(days: List<TravelDayDto>): List<TravelOverviewWeek> {
    val tripDates = days.mapTo(sortedSetOf()) { LocalDate.parse(it.date) }
    return tripDates
        .map(::weekStart)
        .distinct()
        .map { start ->
            TravelOverviewWeek(
                start = start,
                cells = (0L..6L).map { offset ->
                    val date = start.plusDays(offset)
                    TravelOverviewCell(date = date, inTrip = date in tripDates)
                },
            )
        }
}

/**
 * The Sunday a date belongs to. `DayOfWeek.value` counts Monday as 1 through Sunday as 7, so the
 * remainder is the offset back to Sunday and Sunday itself lands on zero.
 */
private fun weekStart(date: LocalDate): LocalDate =
    date.minusDays(date.dayOfWeek.value.toLong() % 7L)

/**
 * How many week columns fit. Derived from the width actually available rather than fixed at the two
 * a portrait phone holds, so landscape and a tablet draw more columns instead of stretching two —
 * and a cell is never squeezed below the width its bed name and tags need.
 *
 * Plain numbers rather than `Dp` so the arithmetic is provable without Compose. At least one column
 * always: a screen too narrow for the minimum still has to draw something.
 */
fun overviewColumnCount(availableDp: Int, minColumnDp: Int, gapDp: Int): Int =
    ((availableDp + gapDp) / (minColumnDp + gapDp)).coerceAtLeast(1)

/**
 * The weeks split into pages of [columns].
 *
 * **A trip whose weeks all fit is a single page**, which is what the arrows read to decide whether
 * to appear at all — there is no month behind this grid to page into, only the trip's own weeks.
 */
fun overviewPages(weeks: List<TravelOverviewWeek>, columns: Int): List<List<TravelOverviewWeek>> =
    if (weeks.isEmpty()) emptyList() else weeks.chunked(columns.coerceAtLeast(1))

/**
 * The page to open on: the one holding the trip's own `is_today` day while a trip is under way, the
 * first otherwise — the same answer [defaultDayIndex] gives the strip, for the same reason. Falls
 * back to the first page if that day is in none of them, which the payload should not produce.
 */
fun defaultOverviewPage(pages: List<List<TravelOverviewWeek>>, days: List<TravelDayDto>): Int {
    val today = days.firstOrNull { it.isToday }?.date?.let(LocalDate::parse) ?: return 0
    val index = pages.indexOfFirst { page -> page.any { week -> week.cells.any { it.date == today } } }
    return if (index >= 0) index else 0
}

/**
 * What the heading over a page says: the span of the columns on screen, not the trip's own.
 *
 * The columns are drawn whole, so a page opening on `26 April` says so even when the trip starts on
 * the 2nd — a heading naming only May while April dates sit under it would be contradicted by the
 * grid itself.
 *
 * **A single month gets its full name and a straddle gets abbreviations**, which is the one place
 * the label can run out of room: `September – October 2027` beside two nav buttons does not fit a
 * portrait phone, where `Sep – Oct 2027` does. The year repeats only when the span crosses one.
 */
fun overviewHeading(page: List<TravelOverviewWeek>): String {
    val first = page.firstOrNull()?.start ?: return ""
    val last = page.last().start.plusDays(6L)
    return when {
        first.month == last.month && first.year == last.year ->
            "${first.month.display(TextStyle.FULL)} ${first.year}"
        first.year == last.year ->
            "${first.month.display(TextStyle.SHORT)} – ${last.month.display(TextStyle.SHORT)} ${first.year}"
        else ->
            "${first.month.display(TextStyle.SHORT)} ${first.year} – ${last.month.display(TextStyle.SHORT)} ${last.year}"
    }
}

/** A column's heading — the week it opens on, which is what tells two columns apart. */
fun overviewWeekLabel(week: TravelOverviewWeek): String =
    "Week of ${week.start.month.display(TextStyle.SHORT)} ${week.start.dayOfMonth}"

private fun java.time.Month.display(style: TextStyle): String = getDisplayName(style, Locale.ENGLISH)
