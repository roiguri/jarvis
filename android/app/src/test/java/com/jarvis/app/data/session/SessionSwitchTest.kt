package com.jarvis.app.data.session

import com.jarvis.app.data.auth.AuthApi
import com.jarvis.app.data.auth.SignInRequest
import com.jarvis.app.data.auth.SignInResponse
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.auth.UserInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Switching servers must never strand a live token on a server the app is about to
 * forget, and must never destroy a working session for a sign-in that failed.
 *
 * These exercise the REAL SessionRepositoryImpl - the stores are behind interfaces
 * precisely so this ordering rule is tested rather than re-implemented in a double
 * that could drift away from it.
 */
class SessionSwitchTest {

    private class FakeAuthApi(private val result: SignInResult) : AuthApi {
        val revoked = mutableListOf<Pair<String, String>>()

        override suspend fun signIn(baseUrl: String, request: SignInRequest) = result

        override suspend fun signOut(baseUrl: String, token: String): Boolean {
            revoked += baseUrl to token
            return true
        }
    }

    private class FakeConnectionStore(private var value: Connection?) : ConnectionStore {
        override val connection: Flow<Connection?> get() = flowOf(value)
        override suspend fun read() = value
        override suspend fun save(connection: Connection) { value = connection }
        override suspend fun clear() { value = null }
    }

    private class FakeTokenStore(private var value: String?) : SecureTokenStore {
        override suspend fun read() = value
        override suspend fun save(token: String) { value = token }
        override suspend fun clear() { value = null }
    }

    private val oldConnection = Connection(
        baseUrl = "https://old.example.ts.net",
        userId = "alex",
        displayName = "Alex",
        deviceId = "d_old",
    )

    private val newSession = SignInResponse(
        deviceId = "d_new",
        deviceToken = "new-token",
        user = UserInfo("alex", "Alex"),
    )

    private fun subject(
        result: SignInResult,
        connection: Connection?,
        token: String?,
    ): Triple<SessionRepository, FakeAuthApi, Pair<FakeConnectionStore, FakeTokenStore>> {
        val api = FakeAuthApi(result)
        val connections = FakeConnectionStore(connection)
        val tokens = FakeTokenStore(token)
        return Triple(SessionRepositoryImpl(api, connections, tokens), api, connections to tokens)
    }

    @Test
    fun `a successful switch revokes the device on the server being left`() = runTest {
        val (repo, api, stores) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")

        repo.signIn("https://new.example.ts.net", "alex", "pw", "Pixel")

        // Revoked with the OLD token against the OLD server: the last moment we can,
        // because we are about to forget both. Skipping it would strand a live token
        // on a server the app can never reach again.
        assertEquals(listOf("https://old.example.ts.net" to "old-token"), api.revoked)
        assertEquals("https://new.example.ts.net", stores.first.read()?.baseUrl)
        assertEquals("new-token", stores.second.read())
    }

    @Test
    fun `a failed sign-in leaves the existing session completely untouched`() = runTest {
        val (repo, api, stores) = subject(SignInResult.InvalidCredentials, oldConnection, "old-token")

        repo.signIn("https://evil.example.ts.net", "alex", "pw", "Pixel")

        // Nothing revoked, nothing replaced. This is what stops a hostile pairing
        // link from signing anyone out of their real server: it cannot destroy a
        // session it never authenticated past.
        assertTrue(api.revoked.isEmpty())
        assertEquals(oldConnection, stores.first.read())
        assertEquals("old-token", stores.second.read())
    }

    @Test
    fun `the new session is stored before the old one is revoked`() = runTest {
        // If revoke ran first and then the write failed, the user would be left with
        // no working session anywhere. So this must test *order*, not just final state:
        // snapshot what is persisted at the instant revoke fires. A revoke-first
        // reordering would snapshot the old (or half-written) session here and fail.
        val connections = FakeConnectionStore(oldConnection)
        val tokens = FakeTokenStore("old-token")
        var storesAtRevoke: Pair<String?, String?>? = null
        val api = object : AuthApi {
            var revokeCount = 0
            override suspend fun signIn(baseUrl: String, request: SignInRequest) =
                SignInResult.Ok(newSession)

            override suspend fun signOut(baseUrl: String, token: String): Boolean {
                storesAtRevoke = connections.read()?.baseUrl to tokens.read()
                revokeCount++
                return true
            }
        }
        val repo = SessionRepositoryImpl(api, connections, tokens)

        repo.signIn("https://new.example.ts.net", "alex", "pw", "Pixel")

        assertEquals("https://new.example.ts.net" to "new-token", storesAtRevoke)
        assertEquals(1, api.revokeCount)
    }

    @Test
    fun `a first-ever sign-in has nothing to revoke`() = runTest {
        val (repo, api, stores) = subject(SignInResult.Ok(newSession), connection = null, token = null)

        repo.signIn("https://new.example.ts.net", "alex", "pw", "Pixel")

        assertTrue(api.revoked.isEmpty())
        assertEquals("new-token", stores.second.read())
    }

    @Test
    fun `a connection whose token is gone cannot be revoked, and is not attempted`() = runTest {
        // The NeedsSignIn recovery state: the Keystore token is unreadable, so there
        // is no credential left with which to revoke the old device.
        val (repo, api, _) = subject(SignInResult.Ok(newSession), oldConnection, token = null)

        repo.signIn("https://old.example.ts.net", "alex", "pw", "Pixel")

        assertTrue(api.revoked.isEmpty())
    }
}
