package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
import com.jarvis.app.data.apps.TravelTagDto
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The overview's calendar arithmetic, which is where this slice can be wrong: a week runs Sunday to
 * Saturday whatever weekday the trip opens on, only weeks the trip touches become columns, and the
 * heading has to name a span that crosses a month — or a year — without lying about either.
 *
 * Both `fake_agent` trips appear by their real dates, since they are what the screen is first built
 * against: `before` is two columns and draws no arrows, `during` is three and pages.
 */
class TravelOverviewTest {

    /** A trip's in-window days, inclusive, as the payload sends them. */
    private fun days(from: String, thru: String, today: String? = null): List<TravelDayDto> {
        val start = LocalDate.parse(from)
        val end = LocalDate.parse(thru)
        return generateSequence(start) { it.plusDays(1) }
            .takeWhile { !it.isAfter(end) }
            .mapIndexed { index, date ->
                TravelDayDto(
                    date = date.toString(),
                    dayNumber = index + 1,
                    outsideWindow = false,
                    isToday = date.toString() == today,
                )
            }
            .toList()
    }

    /** The week bucketing tests are about dates; a trip with no bookings is the simplest input. */
    private fun weeks(days: List<TravelDayDto>) = overviewWeeks(days, emptyList())

    private fun starts(weeks: List<TravelOverviewWeek>) = weeks.map { it.start.toString() }

    @Test
    fun `a trip opening mid-week still draws from the Sunday`() {
        // fake_agent's `during`: Tue 4 - Sun 16 Aug 2026.
        val weeks = weeks(days("2026-08-04", "2026-08-16"))

        assertEquals(listOf("2026-08-02", "2026-08-09", "2026-08-16"), starts(weeks))
        // The Sunday and Monday before the trip are drawn, and are not the trip's.
        assertEquals(LocalDate.parse("2026-08-02"), weeks[0].cells[0].date)
        assertFalse(weeks[0].cells[0].inTrip)
        assertFalse(weeks[0].cells[1].inTrip)
        assertTrue(weeks[0].cells[2].inTrip)
    }

    @Test
    fun `a trip ending mid-week draws the rest of that week as not-trip`() {
        // The last column holds Sun 16 alone; Mon-Sat after it are dimmed.
        val weeks = weeks(days("2026-08-04", "2026-08-16"))
        val last = weeks.last()

        assertTrue(last.cells[0].inTrip)
        assertEquals(1, last.cells.count { it.inTrip })
        assertEquals(7, last.cells.size)
    }

    @Test
    fun `a trip that fits one week is one column`() {
        // fake_agent's `before`: Sun 2 - Wed 12 May 2027 is two; a Sun-Sat trip is one.
        assertEquals(listOf("2027-05-02", "2027-05-09"), starts(weeks(days("2027-05-02", "2027-05-12"))))
        assertEquals(listOf("2027-05-02"), starts(weeks(days("2027-05-02", "2027-05-08"))))
    }

    @Test
    fun `a one-day trip is one column with one live cell`() {
        val weeks = weeks(days("2026-08-05", "2026-08-05"))

        assertEquals(1, weeks.size)
        assertEquals(LocalDate.parse("2026-08-02"), weeks[0].start)
        assertEquals(1, weeks[0].cells.count { it.inTrip })
        // Wednesday, so the fourth cell of a Sunday-first week.
        assertTrue(weeks[0].cells[3].inTrip)
    }

    @Test
    fun `a trip crossing a month keeps one continuous run of weeks`() {
        val weeks = weeks(days("2027-04-28", "2027-05-05"))

        assertEquals(listOf("2027-04-25", "2027-05-02"), starts(weeks))
        assertEquals(8, weeks.sumOf { week -> week.cells.count { it.inTrip } })
    }

    @Test
    fun `no days is no grid`() {
        assertEquals(emptyList<TravelOverviewWeek>(), overviewWeeks(emptyList(), emptyList()))
        assertEquals(emptyList<List<TravelOverviewWeek>>(), overviewPages(emptyList(), 2))
    }

    @Test
    fun `columns come from the width available, never below one`() {
        // A portrait phone: ~312 dp once the rail is taken off.
        assertEquals(2, overviewColumnCount(availableDp = 312, minColumnDp = 140, gapDp = 4))
        // Landscape gets more rather than stretching two.
        assertEquals(4, overviewColumnCount(availableDp = 596, minColumnDp = 140, gapDp = 4))
        // Narrower than one minimum column still draws a column.
        assertEquals(1, overviewColumnCount(availableDp = 100, minColumnDp = 140, gapDp = 4))
    }

    @Test
    fun `a trip whose weeks fit is a single page`() {
        val weeks = weeks(days("2027-05-02", "2027-05-12"))

        assertEquals(1, overviewPages(weeks, columns = 2).size)
    }

    @Test
    fun `a trip with more weeks than fit pages them`() {
        val weeks = weeks(days("2026-08-04", "2026-08-16"))

        assertEquals(3, overviewPages(weeks, columns = 1).size)
        assertEquals(listOf(2, 1), overviewPages(weeks, columns = 2).map { it.size })
        assertEquals(1, overviewPages(weeks, columns = 3).size)
    }

    @Test
    fun `the opening page is the one holding today`() {
        val trip = days("2026-08-04", "2026-08-16", today = "2026-08-12")
        val pages = overviewPages(weeks(trip), columns = 1)

        // 12 Aug is in the second week, so the second page.
        assertEquals(1, defaultOverviewPage(pages, trip))
    }

    @Test
    fun `a trip with no today opens on the first page`() {
        val trip = days("2026-08-04", "2026-08-16")

        assertEquals(0, defaultOverviewPage(overviewPages(weeks(trip), columns = 1), trip))
    }

    @Test
    fun `the heading names the span the columns actually cover`() {
        val august = weeks(days("2026-08-04", "2026-08-16"))
        // Two columns of one month: the full name.
        assertEquals("August 2026", overviewHeading(august.take(2)))

        // A page whose columns straddle a month says both, abbreviated.
        val straddle = weeks(days("2027-04-28", "2027-05-05"))
        assertEquals("Apr – May 2027", overviewHeading(straddle))

        // Across a new year, each month carries its own.
        val newYear = weeks(days("2026-12-29", "2027-01-03"))
        assertEquals("Dec 2026 – Jan 2027", overviewHeading(newYear))
    }

    @Test
    fun `a column is headed by the week it opens on`() {
        val weeks = weeks(days("2026-08-04", "2026-08-16"))

        assertEquals("Week of Aug 2", overviewWeekLabel(weeks[0]))
        assertEquals("Week of Aug 16", overviewWeekLabel(weeks[2]))
    }

    // ── What a cell says ──

    private fun stay(title: String, from: String, thru: String?) = TravelItemDto(
        entryId = title.hashCode(),
        itemType = TravelItemDto.TYPE_LODGING,
        title = title,
        startDate = from,
        endDate = thru,
        role = "stay",
    )

    private fun timed(date: String, start: String?, end: String? = null) = TravelItemDto(
        entryId = (date + start).hashCode(),
        itemType = "activity",
        title = "Something",
        startDate = date,
        startTime = start,
        endTime = end,
        role = TravelItemDto.ROLE_SINGLE,
    )

    private fun withItems(
        day: TravelDayDto,
        items: List<TravelItemDto> = emptyList(),
        tags: List<String> = emptyList(),
    ) = day.copy(
        items = items,
        tags = tags.mapIndexed { i, name -> TravelTagDto(entryId = i, title = name) },
    )

    private fun cellOn(
        date: String,
        weeks: List<TravelOverviewWeek>,
    ) = weeks.flatMap { it.cells }.first { it.date == LocalDate.parse(date) }

    @Test
    fun `a night nobody booked says so, and the last day is not a night`() {
        val trip = days("2026-08-04", "2026-08-07")
        val cells = overviewWeeks(trip, emptyList())

        assertEquals(TravelOverviewBed.Unbooked, cellOn("2026-08-04", cells).bed)
        assertEquals(TravelOverviewBed.Unbooked, cellOn("2026-08-06", cells).bed)
        // You check out and fly home, so having no bed on the last day is correct.
        assertNull(cellOn("2026-08-07", cells).bed)
    }

    @Test
    fun `a handover day carries the bed you arrive at, not the one you left`() {
        val trip = days("2026-08-04", "2026-08-08")
        val cells = overviewWeeks(
            trip,
            listOf(
                stay("Hotel Ryumeikan", from = "2026-08-04", thru = "2026-08-06"),
                stay("Trunk House", from = "2026-08-06", thru = "2026-08-08"),
            ),
        )

        assertEquals(TravelOverviewBed.Booked("Hotel Ryumeikan"), cellOn("2026-08-05", cells).bed)
        // The 6th is a checkout from one and a check-in to the other: tonight is the arrival.
        assertEquals(TravelOverviewBed.Booked("Trunk House"), cellOn("2026-08-06", cells).bed)
    }

    @Test
    fun `a day outside the trip carries nothing at all`() {
        val cells = overviewWeeks(days("2026-08-04", "2026-08-07"), emptyList())
        val outside = cellOn("2026-08-02", cells)

        assertFalse(outside.inTrip)
        assertNull(outside.bed)
        assertEquals(emptyList<String>(), outside.tags)
        assertEquals(0, outside.hiddenTags)
        assertEquals("", outside.stops)
    }

    @Test
    fun `a cell shows one tag and counts the rest`() {
        val six = listOf("Arrival day", "Cash only", "Rain from 16:00", "Kyoto", "Slow day", "Bags")
        val trip = days("2026-08-04", "2026-08-07")
            .map { if (it.date == "2026-08-05") withItems(it, tags = six) else it }
        val cell = cellOn("2026-08-05", overviewWeeks(trip, emptyList()))

        assertEquals(listOf("Arrival day"), cell.tags)
        assertEquals(5, cell.hiddenTags)
    }

    @Test
    fun `a cell with one tag counts none`() {
        val trip = days("2026-08-04", "2026-08-07")
            .map { if (it.date == "2026-08-05") withItems(it, tags = listOf("Kyoto")) else it }
        val cell = cellOn("2026-08-05", overviewWeeks(trip, emptyList()))

        assertEquals(listOf("Kyoto"), cell.tags)
        assertEquals(0, cell.hiddenTags)
    }

    @Test
    fun `a second tag becomes a count of one`() {
        val trip = days("2026-08-04", "2026-08-07")
            .map { if (it.date == "2026-08-05") withItems(it, tags = listOf("Kyoto", "Slow day")) else it }
        val cell = cellOn("2026-08-05", overviewWeeks(trip, emptyList()))

        assertEquals(listOf("Kyoto"), cell.tags)
        assertEquals(1, cell.hiddenTags)
    }

    @Test
    fun `the stop line counts the day and names its window`() {
        val trip = days("2026-08-04", "2026-08-07").map {
            if (it.date == "2026-08-05") {
                withItems(
                    it,
                    listOf(
                        timed("2026-08-05", "08:40"),
                        timed("2026-08-05", "11:30"),
                        timed("2026-08-05", "19:30"),
                    ),
                )
            } else {
                it
            }
        }

        assertEquals("3 stops · 08:40–19:30", cellOn("2026-08-05", overviewWeeks(trip, emptyList())).stops)
    }

    @Test
    fun `one stop is singular and needs no window`() {
        val trip = days("2026-08-04", "2026-08-07")
            .map { if (it.date == "2026-08-05") withItems(it, listOf(timed("2026-08-05", "13:20"))) else it }

        assertEquals("1 stop · 13:20", cellOn("2026-08-05", overviewWeeks(trip, emptyList())).stops)
    }

    @Test
    fun `an empty day and a day with no times are not the same sentence`() {
        val trip = days("2026-08-04", "2026-08-07").map {
            when (it.date) {
                // On no clock at all — the untimed drawer's business, not the timeline's.
                "2026-08-05" -> withItems(it, listOf(timed("2026-08-05", null)))
                else -> it
            }
        }
        val cells = overviewWeeks(trip, emptyList())

        assertEquals("no times yet", cellOn("2026-08-05", cells).stops)
        assertEquals("nothing planned", cellOn("2026-08-06", cells).stops)
    }

    @Test
    fun `the sheet says where the day sits in the trip and what it holds`() {
        val trip = days("2026-08-04", "2026-08-07").map {
            if (it.date == "2026-08-05") {
                withItems(it, listOf(timed("2026-08-05", "08:40"), timed("2026-08-05", "19:30")))
            } else {
                it
            }
        }
        val day = trip.first { it.date == "2026-08-05" }

        assertEquals("Day 2 of 4 · 2 stops · 08:40–19:30", overviewSheetSubtitle(day, trip))
    }

    @Test
    fun `a day with no number claims no position in the trip`() {
        val trip = days("2026-08-04", "2026-08-07")
        // An in-window day the payload numbered nothing: "Day null of 4" would be worse than
        // saying only what the day holds.
        val unnumbered = trip.first { it.date == "2026-08-05" }.copy(dayNumber = null)

        assertEquals("nothing planned", overviewSheetSubtitle(unnumbered, trip))
    }

    // ── The pinned chip's toggle ──

    @Test
    fun `the toggle names where it takes you, not where you are`() {
        assertEquals("Trip overview", overviewToggleDescription(inOverview = false))
        assertEquals("Back to day view", overviewToggleDescription(inOverview = true))
    }
}
