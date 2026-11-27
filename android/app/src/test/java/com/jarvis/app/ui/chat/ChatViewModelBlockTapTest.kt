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
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.outbox.Outbox
import com.jarvis.app.data.push.NotifiedCursorStore
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import com.jarvis.app.ui.chat.blocks.BlockTapState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * [ChatViewModel.tapBlockAction]'s own state machine — what a `POST /v1/actions` outcome does to
 * [ChatViewModel.blockTaps], never what the block itself draws (that is
 * `BlockRenderStateTest`'s job) or what `ActionsApi` puts on the wire (`ActionsApiTest`'s).
 *
 * Robolectric, same as [ChatViewModelTest], for the same reason: `ChatViewModel`'s own
 * `messages` property builds a real `Pager` off a real Room `PagingSource` at construction time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatViewModelBlockTapTest {

    private lateinit var db: ChatDatabase
    private lateinit var vm: ChatViewModel
    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "confirmation-tap-test-${System.nanoTime()}")
    private val mainDispatcher = StandardTestDispatcher()

    /** Answers every [post] with whatever [outcomes] holds, in order — a queue rather than a
     * single fixed value, since a test may need to see [tapBlockAction]'s own retry re-dispatch.
     * [throwOnNextPost], when set, throws instead of returning at all — standing in for the
     * unlisted throw `tapBlockAction`'s own backstop exists to catch (a malformed `baseUrl`
     * inside `Request.Builder`, an OkHttp internal `JsonHttp.call`'s own `catch` does not list).
     * [blockUntil], when set, suspends before returning — what a test needs to hold a call open
     * long enough to dispatch a second, still-in-flight tap against it. [requests] records the
     * `values` each post carried, which is the only place a submitted payload can be observed —
     * the card builds it and hands it straight through, so nothing else ever holds it. */
    private data class PostedAction(val messageId: Int, val actionId: String, val token: String, val values: JsonObject?)

    private class FakeActionsApi : ActionsApi {
        val requests = mutableListOf<PostedAction>()
        val outcomes = ArrayDeque<NetworkOutcome<Unit>>()
        var throwOnNextPost: Throwable? = null
        var blockUntil: CompletableDeferred<Unit>? = null

        override suspend fun post(
            baseUrl: String,
            token: String,
            messageId: Int,
            actionId: String,
            values: JsonObject?,
        ): NetworkOutcome<Unit> {
            requests += PostedAction(messageId, actionId, token, values)
            throwOnNextPost?.let { throwOnNextPost = null; throw it }
            blockUntil?.await()
            return outcomes.removeFirstOrNull() ?: NetworkOutcome.Success(Unit)
        }
    }

    private lateinit var actionsApi: FakeActionsApi
    private lateinit var sessionRepo: FakeSessionRepository

    /** [session] is swappable so a test can reach the no-session path — a tap that commits and then
     * finds nothing to send it with must still settle, or the card waits forever for a request that
     * was never dispatched. */
    private class FakeSessionRepository : SessionRepository {
        var session: ActiveSession? = ActiveSession(
            connection = Connection(baseUrl = "https://jarvis.example.com", userId = "alex", displayName = "Alex", deviceId = "d_1"),
            token = "tok",
        )
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession? = session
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
        val session = FakeSessionRepository().also { sessionRepo = it }
        val history = FakeHistoryApi()
        val eventStream = EventStream(cache, history, session, ChatEventHandler(cache))
        val commandsCache = CommandsCache(FakeCommandsApi())
        actionsApi = FakeActionsApi()
        vm = ChatViewModel(
            cache, history, session, Outbox(workManager), eventStream, commandsCache, actionsApi,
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
    fun `posts message_id and action_id, then commits before the grace window promotes it`() = runTest {
        vm.tapBlockAction(messageId = 42, actionId = "confirm")
        // runCurrent(), not advanceUntilIdle(): a success schedules its own grace job
        // (startAwaitingGrace), which schedules its own 45s timeout job in turn once it fires —
        // advanceUntilIdle() would run virtual time all the way through both before this ever
        // gets to assert, the same reasoning ChatViewModelTest's own voice tests already give
        // `runCurrent()` over a still-running tick loop.
        runCurrent()

        assertEquals(listOf(PostedAction(42, "confirm", "tok", values = null)), actionsApi.requests)
        assertEquals(BlockTapState.Committed("confirm"), vm.blockTaps.value[42])
    }

    @Test
    fun `a submit carries its values, and a confirmation carries none at all`() = runTest {
        // The one asymmetry on this endpoint: `values` rides only on a kind that declares fields,
        // and the hub refuses it outright on any other. `null` rather than an empty object, which
        // would claim a confirmation collects nothing *this time* rather than that the question
        // does not arise.
        val submitted = buildJsonObject {
            put("bench_reps", JsonPrimitive(8))
            put("bench_weight", JsonPrimitive(62.5))
            put("core", JsonNull)
        }

        vm.tapBlockAction(messageId = 70, actionId = "submit", values = submitted)
        runCurrent()
        vm.tapBlockAction(messageId = 71, actionId = "confirm")
        runCurrent()

        assertEquals(
            listOf(
                PostedAction(70, "submit", "tok", values = submitted),
                PostedAction(71, "confirm", "tok", values = null),
            ),
            actionsApi.requests,
        )
    }

    @Test
    fun `a re-submit after a failure carries the values of the second tap, never the first`() = runTest {
        // Nothing stores a payload to replay, and this is why: a failed tap returns the card to
        // live controls the user may then edit, so a retry that resent the original values would
        // submit something the card is no longer showing.
        val first = buildJsonObject { put("bench_weight", JsonPrimitive(60)) }
        val corrected = buildJsonObject { put("bench_weight", JsonPrimitive(62.5)) }
        actionsApi.outcomes += NetworkOutcome.Unreachable

        vm.tapBlockAction(messageId = 72, actionId = "submit", values = first)
        advanceUntilIdle()
        assertEquals(BlockTapState.Failed, vm.blockTaps.value[72])

        vm.tapBlockAction(messageId = 72, actionId = "submit", values = corrected)
        runCurrent()

        assertEquals(listOf(first, corrected), actionsApi.requests.map { it.values })
    }

    @Test
    fun `the wait begins at the tap, before the request is even dispatched`() = runTest {
        // Deliberately no runCurrent(): nothing has been allowed to run yet, so the coroutine has
        // not started and no request exists. The commit must already be there anyway — that is the
        // whole of this change, and the reason the controls can never be drawn live-and-tappable
        // while a tap for them is outstanding.
        vm.tapBlockAction(messageId = 60, actionId = "confirm")

        assertEquals(BlockTapState.Committed("confirm"), vm.blockTaps.value[60])
        assertEquals(emptyList<PostedAction>(), actionsApi.requests)
    }

    @Test
    fun `a request still in flight past the grace draws the wait, not a live card`() = runTest {
        // The request is held open, so nothing has been accepted and nothing has failed. The old
        // timing armed the grace only once the hub answered, so this window drew a live card with
        // inert buttons; now the wait covers it.
        actionsApi.blockUntil = CompletableDeferred()
        vm.tapBlockAction(messageId = 61, actionId = "confirm")
        runCurrent()
        assertEquals(listOf(PostedAction(61, "confirm", "tok", values = null)), actionsApi.requests)

        advanceTimeBy(250L)
        runCurrent()

        assertEquals(BlockTapState.Awaiting("confirm"), vm.blockTaps.value[61])
        actionsApi.blockUntil?.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `a tap with no session settles instead of waiting on a request that never left`() = runTest {
        // The commit is already on screen by the time this path is reached, so returning quietly —
        // which was harmless while the card still drew live — would strand the card mid-wait.
        sessionRepo.session = null

        vm.tapBlockAction(messageId = 62, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(BlockTapState.Failed, vm.blockTaps.value[62])
        assertEquals(emptyList<Triple<Int, String, String>>(), actionsApi.requests)
    }

    @Test
    fun `a failure inside the grace window holds the commit until the window is up`() = runTest {
        actionsApi.outcomes += NetworkOutcome.Unreachable
        vm.tapBlockAction(messageId = 63, actionId = "confirm")
        runCurrent()

        // The request has already come back refused. Showing the error now would take the commit
        // back within a few frames of the tap, and since the only thing that changes between live
        // and committed is the untapped control's opacity, that reads as one button blinking —
        // observed on glass. The commit is held instead.
        assertEquals(BlockTapState.Committed("confirm"), vm.blockTaps.value[63])
        assertEquals(listOf(PostedAction(63, "confirm", "tok", values = null)), actionsApi.requests)

        advanceTimeBy(250L)
        runCurrent()

        assertEquals(BlockTapState.Failed, vm.blockTaps.value[63])
    }

    @Test
    fun `a failure that arrives after the wait is already drawn settles at once`() = runTest {
        // The mirror of the test above: once the dots have been up for a while the commit has long
        // since been read, so there is nothing left to hold and the error must not be delayed.
        actionsApi.blockUntil = CompletableDeferred()
        actionsApi.outcomes += NetworkOutcome.Unreachable
        vm.tapBlockAction(messageId = 64, actionId = "confirm")
        runCurrent()
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(BlockTapState.Awaiting("confirm"), vm.blockTaps.value[64])

        actionsApi.blockUntil?.complete(Unit)
        runCurrent()

        assertEquals(BlockTapState.Failed, vm.blockTaps.value[64])
    }

    @Test
    fun `the grace window elapsing with nothing else answering promotes to Awaiting`() = runTest {
        vm.tapBlockAction(messageId = 51, actionId = "confirm")
        runCurrent()
        assertEquals(BlockTapState.Committed("confirm"), vm.blockTaps.value[51])

        advanceTimeBy(250L)
        runCurrent()

        assertEquals(BlockTapState.Awaiting("confirm"), vm.blockTaps.value[51])
    }

    @Test
    fun `a second tap during the committed grace window fires no second action`() = runTest {
        vm.tapBlockAction(messageId = 52, actionId = "confirm")
        runCurrent()
        assertEquals(BlockTapState.Committed("confirm"), vm.blockTaps.value[52])

        vm.tapBlockAction(messageId = 52, actionId = "cancel")
        runCurrent()

        assertEquals(1, actionsApi.requests.size)
    }

    @Test
    fun `a second tap once the grace has promoted to Awaiting fires no second action`() = runTest {
        vm.tapBlockAction(messageId = 54, actionId = "confirm")
        runCurrent()
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(BlockTapState.Awaiting("confirm"), vm.blockTaps.value[54])

        vm.tapBlockAction(messageId = 54, actionId = "cancel")
        runCurrent()

        assertEquals(1, actionsApi.requests.size)
    }

    @Test
    fun `the awaiting timeout still fires 45s after promotion, not 45s after the original tap`() = runTest {
        vm.tapBlockAction(messageId = 53, actionId = "confirm")
        runCurrent()
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(BlockTapState.Awaiting("confirm"), vm.blockTaps.value[53])

        advanceTimeBy(60_000L)
        runCurrent()

        assertEquals(BlockTapState.TimedOut, vm.blockTaps.value[53])
    }

    @Test
    fun `a second tap on an already-committed block never posts again`() = runTest {
        vm.tapBlockAction(messageId = 1, actionId = "confirm")
        runCurrent()

        vm.tapBlockAction(messageId = 1, actionId = "confirm")
        runCurrent()

        assertEquals(1, actionsApi.requests.size)
    }

    @Test
    fun `an already_resolved refusal locks to the state its detail carries, not Failed`() = runTest {
        actionsApi.outcomes += NetworkOutcome.HttpFailure(
            422,
            ApiError(
                code = "already_resolved",
                message = "This block has already been resolved.",
                detail = JsonObject(mapOf("state" to JsonPrimitive("cancelled"))),
            ),
        )

        vm.tapBlockAction(messageId = 7, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(BlockTapState.ResolvedElsewhere("cancelled"), vm.blockTaps.value[7])
    }

    @Test
    fun `an already_pending refusal waits rather than reporting a second failure`() = runTest {
        // The one thing this device cannot know for itself: a request timeout looks identical here
        // to a hub that never received the tap, so an earlier tap of ours may well be outstanding.
        // Only the hub holds the queue that can say so — and reporting another failure would
        // invite a third tap for one decision.
        actionsApi.outcomes += NetworkOutcome.HttpFailure(
            422,
            ApiError(code = "already_pending", message = "A tap on this block is already awaiting the agent."),
        )

        vm.tapBlockAction(messageId = 9, actionId = "submit")
        advanceTimeBy(250L)
        runCurrent()

        assertEquals(BlockTapState.Awaiting("submit"), vm.blockTaps.value[9])
    }

    @Test
    fun `an already_pending wait still times out, because the settle re-arms what it cancelled`() = runTest {
        // Every other route into Awaiting runs through the grace promotion, which starts the
        // timeout as it goes. This one arrives straight from a refusal, and `settleBlockTap`
        // cancels the timeout job on its way past — so without the re-arm the card would wait on
        // the agent with no budget at all and never say Jarvis had not answered.
        actionsApi.outcomes += NetworkOutcome.HttpFailure(
            422,
            ApiError(code = "already_pending", message = "A tap on this block is already awaiting the agent."),
        )

        vm.tapBlockAction(messageId = 10, actionId = "submit")
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(BlockTapState.Awaiting("submit"), vm.blockTaps.value[10])

        advanceTimeBy(45_000L)
        runCurrent()

        assertEquals(BlockTapState.TimedOut, vm.blockTaps.value[10])
    }

    @Test
    fun `a refusal code this build does not know still degrades to Failed`() = runTest {
        // `already_pending` is read by name, so an unrecognised code must not accidentally fall
        // into the waiting branch — a card claiming to wait on a tap the hub refused for some
        // reason we cannot name would be the honesty problem pointed the other way.
        actionsApi.outcomes += NetworkOutcome.HttpFailure(
            422,
            ApiError(code = "some_future_refusal", message = "Nope."),
        )

        vm.tapBlockAction(messageId = 11, actionId = "submit")
        advanceUntilIdle()

        assertEquals(BlockTapState.Failed, vm.blockTaps.value[11])
    }

    @Test
    fun `an already_resolved refusal whose detail_state is not a primitive degrades to Failed, not a crash`() = runTest {
        // A malformed `detail.state` — an object where the contract promises a string. Today's
        // hub never sends this (`actions.py` always sends a plain string), but `detail` is read
        // leniently by design (`NetworkOutcome.kt`'s own doc), so a caller that reads it must
        // degrade honestly rather than throw out of the tap coroutine.
        actionsApi.outcomes += NetworkOutcome.HttpFailure(
            422,
            ApiError(
                code = "already_resolved",
                message = "This block has already been resolved.",
                detail = JsonObject(mapOf("state" to JsonObject(mapOf("nested" to JsonPrimitive("oops"))))),
            ),
        )

        vm.tapBlockAction(messageId = 8, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(BlockTapState.Failed, vm.blockTaps.value[8])
    }

    @Test
    fun `a validation failure with no detail lands on Failed, not stuck awaiting`() = runTest {
        actionsApi.outcomes += NetworkOutcome.HttpFailure(
            422,
            ApiError(code = "validation_error", message = "Unknown action."),
        )

        vm.tapBlockAction(messageId = 7, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(BlockTapState.Failed, vm.blockTaps.value[7])
    }

    @Test
    fun `a transport failure lands on Failed, offering a retry — never TimedOut`() = runTest {
        actionsApi.outcomes += NetworkOutcome.Unreachable

        vm.tapBlockAction(messageId = 3, actionId = "cancel")
        advanceUntilIdle()

        assertEquals(BlockTapState.Failed, vm.blockTaps.value[3])
    }

    @Test
    fun `an unexpected throw out of the tap path lands on Failed, never a silently-lost null`() = runTest {
        // Stands in for anything `tapBlockAction`'s own `when` never anticipated — a thrown
        // `IllegalStateException` here, not a `NetworkOutcome` value, is the shape of the bug the
        // backstop exists for: without it, this exception dies inside `viewModelScope.launch`'s
        // own `SupervisorJob` with no stack trace anywhere, and `blockTaps.value[4]` is
        // left `null` forever — worse than `Failed`, since nothing about the render even changes.
        actionsApi.throwOnNextPost = IllegalStateException("boom")

        vm.tapBlockAction(messageId = 4, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(BlockTapState.Failed, vm.blockTaps.value[4])
    }

    @Test
    fun `offline never left the device — it renders OfflineRefused, distinct from Failed`() = runTest {
        actionsApi.outcomes += NetworkOutcome.Offline

        vm.tapBlockAction(messageId = 9, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(BlockTapState.OfflineRefused, vm.blockTaps.value[9])
    }

    @Test
    fun `retrying a Failed tap re-posts the same action_id`() = runTest {
        actionsApi.outcomes += NetworkOutcome.Unreachable
        vm.tapBlockAction(messageId = 5, actionId = "confirm")
        advanceUntilIdle()
        assertEquals(BlockTapState.Failed, vm.blockTaps.value[5])

        // runCurrent(), not advanceUntilIdle(): this retry succeeds (the fake's queue is empty by
        // now) and schedules its own grace job — same reasoning as the commit test above.
        vm.tapBlockAction(messageId = 5, actionId = "confirm")
        runCurrent()

        // `Failed` itself no longer names which action it was (nothing replays a stored choice
        // any more), so "the same action_id" is checked against what the fake actually saw on
        // the wire, both times, rather than against the render state.
        assertEquals(listOf("confirm", "confirm"), actionsApi.requests.map { it.actionId })
        assertEquals(BlockTapState.Committed("confirm"), vm.blockTaps.value[5])
    }

    @Test
    fun `retrying an OfflineRefused tap re-posts the same action_id once back online`() = runTest {
        actionsApi.outcomes += NetworkOutcome.Offline
        vm.tapBlockAction(messageId = 6, actionId = "cancel")
        advanceUntilIdle()
        assertEquals(BlockTapState.OfflineRefused, vm.blockTaps.value[6])

        vm.tapBlockAction(messageId = 6, actionId = "cancel")
        runCurrent()

        // Same reasoning as the Failed retry test above — checked against the wire, not the
        // (now action-less) render state.
        assertEquals(listOf("cancel", "cancel"), actionsApi.requests.map { it.actionId })
        assertEquals(BlockTapState.Committed("cancel"), vm.blockTaps.value[6])
    }

    // ---- the anti-double-dispatch guard ----
    //
    // No retry control exists anymore (a strip that could replay a stale `action_id` beside live
    // buttons that might pick a different one was a §7b trap, found on-glass and removed) — what
    // remains is the guard against a plain double-tap on the still-live Confirm/Cancel pills
    // landing before the first call's own outcome is known. Tested through observable behaviour
    // (how many requests actually went out) rather than the internal in-flight set, which is
    // private now that nothing renders from it.

    @Test
    fun `a second tap while the first is still unresolved is a no-op`() = runTest {
        val gate = CompletableDeferred<Unit>()
        actionsApi.blockUntil = gate

        vm.tapBlockAction(messageId = 13, actionId = "confirm")
        runCurrent() // reaches the suspended post() call; nothing has resolved yet

        // A stale recomposition or a double-tap landing before the first call's own outcome is
        // known — must not dispatch a second POST for the one still in flight.
        vm.tapBlockAction(messageId = 13, actionId = "confirm")
        runCurrent()
        assertEquals(1, actionsApi.requests.size)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, actionsApi.requests.size)
    }

    @Test
    fun `the guard clears even when the tap throws unexpectedly — a later tap still dispatches`() = runTest {
        actionsApi.throwOnNextPost = IllegalStateException("boom")

        vm.tapBlockAction(messageId = 14, actionId = "confirm")
        advanceUntilIdle()
        assertEquals(BlockTapState.Failed, vm.blockTaps.value[14])

        // If the guard had not cleared after the throw, this would be silently swallowed and the
        // request count would stay at 1.
        vm.tapBlockAction(messageId = 14, actionId = "confirm")
        runCurrent()

        assertEquals(2, actionsApi.requests.size)
    }
}
