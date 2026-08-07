package com.jarvis.app.ui.apps.fitness

import com.jarvis.app.data.apps.FitnessMarkDto
import com.jarvis.app.data.apps.FitnessPlanDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FitnessYearGridTest {

    /** 52 weekly marks starting on a Sunday, the shape the agent always sends. */
    private fun year(counts: List<Int> = List(52) { 0 }): List<FitnessMarkDto> {
        val start = LocalDate.parse("2025-08-10")
        return counts.mapIndexed { i, count ->
            FitnessMarkDto(weekStart = start.plusWeeks(i.toLong()).toString(), count = count)
        }
    }

    @Test
    fun `columns are the real calendar months the weeks fall in`() {
        val grid = buildYearGrid(year())

        // 52 weeks from mid-August spans 13 calendar months, not 12 — the year does not
        // begin on a month boundary, and the grid is not pretending it does.
        assertEquals(13, grid.size)
        assertEquals(52, grid.sumOf { m -> m.weeks.count { !it.spacer } })
    }

    @Test
    fun `every column is padded to the tallest so the grid is rectangular`() {
        val grid = buildYearGrid(year())
        val heights = grid.map { it.weeks.size }.toSet()

        assertEquals(1, heights.size)
    }

    @Test
    fun `padding goes at the top, so the newest week in each column shares a baseline`() {
        val grid = buildYearGrid(year())
        val short = grid.first { m -> m.weeks.any { it.spacer } }

        // Every spacer precedes every real square.
        val firstReal = short.weeks.indexOfFirst { !it.spacer }
        assertTrue(short.weeks.take(firstReal).all { it.spacer })
        assertTrue(short.weeks.drop(firstReal).none { it.spacer })
    }

    @Test
    fun `a mark's count drives its level`() {
        val counts = List(52) { 0 }.toMutableList()
        counts[0] = 3
        val grid = buildYearGrid(year(counts))
        val firstReal = grid.first().weeks.first { !it.spacer }

        assertEquals(levelOf(3), firstReal.level)
    }

    @Test
    fun `the ramp's steps are uneven on purpose`() {
        assertEquals(0, levelOf(0))
        assertEquals(1, levelOf(1))
        assertEquals(2, levelOf(2))
        assertEquals(3, levelOf(3))
        assertEquals(3, levelOf(4))
        assertEquals(4, levelOf(5))
    }

    @Test
    fun `a negative count cannot darken a square`() {
        assertEquals(0, levelOf(-1))
    }

    @Test
    fun `no marks is no grid, which the card draws nothing for`() {
        assertTrue(buildYearGrid(emptyList()).isEmpty())
    }

    @Test
    fun `a mark with an unreadable week start is dropped, never bucketed at random`() {
        val marks = year(List(52) { 1 }) + FitnessMarkDto(weekStart = "whenever", count = 9)
        val grid = buildYearGrid(marks)

        assertEquals(52, grid.sumOf { m -> m.weeks.count { !it.spacer } })
    }

    @Test
    fun `a square says what was logged that week, for a screen reader`() {
        assertEquals("Week of 2026-07-26 — 1 session", markDescription("2026-07-26", 1))
        assertEquals("Week of 2026-07-26 — 3 sessions", markDescription("2026-07-26", 3))
        assertEquals("Week of 2026-07-26 — nothing logged", markDescription("2026-07-26", 0))
    }

    @Test
    fun `the footer names the month the oldest week falls in`() {
        assertEquals("AUG '25", monthYearLabel("2025-08-10"))
        assertEquals("", monthYearLabel(null))
        assertEquals("", monthYearLabel("last August"))
    }

    @Test
    fun `each column is labelled with its month's initial`() {
        val grid = buildYearGrid(year())

        assertEquals("A", grid.first().initial)
        assertEquals(13, grid.count { it.initial.isNotEmpty() })
    }
}

class FitnessCombinedMarksTest {

    private fun plan(id: Int, weeks: List<Pair<String, Int>>, total: Int = 0) = FitnessPlanDto(
        planId = id,
        name = "Plan $id",
        totalYear = total,
        marks = weeks.map { (w, c) -> FitnessMarkDto(weekStart = w, count = c) },
    )

    @Test
    fun `a week trained under two plans is one darker square, not two strips`() {
        val combined = combineMarks(
            listOf(
                plan(1, listOf("2026-07-26" to 2)),
                plan(3, listOf("2026-07-26" to 1)),
            ),
        )

        assertEquals(1, combined.size)
        assertEquals(3, combined.single().count)
    }

    @Test
    fun `weeks are matched on their date, never by position`() {
        // A plan started later has a shorter history; zipping by index would file its first
        // week against the other plan's second.
        val combined = combineMarks(
            listOf(
                plan(1, listOf("2026-07-19" to 1, "2026-07-26" to 1)),
                plan(3, listOf("2026-07-26" to 5)),
            ),
        )

        assertEquals(listOf("2026-07-19", "2026-07-26"), combined.map { it.weekStart })
        assertEquals(listOf(1, 6), combined.map { it.count })
    }

    @Test
    fun `the combined series comes out oldest first, whatever order the plans arrived in`() {
        val combined = combineMarks(
            listOf(plan(1, listOf("2026-08-02" to 1)), plan(3, listOf("2026-01-04" to 1))),
        )

        assertEquals(listOf("2026-01-04", "2026-08-02"), combined.map { it.weekStart })
    }

    @Test
    fun `the year total sums what each plan reported rather than recounting the marks`() {
        // Each plan's own total is the agent's arithmetic over its own window; re-deriving it
        // from the marks would silently disagree the day the two stop matching.
        assertEquals(89, combinedYearTotal(listOf(plan(1, emptyList(), 76), plan(3, emptyList(), 13))))
    }

    @Test
    fun `no plans combines to nothing rather than an empty week`() {
        assertTrue(combineMarks(emptyList()).isEmpty())
        assertEquals(0, combinedYearTotal(emptyList()))
    }
}
