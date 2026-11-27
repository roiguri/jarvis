package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.CachedQuery
import com.jarvis.app.data.apps.TravelTileDto
import com.jarvis.app.data.apps.TravelTripDto
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import com.jarvis.app.ui.apps.appRefreshErrorMessage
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

class TravelPillAndSubtitleTest {

    private fun trip(
        destination: String = "Lisbon & Porto",
        destinationName: String = "Portugal",
        startDate: String? = "2027-05-02",
        endDate: String? = "2027-05-05",
        position: String = TravelTripDto.POSITION_BEFORE,
        today: String = "2026-08-06",
    ) = TravelTripDto(
        destination = destination,
        destinationName = destinationName,
        startDate = startDate,
        endDate = endDate,
        position = position,
        today = today,
    )

    @Test
    fun `during reads Day N of M, counting the start day as day one`() {
        // An 8-day trip, today is day 3 — the same figures fake_agent's `during` fixture
        // uses, so a client built against this test is already checked against that fixture.
        val pill = statusPillText(
            trip(startDate = "2026-08-04", endDate = "2026-08-11", position = "during", today = "2026-08-06"),
        )
        assertEquals("Day 3 of 8", pill)
    }

    @Test
    fun `before reads in X days`() {
        val pill = statusPillText(
            trip(startDate = "2026-08-10", endDate = "2026-08-12", position = "before", today = "2026-08-06"),
        )
        assertEquals("in 4 days", pill)
    }

    @Test
    fun `before is singular at exactly one day out`() {
        val pill = statusPillText(
            trip(startDate = "2026-08-07", endDate = "2026-08-09", position = "before", today = "2026-08-06"),
        )
        assertEquals("in 1 day", pill)
    }

    @Test
    fun `after reads Finished`() {
        val pill = statusPillText(trip(position = "after"))
        assertEquals("Finished", pill)
    }

    @Test
    fun `undated reads Someday`() {
        val pill = statusPillText(
            trip(startDate = null, endDate = null, position = "undated"),
        )
        assertEquals("Someday", pill)
    }

    @Test
    fun `subtitle carries dates, duration and the destination name`() {
        val subtitle = tripSubtitle(trip(destination = "Lisbon & Porto", destinationName = "Portugal"))
        assertEquals("2–5 May · 4 days · Portugal", subtitle)
    }

    @Test
    fun `destination name is suppressed when it repeats the destination`() {
        val subtitle = tripSubtitle(trip(destination = "Kyoto", destinationName = "Kyoto"))
        assertEquals("2–5 May · 4 days", subtitle)
    }

    @Test
    fun `a single-day trip has no plural duration`() {
        val subtitle = tripSubtitle(
            trip(destination = "Kyoto", destinationName = "Kyoto", startDate = "2027-05-02", endDate = "2027-05-02"),
        )
        assertEquals("2 May · 1 day", subtitle)
    }

    @Test
    fun `a trip crossing a month boundary formats each side with its own month`() {
        val subtitle = tripSubtitle(
            trip(destination = "Spain", destinationName = "Spain", startDate = "2027-04-28", endDate = "2027-05-02"),
        )
        assertEquals("28 Apr – 2 May · 5 days", subtitle)
    }

    @Test
    fun `a trip crossing the new year shows both years, not just the day count`() {
        // The case a naive formatter breaks: dropping the year here reads as a three-day
        // trip nine months in the past, not a week spanning New Year's.
        val subtitle = tripSubtitle(
            trip(destination = "Austria", destinationName = "Austria", startDate = "2026-12-28", endDate = "2027-01-03"),
        )
        assertEquals("28 Dec 2026 – 3 Jan 2027 · 7 days", subtitle)
    }

    @Test
    fun `an undated trip names no duration at all`() {
        val subtitle = tripSubtitle(
            trip(destination = "New Zealand", destinationName = "New Zealand", startDate = null, endDate = null),
        )
        assertEquals("No dates yet", subtitle)
    }

    @Test
    fun `an undated trip still appends the destination name when it differs`() {
        val subtitle = tripSubtitle(
            trip(destination = "South Island", destinationName = "New Zealand", startDate = null, endDate = null),
        )
        assertEquals("No dates yet · New Zealand", subtitle)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TravelUiStateMappingTest {

    private fun success(trip: TravelTripDto?) =
        NetworkOutcome.Success(TravelTileDto(trip = trip)) as NetworkOutcome<TravelTileDto>

    @Test
    fun `a silent agent reads as a timeout, never as an empty answer`() {
        assertEquals(TravelUiState.TimedOut, toTravelUiState(NetworkOutcome.Timeout))
    }

    @Test
    fun `the hub's own agent_timeout is the same news as a dead socket`() {
        val failure = NetworkOutcome.HttpFailure(
            status = 504,
            error = ApiError(code = "agent_timeout", message = "The agent did not answer in time."),
        )
        assertEquals(TravelUiState.TimedOut, toTravelUiState(failure))
    }

    @Test
    fun `a successful answer with no trip is loaded, not a timeout and not a failure`() {
        val state = toTravelUiState(success(trip = null))
        assertTrue(state is TravelUiState.Loaded)
        assertEquals(null, (state as TravelUiState.Loaded).tile.trip)
    }

    @Test
    fun `a busy hub surfaces its own message`() {
        val failure = NetworkOutcome.HttpFailure(
            status = 503,
            error = ApiError(code = "busy", message = "Too many app queries are already waiting."),
        )
        assertEquals(
            TravelUiState.Failed("Too many app queries are already waiting."),
            toTravelUiState(failure),
        )
    }

    @Test
    fun `a body this app cannot read fails rather than pretending there is no trip`() {
        assertTrue(toTravelUiState(NetworkOutcome.UnexpectedBody) is TravelUiState.Failed)
    }

    @Test
    fun `no failure path can reach an empty state`() {
        val failures = listOf(
            NetworkOutcome.Timeout,
            NetworkOutcome.Offline,
            NetworkOutcome.Unreachable,
            NetworkOutcome.UnexpectedBody,
            NetworkOutcome.HttpFailure(status = 500, error = null),
            NetworkOutcome.HttpFailure(
                status = 504,
                error = ApiError(code = "agent_timeout", message = "No answer."),
            ),
        )
        // The screen draws its "no trip" and "no days" panels from a Loaded tile alone, so
        // this is what keeps a silent or broken agent from ever being read as an empty trip.
        failures.forEach { outcome ->
            assertFalse(toTravelUiState(outcome) is TravelUiState.Loaded)
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class TravelViewModelTest {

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

    private class FakeQueryClient(private vararg val outcomes: NetworkOutcome<Any>) : AppQueryClient {
        override suspend fun <T> post(
            baseUrl: String,
            token: String,
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): NetworkOutcome<T> = throw NotImplementedError()

        var memoryHit: CachedQuery<Any>? = null
        var diskHit: CachedQuery<Any>? = null
        var getGate: CompletableDeferred<Unit>? = null

        val calls = mutableListOf<Pair<String, Map<String, String>>>()
        private var index = 0

        @Suppress("UNCHECKED_CAST")
        override fun <T> peekMemory(
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): CachedQuery<T>? = memoryHit as CachedQuery<T>?

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> peek(
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): CachedQuery<T>? = diskHit as CachedQuery<T>?

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> get(
            baseUrl: String,
            token: String,
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): NetworkOutcome<T> {
            calls += entryId to params
            getGate?.await()
            val outcome = outcomes[minOf(index, outcomes.lastIndex)]
            index++
            return outcome as NetworkOutcome<T>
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

    private fun tile(trip: TravelTripDto?) =
        NetworkOutcome.Success(TravelTileDto(trip = trip)) as NetworkOutcome<Any>

    private fun trip(destination: String = "Lisbon & Porto") = TravelTripDto(
        destination = destination,
        destinationName = "Portugal",
        startDate = "2027-05-02",
        endDate = "2027-05-05",
        position = "before",
        today = "2026-08-06",
    )

    private fun vm(
        client: FakeQueryClient,
        repo: SessionRepository = FakeSession(session),
        now: () -> Instant = { fixedNow },
    ) = TravelViewModel(repo, client, ns = "travel", now = now)

    @Test
    fun `the query asks for tile with no parameters`() = runTest {
        val client = FakeQueryClient(tile(trip()))
        vm(client)
        advanceUntilIdle()

        assertEquals("tile" to emptyMap<String, String>(), client.calls.single())
    }

    @Test
    fun `nothing is behind the wait until a tile has arrived`() = runTest {
        val model = vm(FakeQueryClient(tile(trip())))
        assertFalse(model.everLoaded.value)

        advanceUntilIdle()

        assertTrue(model.everLoaded.value)
    }

    @Test
    fun `a failure that has never succeeded still has nothing behind it`() = runTest {
        val model = vm(FakeQueryClient(NetworkOutcome.Timeout, tile(trip())))
        advanceUntilIdle()

        assertEquals(TravelUiState.TimedOut, model.state.value)
        assertFalse(model.everLoaded.value)

        model.retry()
        assertFalse(model.everLoaded.value)

        advanceUntilIdle()
        assertTrue(model.everLoaded.value)
    }

    @Test
    fun `retry asks again and can recover`() = runTest {
        val client = FakeQueryClient(NetworkOutcome.Timeout, tile(trip()))
        val model = vm(client)
        advanceUntilIdle()
        assertEquals(TravelUiState.TimedOut, model.state.value)

        model.retry()
        advanceUntilIdle()

        assertEquals(2, client.calls.size)
        assertTrue(model.state.value is TravelUiState.Loaded)
    }

    @Test
    fun `no session fails rather than querying`() = runTest {
        val client = FakeQueryClient(tile(trip()))
        val model = vm(client, repo = FakeSession(null))
        advanceUntilIdle()

        assertTrue(model.state.value is TravelUiState.Failed)
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun `sync memory hit starts Loaded with everLoaded and refreshing true then swaps fresh data`() = runTest {
        val cachedTile = TravelTileDto(trip = trip("Cached Kyoto"))
        val freshTile = TravelTileDto(trip = trip("Fresh Kyoto"))
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient(NetworkOutcome.Success(freshTile)).apply {
            memoryHit = CachedQuery(cachedTile, fixedNow.minusSeconds(60).toEpochMilli())
            getGate = gate
        }

        val model = vm(client)

        assertTrue(model.everLoaded.value)
        assertTrue(model.refreshing.value)
        assertEquals(TravelUiState.Loaded(cachedTile), model.state.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(TravelUiState.Loaded(freshTile), model.state.value)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `disk hit emits Loaded before network completes then swaps fresh data`() = runTest {
        val cachedTile = TravelTileDto(trip = trip("Disk Lisbon"))
        val freshTile = TravelTileDto(trip = trip("Fresh Lisbon"))
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient(NetworkOutcome.Success(freshTile)).apply {
            diskHit = CachedQuery(cachedTile, fixedNow.minusSeconds(120).toEpochMilli())
            getGate = gate
        }

        val model = vm(client)
        assertFalse(model.everLoaded.value)

        testScheduler.runCurrent()

        assertTrue(model.everLoaded.value)
        assertTrue(model.refreshing.value)
        assertEquals(TravelUiState.Loaded(cachedTile), model.state.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(TravelUiState.Loaded(freshTile), model.state.value)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `warm load offline keeps cached Loaded clears refreshing and emits Offline error`() = runTest {
        val cachedTile = TravelTileDto(trip = trip("Cached Lisbon"))
        val client = FakeQueryClient(NetworkOutcome.Offline).apply {
            memoryHit = CachedQuery(cachedTile, fixedNow.minusSeconds(120).toEpochMilli())
        }
        val model = vm(client)
        val errors = mutableListOf<String>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }

        advanceUntilIdle()
        collector.cancel()

        assertEquals(TravelUiState.Loaded(cachedTile), model.state.value)
        assertFalse(model.refreshing.value)
        assertEquals(listOf("Offline · updated 2 min ago"), errors)
    }

    @Test
    fun `warm load timeout keeps cached Loaded clears refreshing and emits refresh error`() = runTest {
        val cachedTile = TravelTileDto(trip = trip("Cached Lisbon"))
        val client = FakeQueryClient(NetworkOutcome.Timeout).apply {
            memoryHit = CachedQuery(cachedTile, fixedNow.minusSeconds(180).toEpochMilli())
        }
        val model = vm(client)
        val errors = mutableListOf<String>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }

        advanceUntilIdle()
        collector.cancel()

        assertEquals(TravelUiState.Loaded(cachedTile), model.state.value)
        assertFalse(model.refreshing.value)
        assertEquals(listOf("Couldn't refresh · updated 3 min ago"), errors)
    }

    @Test
    fun `retry while showing cached data refreshes without blanking to Loading`() = runTest {
        val cachedTile = TravelTileDto(trip = trip("Cached Lisbon"))
        val freshTile = TravelTileDto(trip = trip("Fresh Lisbon"))
        val client = FakeQueryClient(NetworkOutcome.Offline, NetworkOutcome.Success(freshTile)).apply {
            memoryHit = CachedQuery(cachedTile, fixedNow.minusSeconds(60).toEpochMilli())
        }
        val model = vm(client)
        advanceUntilIdle()
        assertEquals(TravelUiState.Loaded(cachedTile), model.state.value)
        assertFalse(model.refreshing.value)

        val retryGate = CompletableDeferred<Unit>()
        client.getGate = retryGate
        model.retry()
        testScheduler.runCurrent()

        assertEquals(TravelUiState.Loaded(cachedTile), model.state.value)
        assertTrue(model.refreshing.value)

        // Repeated retry while already refreshing is ignored.
        model.retry()
        testScheduler.runCurrent()
        assertEquals(2, client.calls.size)

        retryGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(TravelUiState.Loaded(freshTile), model.state.value)
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `appRefreshErrorMessage omits timestamp when lastFetchedAtMs is null`() {
        assertEquals("Offline", appRefreshErrorMessage(NetworkOutcome.Offline, null, fixedNow))
        assertEquals("Couldn't refresh", appRefreshErrorMessage(NetworkOutcome.Timeout, null, fixedNow))
    }
}
