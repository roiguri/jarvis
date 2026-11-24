package com.jarvis.app.ui.apps.fitness

import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.CachedQuery
import com.jarvis.app.data.apps.FitnessDashboardDto
import com.jarvis.app.data.apps.FitnessExerciseDto
import com.jarvis.app.data.apps.FitnessExerciseLogDto
import com.jarvis.app.data.apps.FitnessExercisesDto
import com.jarvis.app.data.apps.FitnessHistoryDto
import com.jarvis.app.data.apps.FitnessLogEntryDto
import com.jarvis.app.data.apps.FitnessSessionDetailDto
import com.jarvis.app.data.apps.FitnessSessionDto
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.DeserializationStrategy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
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

@OptIn(ExperimentalCoroutinesApi::class)
class FitnessViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSession(private val session: ActiveSession?) : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession? = session
        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() = Unit
    }

    private class FakeQueryClient : AppQueryClient {
        override suspend fun <T> post(
            baseUrl: String,
            token: String,
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): NetworkOutcome<T> = throw NotImplementedError()

        val memoryHits = mutableMapOf<Pair<String, Map<String, String>>, CachedQuery<Any>>()
        val diskHits = mutableMapOf<Pair<String, Map<String, String>>, CachedQuery<Any>>()
        val gates = mutableMapOf<Pair<String, Map<String, String>>, CompletableDeferred<Unit>>()
        private val outcomes = mutableMapOf<Pair<String, Map<String, String>>, ArrayDeque<NetworkOutcome<Any>>>()

        val peekMemoryCalls = mutableListOf<Pair<String, Map<String, String>>>()
        val peekCalls = mutableListOf<Pair<String, Map<String, String>>>()
        val getCalls = mutableListOf<Pair<String, Map<String, String>>>()

        fun enqueue(
            entryId: String,
            params: Map<String, String> = emptyMap(),
            vararg items: NetworkOutcome<Any>,
        ) {
            val queue = outcomes.getOrPut(entryId to params) { ArrayDeque() }
            items.forEach { queue.addLast(it) }
        }

        @Suppress("UNCHECKED_CAST")
        override fun <T> peekMemory(
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): CachedQuery<T>? {
            peekMemoryCalls += entryId to params
            return memoryHits[entryId to params] as CachedQuery<T>?
        }

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> peek(
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): CachedQuery<T>? {
            peekCalls += entryId to params
            return diskHits[entryId to params] as CachedQuery<T>?
        }

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> get(
            baseUrl: String,
            token: String,
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): NetworkOutcome<T> {
            val key = entryId to params
            getCalls += key
            gates[key]?.await()
            val queue = outcomes[key] ?: error("No queued outcome for $key")
            val next = if (queue.size > 1) queue.removeFirst() else queue.first()
            return next as NetworkOutcome<T>
        }
    }

    private val session = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "alex",
            displayName = "Alex",
            deviceId = "d_1",
        ),
        token = "tok",
    )

    private val fixedNow: Instant = Instant.parse("2026-08-06T12:00:00Z")

    private fun dashboard(totalYear: Int = 10) = FitnessDashboardDto(totalYear = totalYear)

    private fun sessionRow(id: Int, summary: String = "Session $id") = FitnessSessionDto(
        workoutId = id,
        scheduledTime = "2026-08-0$id 19:00:00",
        sessionType = "crossfit",
        status = FitnessSessionDto.STATUS_COMPLETED,
        summary = summary,
    )

    private fun history(ids: List<Int>, nextBefore: String? = null) = FitnessHistoryDto(
        sessions = ids.map { sessionRow(it) },
        nextBefore = nextBefore,
    )

    private fun exercises(vararg names: String) = FitnessExercisesDto(
        exercises = names.map { FitnessExerciseDto(exerciseName = it, logCount = 1) },
    )

    private fun log(name: String, vararg weights: Double) = FitnessExerciseLogDto(
        exerciseName = name,
        entries = weights.map { FitnessLogEntryDto(weight = it, loggedAt = "2026-08-01 10:00:00") },
    )

    private fun detail(id: Int, result: String = "10:00") = FitnessSessionDetailDto(
        workoutId = id,
        scheduledTime = "2026-08-01 19:00:00",
        sessionType = "crossfit",
        status = FitnessSessionDto.STATUS_COMPLETED,
        wodResult = result,
    )

    private fun vm(
        client: FakeQueryClient,
        repo: SessionRepository = FakeSession(session),
        now: () -> Instant = { fixedNow },
    ) = FitnessViewModel(repo, client, ns = "fitness", now = now)

    @Test
    fun `cold dashboard starts Loading with everLoaded and refreshing false then loads`() = runTest {
        val fresh = dashboard(totalYear = 42)
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(fresh))
        }

        val model = vm(client)
        assertEquals(FitnessUiState.Loading, model.state.value)
        assertFalse(model.everLoaded.value)
        assertFalse(model.refreshing.value)

        advanceUntilIdle()

        assertEquals(FitnessUiState.Loaded(fresh), model.state.value)
        assertTrue(model.everLoaded.value)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `cold dashboard failure keeps everLoaded and refreshing false and retry recovers`() = runTest {
        val fresh = dashboard(totalYear = 18)
        val client = FakeQueryClient().apply {
            enqueue(
                FitnessViewModel.ENTRY_DASHBOARD,
                emptyMap(),
                NetworkOutcome.Timeout,
                NetworkOutcome.Success(fresh),
            )
        }

        val model = vm(client)
        advanceUntilIdle()

        assertEquals(FitnessUiState.TimedOut, model.state.value)
        assertFalse(model.everLoaded.value)
        assertFalse(model.refreshing.value)

        model.retry()
        assertEquals(FitnessUiState.Loading, model.state.value)
        assertFalse(model.everLoaded.value)

        advanceUntilIdle()

        assertEquals(FitnessUiState.Loaded(fresh), model.state.value)
        assertTrue(model.everLoaded.value)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `dashboard sync memory hit starts Loaded with everLoaded and refreshing true then swaps fresh`() = runTest {
        val cached = dashboard(totalYear = 11)
        val fresh = dashboard(totalYear = 12)
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            memoryHits[FitnessViewModel.ENTRY_DASHBOARD to emptyMap()] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            gates[FitnessViewModel.ENTRY_DASHBOARD to emptyMap()] = gate
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(fresh))
        }

        val model = vm(client)

        assertTrue(model.everLoaded.value)
        assertTrue(model.refreshing.value)
        assertEquals(FitnessUiState.Loaded(cached), model.state.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(FitnessUiState.Loaded(fresh), model.state.value)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `dashboard disk hit emits Loaded before network completes then swaps fresh`() = runTest {
        val cached = dashboard(totalYear = 15)
        val fresh = dashboard(totalYear = 16)
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            diskHits[FitnessViewModel.ENTRY_DASHBOARD to emptyMap()] =
                CachedQuery(cached, fixedNow.minusSeconds(120).toEpochMilli())
            gates[FitnessViewModel.ENTRY_DASHBOARD to emptyMap()] = gate
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(fresh))
        }

        val model = vm(client)
        assertFalse(model.everLoaded.value)

        testScheduler.runCurrent()

        assertTrue(model.everLoaded.value)
        assertTrue(model.refreshing.value)
        assertEquals(FitnessUiState.Loaded(cached), model.state.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(FitnessUiState.Loaded(fresh), model.state.value)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `dashboard offline and timeout keep cached Loaded clear refreshing and emit FitnessRefreshError`() = runTest {
        val cached = dashboard(totalYear = 20)
        val client = FakeQueryClient().apply {
            memoryHits[FitnessViewModel.ENTRY_DASHBOARD to emptyMap()] =
                CachedQuery(cached, fixedNow.minusSeconds(120).toEpochMilli())
            enqueue(
                FitnessViewModel.ENTRY_DASHBOARD,
                emptyMap(),
                NetworkOutcome.Offline,
                NetworkOutcome.Timeout,
            )
        }
        val model = vm(client)
        val errors = mutableListOf<FitnessRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }

        advanceUntilIdle()
        assertEquals(FitnessUiState.Loaded(cached), model.state.value)
        assertFalse(model.refreshing.value)

        model.retryRefresh(FitnessRefreshTarget.DASHBOARD)
        advanceUntilIdle()
        collector.cancel()

        assertEquals(FitnessUiState.Loaded(cached), model.state.value)
        assertFalse(model.refreshing.value)
        assertEquals(
            listOf(
                FitnessRefreshError("Offline · updated 2 min ago", FitnessRefreshTarget.DASHBOARD),
                FitnessRefreshError("Couldn't refresh · updated 2 min ago", FitnessRefreshTarget.DASHBOARD),
            ),
            errors,
        )
    }

    @Test
    fun `retry while showing cached dashboard refreshes without blanking and ignores duplicates`() = runTest {
        val cached = dashboard(totalYear = 5)
        val fresh = dashboard(totalYear = 6)
        val retryGate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            memoryHits[FitnessViewModel.ENTRY_DASHBOARD to emptyMap()] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            enqueue(
                FitnessViewModel.ENTRY_DASHBOARD,
                emptyMap(),
                NetworkOutcome.Offline,
                NetworkOutcome.Success(fresh),
            )
        }
        val model = vm(client)
        advanceUntilIdle()
        assertEquals(FitnessUiState.Loaded(cached), model.state.value)

        client.gates[FitnessViewModel.ENTRY_DASHBOARD to emptyMap()] = retryGate
        model.retry()
        testScheduler.runCurrent()

        assertEquals(FitnessUiState.Loaded(cached), model.state.value)
        assertTrue(model.refreshing.value)

        model.retry()
        testScheduler.runCurrent()
        assertEquals(2, client.getCalls.size)

        retryGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(FitnessUiState.Loaded(fresh), model.state.value)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `history page 1 memory hit renders immediately and live response replaces instead of appending`() = runTest {
        val cachedPage = history(listOf(1, 2), nextBefore = "c1")
        val freshPage = history(listOf(2, 3), nextBefore = "c2")
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            memoryHits[FitnessViewModel.ENTRY_HISTORY to emptyMap()] =
                CachedQuery(cachedPage, fixedNow.minusSeconds(90).toEpochMilli())
            gates[FitnessViewModel.ENTRY_HISTORY to emptyMap()] = gate
            enqueue(FitnessViewModel.ENTRY_HISTORY, emptyMap(), NetworkOutcome.Success(freshPage))
        }
        val model = vm(client)
        advanceUntilIdle()

        model.ensureHistory()

        assertTrue(model.history.value.loaded)
        assertFalse(model.history.value.loading)
        assertEquals(listOf(1, 2), model.history.value.sessions.map { it.workoutId })
        assertEquals("c1", model.history.value.nextBefore)
        assertTrue(model.refreshing.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(2, 3), model.history.value.sessions.map { it.workoutId })
        assertEquals("c2", model.history.value.nextBefore)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `history disk hit failure emits FitnessRefreshError and retryRefresh revalidates without blanking`() = runTest {
        val cachedPage = history(listOf(1, 2), nextBefore = "c1")
        val freshPage = history(listOf(4, 5), nextBefore = null)
        val historyGate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            diskHits[FitnessViewModel.ENTRY_HISTORY to emptyMap()] =
                CachedQuery(cachedPage, fixedNow.minusSeconds(180).toEpochMilli())
            gates[FitnessViewModel.ENTRY_HISTORY to emptyMap()] = historyGate
            enqueue(
                FitnessViewModel.ENTRY_HISTORY,
                emptyMap(),
                NetworkOutcome.Timeout,
                NetworkOutcome.Success(freshPage),
            )
        }
        val model = vm(client)
        val errors = mutableListOf<FitnessRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }
        advanceUntilIdle()

        model.ensureHistory()
        testScheduler.runCurrent()

        assertTrue(model.history.value.loaded)
        assertTrue(model.refreshing.value)
        assertEquals(listOf(1, 2), model.history.value.sessions.map { it.workoutId })

        historyGate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshing.value)
        assertNull(model.history.value.error)
        assertEquals(listOf(1, 2), model.history.value.sessions.map { it.workoutId })
        assertEquals(
            listOf(FitnessRefreshError("Couldn't refresh · updated 3 min ago", FitnessRefreshTarget.HISTORY)),
            errors,
        )

        val retryGate = CompletableDeferred<Unit>()
        client.gates[FitnessViewModel.ENTRY_HISTORY to emptyMap()] = retryGate
        model.retryRefresh(FitnessRefreshTarget.HISTORY)
        testScheduler.runCurrent()

        assertTrue(model.refreshing.value)
        assertFalse(model.history.value.loading)
        assertEquals(listOf(1, 2), model.history.value.sessions.map { it.workoutId })

        retryGate.complete(Unit)
        advanceUntilIdle()
        collector.cancel()

        assertEquals(listOf(4, 5), model.history.value.sessions.map { it.workoutId })
        assertNull(model.history.value.nextBefore)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `loadMoreHistory skips cache appends live page 2 and retries cursor on failure`() = runTest {
        val page1 = history(listOf(1, 2), nextBefore = "c1")
        val page2 = history(listOf(3, 4), nextBefore = null)
        val page2Params = mapOf("before" to "c1")
        val page2Gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            enqueue(FitnessViewModel.ENTRY_HISTORY, emptyMap(), NetworkOutcome.Success(page1))
            gates[FitnessViewModel.ENTRY_HISTORY to page2Params] = page2Gate
            enqueue(
                FitnessViewModel.ENTRY_HISTORY,
                page2Params,
                NetworkOutcome.Offline,
                NetworkOutcome.Success(page2),
            )
        }
        val model = vm(client)
        val errors = mutableListOf<FitnessRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }
        advanceUntilIdle()

        model.ensureHistory()
        advanceUntilIdle()
        assertEquals(listOf(1, 2), model.history.value.sessions.map { it.workoutId })

        model.loadMoreHistory()
        testScheduler.runCurrent()
        assertTrue(model.history.value.loading)
        assertFalse(model.refreshing.value)

        page2Gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.history.value.loading)
        assertEquals("You are offline.", model.history.value.error)
        assertEquals(listOf(1, 2), model.history.value.sessions.map { it.workoutId })
        assertTrue(errors.isEmpty())

        client.gates.remove(FitnessViewModel.ENTRY_HISTORY to page2Params)
        model.retryHistory()
        advanceUntilIdle()
        collector.cancel()

        assertNull(model.history.value.error)
        assertEquals(listOf(1, 2, 3, 4), model.history.value.sessions.map { it.workoutId })
        assertTrue(client.peekMemoryCalls.none { it.second.containsKey("before") })
        assertTrue(client.peekCalls.none { it.second.containsKey("before") })
    }

    @Test
    fun `exercises memory and disk hits render immediately and failure emits FitnessRefreshError`() = runTest {
        val cached = exercises("Squat", "Bench")
        val fresh = exercises("Squat", "Bench", "Deadlift")
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            diskHits[FitnessViewModel.ENTRY_EXERCISES to emptyMap()] =
                CachedQuery(cached, fixedNow.minusSeconds(240).toEpochMilli())
            gates[FitnessViewModel.ENTRY_EXERCISES to emptyMap()] = gate
            enqueue(
                FitnessViewModel.ENTRY_EXERCISES,
                emptyMap(),
                NetworkOutcome.Offline,
                NetworkOutcome.Success(fresh),
            )
        }
        val model = vm(client)
        val errors = mutableListOf<FitnessRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }
        advanceUntilIdle()

        model.ensureExercises()
        testScheduler.runCurrent()

        assertTrue(model.exercises.value.loaded)
        assertFalse(model.exercises.value.loading)
        assertTrue(model.refreshing.value)
        assertEquals(listOf("Squat", "Bench"), model.exercises.value.exercises.map { it.exerciseName })

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshing.value)
        assertNull(model.exercises.value.error)
        assertEquals(listOf("Squat", "Bench"), model.exercises.value.exercises.map { it.exerciseName })
        assertEquals(
            listOf(FitnessRefreshError("Offline · updated 4 min ago", FitnessRefreshTarget.EXERCISES)),
            errors,
        )

        client.gates.remove(FitnessViewModel.ENTRY_EXERCISES to emptyMap())
        model.retryRefresh(FitnessRefreshTarget.EXERCISES)
        advanceUntilIdle()
        collector.cancel()

        assertEquals(listOf("Squat", "Bench", "Deadlift"), model.exercises.value.exercises.map { it.exerciseName })
    }

    @Test
    fun `exercise log cache hit preserves empty cached log on failure and refreshes in place`() = runTest {
        val squatParams = mapOf("exercise_name" to "Squat")
        val emptyCachedLog = log("Squat")
        val freshLog = log("Squat", 100.0)
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            memoryHits[FitnessViewModel.ENTRY_EXERCISE_LOG to squatParams] =
                CachedQuery(emptyCachedLog, fixedNow.minusSeconds(60).toEpochMilli())
            gates[FitnessViewModel.ENTRY_EXERCISE_LOG to squatParams] = gate
            enqueue(
                FitnessViewModel.ENTRY_EXERCISE_LOG,
                squatParams,
                NetworkOutcome.Offline,
                NetworkOutcome.Success(freshLog),
            )
        }
        val model = vm(client)
        val errors = mutableListOf<FitnessRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }
        advanceUntilIdle()

        model.toggleExercise("Squat")
        assertEquals("Squat", model.openExercise.value)
        assertFalse(model.log.value.loading)
        assertTrue(model.refreshing.value)
        assertTrue(model.log.value.entries.isEmpty())

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshing.value)
        assertNull(model.log.value.error)
        assertEquals(
            listOf(FitnessRefreshError("Offline · updated 1 min ago", FitnessRefreshTarget.EXERCISE_LOG)),
            errors,
        )

        val retryGate = CompletableDeferred<Unit>()
        client.gates[FitnessViewModel.ENTRY_EXERCISE_LOG to squatParams] = retryGate
        model.retryRefresh(FitnessRefreshTarget.EXERCISE_LOG)
        testScheduler.runCurrent()

        assertFalse(model.log.value.loading)
        assertTrue(model.refreshing.value)

        retryGate.complete(Unit)
        advanceUntilIdle()
        collector.cancel()

        assertEquals(listOf(100.0), model.log.value.entries.mapNotNull { it.weight })
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `switching or closing exercise clears previous log and refreshing`() = runTest {
        val squatParams = mapOf("exercise_name" to "Squat")
        val benchParams = mapOf("exercise_name" to "Bench")
        val squatGate = CompletableDeferred<Unit>()
        val benchGate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            memoryHits[FitnessViewModel.ENTRY_EXERCISE_LOG to squatParams] =
                CachedQuery(log("Squat", 120.0), fixedNow.minusSeconds(60).toEpochMilli())
            gates[FitnessViewModel.ENTRY_EXERCISE_LOG to squatParams] = squatGate
            gates[FitnessViewModel.ENTRY_EXERCISE_LOG to benchParams] = benchGate
            enqueue(FitnessViewModel.ENTRY_EXERCISE_LOG, squatParams, NetworkOutcome.Success(log("Squat", 125.0)))
            enqueue(FitnessViewModel.ENTRY_EXERCISE_LOG, benchParams, NetworkOutcome.Success(log("Bench", 80.0)))
        }
        val model = vm(client)
        advanceUntilIdle()

        model.toggleExercise("Squat")
        assertEquals(listOf(120.0), model.log.value.entries.mapNotNull { it.weight })
        assertTrue(model.refreshing.value)

        // Switching to an uncached exercise must clear the prior exercise's cached entries immediately.
        model.toggleExercise("Bench")
        assertEquals("Bench", model.openExercise.value)
        assertTrue(model.log.value.loading)
        assertTrue(model.log.value.entries.isEmpty())
        assertFalse(model.refreshing.value)

        benchGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(80.0), model.log.value.entries.mapNotNull { it.weight })

        model.toggleExercise("Bench")
        assertNull(model.openExercise.value)
        assertFalse(model.refreshing.value)
        assertTrue(model.log.value.entries.isEmpty())
    }

    @Test
    fun `session detail disk hit keeps cached detail on failure and retryRefresh refreshes in place`() = runTest {
        val sessionParams = mapOf("workout_id" to "7")
        val cached = detail(7, result = "Cached 10:00")
        val fresh = detail(7, result = "Fresh 09:45")
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            diskHits[FitnessViewModel.ENTRY_SESSION to sessionParams] =
                CachedQuery(cached, fixedNow.minusSeconds(300).toEpochMilli())
            gates[FitnessViewModel.ENTRY_SESSION to sessionParams] = gate
            enqueue(
                FitnessViewModel.ENTRY_SESSION,
                sessionParams,
                NetworkOutcome.Timeout,
                NetworkOutcome.Success(fresh),
            )
        }
        val model = vm(client)
        val errors = mutableListOf<FitnessRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }
        advanceUntilIdle()

        model.openSession(7, "1 Aug · 19:00", "CrossFit · Completed")
        testScheduler.runCurrent()

        val opened = model.detail.value
        assertNotNull(opened)
        assertEquals(cached, opened?.detail)
        assertFalse(opened!!.loading)
        assertTrue(model.refreshing.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshing.value)
        assertNull(model.detail.value?.error)
        assertEquals(cached, model.detail.value?.detail)
        assertEquals(
            listOf(FitnessRefreshError("Couldn't refresh · updated 5 min ago", FitnessRefreshTarget.SESSION_DETAIL)),
            errors,
        )

        val retryGate = CompletableDeferred<Unit>()
        client.gates[FitnessViewModel.ENTRY_SESSION to sessionParams] = retryGate
        model.retryRefresh(FitnessRefreshTarget.SESSION_DETAIL)
        testScheduler.runCurrent()

        assertFalse(model.detail.value!!.loading)
        assertEquals(cached, model.detail.value?.detail)
        assertTrue(model.refreshing.value)

        retryGate.complete(Unit)
        advanceUntilIdle()
        collector.cancel()

        assertEquals(fresh, model.detail.value?.detail)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `closing session sheet while revalidating drops late response and clears refreshing`() = runTest {
        val sessionParams = mapOf("workout_id" to "7")
        val cached = detail(7, result = "Cached")
        val fresh = detail(7, result = "Fresh")
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            memoryHits[FitnessViewModel.ENTRY_SESSION to sessionParams] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            gates[FitnessViewModel.ENTRY_SESSION to sessionParams] = gate
            enqueue(FitnessViewModel.ENTRY_SESSION, sessionParams, NetworkOutcome.Success(fresh))
        }
        val model = vm(client)
        advanceUntilIdle()

        model.openSession(7, "1 Aug · 19:00", "CrossFit · Completed")
        assertTrue(model.refreshing.value)
        assertEquals(cached, model.detail.value?.detail)

        model.closeSession()
        assertNull(model.detail.value)
        assertFalse(model.refreshing.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertNull(model.detail.value)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `refreshing stays true until all concurrent cached revalidations complete`() = runTest {
        val dashGate = CompletableDeferred<Unit>()
        val histGate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            memoryHits[FitnessViewModel.ENTRY_DASHBOARD to emptyMap()] =
                CachedQuery(dashboard(1), fixedNow.minusSeconds(60).toEpochMilli())
            memoryHits[FitnessViewModel.ENTRY_HISTORY to emptyMap()] =
                CachedQuery(history(listOf(1)), fixedNow.minusSeconds(60).toEpochMilli())
            gates[FitnessViewModel.ENTRY_DASHBOARD to emptyMap()] = dashGate
            gates[FitnessViewModel.ENTRY_HISTORY to emptyMap()] = histGate
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard(2)))
            enqueue(FitnessViewModel.ENTRY_HISTORY, emptyMap(), NetworkOutcome.Success(history(listOf(2))))
        }
        val model = vm(client)
        assertTrue(model.refreshing.value)

        model.ensureHistory()
        assertTrue(model.refreshing.value)

        dashGate.complete(Unit)
        testScheduler.runCurrent()
        assertTrue(model.refreshing.value)

        histGate.complete(Unit)
        advanceUntilIdle()
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `exercises memory hit renders synchronously and cold failure surfaces inline error`() = runTest {
        val cached = exercises("Clean", "Snatch")
        val fresh = exercises("Clean", "Snatch", "Jerk")
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            memoryHits[FitnessViewModel.ENTRY_EXERCISES to emptyMap()] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            gates[FitnessViewModel.ENTRY_EXERCISES to emptyMap()] = gate
            enqueue(FitnessViewModel.ENTRY_EXERCISES, emptyMap(), NetworkOutcome.Success(fresh))
        }
        val model = vm(client)
        advanceUntilIdle()

        model.ensureExercises()
        assertTrue(model.exercises.value.loaded)
        assertFalse(model.exercises.value.loading)
        assertTrue(model.refreshing.value)
        assertEquals(listOf("Clean", "Snatch"), model.exercises.value.exercises.map { it.exerciseName })

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("Clean", "Snatch", "Jerk"), model.exercises.value.exercises.map { it.exerciseName })
        assertFalse(model.refreshing.value)

        // Cold failure path on uncached exercises still shows inline error without refresh toast.
        val coldClient = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            enqueue(FitnessViewModel.ENTRY_EXERCISES, emptyMap(), NetworkOutcome.Offline)
        }
        val coldModel = vm(coldClient)
        advanceUntilIdle()
        coldModel.ensureExercises()
        advanceUntilIdle()
        assertFalse(coldModel.exercises.value.loaded)
        assertEquals("You are offline.", coldModel.exercises.value.error)
    }

    @Test
    fun `exercise log disk hit renders before network and keeps entries on timeout`() = runTest {
        val params = mapOf("exercise_name" to "Deadlift")
        val cached = log("Deadlift", 140.0)
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            diskHits[FitnessViewModel.ENTRY_EXERCISE_LOG to params] =
                CachedQuery(cached, fixedNow.minusSeconds(120).toEpochMilli())
            gates[FitnessViewModel.ENTRY_EXERCISE_LOG to params] = gate
            enqueue(FitnessViewModel.ENTRY_EXERCISE_LOG, params, NetworkOutcome.Timeout)
        }
        val model = vm(client)
        val errors = mutableListOf<FitnessRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }
        advanceUntilIdle()

        model.toggleExercise("Deadlift")
        assertTrue(model.log.value.loading)
        testScheduler.runCurrent()

        assertFalse(model.log.value.loading)
        assertTrue(model.refreshing.value)
        assertEquals(listOf(140.0), model.log.value.entries.mapNotNull { it.weight })

        gate.complete(Unit)
        advanceUntilIdle()
        collector.cancel()

        assertFalse(model.refreshing.value)
        assertNull(model.log.value.error)
        assertEquals(listOf(140.0), model.log.value.entries.mapNotNull { it.weight })
        assertEquals(
            listOf(FitnessRefreshError("Couldn't refresh · updated 2 min ago", FitnessRefreshTarget.EXERCISE_LOG)),
            errors,
        )
    }

    @Test
    fun `session detail memory hit renders synchronously and swaps fresh`() = runTest {
        val params = mapOf("workout_id" to "9")
        val cached = detail(9, result = "Mem 12:00")
        val fresh = detail(9, result = "Live 11:30")
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient().apply {
            enqueue(FitnessViewModel.ENTRY_DASHBOARD, emptyMap(), NetworkOutcome.Success(dashboard()))
            memoryHits[FitnessViewModel.ENTRY_SESSION to params] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            gates[FitnessViewModel.ENTRY_SESSION to params] = gate
            enqueue(FitnessViewModel.ENTRY_SESSION, params, NetworkOutcome.Success(fresh))
        }
        val model = vm(client)
        advanceUntilIdle()

        model.openSession(9, "1 Aug · 19:00", "CrossFit · Completed")
        assertFalse(model.detail.value!!.loading)
        assertEquals(cached, model.detail.value?.detail)
        assertTrue(model.refreshing.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(fresh, model.detail.value?.detail)
        assertFalse(model.refreshing.value)
    }
}
