package com.jarvis.app.ui.settings

import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import com.jarvis.app.data.theme.ThemeChoice
import com.jarvis.app.data.theme.ThemePreferenceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeThemeStore(initial: ThemeChoice) : ThemePreferenceStore {
        private val state = MutableStateFlow(initial)
        override val choice: Flow<ThemeChoice> = state
        override suspend fun set(choice: ThemeChoice) {
            state.value = choice
        }
    }

    /** Records the order of the two clears, and holds `signOut` open until released so the
     * in-flight state can be observed. */
    private class FakeSessionRepository(private val session: ActiveSession?) : SessionRepository {
        val events = mutableListOf<String>()
        var gate = CompletableDeferred<Unit>().apply { complete(Unit) }

        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()

        override suspend fun currentSession(): ActiveSession? = session

        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() {
            gate.await()
            events += "signOut"
        }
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

    private fun viewModel(
        repo: FakeSessionRepository = FakeSessionRepository(activeSession("Alex")),
        onCancelAll: () -> Unit = {},
    ) = SettingsViewModel(FakeThemeStore(ThemeChoice.System), repo, onCancelAll)

    @Test
    fun `on init, displayName is loaded from currentSession`() = runTest {
        assertEquals("Alex", viewModel().state.value.displayName)
    }

    @Test
    fun `signOut sets signingOut then signedOut, and signs out exactly once`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        repo.gate = CompletableDeferred()
        val vm = viewModel(repo)

        vm.signOut()
        assertTrue(vm.state.value.signingOut)
        assertFalse(vm.state.value.signedOut)

        repo.gate.complete(Unit)
        assertFalse(vm.state.value.signingOut)
        assertTrue(vm.state.value.signedOut)
        assertEquals(listOf("signOut"), repo.events)
    }

    /** A notification already in the shade when the user signs out is cancelled by nothing else
     * — `Notifier.cancelAll` only ever runs from Chat's own foreground entry, which sign-out does
     * not go through. The order is asserted too: the shade is cleared after the session is. */
    @Test
    fun `signOut clears the notification shade after the session`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val vm = viewModel(repo, onCancelAll = { repo.events += "cancelAll" })

        vm.signOut()

        assertEquals(listOf("signOut", "cancelAll"), repo.events)
    }

    @Test
    fun `a second signOut while signingOut is ignored`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        repo.gate = CompletableDeferred()
        val vm = viewModel(repo)

        vm.signOut()
        vm.signOut() // double tap, guarded by signingOut
        repo.gate.complete(Unit)

        assertEquals(listOf("signOut"), repo.events)
    }

    @Test
    fun `a signOut after one already completed is ignored`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val vm = viewModel(repo)

        vm.signOut() // signedOut is now true
        vm.signOut() // guarded by signedOut, not just signingOut

        assertEquals(listOf("signOut"), repo.events)
    }

    @Test
    fun `shows the stored choice`() = runTest {
        val vm = SettingsViewModel(FakeThemeStore(ThemeChoice.Dark), FakeSessionRepository(null), {})

        assertEquals(ThemeChoice.Dark, vm.theme.value)
    }

    @Test
    fun `each of the three choices is stored and then shown`() = runTest {
        val store = FakeThemeStore(ThemeChoice.System)
        val vm = SettingsViewModel(store, FakeSessionRepository(null), {})

        ThemeChoice.entries.reversed().forEach { choice ->
            vm.selectTheme(choice)

            assertEquals(choice, vm.theme.value)
        }
    }

    @Test
    fun `no tile is selected before the store has answered`() = runTest {
        val never = object : ThemePreferenceStore {
            override val choice: Flow<ThemeChoice> = kotlinx.coroutines.flow.emptyFlow()
            override suspend fun set(choice: ThemeChoice) = Unit
        }

        assertNull(SettingsViewModel(never, FakeSessionRepository(null), {}).theme.value)
    }
}
