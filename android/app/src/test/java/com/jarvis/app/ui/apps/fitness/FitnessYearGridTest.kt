package com.jarvis.app.ui.apps.fitness

import com.jarvis.app.data.apps.FitnessLiftDto
import com.jarvis.app.data.apps.FitnessPlanDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FitnessYearGridTest {

    private fun plan(short: String, weeks: List<Int>) =
        FitnessPlanDto(name = short, short = short, weeks = weeks)

    @Test
    fun `the grid is twelve columns of five, however much the payload sent`() {
        val grid = buildYearGrid(listOf(plan("CrossFit", List(52) { 1 })), "2025-08-01")

        assertEquals(12, grid.size)
        assertTrue(grid.all { it.weeks.size == 5 })
    }

    @Test
    fun `short months pad with spacers so every column is the same height`() {
        val grid = buildYearGrid(listOf(plan("CrossFit", List(52) { 1 })), "2025-08-01")

        // 4,5,4,4,5,4,4,5,4,4,5,4 — the four-week columns carry one spacer, the five-week
        // columns none, and the drawn squares total 52.
        assertEquals(listOf(1, 0, 1, 1, 0, 1, 1, 0, 1, 1, 0, 1), grid.map { m -> m.weeks.count { it.spacer } })
        assertEquals(52, grid.sumOf { m -> m.weeks.count { !it.spacer } })
    }

    @Test
    fun `two plans training the same week make one darker square, not two squares`() {
        val grid = buildYearGrid(
            listOf(plan("CrossFit", listOf(2)), plan("Running", listOf(2))),
            "2025-08-01",
        )
        val first = grid.first().weeks.first()

        // Four sessions across two plans is level 3 — the sum, not either plan's own count.
        assertEquals(levelOf(4), first.level)
        assertEquals(3, first.level)
    }

    @Test
    fun `the ramp's steps are the mock's own, uneven on purpose`() {
        assertEquals(0, levelOf(0))
        assertEquals(1, levelOf(1))
        assertEquals(2, levelOf(2))
        assertEquals(3, levelOf(3))
        assertEquals(3, levelOf(4))
        assertEquals(4, levelOf(5))
        assertEquals(4, levelOf(50))
    }

    @Test
    fun `a negative count cannot darken a square`() {
        assertEquals(0, levelOf(-1))
    }

    @Test
    fun `weekly totals sum across plans and pad the shorter run`() {
        val totals = weeklyTotals(listOf(plan("A", listOf(1, 2, 3)), plan("B", listOf(1))))

        assertEquals(listOf(2, 2, 3), totals)
    }

    @Test
    fun `the year total counts every session, not every drawn square`() {
        assertEquals(9, yearTotal(listOf(plan("A", listOf(1, 2, 3)), plan("B", listOf(3)))))
    }

    @Test
    fun `no plans is an empty grid frame rather than a crash`() {
        val grid = buildYearGrid(emptyList(), "2025-08-01")

        assertEquals(12, grid.size)
        assertEquals(0, yearTotal(emptyList()))
        assertTrue(grid.all { m -> m.weeks.filter { !it.spacer }.all { it.level == 0 } })
    }

    @Test
    fun `a square says what was logged that week, per plan, for a screen reader`() {
        val grid = buildYearGrid(
            listOf(plan("CrossFit", listOf(2)), plan("Running", listOf(1))),
            "2025-08-01",
        )

        assertEquals("Aug · week 1 — 2 CrossFit, 1 Running", grid.first().weeks.first().description)
    }

    @Test
    fun `an empty week says so rather than going unlabelled`() {
        val grid = buildYearGrid(listOf(plan("CrossFit", listOf(0))), "2025-08-01")

        assertTrue(grid.first().weeks.first().description.endsWith("nothing logged"))
    }

    @Test
    fun `the footer names the month the oldest week falls in`() {
        assertEquals("AUG '25", yearStartLabel("2025-08-01"))
    }

    @Test
    fun `an absent or unparseable start draws no label rather than a wrong one`() {
        assertEquals("", yearStartLabel(null))
        assertEquals("", yearStartLabel("last August"))
    }
}

class FitnessLiftFilterTest {

    private val lifts = listOf(
        FitnessLiftDto(name = "Deadlift"),
        FitnessLiftDto(name = "Back Squat"),
        FitnessLiftDto(name = "Front Squat"),
        FitnessLiftDto(name = "Snatch"),
    )

    @Test
    fun `an empty query is every lift`() {
        assertEquals(4, filterLifts(lifts, "").size)
        assertEquals(4, filterLifts(lifts, "   ").size)
    }

    @Test
    fun `matching is case-insensitive and matches inside the name`() {
        assertEquals(
            listOf("Back Squat", "Front Squat"),
            filterLifts(lifts, "squat").map { it.name },
        )
    }

    @Test
    fun `it is a substring match, so a shared letter run does not pull in a stranger`() {
        // "squat" must not reach "Snatch" the way a fuzzy match would.
        assertFalse(filterLifts(lifts, "squat").any { it.name == "Snatch" })
    }

    @Test
    fun `a query matching nothing is empty, which the screen reads as no-match`() {
        assertTrue(filterLifts(lifts, "clean").isEmpty())
    }
}
