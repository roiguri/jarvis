package com.jarvis.app.data.connect

import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContractGuardTest {

    private class FakeHealthApi(var next: ConnectResult) : HealthApi {
        override suspend fun check(baseUrl: String): ConnectResult = next
    }

    /** In-memory stand-in for [DataStoreHistoryEpochStore] — the real thing's own round-trip is
     * [HistoryEpochStoreTest]'s job. */
    private class FakeHistoryEpochStore(private var stored: String? = null) : HistoryEpochStore {
        override suspend fun epoch(): String? = stored
        override suspend fun store(epoch: String) {
            stored = epoch
        }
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

    private fun ok(version: String, epoch: String = "epoch-1") =
        ConnectResult.Ok(HealthResponse(service = "jarvis-app-hub", contractVersion = version, historyEpoch = epoch))

    @Test
    fun `a matching contract version leaves the app usable`() = runTest {
        val guard = ContractGuard(FakeHealthApi(ok("v1")), sessionOf(), FakeHistoryEpochStore("epoch-1"), builtContractVersion = "v1")
        guard.check()
        assertFalse(guard.updateRequired.value)
    }

    @Test
    fun `a different contract version requires an update`() = runTest {
        val guard = ContractGuard(FakeHealthApi(ok("hub-new")), sessionOf(), FakeHistoryEpochStore("epoch-1"), builtContractVersion = "app-old")
        guard.check()
        assertTrue(guard.updateRequired.value)
    }

    @Test
    fun `an unreachable hub does not overturn a known mismatch`() = runTest {
        val api = FakeHealthApi(ok("hub-new"))
        val guard = ContractGuard(api, sessionOf(), FakeHistoryEpochStore("epoch-1"), builtContractVersion = "app-old")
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
        val guard = ContractGuard(FakeHealthApi(ConnectResult.NotJarvis), sessionOf(), FakeHistoryEpochStore(), builtContractVersion = "y")
        guard.check()
        assertFalse(guard.updateRequired.value)
    }

    @Test
    fun `no session yields no verdict`() = runTest {
        val guard = ContractGuard(FakeHealthApi(ok("x")), sessionOf(baseUrl = null), FakeHistoryEpochStore(), builtContractVersion = "y")
        guard.check()
        assertFalse(guard.updateRequired.value)
    }

    // ------------------------------------------------------------------ history epoch

    @Test
    fun `first run adopts the served epoch without reporting a rebuild`() = runTest {
        val store = FakeHistoryEpochStore(stored = null)
        val guard = ContractGuard(FakeHealthApi(ok("v1", epoch = "epoch-x")), sessionOf(), store, builtContractVersion = "v1")

        val verdict = guard.check()

        assertEquals(RebuildVerdict.NoRebuild, verdict)
        assertEquals("the never-synced device adopts this hub as its own", "epoch-x", store.epoch())
    }

    @Test
    fun `the same epoch as last synced is not a rebuild`() = runTest {
        val store = FakeHistoryEpochStore(stored = "epoch-x")
        val guard = ContractGuard(FakeHealthApi(ok("v1", epoch = "epoch-x")), sessionOf(), store, builtContractVersion = "v1")

        assertEquals(RebuildVerdict.NoRebuild, guard.check())
    }

    @Test
    fun `a different epoch is reported as a rebuild, and NOT persisted by check() itself`() = runTest {
        val store = FakeHistoryEpochStore(stored = "epoch-old")
        val guard = ContractGuard(FakeHealthApi(ok("v1", epoch = "epoch-new")), sessionOf(), store, builtContractVersion = "v1")

        val verdict = guard.check()

        assertEquals(RebuildVerdict.Rebuilt("epoch-new"), verdict)
        // Persisting here — ahead of the caller's own cache reset — is exactly the bug this
        // type exists to prevent: see RebuildVerdict.Rebuilt's own doc.
        assertEquals("epoch-old", store.epoch())
    }

    @Test
    fun `confirmRebuild persists the epoch only when the caller calls it`() = runTest {
        val store = FakeHistoryEpochStore(stored = "epoch-old")
        val guard = ContractGuard(FakeHealthApi(ok("v1", epoch = "epoch-new")), sessionOf(), store, builtContractVersion = "v1")
        val verdict = guard.check() as RebuildVerdict.Rebuilt

        guard.confirmRebuild(verdict.newEpoch)

        assertEquals("epoch-new", store.epoch())
    }

    @Test
    fun `an unreachable hub reports no rebuild and leaves the stored epoch untouched`() = runTest {
        val store = FakeHistoryEpochStore(stored = "epoch-x")
        val guard = ContractGuard(FakeHealthApi(ConnectResult.Unreachable), sessionOf(), store, builtContractVersion = "v1")

        assertEquals(RebuildVerdict.NoRebuild, guard.check())
        assertEquals("epoch-x", store.epoch())
    }
}
