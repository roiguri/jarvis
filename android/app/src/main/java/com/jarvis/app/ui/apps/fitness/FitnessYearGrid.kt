package com.jarvis.app.ui.apps.fitness

import com.jarvis.app.data.apps.FitnessPlanDto
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * One week's square. [level] indexes the five-step ramp; a [spacer] is the padding that keeps
 * short months the same height as long ones and draws nothing.
 */
data class FitnessGridWeek(
    val level: Int,
    val spacer: Boolean = false,
    val description: String = "",
)

/** One month's column, oldest first. */
data class FitnessGridMonth(val weeks: List<FitnessGridWeek>)

/**
 * The year of marks: a column per month, a square per week, every plan's sessions summed into
 * one square.
 *
 * **The month chunking is this side's, not the payload's.** The agent sends a flat run of
 * weekly counts because that is what it has; carving them into twelve columns is layout. The
 * pattern below is fixed rather than computed from a calendar for the reason the mock uses it:
 * a real month straddles its weeks, so an exact calendar chunking gives columns of 4, 5 and
 * even 6 that make the grid ragged without telling the reader anything. Four-five-four repeats
 * to 52 and reads as a year.
 *
 * **A square is one week of everything, not one plan.** Two plans training the same week is a
 * darker square, not two squares — the grid answers "how much did I train" and separating the
 * plans there would make it answer nothing at a glance.
 */
fun buildYearGrid(plans: List<FitnessPlanDto>, weeksStart: String?): List<FitnessGridMonth> {
    val totals = weeklyTotals(plans)
    val start = weeksStart?.let(::parseMonthStart)
    var week = 0
    return WEEKS_PER_MONTH.map { count ->
        val cells = (0 until MAX_WEEKS_PER_MONTH).map { slot ->
            if (slot >= count) {
                FitnessGridWeek(level = 0, spacer = true)
            } else {
                val total = totals.getOrElse(week) { 0 }
                val monthLabel = start?.plusMonths(monthIndex(week).toLong())?.format(MONTH_TIP)
                week++
                FitnessGridWeek(
                    level = levelOf(total),
                    description = weekDescription(monthLabel, slot, plans, week - 1),
                )
            }
        }
        FitnessGridMonth(cells)
    }
}

/** Every plan's counts summed week by week, over the longest run any plan sent. */
fun weeklyTotals(plans: List<FitnessPlanDto>): List<Int> {
    val span = plans.maxOfOrNull { it.weeks.size } ?: 0
    return (0 until span).map { week -> plans.sumOf { it.weeks.getOrElse(week) { 0 } } }
}

/** Every session in the grid — what the footer counts out as "N / YR". */
fun yearTotal(plans: List<FitnessPlanDto>): Int = plans.sumOf { plan -> plan.weeks.sum() }

/**
 * The five-step ramp, at the mock's own thresholds: nothing · one · two · three-to-four ·
 * more. Uneven on purpose — the difference between nought and one session in a week is the
 * one worth seeing, and past four the distinction stops meaning anything.
 */
fun levelOf(total: Int): Int = when {
    total <= 0 -> 0
    total <= 1 -> 1
    total <= 2 -> 2
    total <= 4 -> 3
    else -> 4
}

/**
 * The square's accessibility label. The grid is decorative at a glance and unreadable to a
 * screen reader without this, and it is the only place the per-plan split survives the sum.
 */
private fun weekDescription(
    monthLabel: String?,
    slot: Int,
    plans: List<FitnessPlanDto>,
    week: Int,
): String {
    val parts = plans.mapNotNull { plan ->
        val count = plan.weeks.getOrElse(week) { 0 }
        if (count > 0) "$count ${plan.short}" else null
    }
    val where = if (monthLabel != null) "$monthLabel · week ${slot + 1}" else "Week ${slot + 1}"
    return "$where — ${if (parts.isEmpty()) "nothing logged" else parts.joinToString(", ")}"
}

/** The label under the grid's left edge: the month its oldest week falls in. */
fun yearStartLabel(weeksStart: String?): String =
    weeksStart?.let(::parseMonthStart)?.format(MONTH_YEAR)?.uppercase(Locale.ENGLISH) ?: ""

private fun monthIndex(week: Int): Int {
    var remaining = week
    WEEKS_PER_MONTH.forEachIndexed { index, count ->
        if (remaining < count) return index
        remaining -= count
    }
    return WEEKS_PER_MONTH.lastIndex
}

private fun parseMonthStart(value: String): LocalDate? = try {
    LocalDate.parse(value)
} catch (e: DateTimeParseException) {
    null
}

/** Twelve columns summing to 52. */
private val WEEKS_PER_MONTH = listOf(4, 5, 4, 4, 5, 4, 4, 5, 4, 4, 5, 4)

private const val MAX_WEEKS_PER_MONTH = 5

private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMM ''yy", Locale.ENGLISH)
private val MONTH_TIP = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
