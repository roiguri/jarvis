package com.jarvis.app.ui.onboarding.signin

import com.jarvis.app.data.auth.SignInResponse
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.auth.UserInfo
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
class SignInViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSessionRepository(private val script: MutableList<SignInResult>) : SessionRepository {
        var calls = 0
            private set

        override suspend fun resolveStartup(): StartupState = StartupState.NeedsOnboarding

        override suspend fun currentSession(): ActiveSession? = null

        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult {
            calls++
            return script.removeAt(0)
        }

        override suspend fun signOut() = Unit
    }

    private val session = SignInResponse(
        deviceId = "d_1",
        deviceToken = "tok",
        user = UserInfo("alex", "Alex"),
    )

    private fun vm(vararg results: SignInResult): Pair<SignInViewModel, FakeSessionRepository> {
        val repo = FakeSessionRepository(results.toMutableList())
        val vm = SignInViewModel(repo, "https://jarvis.home.lan", "Pixel")
        vm.onUsernameChange("alex")
        vm.onPasswordChange("pw")
        return vm to repo
    }

    @Test
    fun `success reaches the Success phase`() = runTest {
        val (vm, _) = vm(SignInResult.Ok(session))
        vm.submit()
        advanceUntilIdle()
        assertEquals(SignInPhase.Success, vm.state.value.phase)
    }

    @Test
    fun `invalid credentials keeps the typed fields`() = runTest {
        val (vm, _) = vm(SignInResult.InvalidCredentials)
        vm.submit()
        advanceUntilIdle()
        val state = vm.state.value
        assertEquals(SignInPhase.Failed(SignInError.InvalidCredentials), state.phase)
        assertEquals("alex", state.username)
        assertEquals("pw", state.password)
    }

    @Test
    fun `rate limited counts down and then re-enables the form`() = runTest {
        val (vm, _) = vm(SignInResult.RateLimited(3))
        vm.submit()
        // Past the minimum "signing in…" beat (< 1s, so before the first countdown
        // tick decrements): the 429 has landed and the countdown shows its full value.
        advanceTimeBy(600)
        runCurrent()
        assertEquals(SignInPhase.RateLimited(3), vm.state.value.phase)
        assertFalse(vm.state.value.canSubmit) // locked out while counting

        advanceUntilIdle() // let the countdown drain
        assertEquals(SignInPhase.Editing, vm.state.value.phase)
        assertTrue(vm.state.value.canSubmit)
    }

    @Test
    fun `a second submit while in flight is ignored`() = runTest {
        val (vm, repo) = vm(SignInResult.Ok(session))
        vm.submit()
        vm.submit() // double tap
        advanceUntilIdle()
        assertEquals(1, repo.calls)
    }

    @Test
    fun `a busy server is retried once, quietly`() = runTest {
        val (vm, repo) = vm(SignInResult.Busy, SignInResult.Ok(session))
        vm.submit()
        advanceUntilIdle()
        assertEquals(2, repo.calls)
        assertEquals(SignInPhase.Success, vm.state.value.phase)
    }

    @Test
    fun `a still-busy server surfaces the busy error rather than retrying forever`() = runTest {
        val (vm, repo) = vm(SignInResult.Busy, SignInResult.Busy)
        vm.submit()
        advanceUntilIdle()
        assertEquals(2, repo.calls)
        assertEquals(SignInPhase.Failed(SignInError.Busy), vm.state.value.phase)
    }
}
