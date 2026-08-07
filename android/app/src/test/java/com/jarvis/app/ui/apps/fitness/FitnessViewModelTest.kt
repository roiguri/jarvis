package com.jarvis.app.ui.apps.fitness

import com.jarvis.app.data.apps.FitnessDashboardDto
import com.jarvis.app.data.apps.FitnessExerciseDto
import com.jarvis.app.data.apps.FitnessLogEntryDto
import com.jarvis.app.data.apps.FitnessPlanDto
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class FitnessUiStateTest {

    private val dashboard = FitnessDashboardDto()

    @Test
    fun `a successful answer is the dashboard`() {
        assertEquals(
            FitnessUiState.Loaded(dashboard),
            toDashboardState(NetworkOutcome.Success(dashboard)),
        )
    }

    @Test
    fun `a socket timeout is the agent not answering`() {
        assertEquals(FitnessUiState.TimedOut, toDashboardState(NetworkOutcome.Timeout))
    }

    @Test
    fun `the hub's own agent_timeout is the same news as the socket's`() {
        val failure = NetworkOutcome.HttpFailure(
            status = 504,
            error = ApiError(code = "agent_timeout", message = "the agent did not answer"),
        )

        assertEquals(FitnessUiState.TimedOut, toDashboardState(failure))
    }

    @Test
    fun `any other http failure carries the hub's own message`() {
        val failure = NetworkOutcome.HttpFailure(
            status = 404,
            error = ApiError(code = "not_found", message = "No workout 99"),
        )

        assertEquals(FitnessUiState.Failed("No workout 99"), toDashboardState(failure))
    }

    @Test
    fun `offline, unreachable and unreadable are each their own sentence`() {
        val messages = listOf(
            NetworkOutcome.Offline,
            NetworkOutcome.Unreachable,
            NetworkOutcome.UnexpectedBody,
        ).map { messageFor(it) }

        assertEquals(messages.size, messages.toSet().size)
        assertTrue(messages.all { it.isNotBlank() })
    }
}

class FitnessHeaderTest {

    private fun plan(name: String, done: Int, target: Int?) = FitnessPlanDto(
        planId = name.hashCode(),
        name = name,
        thisWeekDone = done,
        weeklyTargetCount = target,
    )

    @Test
    fun `the subtitle counts every plan against its target`() {
        val dashboard = FitnessDashboardDto(
            plans = listOf(plan("Weekly CrossFit", 3, 4), plan("Running", 1, 2)),
        )

        assertEquals("3/4 Weekly CrossFit · 1/2 Running", headerSubtitle(dashboard))
    }

    @Test
    fun `a plan with no target contributes nothing rather than a zero over zero`() {
        val dashboard = FitnessDashboardDto(
            plans = listOf(plan("Weekly CrossFit", 3, 4), plan("Running", 1, null)),
        )

        assertEquals("3/4 Weekly CrossFit", headerSubtitle(dashboard))
    }

    @Test
    fun `no active plans is an empty subtitle, not a fabricated one`() {
        assertEquals("", headerSubtitle(FitnessDashboardDto()))
    }
}

class FitnessWhenTextTest {

    private val now = LocalDateTime.parse("2026-08-06T09:00:00")

    @Test
    fun `a class later today reads Today`() {
        assertEquals("Today · 19:00", upcomingWhenText("2026-08-06 19:00:00", now))
    }

    @Test
    fun `the next day reads Tomorrow`() {
        assertEquals("Tomorrow · 06:30", upcomingWhenText("2026-08-07 06:30:00", now))
    }

    @Test
    fun `inside the week reads as a weekday`() {
        // 2026-08-09 is three days out.
        val text = upcomingWhenText("2026-08-09 07:00:00", now)

        assertTrue(text, text.endsWith(" · 07:00"))
        assertFalse(text.startsWith("Today"))
        assertFalse(text.startsWith("Tomorrow"))
    }

    @Test
    fun `past a week a weekday would be ambiguous, so the date is used`() {
        assertEquals("20 Aug · 07:00", upcomingWhenText("2026-08-20 07:00:00", now))
    }

    @Test
    fun `an unparseable or absent time draws nothing rather than a guess`() {
        assertEquals("", upcomingWhenText(null, now))
        assertEquals("", upcomingWhenText("soon", now))
        // ISO-with-offset is NOT the wire format; accepting it would hide a contract change.
        assertEquals("", upcomingWhenText("2026-08-06T19:00:00+03:00", now))
    }

    @Test
    fun `a logged session's date is day and month`() {
        assertEquals("28 Jul", shortDateText("2026-07-28 20:00:00"))
        assertEquals("", shortDateText(null))
        assertEquals("", shortDateText("not a date"))
    }
}

class FitnessLogFormatTest {

    private fun entry(weight: Double? = null, sets: Int? = null, reps: Int? = null) =
        FitnessLogEntryDto(weight = weight, sets = sets, reps = reps, loggedAt = "2026-07-28 18:00:34")

    @Test
    fun `a whole weight loses its decimal point`() {
        assertEquals("100 kg", loadText(entry(weight = 100.0)))
        assertEquals("32.5 kg", loadText(entry(weight = 32.5)))
    }

    @Test
    fun `a set logged with no weight says nothing about weight`() {
        assertEquals("", loadText(entry(sets = 3, reps = 5)))
    }

    @Test
    fun `sets and reps combine, and either alone still reads`() {
        assertEquals("3 × 3", setsRepsText(entry(sets = 3, reps = 3)))
        assertEquals("3 sets", setsRepsText(entry(sets = 3)))
        assertEquals("1 set", setsRepsText(entry(sets = 1)))
        assertEquals("5 reps", setsRepsText(entry(reps = 5)))
        assertEquals("1 rep", setsRepsText(entry(reps = 1)))
    }

    @Test
    fun `a set with neither says nothing rather than zero by zero`() {
        assertEquals("", setsRepsText(entry()))
    }

    @Test
    fun `the personal best is the heaviest weight, since the agent computes none`() {
        val entries = listOf(entry(weight = 32.5), entry(weight = 40.0), entry(weight = 37.5))

        assertEquals(40.0, personalBest(entries))
    }

    @Test
    fun `an exercise with no weights anywhere has no best rather than a zero`() {
        assertNull(personalBest(listOf(entry(sets = 3, reps = 10), entry(reps = 12))))
        assertNull(personalBest(emptyList()))
    }
}

class FitnessExerciseFilterTest {

    private fun ex(name: String) = FitnessExerciseDto(exerciseName = name, logCount = 1)

    private val exercises = listOf(
        ex("Bench Press"),
        ex("Power Clean"),
        ex("Back Squat"),
        ex("Front Squat"),
    )

    @Test
    fun `an empty query is every exercise`() {
        assertEquals(4, filterExercises(exercises, "").size)
        assertEquals(4, filterExercises(exercises, "   ").size)
    }

    @Test
    fun `matching is case-insensitive and matches inside the name`() {
        assertEquals(
            listOf("Back Squat", "Front Squat"),
            filterExercises(exercises, "squat").map { it.exerciseName },
        )
    }

    @Test
    fun `a query matching nothing is empty, which the screen reads as no-match`() {
        assertTrue(filterExercises(exercises, "deadlift").isEmpty())
    }
}

class FitnessSessionDetailFormatTest {

    @Test
    fun `a pace reads as minutes and zero-padded seconds per kilometre`() {
        assertEquals("6:16 /km", paceText(376))
        assertEquals("7:05 /km", paceText(425))
        assertEquals("10:00 /km", paceText(600))
    }

    @Test
    fun `a pace of zero is a missing value that arrived as a number, not a fast run`() {
        assertEquals("", paceText(0))
        assertEquals("", paceText(-1))
        assertEquals("", paceText(null))
    }

    @Test
    fun `a whole measurement loses its decimal point`() {
        assertEquals("32", trimNumber(32.0))
        assertEquals("5.1", trimNumber(5.1))
    }

    @Test
    fun `the pain scale has four labels and nothing outside them`() {
        assertEquals("No pain", painText(0))
        assertEquals("Pain 1 / 3 — mild", painText(1))
        assertEquals("Pain 2 / 3 — noticeable", painText(2))
        assertEquals("Pain 3 / 3 — sharp", painText(3))
        // The range is checked agent-side; a value outside it has no honest label to take.
        assertEquals("", painText(4))
        assertEquals("", painText(-1))
        assertEquals("", painText(null))
    }

    @Test
    fun `a session's heading is its date and time`() {
        assertEquals("28 Jul · 20:00", sessionHeading("2026-07-28 20:00:00"))
    }

    @Test
    fun `an unreadable time still names the sheet rather than leaving it blank`() {
        assertEquals("Session", sessionHeading(null))
        assertEquals("Session", sessionHeading("whenever"))
    }

    @Test
    fun `the sub-heading capitalises both halves and drops a missing one`() {
        assertEquals("CrossFit · Completed", sessionSubheading("crossFit", "completed"))
        assertEquals("Running", sessionSubheading("running", ""))
        assertEquals("", sessionSubheading("", ""))
    }
}

class FitnessLastLoggedTest {

    private val now = LocalDateTime.parse("2026-08-06T09:00:00")

    private fun ago(days: Long) = now.minusDays(days).toLocalDate().toString() + " 07:00:00"

    @Test
    fun `recent days are named, not counted in weeks`() {
        assertEquals("today", lastLoggedText(ago(0), now))
        assertEquals("yesterday", lastLoggedText(ago(1), now))
        assertEquals("3 days ago", lastLoggedText(ago(3), now))
    }

    @Test
    fun `a week or two is coarse, because the question is whether it is still happening`() {
        assertEquals("last week", lastLoggedText(ago(9), now))
        assertEquals("3 weeks ago", lastLoggedText(ago(21), now))
    }

    @Test
    fun `months back are named by month, and a year is a year`() {
        assertEquals("last Mar", lastLoggedText("2026-03-14 07:00:00", now))
        assertEquals("over a year ago", lastLoggedText("2024-01-01 07:00:00", now))
    }

    @Test
    fun `a future timestamp is a clock disagreement, so it says nothing`() {
        // Better silence than "-2 days ago", which describes the clock rather than the training.
        assertEquals("", lastLoggedText(now.plusDays(2).toLocalDate().toString() + " 07:00:00", now))
    }

    @Test
    fun `an absent or unreadable timestamp says nothing`() {
        assertEquals("", lastLoggedText(null, now))
        assertEquals("", lastLoggedText("ages ago", now))
    }
}

class FitnessSourceTest {

    @Test
    fun `the two known sources read as words, not as their wire values`() {
        assertEquals("Arbox", sourceText("arbox"))
        assertEquals("Logged manually", sourceText("manual"))
    }

    @Test
    fun `an unrecognised source is still shown, because it is still a fact`() {
        assertEquals("Strava", sourceText("strava"))
    }

    @Test
    fun `no source says nothing rather than inventing one`() {
        assertEquals("", sourceText(null))
        assertEquals("", sourceText(""))
    }
}
