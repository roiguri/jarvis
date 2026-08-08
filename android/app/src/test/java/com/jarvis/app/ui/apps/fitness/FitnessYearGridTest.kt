package com.jarvis.app.ui.apps.fitness

import com.jarvis.app.data.apps.FitnessMarkDto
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

