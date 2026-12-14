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
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.data.chat.CommandsApi
import com.jarvis.app.data.chat.CommandsCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.chat.HistoryPage
import com.jarvis.app.data.connect.ConnectResult
import com.jarvis.app.data.connect.HealthApi
import com.jarvis.app.data.connect.HistoryEpochStore
import com.jarvis.app.data.events.ChatEventHandler
import com.jarvis.app.data.events.EventStream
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
import kotlinx.coroutines.test.advanceTimeBy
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlinx.serialization.json.JsonObject

/**
 * [ChatViewModel.onThinkingBeat] / [ChatViewModel.onMessageArrived]
 * — the "Jarvis is thinking" row's own state machine, driven directly the way
 * [ChatViewModel.onReconnectHealthCheck] is exercised elsewhere, bypassing [EventStream] and
 * `ChatScreen`'s own Paging snapshot entirely (neither carries anything to attach to in this
 * suite — see [EventStream]'s own test for why the SSE attach itself is integration, not unit).
 * Every `delay` here runs on [mainDispatcher]'s virtual scheduler — the `voiceIoDispatcher` lesson
 * ([ChatViewModelTest]'s own note): a real dispatcher would leave a live timer running for the
 * rest of the JVM process. [ChatViewModel.tier]'s own escalation clock is driven the same way,
 * which is what lets its boundaries below be asserted on schedule rather than approximated with
 * a real sleep.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatViewModelThinkingTest {

    private lateinit var db: ChatDatabase
    private lateinit var vm: ChatViewModel
    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "thinking-test-${System.nanoTime()}")
    private val mainDispatcher = StandardTestDispatcher()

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
            throw NotImplementedError("not exercised: no test here taps a confirmation")
    }

    /** Nothing here ever reconnects, so [ContractGuard][com.jarvis.app.data.connect.ContractGuard]
     * never reads or writes this. */
    private class FakeHistoryEpochStore : HistoryEpochStore {
        override suspend fun epoch(): String? = throw NotImplementedError("not exercised: this suite never reconnects")
        override suspend fun store(epoch: String) = throw NotImplementedError("not exercised: this suite never reconnects")
    }

    private class FakeNotifiedCursorStore : NotifiedCursorStore {
        override suspend fun lastNotifiedId(): Int = throw NotImplementedError("not exercised: this suite never rebuilds")
        override suspend fun markNotified(id: Int) = throw NotImplementedError("not exercised: this suite never rebuilds")
        override suspend fun reset() = throw NotImplementedError("not exercised: this suite never rebuilds")
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        val cache = RoomMessageCache(db, cacheDir = { cacheRoot }, ioDispatcher = Dispatchers.Unconfined)
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        val workManager = WorkManager.getInstance(context)
        val session = FakeSessionRepository()
        val history = FakeHistoryApi()
        val eventStream = EventStream(cache, history, session, ChatEventHandler(cache))
        val commandsCache = CommandsCache(FakeCommandsApi())
        vm = ChatViewModel(
            cache, history, session, Outbox(workManager), eventStream, commandsCache, FakeActionsApi(),
            healthApi = object : HealthApi { override suspend fun check(baseUrl: String) = ConnectResult.Unreachable },
            historyEpochStore = FakeHistoryEpochStore(),
            notifiedCursorStore = FakeNotifiedCursorStore(),
            composerDraft = testComposerDraft(mainDispatcher),
            photoEditRenderer = FakePhotoEditRenderer(),
            videoEditor = FakeVideoEditor(),
        )
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
        cacheRoot.deleteRecursively()
    }

    @Test
    fun `a beat does not show the row immediately — it waits out the grace window`() = runTest {
        vm.onThinkingBeat(10_000L)
        runCurrent()

        assertFalse(vm.isThinking.value)

        advanceTimeBy(400L)
        runCurrent()

        assertTrue(vm.isThinking.value)
    }

    @Test
    fun `a sub-second turn never shows the row at all`() = runTest {
        // The reply beats the grace window entirely — onMessageArrived cancels the pending
        // show before it ever fires.
        vm.onThinkingBeat(10_000L)
        runCurrent()
        vm.onMessageArrived()
        advanceTimeBy(1_000L)
        runCurrent()

        assertFalse(vm.isThinking.value)
    }

    @Test
    fun `onMessageArrived retires an already-visible row, without waiting out ttl_ms`() = runTest {
        // Retiring off the SSE event is safe because this flag is a permission to draw, not a
        // position: the row rides whichever row is newest, and stops being drawn the moment the
        // reply becomes newest. Clearing the flag a few frames ahead of that costs nothing
        // visible, and leaving it set would let the next send skip its own grace window.
        vm.onThinkingBeat(10_000L)
        advanceTimeBy(400L)
        runCurrent()
        assertTrue(vm.isThinking.value)

        vm.onMessageArrived()
        runCurrent()

        assertFalse(vm.isThinking.value)
    }

    @Test
    fun `no further beat arrives — the row hides once ttl_ms passes since the last one`() = runTest {
        vm.onThinkingBeat(1_000L)
        advanceTimeBy(400L)
        runCurrent()
        assertTrue(vm.isThinking.value)

        advanceTimeBy(700L) // 1_100ms since the beat — past its 1_000ms ttl
        runCurrent()

        assertFalse(vm.isThinking.value)
    }

    @Test
    fun `a fresh beat before ttl_ms elapses restarts the countdown — no flicker`() = runTest {
        vm.onThinkingBeat(1_000L)
        advanceTimeBy(400L)
        runCurrent()
        assertTrue(vm.isThinking.value)

        advanceTimeBy(500L) // t=900, before the first beat's own 1_000ms deadline
        runCurrent()
        vm.onThinkingBeat(1_000L) // renews the deadline to t=1_900
        assertTrue(vm.isThinking.value)

        advanceTimeBy(600L) // t=1_500 — past the ORIGINAL deadline, not the renewed one
        runCurrent()
        assertTrue("a live turn's row must not flicker off between beats", vm.isThinking.value)

        advanceTimeBy(500L) // t=2_000 — past the renewed deadline
        runCurrent()
        assertFalse(vm.isThinking.value)
    }

    @Test
    fun `a beat after a cleared turn starts a fresh burst — the grace window applies again`() = runTest {
        vm.onThinkingBeat(10_000L)
        advanceTimeBy(400L)
        runCurrent()
        vm.onMessageArrived()
        runCurrent()
        assertFalse(vm.isThinking.value)

        vm.onThinkingBeat(10_000L)
        runCurrent()
        assertFalse("the next turn's first beat waits out its own grace window", vm.isThinking.value)

        advanceTimeBy(400L)
        runCurrent()
        assertTrue(vm.isThinking.value)
    }

    @Test
    fun `the tier clock counts from the turn's first beat, not from the grace-delayed show`() = runTest {
        vm.onThinkingBeat(100_000L)
        runCurrent()
        assertEquals(ThinkingTier.PLAIN, vm.tier.value)

        // Grace passes and the row shows, but that is not what the ladder counts from — advancing
        // to just past the Working boundary of TOTAL elapsed time since the beat (not since the
        // show) is what tips it, whether or not the row happened to already be visible.
        advanceTimeBy(THINKING_TIER_WORKING_AT_MS - 1)
        runCurrent()
        assertEquals(ThinkingTier.PLAIN, vm.tier.value)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(ThinkingTier.WORKING, vm.tier.value)
    }

    @Test
    fun `the tier reaches Stuck at the Stuck boundary after the turn's first beat`() = runTest {
        vm.onThinkingBeat(100_000L)
        runCurrent()

        advanceTimeBy(THINKING_TIER_STUCK_AT_MS - 1)
        runCurrent()
        assertEquals(ThinkingTier.WORKING, vm.tier.value)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(ThinkingTier.STUCK, vm.tier.value)
    }

    @Test
    fun `onMessageArrived hides the row but leaves the rung standing for the fade`() = runTest {
        vm.onThinkingBeat(100_000L)
        advanceTimeBy(THINKING_TIER_STUCK_AT_MS)
        runCurrent()
        assertEquals(ThinkingTier.STUCK, vm.tier.value)

        vm.onMessageArrived()
        runCurrent()

        // Clearing isThinking only STARTS the row's exit animation — the glyph is still on screen
        // for the length of that fade. Resetting the tier here repainted an escalated turn back to
        // the resting hue in front of the user, moments before its reply landed.
        assertFalse(vm.isThinking.value)
        assertEquals(ThinkingTier.STUCK, vm.tier.value)
    }

    @Test
    fun `the ladder stops climbing once the row is retired`() = runTest {
        vm.onThinkingBeat(100_000L)
        advanceTimeBy(THINKING_TIER_WORKING_AT_MS)
        runCurrent()
        assertEquals(ThinkingTier.WORKING, vm.tier.value)

        vm.onMessageArrived()
        // Long past the Stuck boundary had the clock survived its turn.
        advanceTimeBy(THINKING_TIER_STUCK_AT_MS)
        runCurrent()

        assertEquals(ThinkingTier.WORKING, vm.tier.value)
    }

    @Test
    fun `a dead turn's ttl expiry hides the row and keeps the rung it died on`() = runTest {
        val ttlMs = THINKING_TIER_WORKING_AT_MS + 1_000L
        vm.onThinkingBeat(ttlMs)
        advanceTimeBy(THINKING_TIER_WORKING_AT_MS + 500L) // past the Working boundary, short of the ttl
        runCurrent()
        assertEquals(ThinkingTier.WORKING, vm.tier.value)

        advanceTimeBy(600L) // past the ttl — the agent never beat again
        runCurrent()

        // The rung a turn died on is the one moment the escalation is worth anything, so it is the
        // last thing that should be thrown away as the row fades out.
        assertFalse(vm.isThinking.value)
        assertEquals(ThinkingTier.WORKING, vm.tier.value)
    }

    @Test
    fun `a fresh burst starts the ladder over rather than carrying the last turn's tier`() = runTest {
        vm.onThinkingBeat(100_000L)
        advanceTimeBy(THINKING_TIER_STUCK_AT_MS)
        runCurrent()
        vm.onMessageArrived()
        runCurrent()

        vm.onThinkingBeat(100_000L)
        runCurrent()

        assertEquals(
            "a new turn must not inherit the previous one's tier",
            ThinkingTier.PLAIN,
            vm.tier.value,
        )
    }

    @Test
    fun `disconnect stops the ladder without repainting the row on its way out`() = runTest {
        vm.onThinkingBeat(100_000L)
        advanceTimeBy(THINKING_TIER_WORKING_AT_MS)
        runCurrent()
        assertEquals(ThinkingTier.WORKING, vm.tier.value)

        vm.disconnect()
        // Long past Stuck, had disconnect left the clock running.
        advanceTimeBy(THINKING_TIER_STUCK_AT_MS)
        runCurrent()

        // Held, not reset — the same reason as the other two teardown paths. A returning
        // foreground never shows this: the next burst's first beat sets the ladder back to PLAIN
        // before the row is drawn again.
        assertFalse(vm.isThinking.value)
        assertEquals(ThinkingTier.WORKING, vm.tier.value)
    }
}
