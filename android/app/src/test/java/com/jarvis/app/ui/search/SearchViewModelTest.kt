package com.jarvis.app.ui.search

import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.chat.SearchApi
import com.jarvis.app.data.chat.SearchPage
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private val session = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "alex",
            displayName = "Alex",
            deviceId = "d_1",
        ),
        token = "tok",
    )

    private fun message(id: Int, text: String) =
        Message(id = id, role = Role.USER, createdAt = "2026-08-06T10:00:00+00:00", text = text)

    private fun page(vararg texts: String, hasMore: Boolean = false) =
        NetworkOutcome.Success(
            SearchPage(texts.mapIndexed { i, t -> message(i + 1, t) }, hasMore),
        )

    private fun vm(api: SearchApi, repo: SessionRepository = FakeSession(session)) =
        SearchViewModel(repo, api)

    // ── the states ───────────────────────────────────────────────────────

    @Test
    fun `it starts idle, having been asked nothing`() = runTest {
        assertEquals(SearchUiState.Idle, vm(FakeSearchApi(page("x"))).state.value)
    }

    @Test
    fun `a term goes in flight before it resolves`() = runTest {
        val model = vm(FakeSearchApi(page("book the lisbon flights")))
        model.onTermChanged("lisbon")

        assertEquals(SearchUiState.InFlight, model.state.value)
    }

    @Test
    fun `a match becomes results`() = runTest {
        val model = vm(FakeSearchApi(page("book the lisbon flights", hasMore = true)))
        model.onTermChanged("lisbon")
        advanceUntilIdle()

        val state = model.state.value
        assertTrue(state is SearchUiState.Results)
        assertEquals(listOf("book the lisbon flights"), (state as SearchUiState.Results).messages.map { it.text })
        assertTrue(state.hasMore)
    }

    @Test
    fun `an empty answer is a no-match that carries the term`() = runTest {
        val model = vm(FakeSearchApi(page()))
        model.onTermChanged("reykjavik")
        advanceUntilIdle()

        assertEquals(SearchUiState.NoMatch("reykjavik"), model.state.value)
    }

    @Test
    fun `an unreachable hub is never reported as no matches`() = runTest {
        for (failure in listOf(
            NetworkOutcome.Offline,
            NetworkOutcome.Timeout,
            NetworkOutcome.Unreachable,
            NetworkOutcome.UnexpectedBody,
            NetworkOutcome.HttpFailure(500, ApiError(code = "boom", message = "Server error")),
        )) {
            val model = vm(FakeSearchApi(failure))
            model.onTermChanged("lisbon")
            advanceUntilIdle()

            val state = model.state.value
            assertTrue("$failure became $state", state is SearchUiState.Unreachable)
            assertTrue((state as SearchUiState.Unreachable).message.isNotBlank())
        }
    }

    @Test
    fun `no session is unreachable rather than a silent empty result`() = runTest {
        val api = FakeSearchApi(page("x"))
        val model = vm(api, repo = FakeSession(null))
        model.onTermChanged("lisbon")
        advanceUntilIdle()

        assertTrue(model.state.value is SearchUiState.Unreachable)
        assertTrue(api.terms.isEmpty())
    }

    @Test
    fun `clearing the term returns to idle without asking`() = runTest {
        val api = FakeSearchApi(page("x"), page("y"))
        val model = vm(api)
        model.onTermChanged("lisbon")
        advanceUntilIdle()
        assertTrue(model.state.value is SearchUiState.Results)

        model.onTermChanged("")
        advanceUntilIdle()

        assertEquals(SearchUiState.Idle, model.state.value)
        assertEquals(listOf("lisbon"), api.terms)
    }

    @Test
    fun `a term of only whitespace is idle, not a query`() = runTest {
        val api = FakeSearchApi(page("x"))
        val model = vm(api)
        model.onTermChanged("   ")
        advanceUntilIdle()

        assertEquals(SearchUiState.Idle, model.state.value)
        assertTrue(api.terms.isEmpty())
    }

    // ── the debounce, and the cancel ─────────────────────────────────────

    @Test
    fun `typing a word letter by letter asks once, for the whole word`() = runTest {
        val api = FakeSearchApi(page("book the lisbon flights"))
        val model = vm(api)

        for (prefix in listOf("l", "li", "lis", "lisb", "lisbo", "lisbon")) {
            model.onTermChanged(prefix)
            advanceTimeBy(SearchViewModel.DEBOUNCE_MS / 2)
        }
        advanceUntilIdle()

        assertEquals(listOf("lisbon"), api.terms)
    }

    @Test
    fun `a pause longer than the debounce does ask`() = runTest {
        val api = FakeSearchApi(page("a"), page("b"))
        val model = vm(api)

        model.onTermChanged("lis")
        advanceUntilIdle()
        model.onTermChanged("lisbon")
        advanceUntilIdle()

        assertEquals(listOf("lis", "lisbon"), api.terms)
    }

    @Test
    fun `a slow answer for an old term can never overwrite a newer one`() = runTest {
        // The failure this pins: two queries in flight, the older one slower. Landing last,
        // it would put the results for `lis` on screen under the word `lisbon`.
        val api = FakeSearchApi(
            SlowOutcome(page("stale — for lis"), delayMs = 5_000),
            SlowOutcome(page("fresh — for lisbon"), delayMs = 10),
        )
        val model = vm(api)

        model.onTermChanged("lis")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MS + 1)
        model.onTermChanged("lisbon")
        advanceUntilIdle()

        val state = model.state.value
        assertTrue(state is SearchUiState.Results)
        assertEquals(
            listOf("fresh — for lisbon"),
            (state as SearchUiState.Results).messages.map { it.text },
        )
    }

    @Test
    fun `a term abandoned mid-flight leaves no trace in the state`() = runTest {
        val api = FakeSearchApi(SlowOutcome(page("stale"), delayMs = 5_000), page())
        val model = vm(api)

        model.onTermChanged("lis")
        advanceTimeBy(SearchViewModel.DEBOUNCE_MS + 1)
        model.onTermChanged("")
        advanceUntilIdle()

        assertEquals(SearchUiState.Idle, model.state.value)
    }

    @Test
    fun `retyping the same term does not ask again`() = runTest {
        val api = FakeSearchApi(page("x"), page("y"))
        val model = vm(api)
        model.onTermChanged("lisbon")
        advanceUntilIdle()
        model.onTermChanged("lisbon")
        advanceUntilIdle()

        assertEquals(listOf("lisbon"), api.terms)
    }

    // ── retry ────────────────────────────────────────────────────────────

    @Test
    fun `retry asks again for the standing term and can recover`() = runTest {
        val api = FakeSearchApi(NetworkOutcome.Timeout, page("book the lisbon flights"))
        val model = vm(api)
        model.onTermChanged("lisbon")
        advanceUntilIdle()
        assertTrue(model.state.value is SearchUiState.Unreachable)

        model.retry()
        advanceUntilIdle()

        assertEquals(listOf("lisbon", "lisbon"), api.terms)
        assertTrue(model.state.value is SearchUiState.Results)
    }

    @Test
    fun `retry with no term is a no-op`() = runTest {
        val api = FakeSearchApi(page("x"))
        val model = vm(api)
        model.retry()
        advanceUntilIdle()

        assertEquals(SearchUiState.Idle, model.state.value)
        assertTrue(api.terms.isEmpty())
    }

    // ── the term itself ──────────────────────────────────────────────────

    @Test
    fun `the term is exposed for the field to render, and survives the query`() = runTest {
        val model = vm(FakeSearchApi(page("x")))
        model.onTermChanged("lisbon")
        assertEquals("lisbon", model.term.value)
        advanceUntilIdle()
        assertEquals("lisbon", model.term.value)
    }

    // ── fakes ────────────────────────────────────────────────────────────

    private class SlowOutcome(val outcome: NetworkOutcome<SearchPage>, val delayMs: Long)

    private class FakeSearchApi(private vararg val scripted: Any) : SearchApi {
        val terms = mutableListOf<String>()
        private var index = 0

        override suspend fun search(
            baseUrl: String,
            token: String,
            term: String,
            limit: Int,
            offset: Int,
        ): NetworkOutcome<SearchPage> {
            terms += term
            val next = scripted[minOf(index++, scripted.lastIndex)]
            @Suppress("UNCHECKED_CAST")
            return when (next) {
                is SlowOutcome -> {
                    delay(next.delayMs)
                    next.outcome
                }
                else -> next as NetworkOutcome<SearchPage>
            }
        }
    }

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
}
