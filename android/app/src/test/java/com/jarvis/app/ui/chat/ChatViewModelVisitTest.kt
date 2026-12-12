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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlinx.serialization.json.JsonObject

/**
 * The ViewModel wiring either side of a visit — [ChatViewModel.onChatForegroundReturn] and
 * [ChatViewModel.onChatBackgrounded] against a real [ReadSession] and a real [EventStream], as
 * distinct from [ReadSessionTest]'s own pure-logic coverage of the visit-gate predicate and the
 * position rule themselves, and [ChatViewModelRebuiltHubTest]'s coverage of the same resets firing
 * off a hub rewrite instead of a foreground edge. What matters here is that the *foreground edge*
 * actually reaches the reset, in the right order, and that [ChatViewModel.followBottom] — booked
 * at [ChatViewModel.onChatBackgrounded] time — is what a genuine return's landing decision reads
 * back as [ChatViewModel.landingLeftAtBottom] (§6c, `docs/design/chat.md`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatViewModelVisitTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var eventStream: EventStream
    private lateinit var vm: ChatViewModel
    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "visit-test-${System.nanoTime()}")
    private val mainDispatcher = StandardTestDispatcher()

    /** A deliberately malformed host — the same fault [EventStreamTest] uses to drive
     * [EventStream.run] under virtual time with no real socket: `URI.create` throws synchronously
     * inside [EventStream]'s own `listen`, before any I/O, which is what lets [runCurrent] alone
     * carry `run()` past its `catchUp`/`caughtUp = true` step and into its own reconnect delay. */
    private class FakeSessionRepository : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession = ActiveSession(
            connection = Connection(baseUrl = "https://hub example", userId = "alex", displayName = "Alex", deviceId = "d_1"),
            token = "tok",
        )
        override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String) = throw NotImplementedError()
        override suspend fun signOut() = throw NotImplementedError()
    }

    /** Always [NetworkOutcome.Unreachable], never exercised for its body — [EventStream.catchUp]
     * treats any non-success outcome as "attach anyway, the next reconnect fills the gap", which is
     * what lets `run()` reach its own `caughtUp = true` line even when this suite has merged rows
     * into [cache] first (a non-empty cache means `catchUp` does call this, unlike an empty one). */
    private class FakeHistoryApi : HistoryApi {
        override suspend fun page(baseUrl: String, token: String, sinceId: Int?, beforeId: Int?, limit: Int): NetworkOutcome<HistoryPage> =
            NetworkOutcome.Unreachable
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

    private fun buildVm() {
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
        eventStream = EventStream(cache, history, session, ChatEventHandler(cache))
        vm = ChatViewModel(
            cache, history, session, Outbox(workManager), eventStream, CommandsCache(FakeCommandsApi()), FakeActionsApi(),
            healthApi = object : HealthApi {
                override suspend fun check(baseUrl: String) = ConnectResult.Unreachable
            },
            historyEpochStore = object : HistoryEpochStore {
                override suspend fun epoch(): String? = throw NotImplementedError("not exercised: this suite never reconnects")
                override suspend fun store(epoch: String) = throw NotImplementedError("not exercised: this suite never reconnects")
            },
            notifiedCursorStore = object : NotifiedCursorStore {
                override suspend fun lastNotifiedId(): Int = throw NotImplementedError("not exercised: this suite never rebuilds")
                override suspend fun markNotified(id: Int) = throw NotImplementedError("not exercised: this suite never rebuilds")
                override suspend fun reset() = throw NotImplementedError("not exercised: this suite never rebuilds")
            },
            composerDraft = testComposerDraft(mainDispatcher),
            photoEditRenderer = FakePhotoEditRenderer(),
            videoEditor = FakeVideoEditor(),
        )
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        buildVm()
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
        cacheRoot.deleteRecursively()
    }

    private fun serverMessage(id: Int) = Message(
        id = id,
        role = Role.ASSISTANT,
        createdAt = "2026-07-11T12:00:00Z",
        text = "m$id",
    )

    @Test
    fun `a genuine return resets hasLanded, clears the read snapshot before the async refill, and calls beginSession`() = runTest {
        cache.merge(listOf(serverMessage(1), serverMessage(2)))
        cache.markRead(1)
        vm.onChatForegroundReturn() // the very first call — always a visit
        advanceUntilIdle()
        vm.land()
        assertEquals(1, vm.readSnapshot.value)
        assertTrue(vm.hasLanded.value)

        vm.connect()
        runCurrent() // catchUp/reconcile complete against the fake history; the malformed host
        // then fails `listen()` synchronously, which is what lets `caughtUp` land on true here
        // with no real socket and no real delay elapsed.
        assertTrue("setup: caughtUp should be true before the scenario under test", eventStream.caughtUp.value)

        cache.markRead(2) // the boundary moves during the visit — the second return must pick up
        // the fresh value, not the one the first return already landed.
        vm.onChatBackgrounded(isConfigChange = false) // a real pause is a genuine return on its own now — no elapsed time to wait out.

        vm.onChatForegroundReturn()

        // Synchronous: `land()` is undone, the stale snapshot is gone, and `beginSession` has
        // already reset `caughtUp` — all three, before the async refill below gets any chance to
        // run. A caller reading in this exact gap must see null, never the previous visit's
        // boundary — the race `markRead`'s own doc and this null-first ordering both guard.
        assertFalse(vm.hasLanded.value)
        assertNull(vm.readSnapshot.value)
        assertFalse(eventStream.caughtUp.value)

        // The stream must be stopped before the drain below. `EventStream.run` is a reconnect loop
        // whose only pause is a `delay`, and virtual time collapses that to nothing — so draining
        // the scheduler while it is still running spins the loop at machine speed instead of ever
        // settling, and the drain never returns. Cancelling the stream job leaves the snapshot
        // refill — its own `viewModelScope` coroutine, not the stream's — to finish, which is what
        // the assertion below is actually waiting on.
        vm.disconnect()
        advanceUntilIdle()
        assertEquals(2, vm.readSnapshot.value)
    }

    @Test
    fun `a configuration-change pause followed by an immediate return resets nothing`() = runTest {
        cache.merge(listOf(serverMessage(1)))
        cache.markRead(1)
        vm.onChatForegroundReturn() // consumes the first-ever visit
        advanceUntilIdle()
        vm.land()
        val snapshotBefore = vm.readSnapshot.value

        vm.onChatBackgrounded(isConfigChange = true)
        vm.onChatForegroundReturn() // a rotation, not a departure

        assertTrue(vm.hasLanded.value)
        assertEquals(snapshotBefore, vm.readSnapshot.value)
    }

    @Test
    fun `beginSession fires on a genuine return, not on a configuration change`() = runTest {
        vm.onChatForegroundReturn() // consumes the first-ever visit, so the return below is
        // judged on its own merits rather than riding the unconditional first-visit case.
        advanceUntilIdle()

        vm.connect()
        runCurrent() // see the first test's own note on why this lands caughtUp on true with no
        // real socket.
        assertTrue("setup: caughtUp should be true before the scenario under test", eventStream.caughtUp.value)

        // Suppressed: a configuration change books no departure at all.
        vm.onChatBackgrounded(isConfigChange = true)
        vm.onChatForegroundReturn()
        assertTrue("a suppressed return must not touch caughtUp", eventStream.caughtUp.value)

        // Genuine: any real pause, however brief — there is no elapsed time this rule measures.
        vm.onChatBackgrounded(isConfigChange = false)
        vm.onChatForegroundReturn()
        assertFalse("a genuine return must call beginSession, resetting caughtUp", eventStream.caughtUp.value)

        // Leaving the stream running would hand `runTest`'s own end-of-test drain the same
        // never-settling reconnect loop the first test above documents.
        vm.disconnect()
    }

    @Test
    fun `a return left from the bottom carries true into the landing decision`() = runTest {
        vm.onChatForegroundReturn() // consumes the first-ever visit
        advanceUntilIdle()

        vm.setFollowBottom(true) // where the reader is standing when they leave
        vm.onChatBackgrounded(isConfigChange = false)
        vm.onChatForegroundReturn()

        assertTrue(vm.landingLeftAtBottom.value)
    }

    /** §6c: position, not elapsed time, decides whether a return may move the reader — the
     * landing input carries exactly the [ChatViewModel.followBottom] value booked at
     * [ChatViewModel.onChatBackgrounded] time, however long the switch away actually lasted. */
    @Test
    fun `a return left scrolled up in history carries false into the landing decision`() = runTest {
        vm.onChatForegroundReturn() // consumes the first-ever visit
        advanceUntilIdle()

        vm.setFollowBottom(false) // scrolled up in history when the chat left
        vm.onChatBackgrounded(isConfigChange = false)
        vm.onChatForegroundReturn()

        assertFalse(vm.landingLeftAtBottom.value)
    }

    /** §6c's override: a tap is an explicit ask to be shown the message that fired, not a passive
     * return, so it wins even over a reader who left scrolled up in history — the exact case a
     * plain return must otherwise honour (the test just above this one). Also asserts
     * [ChatViewModel.landingForced] — `landingLeftAtBottom` alone cannot tell a forced AtBottom
     * apart from an ordinary one, which is exactly the bug a scroll-less forced landing shipped
     * with: the viewport never moved because nothing downstream knew this return was different
     * from any other "left from the bottom" one. */
    @Test
    fun `a notification tap forces true into the landing decision, and marks the visit forced`() = runTest {
        vm.onChatForegroundReturn() // consumes the first-ever visit
        advanceUntilIdle()

        vm.setFollowBottom(false) // scrolled up in history when the chat left
        vm.onChatBackgrounded(isConfigChange = false)
        vm.onChatForegroundReturn(forceOpenAtNormalPosition = true)

        assertTrue(vm.landingLeftAtBottom.value)
        assertTrue(vm.landingForced.value)
    }

    /** The ordinary case must stay unmarked — only a tap's own return may set
     * [ChatViewModel.landingForced], never an ordinary "left from the bottom" one, or
     * `ChatScreen`'s AtBottom branch would scroll (and yank) on every plain return too. */
    @Test
    fun `an ordinary return left from the bottom is not marked forced`() = runTest {
        vm.onChatForegroundReturn() // consumes the first-ever visit
        advanceUntilIdle()

        vm.setFollowBottom(true)
        vm.onChatBackgrounded(isConfigChange = false)
        vm.onChatForegroundReturn()

        assertFalse(vm.landingForced.value)
    }

    /** A configuration change books no departure, so the position it reads at [onChatBackgrounded]
     * time must never reach the landing decision — the next GENUINE return still carries its own
     * booking, from where the reader actually was when they left for real. */
    @Test
    fun `a configuration change does not smuggle its own position into a later genuine return`() = runTest {
        vm.onChatForegroundReturn() // consumes the first-ever visit
        advanceUntilIdle()

        vm.setFollowBottom(false)
        vm.onChatBackgrounded(isConfigChange = true) // a rotation — booked nothing
        vm.onChatForegroundReturn() // still the same visit

        vm.setFollowBottom(true) // the reader is at the bottom by the time they actually leave
        vm.onChatBackgrounded(isConfigChange = false)
        vm.onChatForegroundReturn()

        assertTrue(vm.landingLeftAtBottom.value)
    }

    // ---------------------------------------------------------------- the frozen unread boundary

    @Test
    fun `a visit freezes the boundary at the oldest unread, with its absolute position`() = runTest {
        cache.merge((1..10).map(::serverMessage))
        cache.markRead(4)

        vm.onChatForegroundReturn()
        advanceUntilIdle()

        assertEquals(UnreadBoundary(serverId = 5, position = 5, hasReadAnchor = true), vm.unreadBoundary.value)
    }

    @Test
    fun `the boundary does not move as messages arrive or are read mid-visit`() = runTest {
        cache.merge((1..10).map(::serverMessage))
        cache.markRead(4)
        vm.onChatForegroundReturn()
        advanceUntilIdle()
        val frozen = vm.unreadBoundary.value

        cache.merge((11..14).map(::serverMessage))
        cache.markRead(12)
        advanceUntilIdle()

        assertEquals(frozen, vm.unreadBoundary.value)
        assertEquals(4, vm.readSnapshot.value)
        // The post-catch-up re-read answers against the same frozen snapshot, not the cursor that
        // moved on: the band stays on the message it was drawn on (only its position may shift).
        assertEquals(5, vm.refreshBoundary()!!.serverId)
    }

    @Test
    fun `a new visit re-freezes the boundary at the cursor it left`() = runTest {
        cache.merge((1..10).map(::serverMessage))
        cache.markRead(4)
        vm.onChatForegroundReturn()
        advanceUntilIdle()
        cache.markRead(8)

        vm.onChatBackgrounded(isConfigChange = false)
        vm.onChatForegroundReturn()
        assertNull("cleared first, so a stale boundary is never decided against", vm.unreadBoundary.value)
        advanceUntilIdle()

        assertEquals(UnreadBoundary(serverId = 9, position = 1, hasReadAnchor = true), vm.unreadBoundary.value)
    }

    @Test
    fun `a rotation keeps the boundary`() = runTest {
        cache.merge((1..10).map(::serverMessage))
        cache.markRead(4)
        vm.onChatForegroundReturn()
        advanceUntilIdle()
        val frozen = vm.unreadBoundary.value

        vm.onChatBackgrounded(isConfigChange = true)
        vm.onChatForegroundReturn()
        advanceUntilIdle()

        assertEquals(frozen, vm.unreadBoundary.value)
    }

    @Test
    fun `a long unread run beyond the first page yields the band and a divider verdict`() = runTest {
        cache.merge((1..400).map(::serverMessage))
        cache.markRead(50)
        vm.onChatForegroundReturn()
        advanceUntilIdle()

        val boundary = vm.unreadBoundary.value!!
        assertEquals(51, boundary.serverId)
        assertEquals(349, boundary.position)
        val verdict = vm.readSession.decideLanding(
            dividerIndex = boundary.position,
            caughtUp = false,
            rowsLoaded = true,
            unreadNow = vm.unreadCountNow(),
            hasReadAnchor = boundary.hasReadAnchor,
            leftAtBottom = true,
        )
        assertEquals(LandingVerdict.AtDivider(349), verdict)
    }

    @Test
    fun `without a read anchor there is no band even with unread present`() = runTest {
        cache.merge((1..5).map(::serverMessage))

        vm.onChatForegroundReturn()
        advanceUntilIdle()

        assertEquals(UnreadBoundary(serverId = null, position = -1, hasReadAnchor = false), vm.unreadBoundary.value)
    }

    @Test
    fun `refreshing after the catch-up finds a boundary the visit start could not`() = runTest {
        cache.merge((1..3).map(::serverMessage))
        cache.markRead(3)
        vm.onChatForegroundReturn()
        advanceUntilIdle()
        assertNull(vm.unreadBoundary.value!!.serverId)

        cache.merge((4..6).map(::serverMessage))
        val refreshed = vm.refreshBoundary()

        assertEquals(UnreadBoundary(serverId = 4, position = 2, hasReadAnchor = true), refreshed)
        assertEquals(refreshed, vm.unreadBoundary.value)
        assertEquals(3, vm.readSnapshot.value)
    }

    @Test
    fun `the jump target follows the live cursor and is absent when all is read`() = runTest {
        cache.merge((1..10).map(::serverMessage))
        cache.markRead(4)
        assertEquals(5 to 5, vm.oldestUnreadTarget())
        cache.markRead(7)
        assertEquals(8 to 2, vm.oldestUnreadTarget())
        cache.markRead(10)
        assertNull(vm.oldestUnreadTarget())
    }

    @Test
    fun `a notification tap arriving after ON_START overrides a scrolled-up return`() = runTest {
        cache.merge((1..10).map(::serverMessage))
        cache.markRead(10)
        vm.onChatForegroundReturn()
        advanceUntilIdle()
        vm.land()

        // Reader scrolls up in history and backgrounds the app; new replies arrive.
        vm.setFollowBottom(false)
        vm.onChatBackgrounded(isConfigChange = false)
        cache.merge((11..12).map(::serverMessage))

        // Android delivers ON_START before onNewIntent: the initial return sees no tap yet
        // and would keep the scrolled-up position.
        vm.onChatForegroundReturn(forceOpenAtNormalPosition = false)
        advanceUntilIdle()
        assertFalse(vm.landingLeftAtBottom.value)
        assertFalse(vm.landingForced.value)
        vm.land()

        // Milliseconds later, onNewIntent delivers the notification tap.
        vm.onNotificationTap()
        assertFalse(vm.hasLanded.value)
        assertTrue(vm.landingLeftAtBottom.value)
        assertTrue(vm.landingForced.value)
        advanceUntilIdle()

        val boundary = vm.unreadBoundary.value!!
        val verdict = vm.readSession.decideLanding(
            dividerIndex = boundary.position,
            caughtUp = true,
            rowsLoaded = true,
            unreadNow = vm.unreadCountNow(),
            hasReadAnchor = boundary.hasReadAnchor,
            leftAtBottom = vm.landingLeftAtBottom.value,
            forced = vm.landingForced.value,
        )
        assertEquals(LandingVerdict.AtDivider(1), verdict)
    }

    @Test
    fun `an in-place notification tap while scrolled up forces AtBottom without stalling caughtUp`() = runTest {
        cache.merge((1..10).map(::serverMessage))
        cache.markRead(10)
        vm.onChatForegroundReturn()
        vm.connect()
        runCurrent()
        assertTrue(vm.caughtUp.value)
        vm.land()

        // Reader scrolls up without leaving the activity, then taps a notification from the shade.
        vm.setFollowBottom(false)
        vm.onNotificationTap()
        assertTrue("in-place tap must not clear caughtUp with no new connect()", vm.caughtUp.value)
        assertFalse(vm.hasLanded.value)
        assertTrue(vm.landingLeftAtBottom.value)
        assertTrue(vm.landingForced.value)
        runCurrent()

        val boundary = vm.unreadBoundary.value!!
        val verdict = vm.readSession.decideLanding(
            dividerIndex = if (boundary.serverId != null) boundary.position else -1,
            caughtUp = vm.caughtUp.value,
            rowsLoaded = true,
            unreadNow = vm.unreadCountNow(),
            hasReadAnchor = boundary.hasReadAnchor,
            leftAtBottom = vm.landingLeftAtBottom.value,
            forced = vm.landingForced.value,
        )
        assertEquals(LandingVerdict.AtBottom(forced = true), verdict)
        vm.disconnect()
    }
}
