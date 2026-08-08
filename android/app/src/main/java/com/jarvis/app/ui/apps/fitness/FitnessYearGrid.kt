package com.jarvis.app.ui.apps.fitness

import com.jarvis.app.data.apps.FitnessMarkDto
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
 * **The series is the dashboard's, not any plan's.** The strip answers "how much did I train",
 * which is one question over all training — and the agent now answers it directly, counting every
 * completed workout with no filter by plan or plan status. Summing the per-plan arrays, which this
 * used to do, could never have been right: a session on a stopped plan or on no plan belonged to
 * none of them.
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


