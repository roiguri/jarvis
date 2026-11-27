package com.jarvis.app.data.session

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.apps.AppDto
import com.jarvis.app.data.apps.AppEntryDto
import com.jarvis.app.data.apps.AppQueryCache
import com.jarvis.app.data.apps.AppQueryCacheDatabase
import com.jarvis.app.data.apps.AppsApi
import com.jarvis.app.data.apps.AppsCache
import com.jarvis.app.data.apps.AppsManifestStore
import com.jarvis.app.data.apps.RoomAppQueryCache
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.auth.AuthApi
import com.jarvis.app.data.auth.SignInRequest
import com.jarvis.app.data.auth.SignInResponse
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.auth.UserInfo
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.composer.ComposerDraft
import com.jarvis.app.data.composer.DraftStore
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.push.NotifiedCursorStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Switching servers must never strand a live token on a server the app is about to
 * forget, and must never destroy a working session for a sign-in that failed.
 *
 * These exercise the REAL SessionRepositoryImpl - the stores are behind interfaces
 * precisely so this ordering rule is tested rather than re-implemented in a double
 * that could drift away from it.
 *
 * Robolectric + a real [RoomMessageCache], for the same reason MessageCacheTest uses one:
 * a fake cache that just records `clear()` calls would prove nothing about whether the
 * identity guard actually decides correctly, only that SOME method got called. SDK pinned
 * to 34 to match MessageCacheTest - see that file for why.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionSwitchTest {

    private lateinit var db: ChatDatabase
    private lateinit var appQueryDb: AppQueryCacheDatabase
    private lateinit var cache: MessageCache
    private lateinit var appQueryCache: AppQueryCache
    private lateinit var appsManifestStore: FakeAppsManifestStore
    private lateinit var appsCache: AppsCache
    private lateinit var cursorStore: FakeNotifiedCursorStore
    private lateinit var draftStore: FakeDraftStore
    private lateinit var composerDraft: ComposerDraft

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        appQueryDb = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppQueryCacheDatabase::class.java,
        ).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        appQueryCache = RoomAppQueryCache(appQueryDb.queries())
        appsManifestStore = FakeAppsManifestStore()
        appsCache = AppsCache(
            api = object : AppsApi {
                override suspend fun list(baseUrl: String, token: String) =
                    NetworkOutcome.Success(listOf(sampleApp))
            },
            store = appsManifestStore,
        )
        cursorStore = FakeNotifiedCursorStore()
        draftStore = FakeDraftStore()
        // Nothing here edits the draft, so the scope its delayed writes would run on is never used.
        composerDraft = ComposerDraft(draftStore, CoroutineScope(Job()))
    }

    @After
    fun tearDown() {
        db.close()
        appQueryDb.close()
    }

    private val sampleApp = AppDto(
        ns = "travel",
        name = "Travel",
        entries = listOf(AppEntryDto(id = "tile", method = "GET")),
    )

    private class FakeAppsManifestStore : AppsManifestStore {
        var saved: List<AppDto> = emptyList()
        override suspend fun read(): List<AppDto> = saved
        override suspend fun save(apps: List<AppDto>) { saved = apps }
        override suspend fun clear() { saved = emptyList() }
    }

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

    private class FakeDraftStore(var value: String = "") : DraftStore {
        override suspend fun read() = value
        override suspend fun save(text: String) { value = text }
        override suspend fun readReply(): ReplyQuote? = null
        override suspend fun saveReply(quote: ReplyQuote) {}
        override suspend fun clearReply() {}
        override suspend fun clear() { value = "" }
    }

    private class FakeNotifiedCursorStore(private var value: Int = 0) : NotifiedCursorStore {
        var resetCalls = 0
            private set

        override suspend fun lastNotifiedId(): Int = value
        override suspend fun markNotified(id: Int) {
            if (id > value) value = id
        }
        override suspend fun reset() {
            value = 0
            resetCalls++
        }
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
        return Triple(
            SessionRepositoryImpl(api, connections, tokens, cache, cursorStore, composerDraft, appQueryCache, appsCache),
            api,
            connections to tokens,
        )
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
        val repo = SessionRepositoryImpl(api, connections, tokens, cache, cursorStore, composerDraft, appQueryCache, appsCache)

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

    // ------------------------------------------------------------------ cache

    private fun seedMessage() = Message(
        id = 1,
        role = Role.ASSISTANT,
        createdAt = "2026-07-11T12:00:00Z",
        text = "already in the thread",
        clientMsgId = null,
        deliveredAt = null,
    )

    @Test
    fun `a switch to a different identity wipes the cache`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        cache.merge(listOf(seedMessage()))

        // Same account, different server: the thread is scoped to (server, account)
        // together, not to the account alone.
        repo.signIn("https://new.example.ts.net", "alex", "pw", "Pixel")

        assertTrue("a different identity must not inherit the previous thread", cache.isEmpty())
    }

    @Test
    fun `a different account on the same server wipes the cache`() = runTest {
        val morganSession = newSession.copy(user = UserInfo("morgan", "Morgan"))
        val (repo, _, _) = subject(SignInResult.Ok(morganSession), oldConnection, "old-token")
        cache.merge(listOf(seedMessage()))

        // Same server as before, but a different account: the identity tuple is
        // (baseUrl, userId) TOGETHER, so this must not be mistaken for a re-pairing
        // just because the server half matches.
        repo.signIn(oldConnection.baseUrl, "morgan", "pw", "Pixel")

        assertTrue("a different account must not inherit the previous thread", cache.isEmpty())
    }

    @Test
    fun `re-signing in as the same identity keeps the cache`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        cache.merge(listOf(seedMessage()))

        // Same (baseUrl, userId) as before - e.g. re-pairing a device after the Keystore
        // token was lost. Must not read as an account switch.
        repo.signIn(oldConnection.baseUrl, "alex", "pw", "Pixel")

        assertEquals(listOf("already in the thread"), db.messages().all().map { it.text })
    }

    @Test
    fun `the same identity with a trailing slash on the new baseUrl keeps the cache`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        cache.merge(listOf(seedMessage()))

        // oldConnection.baseUrl is stored trimmed; the URL a user re-enters (or a
        // deep link hands back) is not guaranteed to be. Un-normalised input must
        // still resolve to the SAME identity as what is on disk, or a live thread
        // gets wiped on nothing but a trailing slash.
        repo.signIn("${oldConnection.baseUrl}/", "alex", "pw", "Pixel")

        assertEquals(listOf("already in the thread"), db.messages().all().map { it.text })
    }

    /** The cursor follows the thread: it resets in the exact same branch, on the exact same
     * condition, as the `messageCache.clear()` above it — a different identity is a fresh id
     * space the old cursor must not straddle. */
    @Test
    fun `a switch to a different identity resets the notified cursor`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        cursorStore.markNotified(108)

        repo.signIn("https://new.example.ts.net", "alex", "pw", "Pixel")

        assertEquals(0, cursorStore.lastNotifiedId())
    }

    /** The condition this pins, not just the call: a re-pair of the SAME identity keeps the
     * thread (test above), and must keep the cursor with it — an unconditional reset on every
     * `signIn` would swallow a re-pairing device's own already-notified ids right back open. */
    @Test
    fun `re-signing in as the same identity does not reset the notified cursor`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        cursorStore.markNotified(108)

        repo.signIn(oldConnection.baseUrl, "alex", "pw", "Pixel")

        assertEquals(108, cursorStore.lastNotifiedId())
        assertEquals(0, cursorStore.resetCalls)
    }

    @Test
    fun `a switch to a different identity clears the draft`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        draftStore.value = "remind me about"

        repo.signIn("https://new.example.ts.net", "alex", "pw", "Pixel")

        assertEquals("", draftStore.read())
    }

    /** Same condition as the cache's: a re-pair keeps the thread, so it keeps the words typed into it. */
    @Test
    fun `re-signing in as the same identity keeps the draft`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        draftStore.value = "remind me about"

        repo.signIn(oldConnection.baseUrl, "alex", "pw", "Pixel")

        assertEquals("remind me about", draftStore.read())
    }

    @Test
    fun `signing out clears the draft`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        draftStore.value = "remind me about"

        repo.signOut()

        assertEquals("", draftStore.read())
    }

    @Test
    fun `signing out clears the cache, including an unsent row`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        cache.merge(listOf(seedMessage()))
        cache.stageOutgoing("req-1", "never made it")

        repo.signOut()

        assertTrue(cache.isEmpty())
    }

    /** The measured bug this reset closes: `lastNotifiedId` used to survive sign-out, so a
     * fresh account's early ids fell under the old ceiling and were silently swallowed as
     * already-notified. Unconditional, the same as the token/connection/cache clears above —
     * there is no server outcome to gate it on, it never leaves this device. */
    @Test
    fun `signing out resets the notified cursor`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        cursorStore.markNotified(108)

        repo.signOut()

        assertEquals(0, cursorStore.lastNotifiedId())
        assertEquals(1, cursorStore.resetCalls)
    }

    @Test
    fun `signing out with no server reachable still resets the notified cursor`() = runTest {
        val connections = FakeConnectionStore(oldConnection)
        val tokens = FakeTokenStore("old-token")
        val unreachable = object : AuthApi {
            override suspend fun signIn(baseUrl: String, request: SignInRequest) = throw NotImplementedError()
            override suspend fun signOut(baseUrl: String, token: String): Boolean = throw java.io.IOException("unreachable")
        }
        val repo = SessionRepositoryImpl(unreachable, connections, tokens, cache, cursorStore, composerDraft, appQueryCache, appsCache)
        cursorStore.markNotified(108)

        repo.signOut()

        assertEquals(0, cursorStore.lastNotifiedId())
    }

    @Test
    fun `a switch to a different server clears appQueryCache`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        appQueryCache.put("travel-tile", """{"trip":null}""", 100L)

        repo.signIn("https://new.example.ts.net", "alex", "pw", "Pixel")

        assertEquals(null, appQueryCache.getMemory("travel-tile"))
        assertEquals(null, appQueryCache.get("travel-tile"))
    }

    @Test
    fun `a different account on the same server clears appQueryCache`() = runTest {
        val morganSession = newSession.copy(user = UserInfo("morgan", "Morgan"))
        val (repo, _, _) = subject(SignInResult.Ok(morganSession), oldConnection, "old-token")
        appQueryCache.put("travel-tile", """{"trip":null}""", 100L)

        repo.signIn(oldConnection.baseUrl, "morgan", "pw", "Pixel")

        assertEquals(null, appQueryCache.getMemory("travel-tile"))
        assertEquals(null, appQueryCache.get("travel-tile"))
    }

    @Test
    fun `re-signing in as the same identity keeps appQueryCache including trailing slash`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        appQueryCache.put("travel-tile", """{"trip":null}""", 100L)

        repo.signIn("${oldConnection.baseUrl}/", "alex", "pw", "Pixel")

        assertEquals("""{"trip":null}""", appQueryCache.getMemory("travel-tile")?.bodyJson)
        assertEquals("""{"trip":null}""", appQueryCache.get("travel-tile")?.bodyJson)
    }

    @Test
    fun `signing out clears appQueryCache`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        appQueryCache.put("travel-tile", """{"trip":null}""", 100L)

        repo.signOut()

        assertEquals(null, appQueryCache.getMemory("travel-tile"))
        assertEquals(null, appQueryCache.get("travel-tile"))
    }

    @Test
    fun `a switch to a different server clears appsCache`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        appsCache.refresh(oldConnection.baseUrl, "old-token")
        assertEquals(listOf(sampleApp), appsCache.lastKnown())
        assertEquals(listOf(sampleApp), appsManifestStore.read())

        repo.signIn("https://new.example.ts.net", "alex", "pw", "Pixel")

        assertEquals(emptyList<AppDto>(), appsCache.lastKnown())
        assertEquals(emptyList<AppDto>(), appsManifestStore.read())
    }

    @Test
    fun `a different account on the same server clears appsCache`() = runTest {
        val morganSession = newSession.copy(user = UserInfo("morgan", "Morgan"))
        val (repo, _, _) = subject(SignInResult.Ok(morganSession), oldConnection, "old-token")
        appsCache.refresh(oldConnection.baseUrl, "old-token")

        repo.signIn(oldConnection.baseUrl, "morgan", "pw", "Pixel")

        assertEquals(emptyList<AppDto>(), appsCache.lastKnown())
        assertEquals(emptyList<AppDto>(), appsManifestStore.read())
    }

    @Test
    fun `re-signing in as the same identity keeps appsCache including trailing slash`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        appsCache.refresh(oldConnection.baseUrl, "old-token")

        repo.signIn("${oldConnection.baseUrl}/", "alex", "pw", "Pixel")

        assertEquals(listOf(sampleApp), appsCache.lastKnown())
        assertEquals(listOf(sampleApp), appsManifestStore.read())
    }

    @Test
    fun `signing out clears appsCache`() = runTest {
        val (repo, _, _) = subject(SignInResult.Ok(newSession), oldConnection, "old-token")
        appsCache.refresh(oldConnection.baseUrl, "old-token")

        repo.signOut()

        assertEquals(emptyList<AppDto>(), appsCache.lastKnown())
        assertEquals(emptyList<AppDto>(), appsManifestStore.read())
    }
}
