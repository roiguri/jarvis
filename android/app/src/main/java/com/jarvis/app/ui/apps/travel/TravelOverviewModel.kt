package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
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
data class TravelOverviewCell(
    val date: LocalDate,
    /** The payload's day, or null where the trip does not reach. [inTrip] is the readable form. */
    val day: TravelDayDto?,
    val bed: TravelOverviewBed?,
    /** The tag names the cell has room for, longest-standing first, as the payload ordered them. */
    val tags: List<String>,
    /** How many tags the cell is not showing — what its `+N` counts. */
    val hiddenTags: Int,
    val stops: String,
) {
    val inTrip: Boolean get() = day != null
}

/**
 * What a date's night looks like — **null where there is no night to report**, which is both a day
 * outside the trip and the trip's own last day. You check out and fly home, so having no bed then
 * is correct rather than a gap, and saying so would invent a problem.
 */
sealed interface TravelOverviewBed {
    data class Booked(val name: String) : TravelOverviewBed
    data object Unbooked : TravelOverviewBed
}

/**
 * How many tags a cell draws before the rest become a count.
 *
 * **One, because the cell is one row wide for this.** Two chips and a count share ~138 dp in
 * portrait, which leaves each name about eight characters — two half-words where one whole one
 * fits, and the day sheet is where the full set is read anyway.
 */
const val OVERVIEW_TAG_LIMIT = 1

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
fun overviewWeeks(
    days: List<TravelDayDto>,
    lodging: List<TravelItemDto>,
): List<TravelOverviewWeek> {
    val byDate = days.associateBy { LocalDate.parse(it.date) }
    return byDate.keys
        .sorted()
        .map(::weekStart)
        .distinct()
        .map { start ->
            TravelOverviewWeek(
                start = start,
                cells = (0L..6L).map { offset ->
                    val date = start.plusDays(offset)
                    cellFor(byDate[date], days, lodging, date)
                },
            )
        }
}

private fun cellFor(
    day: TravelDayDto?,
    days: List<TravelDayDto>,
    lodging: List<TravelItemDto>,
    date: LocalDate,
): TravelOverviewCell {
    if (day == null) {
        return TravelOverviewCell(date, null, null, emptyList(), 0, "")
    }
    val names = day.tags.map { it.title }
    return TravelOverviewCell(
        date = date,
        day = day,
        bed = overviewBed(day, days, lodging),
        tags = names.take(OVERVIEW_TAG_LIMIT),
        hiddenTags = (names.size - OVERVIEW_TAG_LIMIT).coerceAtLeast(0),
        stops = overviewStopLine(day),
    )
}

/**
 * Which bed a date's night has.
 *
 * **Read through [stayRoleOn], the day frame's own function**, so the two views of one trip cannot
 * disagree about where you sleep. Tonight's bed is the stay arriving today or already under way —
 * a checkout alone is this morning's bed, not tonight's — which is the same pair of roles
 * [unbookedNightCount] counts by.
 */
fun overviewBed(
    day: TravelDayDto,
    days: List<TravelDayDto>,
    lodging: List<TravelItemDto>,
): TravelOverviewBed? {
    val tonight = lodging.firstOrNull {
        when (stayRoleOn(day.date, it)) {
            TravelFrameTone.IN, TravelFrameTone.STAY -> true
            else -> false
        }
    }
    if (tonight != null) return TravelOverviewBed.Booked(tonight.title)
    return if (isNight(day, days)) TravelOverviewBed.Unbooked else null
}

/**
 * The cell's bottom line: how many stops the day holds, and the window they run across.
 *
 * **Never `0 stops`** — a figure that reads as one that failed to arrive rather than as a fact,
 * which is the reasoning [dayMetaText] already applies to the same absence. The two empty cases are
 * kept apart because they are different days: one has nothing on it at all, the other has things
 * nobody has put a time to, and collapsing them would claim the second day is empty.
 *
 * The times come from [timeColumnContent], so the window's ends are the moments *this day* sees —
 * an arrival reads when it lands, not when it left — which is also what [scheduleOrder] sorted by.
 */
fun overviewStopLine(day: TravelDayDto): String {
    val scheduled = scheduleOrder(day.items)
    if (scheduled.isEmpty()) {
        return if (untimedItems(day).isEmpty()) "nothing planned" else "no times yet"
    }
    val count = if (scheduled.size == 1) "1 stop" else "${scheduled.size} stops"
    val first = dayTimeOf(scheduled.first())
    val last = dayTimeOf(scheduled.last())
    val window = when {
        first == null -> null
        last == null || last == first -> first
        else -> "$first–$last"
    }
    return if (window == null) count else "$count · $window"
}

/** The moment an item occupies on the day it is drawn on, as the timeline itself reads it. */
private fun dayTimeOf(item: TravelItemDto): String? =
    timeColumnContent(item.role, item.startTime, item.endTime, item.startDate, item.endDate)?.primary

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

/**
 * The sheet's second line: where the day sits in the trip, and what it holds.
 *
 * `day_number` is read rather than a position in the list, the same reason [dayChipLabel] reads it —
 * the list is already filtered to in-window days and an index would silently renumber around a gap
 * in the payload. Where it is missing there is no honest "day N of M" to give, so the line is the
 * day's contents alone rather than a guess.
 */
fun overviewSheetSubtitle(day: TravelDayDto, days: List<TravelDayDto>): String {
    val stops = overviewStopLine(day)
    val number = day.dayNumber ?: return stops
    return "Day $number of ${days.size} · $stops"
}

/**
 * What the pinned chip names itself in either direction. One control, one place either string is
 * decided, so the day strip and the overview heading can never disagree about which way it goes.
 */
fun overviewToggleDescription(inOverview: Boolean): String =
    if (inOverview) "Back to day view" else "Trip overview"
