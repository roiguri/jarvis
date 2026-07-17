package com.jarvis.app.ui.onboarding.connect

import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectConfirmViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSessionRepository(private val startup: StartupState) : SessionRepository {
        override suspend fun resolveStartup(): StartupState = startup
        override suspend fun currentSession(): ActiveSession? = null
        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() = Unit
    }

    private fun connectionAt(baseUrl: String) = Connection(
        baseUrl = baseUrl,
        userId = "alex",
        displayName = "Alex",
        deviceId = "d_1",
    )

    @Test
    fun `no session means a fresh pairing`() = runTest {
        val vm = ConnectConfirmViewModel(
            FakeSessionRepository(StartupState.NeedsOnboarding),
            baseUrl = "https://jarvis.example.com",
        )
        advanceUntilIdle()
        assertEquals(PairingTarget.Fresh("jarvis.example.com"), vm.target.value)
    }

    @Test
    fun `a stored connection with no token is a fresh pairing, not protected`() = runTest {
        // NeedsSignIn: a connection is stored but the token is gone, so there is no
        // live session to protect — even pointing at the same host is a fresh pairing,
        // never AlreadyConnected. Only a real signed-in session is worth guarding.
        val vm = ConnectConfirmViewModel(
            FakeSessionRepository(StartupState.NeedsSignIn(connectionAt("https://jarvis.example.com"))),
            baseUrl = "https://jarvis.example.com",
        )
        advanceUntilIdle()
        assertEquals(PairingTarget.Fresh("jarvis.example.com"), vm.target.value)
    }

    @Test
    fun `signed in at the same host is already connected`() = runTest {
        val vm = ConnectConfirmViewModel(
            FakeSessionRepository(StartupState.SignedIn(connectionAt("https://jarvis.example.com"))),
            baseUrl = "https://jarvis.example.com",
        )
        advanceUntilIdle()
        assertEquals(PairingTarget.AlreadyConnected("jarvis.example.com"), vm.target.value)
    }

    @Test
    fun `signed in at a different host is a switch`() = runTest {
        val vm = ConnectConfirmViewModel(
            FakeSessionRepository(StartupState.SignedIn(connectionAt("https://old.example.com"))),
            baseUrl = "https://new.example.com",
        )
        advanceUntilIdle()
        assertEquals(
            PairingTarget.Switch(currentHost = "old.example.com", newHost = "new.example.com"),
            vm.target.value,
        )
    }
}
