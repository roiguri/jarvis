package com.jarvis.app.ui.chat

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.jarvis.app.data.actions.ActionsApi
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.data.chat.CommandsApi
import com.jarvis.app.data.chat.CommandsCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.chat.HistoryPage
import com.jarvis.app.data.connect.ConnectResult
import com.jarvis.app.data.connect.HealthApi
import com.jarvis.app.data.connect.HealthResponse
import com.jarvis.app.data.connect.HistoryEpochStore
import com.jarvis.app.data.events.ChatEventHandler
import com.jarvis.app.data.events.EventStream
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.outbox.Outbox
import com.jarvis.app.data.push.NotifiedCursorStore
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlinx.serialization.json.JsonObject

/**
 * [ChatViewModel.onReconnectHealthCheck] — what a connect-edge health answer does to the cache,
 * the stored epoch, and the read session, as distinct from
 * [com.jarvis.app.data.connect.ContractGuardTest], which pins the verdict logic in isolation.
 * Robolectric with a real [RoomMessageCache], because the thing under test is what a detected
 * rebuild does *to the cache*, not just what verdict [com.jarvis.app.data.connect.ContractGuard]
 * returns.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatViewModelRebuiltHubTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var vm: ChatViewModel
    private lateinit var healthApi: FakeHealthApi
    private lateinit var epochStore: RecordingHistoryEpochStore
    private lateinit var cursorStore: FakeNotifiedCursorStore
    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "rebuilt-hub-test-${System.nanoTime()}")
    private val mainDispatcher = StandardTestDispatcher()

    private class FakeHealthApi(var next: ConnectResult) : HealthApi {
        override suspend fun check(baseUrl: String): ConnectResult = next
    }

    private fun ok(epoch: String, contractVersion: String = "v1") =
        ConnectResult.Ok(HealthResponse(service = "jarvis-app-hub", contractVersion = contractVersion, historyEpoch = epoch))

    /** Records, at the moment [store] is called, whether [cache]'s synced history had already
     * been dropped — the one fact that pins the reset-before-persist ordering
     * [com.jarvis.app.data.connect.RebuildVerdict.Rebuilt]'s own doc demands. */
    private class RecordingHistoryEpochStore(
        private var stored: String?,
        private val cache: MessageCache,
    ) : HistoryEpochStore {
        var storeCalls = 0
            private set
        var cacheWasResetWhenLastStored: Boolean? = null
            private set

        override suspend fun epoch(): String? = stored

        override suspend fun store(epoch: String) {
            cacheWasResetWhenLastStored = cache.syncAnchor() == null
            stored = epoch
            storeCalls++
        }
    }

    private class FakeSessionRepository : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession = ActiveSession(
            connection = Connection(baseUrl = "https://jarvis.example.com", userId = "alex", displayName = "Alex", deviceId = "d_1"),
            token = "tok",
        )
        override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String) = throw NotImplementedError()
        override suspend fun signOut() = throw NotImplementedError()
    }

    private class FakeHistoryApi : HistoryApi {
        override suspend fun page(baseUrl: String, token: String, sinceId: Int?, beforeId: Int?, limit: Int): NetworkOutcome<HistoryPage> =
            throw NotImplementedError("not exercised: this suite never collects `messages`")
    }

    private class FakeCommandsApi : CommandsApi {
        override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<CommandDto>> =
            throw NotImplementedError("not exercised")
    }

    private class FakeActionsApi : ActionsApi {
        override suspend fun post(
            baseUrl: String,
            token: String,
            messageId: Int,
            actionId: String,
            values: JsonObject?,
        ): NetworkOutcome<Unit> =
            throw NotImplementedError("not exercised")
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

    private fun buildVm(startingEpoch: String?) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        cache = RoomMessageCache(db, cacheDir = { cacheRoot }, ioDispatcher = Dispatchers.Unconfined)
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        val workManager = WorkManager.getInstance(context)
        val session = FakeSessionRepository()
        val history = FakeHistoryApi()
        val eventStream = EventStream(cache, history, session, ChatEventHandler(cache))
        healthApi = FakeHealthApi(ok(epoch = "irrelevant-until-a-test-sets-it"))
        epochStore = RecordingHistoryEpochStore(stored = startingEpoch, cache = cache)
        cursorStore = FakeNotifiedCursorStore()
        vm = ChatViewModel(
            cache, history, session, Outbox(workManager), eventStream, CommandsCache(FakeCommandsApi()), FakeActionsApi(),
            healthApi = healthApi,
            historyEpochStore = epochStore,
            notifiedCursorStore = cursorStore,
            composerDraft = testComposerDraft(mainDispatcher),
            photoEditRenderer = FakePhotoEditRenderer(),
            videoEditor = FakeVideoEditor(),
        )
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
        cacheRoot.deleteRecursively()
    }

    @Test
    fun `the same epoch as last synced leaves the cache untouched`() = runTest {
        buildVm(startingEpoch = "epoch-1")
        cache.merge(listOf(serverMessage(1)))
        healthApi.next = ok(epoch = "epoch-1")

        vm.onReconnectHealthCheck()

        assertEquals(listOf(1), db.messages().all().map { it.serverId })
        assertEquals(0, epochStore.storeCalls)
        assertEquals(0, cursorStore.resetCalls)
    }

    @Test
    fun `a different epoch resets the synced history and persists the new epoch`() = runTest {
        buildVm(startingEpoch = "epoch-old")
        cache.merge(listOf(serverMessage(1), serverMessage(2)))
        cache.stageOutgoing("req-1", "never sent")
        healthApi.next = ok(epoch = "epoch-new")

        vm.onReconnectHealthCheck()

        // The stale synced rows are gone; the unsent row survives (RoomMessageCache.resetHistory's
        // own contract).
        assertEquals(listOf("never sent"), db.messages().all().map { it.text })
        assertEquals("epoch-new", epochStore.epoch())
    }

    @Test
    fun `the reset completes before the new epoch is persisted`() = runTest {
        buildVm(startingEpoch = "epoch-old")
        cache.merge(listOf(serverMessage(1)))
        healthApi.next = ok(epoch = "epoch-new")

        vm.onReconnectHealthCheck()

        assertEquals(1, epochStore.storeCalls)
        assertTrue(
            "the cache's synced history must already be gone at the moment the epoch is stored, " +
                "so a crash between the two never leaves a stale cache paired with a fresh epoch",
            epochStore.cacheWasResetWhenLastStored == true,
        )
    }

    @Test
    fun `first run adopts the served epoch without resetting an already-valid cache`() = runTest {
        buildVm(startingEpoch = null)
        cache.merge(listOf(serverMessage(1)))
        healthApi.next = ok(epoch = "epoch-x")

        vm.onReconnectHealthCheck()

        assertEquals(listOf(1), db.messages().all().map { it.serverId })
        assertEquals("epoch-x", epochStore.epoch())
    }

    @Test
    fun `an unreachable hub resets nothing and stores nothing`() = runTest {
        buildVm(startingEpoch = "epoch-old")
        cache.merge(listOf(serverMessage(1)))
        healthApi.next = ConnectResult.Unreachable

        vm.onReconnectHealthCheck()

        assertEquals(listOf(1), db.messages().all().map { it.serverId })
        assertEquals(0, epochStore.storeCalls)
    }

    /**
     * A rebuild can land mid-visit, with the chat continuously foreground the whole time — no
     * foreground edge is coming to reset the divider/landing/advance state the way
     * [ChatViewModel.onChatForegroundReturn] does, so [ChatViewModel.onReconnectHealthCheck] has to
     * do it directly. Without this, [readSnapshot] keeps naming a cursor from an id-space
     * `resetHistory` just discarded, and [readSession]'s advance guard keeps a ceiling no future id
     * can ever clear again — the landing decision would sit on `Wait` forever instead of resolving
     * against the rebuilt hub's own (empty, then freshly-loaded) history.
     */
    @Test
    fun `a rebuild resets the divider, the landing and the advance guard`() = runTest {
        buildVm(startingEpoch = "epoch-old")
        cache.merge(listOf(serverMessage(1), serverMessage(2)))
        vm.land()
        vm.readSession.advance(500) // a pre-rebuild high-water mark the reset must not survive
        healthApi.next = ok(epoch = "epoch-new")

        vm.onReconnectHealthCheck()

        assertFalse(
            "a rewrite is not a foreground return, but it invalidates a landing already made just the same",
            vm.hasLanded.value,
        )
        // `resetHistory` clears `read_state`, so `cache.lastReadId()` reads 0 again.
        assertEquals(0, vm.readSnapshot.value)
        // ...and the boundary is re-frozen with it: the rebuilt cache holds nothing read, so no band.
        assertEquals(UnreadBoundary(serverId = null, position = -1, hasReadAnchor = false), vm.unreadBoundary.value)
        // Ids restart from 1 after a rebuild — a ceiling left at 500 would block this forever.
        assertEquals(1, vm.readSession.advance(1))
    }

    /**
     * The measured bug this reset closes: the notified cursor is the third monotonic
     * id-ceiling, and unlike `readSession`'s advance guard (above) and `read_state`, it used to
     * survive a rebuild untouched — leaving every id under the old hub's ceiling silently
     * judged already-notified once the new hub restarts ids from 1.
     */
    @Test
    fun `a rebuild resets the notified cursor`() = runTest {
        buildVm(startingEpoch = "epoch-old")
        cache.merge(listOf(serverMessage(1)))
        cursorStore.markNotified(108) // a pre-rebuild ceiling the reset must not survive
        healthApi.next = ok(epoch = "epoch-new")

        vm.onReconnectHealthCheck()

        assertEquals(0, cursorStore.lastNotifiedId())
        assertEquals(1, cursorStore.resetCalls)
    }

    /**
     * A visit that left the reader scrolled up in history books `landingLeftAtBottom = false`
     * (§6c) — but a rebuild invalidates the history that position pointed into just as thoroughly
     * as it invalidates the divider and the advance guard. Nothing here re-enters the foreground
     * to book a fresh position (`onReconnectHealthCheck` is not a foreground edge), so a stale
     * `false` left standing would strand the next landing decision on `KeepPosition` forever —
     * `onHistoryRebuilt` pins it back to `true` instead, the same "nothing booked yet" reading a
     * cold start already gives.
     */
    @Test
    fun `a rebuild does not let a stale scrolled-up booking steer the landing`() = runTest {
        buildVm(startingEpoch = "epoch-old")
        cache.merge(listOf(serverMessage(1)))
        vm.setFollowBottom(false)
        vm.onChatBackgrounded(isConfigChange = false)
        vm.onChatForegroundReturn()
        assertFalse(
            "setup: this visit must have booked leftAtBottom = false",
            vm.landingLeftAtBottom.value,
        )
        healthApi.next = ok(epoch = "epoch-new")

        vm.onReconnectHealthCheck()

        assertTrue(vm.landingLeftAtBottom.value)
    }

    /** A rebuild is not a tap, whatever a visit that predates it last booked — the same reasoning
     * [landingLeftAtBottom]'s own reset above carries, for the flag that tells a forced AtBottom
     * apart from an ordinary one. A stale `true` left standing would have `ChatScreen`'s AtBottom
     * branch scroll on the rebuilt hub's own ordinary landing, which is not a tap either. */
    @Test
    fun `a rebuild clears a stale forced flag`() = runTest {
        buildVm(startingEpoch = "epoch-old")
        cache.merge(listOf(serverMessage(1)))
        vm.onChatBackgrounded(isConfigChange = false)
        vm.onChatForegroundReturn(forceOpenAtNormalPosition = true)
        assertTrue("setup: this visit must have been forced", vm.landingForced.value)
        healthApi.next = ok(epoch = "epoch-new")

        vm.onReconnectHealthCheck()

        assertFalse(vm.landingForced.value)
    }

    private fun serverMessage(id: Int) = Message(
        id = id,
        role = Role.ASSISTANT,
        createdAt = "2026-07-11T12:00:00Z",
        text = "m$id",
    )
}
