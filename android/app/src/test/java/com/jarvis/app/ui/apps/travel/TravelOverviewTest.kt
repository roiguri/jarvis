package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelDayDto
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private fun starts(weeks: List<TravelOverviewWeek>) = weeks.map { it.start.toString() }

    @Test
    fun `a trip opening mid-week still draws from the Sunday`() {
        // fake_agent's `during`: Tue 4 - Sun 16 Aug 2026.
        val weeks = overviewWeeks(days("2026-08-04", "2026-08-16"))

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
        val weeks = overviewWeeks(days("2026-08-04", "2026-08-16"))
        val last = weeks.last()

        assertTrue(last.cells[0].inTrip)
        assertEquals(1, last.cells.count { it.inTrip })
        assertEquals(7, last.cells.size)
    }

    @Test
    fun `a trip that fits one week is one column`() {
        // fake_agent's `before`: Sun 2 - Wed 12 May 2027 is two; a Sun-Sat trip is one.
        assertEquals(listOf("2027-05-02", "2027-05-09"), starts(overviewWeeks(days("2027-05-02", "2027-05-12"))))
        assertEquals(listOf("2027-05-02"), starts(overviewWeeks(days("2027-05-02", "2027-05-08"))))
    }

    @Test
    fun `a one-day trip is one column with one live cell`() {
        val weeks = overviewWeeks(days("2026-08-05", "2026-08-05"))

        assertEquals(1, weeks.size)
        assertEquals(LocalDate.parse("2026-08-02"), weeks[0].start)
        assertEquals(1, weeks[0].cells.count { it.inTrip })
        // Wednesday, so the fourth cell of a Sunday-first week.
        assertTrue(weeks[0].cells[3].inTrip)
    }

    @Test
    fun `a trip crossing a month keeps one continuous run of weeks`() {
        val weeks = overviewWeeks(days("2027-04-28", "2027-05-05"))

        assertEquals(listOf("2027-04-25", "2027-05-02"), starts(weeks))
        assertEquals(8, weeks.sumOf { week -> week.cells.count { it.inTrip } })
    }

    @Test
    fun `no days is no grid`() {
        assertEquals(emptyList<TravelOverviewWeek>(), overviewWeeks(emptyList()))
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
        val weeks = overviewWeeks(days("2027-05-02", "2027-05-12"))

        assertEquals(1, overviewPages(weeks, columns = 2).size)
    }

    @Test
    fun `a trip with more weeks than fit pages them`() {
        val weeks = overviewWeeks(days("2026-08-04", "2026-08-16"))

        assertEquals(3, overviewPages(weeks, columns = 1).size)
        assertEquals(listOf(2, 1), overviewPages(weeks, columns = 2).map { it.size })
        assertEquals(1, overviewPages(weeks, columns = 3).size)
    }

    @Test
    fun `the opening page is the one holding today`() {
        val trip = days("2026-08-04", "2026-08-16", today = "2026-08-12")
        val pages = overviewPages(overviewWeeks(trip), columns = 1)

        // 12 Aug is in the second week, so the second page.
        assertEquals(1, defaultOverviewPage(pages, trip))
    }

    @Test
    fun `a trip with no today opens on the first page`() {
        val trip = days("2026-08-04", "2026-08-16")

        assertEquals(0, defaultOverviewPage(overviewPages(overviewWeeks(trip), columns = 1), trip))
    }

    @Test
    fun `the heading names the span the columns actually cover`() {
        val august = overviewWeeks(days("2026-08-04", "2026-08-16"))
        // Two columns of one month: the full name.
        assertEquals("August 2026", overviewHeading(august.take(2)))

        // A page whose columns straddle a month says both, abbreviated.
        val straddle = overviewWeeks(days("2027-04-28", "2027-05-05"))
        assertEquals("Apr – May 2027", overviewHeading(straddle))

        // Across a new year, each month carries its own.
        val newYear = overviewWeeks(days("2026-12-29", "2027-01-03"))
        assertEquals("Dec 2026 – Jan 2027", overviewHeading(newYear))
    }

    @Test
    fun `a column is headed by the week it opens on`() {
        val weeks = overviewWeeks(days("2026-08-04", "2026-08-16"))

        assertEquals("Week of Aug 2", overviewWeekLabel(weeks[0]))
        assertEquals("Week of Aug 16", overviewWeekLabel(weeks[2]))
    }
}
