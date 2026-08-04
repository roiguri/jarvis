package com.jarvis.app.ui.menu

import com.jarvis.app.data.apps.AppDto
import com.jarvis.app.data.apps.AppEntryDto
import com.jarvis.app.data.apps.AppsApi
import com.jarvis.app.data.apps.AppsCache
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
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

    private val memory = AppDto(
        ns = "memory",
        name = "Memory",
        entries = listOf(AppEntryDto(id = "list", method = "GET")),
    )

    private fun appsCache(vararg declared: AppDto) =
        AppsCache(FakeAppsApi(NetworkOutcome.Success(declared.toList())))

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
        val vm = MenuViewModel(FakeSessionRepository(activeSession("Alex")), appsCache(memory))
        advanceUntilIdle()
        assertEquals("Alex", vm.state.value.displayName)
    }

    @Test
    fun `signOut sets signingOut then signedOut, and signs out exactly once`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val vm = MenuViewModel(repo, appsCache(memory))
        advanceUntilIdle()

        vm.signOut()
        assertTrue(vm.state.value.signingOut)
        assertFalse(vm.state.value.signedOut)

        advanceUntilIdle()
        assertFalse(vm.state.value.signingOut)
        assertTrue(vm.state.value.signedOut)
        assertEquals(1, repo.signOutCalls)
    }

    @Test
    fun `a second signOut while signingOut is ignored`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val vm = MenuViewModel(repo, appsCache(memory))
        advanceUntilIdle()

        vm.signOut()
        vm.signOut() // double tap, guarded by signingOut
        runCurrent()
        advanceUntilIdle()

        assertEquals(1, repo.signOutCalls)
    }

    @Test
    fun `on init, the declared apps are read and drawn available`() = runTest {
        val vm = MenuViewModel(FakeSessionRepository(activeSession("Alex")), appsCache(memory))
        advanceUntilIdle()

        assertEquals(listOf("memory"), vm.state.value.apps.map { it.ns })
        assertTrue(vm.state.value.apps.single().available)
        assertTrue(vm.state.value.appsLoaded)
    }

    @Test
    fun `an agent offering nothing leaves the catalogued app unavailable, not missing`() = runTest {
        val vm = MenuViewModel(FakeSessionRepository(activeSession("Alex")), appsCache())
        advanceUntilIdle()

        assertEquals(listOf("memory"), vm.state.value.apps.map { it.ns })
        assertFalse(vm.state.value.apps.single().available)
        assertTrue(vm.state.value.appsLoaded)
    }

    @Test
    fun `with no session the apps load settles instead of hanging`() = runTest {
        val api = FakeAppsApi(NetworkOutcome.Success(listOf(memory)))
        val vm = MenuViewModel(FakeSessionRepository(null), AppsCache(api))
        advanceUntilIdle()

        assertTrue(vm.state.value.appsLoaded)
        assertEquals(0, api.calls)
    }

    @Test
    fun `a signOut after one already completed is ignored`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val vm = MenuViewModel(repo, appsCache(memory))
        advanceUntilIdle()

        vm.signOut()
        advanceUntilIdle() // signedOut is now true
        vm.signOut() // guarded by signedOut, not just signingOut
        advanceUntilIdle()

        assertEquals(1, repo.signOutCalls)
    }
}
