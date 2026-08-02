package com.jarvis.app.data.connect

import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContractGuardTest {

    private class FakeHealthApi(var next: ConnectResult) : HealthApi {
        override suspend fun check(baseUrl: String): ConnectResult = next
    }

    /** A session that resolves (or not, when [baseUrl] is null); nothing else is exercised. */
    private fun sessionOf(baseUrl: String? = "https://hub.example"): SessionRepository =
        object : SessionRepository {
            override suspend fun currentSession(): ActiveSession? =
                baseUrl?.let { ActiveSession(Connection(it, "u", "d", "dev"), "token") }

            override suspend fun resolveStartup(): StartupState = throw NotImplementedError()

            override suspend fun signIn(
                baseUrl: String,
                username: String,
                password: String,
                deviceName: String,
            ): SignInResult = throw NotImplementedError()

            override suspend fun signOut() = throw NotImplementedError()
        }

    private fun ok(version: String) =
        ConnectResult.Ok(HealthResponse(service = "jarvis-app-hub", contractVersion = version))

    @Test
    fun `a matching contract version leaves the app usable`() = runTest {
        val guard = ContractGuard(FakeHealthApi(ok("v1")), sessionOf(), builtContractVersion = "v1")
        guard.check()
        assertFalse(guard.updateRequired.value)
    }

    @Test
    fun `a different contract version requires an update`() = runTest {
        val guard = ContractGuard(FakeHealthApi(ok("hub-new")), sessionOf(), builtContractVersion = "app-old")
        guard.check()
        assertTrue(guard.updateRequired.value)
    }

    @Test
    fun `an unreachable hub does not overturn a known mismatch`() = runTest {
        val api = FakeHealthApi(ok("hub-new"))
        val guard = ContractGuard(api, sessionOf(), builtContractVersion = "app-old")
        guard.check()
        assertTrue(guard.updateRequired.value) // the mismatch is seen

        api.next = ConnectResult.Unreachable
        guard.check()
        assertTrue(guard.updateRequired.value) // a non-answer leaves the verdict exactly as it was
    }

    @Test
    fun `a non-hub reply is not a verdict either`() = runTest {
        // NotJarvis stands in for the whole non-Ok family (Unreachable/Timeout/Offline/NotJarvis):
        // check() branches only on Ok, so any of them must leave the flag untouched.
        val guard = ContractGuard(FakeHealthApi(ConnectResult.NotJarvis), sessionOf(), builtContractVersion = "y")
        guard.check()
        assertFalse(guard.updateRequired.value)
    }

    @Test
    fun `no session yields no verdict`() = runTest {
        val guard = ContractGuard(FakeHealthApi(ok("x")), sessionOf(baseUrl = null), builtContractVersion = "y")
        guard.check()
        assertFalse(guard.updateRequired.value)
    }
}
