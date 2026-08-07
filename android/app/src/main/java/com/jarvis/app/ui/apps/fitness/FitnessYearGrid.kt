package com.jarvis.app.ui.apps.fitness

import com.jarvis.app.data.apps.FitnessMarkDto
import com.jarvis.app.data.apps.FitnessPlanDto
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException

/**
 * One week's square. A [spacer] pads a short column so every column is the same height and
 * draws nothing.
 */
data class FitnessGridWeek(
    val level: Int,
    val spacer: Boolean = false,
    val description: String = "",
)

/** One month's column, oldest first. [initial] labels the axis beneath it. */
data class FitnessGridMonth(
    val initial: String,
    val weeks: List<FitnessGridWeek>,
)

/**
 * A plan's year of marks: a column per calendar month, a square per week.
 *
 * **The columns are the real months the weeks fall in**, taken from each mark's `week_start`,
 * rather than a fixed four-five-four pattern. A month genuinely holds four, five or six week
 * starts, and since the payload states which week each count belongs to, inventing an even
 * chunking would be drawing a tidier year than the one that happened.
 *
 * **The grid combines every plan; the rows beside it keep them apart.** The agent sends marks
 * per plan and declines to blend them, and that is a decision about the *payload* — it keeps the
 * per-plan truth available. Blending them *for the strip* is a display decision, and it is the
 * owner's: the strip answers "how much did I train", which is one question over all training,
 * while "which plan is behind" is answered by the target and streak on each row next to it. Both
 * facts are on the card; neither is derived from the other.
 *
 * Marks with an unparseable `week_start` are dropped rather than bucketed somewhere arbitrary; a
 * square in the wrong month is worse than one square fewer.
 */
fun buildYearGrid(marks: List<FitnessMarkDto>): List<FitnessGridMonth> {
    val dated = marks.mapNotNull { mark ->
        val date = parseWeekStart(mark.weekStart) ?: return@mapNotNull null
        date to mark
    }
    if (dated.isEmpty()) return emptyList()

    val byMonth = dated.groupBy { (date, _) -> YearMonth.from(date) }
    val tallest = byMonth.values.maxOf { it.size }

    return byMonth.keys.sorted().map { month ->
        val weeks = byMonth.getValue(month).sortedBy { (date, _) -> date }
        val cells = weeks.map { (_, mark) ->
            FitnessGridWeek(
                level = levelOf(mark.count),
                description = markDescription(mark.weekStart, mark.count),
            )
        }
        FitnessGridMonth(
            initial = monthInitial(weeks.first().second.weekStart),
            // Padding goes at the top, so the newest week in every column sits on the same
            // baseline — a column padded at the bottom would put a short month's last week
            // level with another month's middle.
            weeks = List(tallest - cells.size) { FitnessGridWeek(level = 0, spacer = true) } + cells,
        )
    }
}

/**
 * The five-step ramp, uneven on purpose: the difference between nought and one session in a week
 * is the one worth seeing, and past four the distinction stops meaning anything.
 */
fun levelOf(count: Int): Int = when {
    count <= 0 -> 0
    count <= 1 -> 1
    count <= 2 -> 2
    count <= 4 -> 3
    else -> 4
}

private fun parseWeekStart(value: String): LocalDate? = try {
    LocalDate.parse(value)
} catch (e: DateTimeParseException) {
    null
}


/**
 * Every plan's marks summed into one series, keyed by the week they belong to.
 *
 * Weeks are matched on `week_start` rather than by position, because two plans need not carry the
 * same number of marks — a plan started last month has a shorter history, and zipping by index
 * would file its first week against another plan's fiftieth.
 */
fun combineMarks(plans: List<FitnessPlanDto>): List<FitnessMarkDto> {
    val totals = sortedMapOf<String, Int>()
    plans.forEach { plan ->
        plan.marks.forEach { mark ->
            totals[mark.weekStart] = (totals[mark.weekStart] ?: 0) + mark.count
        }
    }
    return totals.map { (weekStart, count) -> FitnessMarkDto(weekStart = weekStart, count = count) }
}

/** Every session behind the combined grid — what the footer counts out as "N / YR". */
fun combinedYearTotal(plans: List<FitnessPlanDto>): Int = plans.sumOf { it.totalYear }
