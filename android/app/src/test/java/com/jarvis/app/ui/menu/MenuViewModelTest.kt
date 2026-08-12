package com.jarvis.app.ui.menu

import com.jarvis.app.data.apps.AppDto
import com.jarvis.app.data.apps.AppEntryDto
import com.jarvis.app.data.apps.AppOrderStore
import com.jarvis.app.data.apps.AppsApi
import com.jarvis.app.data.apps.AppsCache
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import com.jarvis.app.ui.apps.AppCatalogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MenuViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSessionRepository(private val session: ActiveSession?) : SessionRepository {
        var signOutCalls = 0
            private set

        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()

        override suspend fun currentSession(): ActiveSession? = session

        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() {
            signOutCalls++
        }
    }

    private class FakeAppsApi(private val outcome: NetworkOutcome<List<AppDto>>) : AppsApi {
        var calls = 0
            private set

        override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<AppDto>> {
            calls++
            return outcome
        }
    }

    private class FakeAppOrderStore(private var saved: List<String> = emptyList()) : AppOrderStore {
        var writes = 0
            private set

        override suspend fun order(): List<String> = saved

        override suspend fun store(order: List<String>) {
            saved = order
            writes++
        }

        fun current(): List<String> = saved
    }

    private val memory = AppDto(
        ns = "memory",
        name = "Memory",
        entries = listOf(AppEntryDto(id = "list", method = "GET")),
    )

    private fun appsCache(vararg declared: AppDto) =
        AppsCache(FakeAppsApi(NetworkOutcome.Success(declared.toList())))

    /**
     * **The invariant this whole file exists to hold** (`apps.md`, `navigation.md`): the app list
     * is re-read every single time the drawer is opened.
     *
     * It used to be free — the menu was a destination, so every open built a fresh view-model and
     * `init` did the read. The drawer is state inside the chat screen and this view-model now
     * outlives every open, so the refresh only happens because the caller asks for it. Nothing
     * about a view-model that silently stopped asking would look wrong until an agent went away
     * and its row kept working, so the count is asserted rather than the resulting state.
     */
    @Test
    fun `every open re-reads the app list`() = runTest {
        val api = FakeAppsApi(NetworkOutcome.Success(listOf(memory)))
        val vm = MenuViewModel(
            FakeSessionRepository(activeSession("Alex")),
            AppsCache(api),
            FakeAppOrderStore(),
        )
        advanceUntilIdle()
        assertEquals(1, api.calls)

        vm.opened()
        advanceUntilIdle()
        assertEquals(2, api.calls)

        vm.opened()
        advanceUntilIdle()
        assertEquals(3, api.calls)
    }

    private fun activeSession(displayName: String) = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "alex",
            displayName = displayName,
            deviceId = "d_1",
        ),
        token = "tok",
    )

    @Test
    fun `on init, displayName is loaded from currentSession`() = runTest {
        val vm = MenuViewModel(FakeSessionRepository(activeSession("Alex")), appsCache(memory), FakeAppOrderStore())
        advanceUntilIdle()
        assertEquals("Alex", vm.state.value.displayName)
    }

    @Test
    fun `signOut sets signingOut then signedOut, and signs out exactly once`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val vm = MenuViewModel(repo, appsCache(memory), FakeAppOrderStore())
        advanceUntilIdle()

        vm.signOut()
        assertTrue(vm.state.value.signingOut)
        assertFalse(vm.state.value.signedOut)

        advanceUntilIdle()
        assertFalse(vm.state.value.signingOut)
        assertTrue(vm.state.value.signedOut)
        assertEquals(1, repo.signOutCalls)
    }

    /** A notification already in the shade when the user signs out is cancelled by nothing else
     * — `Notifier.cancelAll` only ever runs from Chat's own foreground entry, which sign-out does
     * not go through. This is the wiring-without-caller class of defect the bin has already shipped
     * once; a cheap assertion that the collaborator is actually invoked pins it directly rather
     * than trusting it falls out of some other test. */
    @Test
    fun `signOut clears the notification shade`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        var cancelCalls = 0
        val vm = MenuViewModel(repo, appsCache(memory), FakeAppOrderStore(), cancelAllNotifications = { cancelCalls++ })
        advanceUntilIdle()

        vm.signOut()
        advanceUntilIdle()

        assertEquals(1, cancelCalls)
    }

    @Test
    fun `a second signOut while signingOut is ignored`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val vm = MenuViewModel(repo, appsCache(memory), FakeAppOrderStore())
        advanceUntilIdle()

        vm.signOut()
        vm.signOut() // double tap, guarded by signingOut
        runCurrent()
        advanceUntilIdle()

        assertEquals(1, repo.signOutCalls)
    }

    @Test
    fun `on init, the declared apps are read and drawn`() = runTest {
        val vm = MenuViewModel(FakeSessionRepository(activeSession("Alex")), appsCache(memory), FakeAppOrderStore())
        advanceUntilIdle()

        assertEquals(listOf("memory"), vm.state.value.apps.map { it.ns })
        assertTrue(vm.state.value.appsLoaded)
    }

    @Test
    fun `an agent offering nothing leaves no rows, so the empty state stands in`() = runTest {
        val vm = MenuViewModel(FakeSessionRepository(activeSession("Alex")), appsCache(), FakeAppOrderStore())
        advanceUntilIdle()

        assertEquals(emptyList<String>(), vm.state.value.apps.map { it.ns })
        assertTrue(vm.state.value.appsLoaded)
    }

    @Test
    fun `with no session the apps load settles instead of hanging`() = runTest {
        val api = FakeAppsApi(NetworkOutcome.Success(listOf(memory)))
        val vm = MenuViewModel(FakeSessionRepository(null), AppsCache(api), FakeAppOrderStore())
        advanceUntilIdle()

        assertTrue(vm.state.value.appsLoaded)
        assertEquals(0, api.calls)
    }

    private val lists = AppDto("lists", "Lists", listOf(AppEntryDto("list", "GET")))
    private val travel = AppDto("travel", "Travel", listOf(AppEntryDto("list", "GET")))

    /** The shipped catalog holds one app, so a rearrange has to be posed against a stand-in. */
    private val threeAppCatalog = linkedMapOf(
        "memory" to AppCatalogEntry(icon = 0, tagline = "", screen = {}),
        "lists" to AppCatalogEntry(icon = 0, tagline = "", screen = {}),
        "travel" to AppCatalogEntry(icon = 0, tagline = "", screen = {}),
    )

    @Test
    fun `a saved order is applied to what the agent declared`() = runTest {
        val store = FakeAppOrderStore(listOf("lists", "memory"))
        val vm = MenuViewModel(
            FakeSessionRepository(activeSession("Alex")),
            appsCache(memory, lists),
            store,
        )
        advanceUntilIdle()

        // Only `memory` is catalogued in this build, so `lists` never reaches the grid —
        // but the saved order naming it must not disturb what does.
        assertEquals(listOf("memory"), vm.state.value.apps.map { it.ns })
    }

    @Test
    fun `every drop is written out, not just the last one`() = runTest {
        val store = FakeAppOrderStore()
        val vm = MenuViewModel(
            FakeSessionRepository(activeSession("Alex")),
            appsCache(memory, lists, travel),
            store,
            threeAppCatalog,
        )
        advanceUntilIdle()

        vm.moveApp(0, 2)
        advanceUntilIdle()
        assertEquals(listOf("lists", "travel", "memory"), store.current())

        vm.moveApp(2, 0)
        advanceUntilIdle()
        assertEquals(listOf("memory", "lists", "travel"), store.current())

        // Two drops, two writes. Persisting on Done instead would leave the first one
        // unwritten until a control the owner may never press.
        assertEquals(2, store.writes)
    }

    @Test
    fun `a reorder is reflected in the rows immediately, not only on reload`() = runTest {
        val vm = MenuViewModel(
            FakeSessionRepository(activeSession("Alex")),
            appsCache(memory, lists, travel),
            FakeAppOrderStore(),
            threeAppCatalog,
        )
        advanceUntilIdle()
        assertEquals(listOf("memory", "lists", "travel"), vm.state.value.apps.map { it.ns })

        vm.moveApp(0, 2)

        assertEquals(listOf("lists", "travel", "memory"), vm.state.value.apps.map { it.ns })
    }

    @Test
    fun `a move that changes nothing does not touch the store`() = runTest {
        val store = FakeAppOrderStore()
        val vm = MenuViewModel(FakeSessionRepository(activeSession("Alex")), appsCache(memory), store)
        advanceUntilIdle()

        vm.moveApp(0, 5)
        vm.moveApp(-1, 0)
        advanceUntilIdle()

        assertEquals(0, store.writes)
        assertEquals(emptyList<String>(), store.current())
    }

    @Test
    fun `a signOut after one already completed is ignored`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val vm = MenuViewModel(repo, appsCache(memory), FakeAppOrderStore())
        advanceUntilIdle()

        vm.signOut()
        advanceUntilIdle() // signedOut is now true
        vm.signOut() // guarded by signedOut, not just signingOut
        advanceUntilIdle()

        assertEquals(1, repo.signOutCalls)
    }
}
