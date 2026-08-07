package com.jarvis.app.ui.apps.fitness

import com.jarvis.app.data.apps.FitnessPlanDto
import com.jarvis.app.data.apps.FitnessSessionDto
import com.jarvis.app.data.apps.FitnessTileDto
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FitnessUiStateTest {

    private val tile = FitnessTileDto(today = "2026-08-06")

    @Test
    fun `a successful answer is the tile`() {
        assertEquals(
            FitnessUiState.Loaded(tile),
            toFitnessUiState(NetworkOutcome.Success(tile)),
        )
    }

    @Test
    fun `a socket timeout is the agent not answering`() {
        assertEquals(FitnessUiState.TimedOut, toFitnessUiState(NetworkOutcome.Timeout))
    }

    @Test
    fun `the hub's own agent_timeout is the same news as the socket's`() {
        // The two differ only in whose patience ran out first, so they must not read
        // differently to someone holding the phone.
        val failure = NetworkOutcome.HttpFailure(
            status = 504,
            error = ApiError(code = "agent_timeout", message = "the agent did not answer"),
        )

        assertEquals(FitnessUiState.TimedOut, toFitnessUiState(failure))
    }

    @Test
    fun `any other http failure carries the hub's own message`() {
        val failure = NetworkOutcome.HttpFailure(
            status = 404,
            error = ApiError(code = "not_found", message = "no such entry"),
        )

        assertEquals(FitnessUiState.Failed("no such entry"), toFitnessUiState(failure))
    }

    @Test
    fun `a failure with no error body still says something`() {
        val state = toFitnessUiState(NetworkOutcome.HttpFailure(status = 500, error = null))

        assertTrue(state is FitnessUiState.Failed && state.message.isNotBlank())
    }

    @Test
    fun `offline, unreachable and unreadable are each their own sentence`() {
        val messages = listOf(
            NetworkOutcome.Offline,
            NetworkOutcome.Unreachable,
            NetworkOutcome.UnexpectedBody,
        ).map { (toFitnessUiState(it) as FitnessUiState.Failed).message }

        assertEquals(messages.size, messages.toSet().size)
    }
}

class FitnessHeaderTest {

    private fun plan(short: String, done: Int, target: Int) =
        FitnessPlanDto(name = short, short = short, done = done, target = target)

    @Test
    fun `the subtitle counts every plan against its target`() {
        val tile = FitnessTileDto(
            plans = listOf(plan("CrossFit", 3, 4), plan("Running", 1, 2)),
        )

        assertEquals("3/4 CrossFit · 1/2 Running", headerSubtitle(tile))
    }

    @Test
    fun `no plans is an empty subtitle, not a fabricated one`() {
        assertEquals("", headerSubtitle(FitnessTileDto()))
    }
}

class FitnessWhenTextTest {

    private fun session(startsAt: String?) =
        FitnessSessionDto(id = "s", startsAt = startsAt)

    @Test
    fun `a session later today reads Today`() {
        val text = sessionWhenText(session("2026-08-06T18:00:00+03:00"), today = "2026-08-06")

        assertEquals("Today · 18:00", text)
    }

    @Test
    fun `the next day reads Tomorrow`() {
        val text = sessionWhenText(session("2026-08-07T06:30:00+03:00"), today = "2026-08-06")

        assertEquals("Tomorrow · 06:30", text)
    }

    @Test
    fun `inside the week reads as a weekday`() {
        // 2026-08-14 is a Friday.
        val text = sessionWhenText(session("2026-08-14T07:00:00+03:00"), today = "2026-08-10")

        assertEquals("Fri · 07:00", text)
    }

    @Test
    fun `past a week a weekday would be ambiguous, so the date is used`() {
        val text = sessionWhenText(session("2026-08-20T07:00:00+03:00"), today = "2026-08-06")

        assertEquals("20 Aug · 07:00", text)
    }

    @Test
    fun `the agent's today decides the day, never the device's`() {
        // The same instant against two different agent dates must name two different days,
        // which is what proves nothing here is reading a system clock.
        val at = session("2026-08-07T06:30:00+03:00")

        assertEquals("Tomorrow · 06:30", sessionWhenText(at, today = "2026-08-06"))
        assertEquals("Today · 06:30", sessionWhenText(at, today = "2026-08-07"))
    }

    @Test
    fun `with no today from the agent the time still shows, but no day is claimed`() {
        assertEquals("06:30", sessionWhenText(session("2026-08-07T06:30:00+03:00"), today = null))
    }

    @Test
    fun `an unparseable or absent start time draws nothing rather than a guess`() {
        assertEquals("", sessionWhenText(session(null), today = "2026-08-06"))
        assertEquals("", sessionWhenText(session("soon"), today = "2026-08-06"))
    }

    @Test
    fun `a logged session's date is day and month`() {
        assertEquals("5 Aug", shortDateText("2026-08-05"))
        assertEquals("", shortDateText(null))
        assertEquals("", shortDateText("not a date"))
    }
}

class FitnessFriendsLineTest {

    @Test
    fun `one friend is singular`() {
        assertEquals("Ron is booked in", friendsLine(listOf("Ron")))
    }

    @Test
    fun `two friends are joined with and`() {
        assertEquals("Ron and Maya are booked in", friendsLine(listOf("Ron", "Maya")))
    }

    @Test
    fun `three or more take commas until the last`() {
        assertEquals(
            "Ron, Tal and Maya are booked in",
            friendsLine(listOf("Ron", "Tal", "Maya")),
        )
    }

    @Test
    fun `nobody booked in is an empty line, which the card then omits`() {
        assertEquals("", friendsLine(emptyList()))
    }
}
