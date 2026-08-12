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
import com.jarvis.app.ui.chat.blocks.ConfirmationTapState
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

/**
 * [ChatViewModel.tapConfirmation]'s own state machine — what a `POST /v1/actions` outcome does to
 * [ChatViewModel.confirmationTaps], never what the block itself draws (that is
 * `ConfirmationRenderStateTest`'s job) or what `ActionsApi` puts on the wire (`ActionsApiTest`'s).
 *
 * Robolectric, same as [ChatViewModelTest], for the same reason: `ChatViewModel`'s own
 * `messages` property builds a real `Pager` off a real Room `PagingSource` at construction time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatViewModelConfirmationTapTest {

    private lateinit var db: ChatDatabase
    private lateinit var vm: ChatViewModel
    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "confirmation-tap-test-${System.nanoTime()}")
    private val mainDispatcher = StandardTestDispatcher()

    /** Answers every [post] with whatever [outcomes] holds, in order — a queue rather than a
     * single fixed value, since a test may need to see [tapConfirmation]'s own retry re-dispatch.
     * [throwOnNextPost], when set, throws instead of returning at all — standing in for the
     * unlisted throw `tapConfirmation`'s own backstop exists to catch (a malformed `baseUrl`
     * inside `Request.Builder`, an OkHttp internal `JsonHttp.call`'s own `catch` does not list).
     * [blockUntil], when set, suspends before returning — what a test needs to hold a call open
     * long enough to dispatch a second, still-in-flight tap against it. */
    private class FakeActionsApi : ActionsApi {
        val requests = mutableListOf<Triple<Int, String, String>>()
        val outcomes = ArrayDeque<NetworkOutcome<Unit>>()
        var throwOnNextPost: Throwable? = null
        var blockUntil: CompletableDeferred<Unit>? = null

        override suspend fun post(baseUrl: String, token: String, messageId: Int, actionId: String): NetworkOutcome<Unit> {
            requests += Triple(messageId, actionId, token)
            throwOnNextPost?.let { throwOnNextPost = null; throw it }
            blockUntil?.await()
            return outcomes.removeFirstOrNull() ?: NetworkOutcome.Success(Unit)
        }
    }

    private lateinit var actionsApi: FakeActionsApi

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
        actionsApi = FakeActionsApi()
        vm = ChatViewModel(
            cache, history, session, Outbox(workManager), eventStream, commandsCache, actionsApi,
            healthApi = object : HealthApi { override suspend fun check(baseUrl: String) = ConnectResult.Unreachable },
            historyEpochStore = FakeHistoryEpochStore(),
            notifiedCursorStore = FakeNotifiedCursorStore(),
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
        vm.tapConfirmation(messageId = 42, actionId = "confirm")
        // runCurrent(), not advanceUntilIdle(): a success schedules its own grace job
        // (startAwaitingGrace), which schedules its own 45s timeout job in turn once it fires —
        // advanceUntilIdle() would run virtual time all the way through both before this ever
        // gets to assert, the same reasoning ChatViewModelTest's own voice tests already give
        // `runCurrent()` over a still-running tick loop.
        runCurrent()

        assertEquals(listOf(Triple(42, "confirm", "tok")), actionsApi.requests)
        assertEquals(ConfirmationTapState.Committed("confirm"), vm.confirmationTaps.value[42])
    }

    @Test
    fun `the grace window elapsing with nothing else answering promotes to Awaiting`() = runTest {
        vm.tapConfirmation(messageId = 51, actionId = "confirm")
        runCurrent()
        assertEquals(ConfirmationTapState.Committed("confirm"), vm.confirmationTaps.value[51])

        advanceTimeBy(250L)
        runCurrent()

        assertEquals(ConfirmationTapState.Awaiting("confirm"), vm.confirmationTaps.value[51])
    }

    @Test
    fun `a second tap during the committed grace window fires no second action`() = runTest {
        vm.tapConfirmation(messageId = 52, actionId = "confirm")
        runCurrent()
        assertEquals(ConfirmationTapState.Committed("confirm"), vm.confirmationTaps.value[52])

        vm.tapConfirmation(messageId = 52, actionId = "cancel")
        runCurrent()

        assertEquals(1, actionsApi.requests.size)
    }

    @Test
    fun `a second tap once the grace has promoted to Awaiting fires no second action`() = runTest {
        vm.tapConfirmation(messageId = 54, actionId = "confirm")
        runCurrent()
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(ConfirmationTapState.Awaiting("confirm"), vm.confirmationTaps.value[54])

        vm.tapConfirmation(messageId = 54, actionId = "cancel")
        runCurrent()

        assertEquals(1, actionsApi.requests.size)
    }

    @Test
    fun `the awaiting timeout still fires 45s after promotion, not 45s after the original tap`() = runTest {
        vm.tapConfirmation(messageId = 53, actionId = "confirm")
        runCurrent()
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(ConfirmationTapState.Awaiting("confirm"), vm.confirmationTaps.value[53])

        advanceTimeBy(60_000L)
        runCurrent()

        assertEquals(ConfirmationTapState.TimedOut, vm.confirmationTaps.value[53])
    }

    @Test
    fun `a second tap on an already-committed block never posts again`() = runTest {
        vm.tapConfirmation(messageId = 1, actionId = "confirm")
        runCurrent()

        vm.tapConfirmation(messageId = 1, actionId = "confirm")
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

        vm.tapConfirmation(messageId = 7, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(ConfirmationTapState.ResolvedElsewhere("cancelled"), vm.confirmationTaps.value[7])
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

        vm.tapConfirmation(messageId = 8, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(ConfirmationTapState.Failed, vm.confirmationTaps.value[8])
    }

    @Test
    fun `a validation failure with no detail lands on Failed, not stuck awaiting`() = runTest {
        actionsApi.outcomes += NetworkOutcome.HttpFailure(
            422,
            ApiError(code = "validation_error", message = "Unknown action."),
        )

        vm.tapConfirmation(messageId = 7, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(ConfirmationTapState.Failed, vm.confirmationTaps.value[7])
    }

    @Test
    fun `a transport failure lands on Failed, offering a retry — never TimedOut`() = runTest {
        actionsApi.outcomes += NetworkOutcome.Unreachable

        vm.tapConfirmation(messageId = 3, actionId = "cancel")
        advanceUntilIdle()

        assertEquals(ConfirmationTapState.Failed, vm.confirmationTaps.value[3])
    }

    @Test
    fun `an unexpected throw out of the tap path lands on Failed, never a silently-lost null`() = runTest {
        // Stands in for anything `tapConfirmation`'s own `when` never anticipated — a thrown
        // `IllegalStateException` here, not a `NetworkOutcome` value, is the shape of the bug the
        // backstop exists for: without it, this exception dies inside `viewModelScope.launch`'s
        // own `SupervisorJob` with no stack trace anywhere, and `confirmationTaps.value[4]` is
        // left `null` forever — worse than `Failed`, since nothing about the render even changes.
        actionsApi.throwOnNextPost = IllegalStateException("boom")

        vm.tapConfirmation(messageId = 4, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(ConfirmationTapState.Failed, vm.confirmationTaps.value[4])
    }

    @Test
    fun `offline never left the device — it renders OfflineRefused, distinct from Failed`() = runTest {
        actionsApi.outcomes += NetworkOutcome.Offline

        vm.tapConfirmation(messageId = 9, actionId = "confirm")
        advanceUntilIdle()

        assertEquals(ConfirmationTapState.OfflineRefused, vm.confirmationTaps.value[9])
    }

    @Test
    fun `retrying a Failed tap re-posts the same action_id`() = runTest {
        actionsApi.outcomes += NetworkOutcome.Unreachable
        vm.tapConfirmation(messageId = 5, actionId = "confirm")
        advanceUntilIdle()
        assertEquals(ConfirmationTapState.Failed, vm.confirmationTaps.value[5])

        // runCurrent(), not advanceUntilIdle(): this retry succeeds (the fake's queue is empty by
        // now) and schedules its own grace job — same reasoning as the commit test above.
        vm.tapConfirmation(messageId = 5, actionId = "confirm")
        runCurrent()

        // `Failed` itself no longer names which action it was (nothing replays a stored choice
        // any more), so "the same action_id" is checked against what the fake actually saw on
        // the wire, both times, rather than against the render state.
        assertEquals(listOf("confirm", "confirm"), actionsApi.requests.map { it.second })
        assertEquals(ConfirmationTapState.Committed("confirm"), vm.confirmationTaps.value[5])
    }

    @Test
    fun `retrying an OfflineRefused tap re-posts the same action_id once back online`() = runTest {
        actionsApi.outcomes += NetworkOutcome.Offline
        vm.tapConfirmation(messageId = 6, actionId = "cancel")
        advanceUntilIdle()
        assertEquals(ConfirmationTapState.OfflineRefused, vm.confirmationTaps.value[6])

        vm.tapConfirmation(messageId = 6, actionId = "cancel")
        runCurrent()

        // Same reasoning as the Failed retry test above — checked against the wire, not the
        // (now action-less) render state.
        assertEquals(listOf("cancel", "cancel"), actionsApi.requests.map { it.second })
        assertEquals(ConfirmationTapState.Committed("cancel"), vm.confirmationTaps.value[6])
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

        vm.tapConfirmation(messageId = 13, actionId = "confirm")
        runCurrent() // reaches the suspended post() call; nothing has resolved yet

        // A stale recomposition or a double-tap landing before the first call's own outcome is
        // known — must not dispatch a second POST for the one still in flight.
        vm.tapConfirmation(messageId = 13, actionId = "confirm")
        runCurrent()
        assertEquals(1, actionsApi.requests.size)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, actionsApi.requests.size)
    }

    @Test
    fun `the guard clears even when the tap throws unexpectedly — a later tap still dispatches`() = runTest {
        actionsApi.throwOnNextPost = IllegalStateException("boom")

        vm.tapConfirmation(messageId = 14, actionId = "confirm")
        advanceUntilIdle()
        assertEquals(ConfirmationTapState.Failed, vm.confirmationTaps.value[14])

        // If the guard had not cleared after the throw, this would be silently swallowed and the
        // request count would stay at 1.
        vm.tapConfirmation(messageId = 14, actionId = "confirm")
        runCurrent()

        assertEquals(2, actionsApi.requests.size)
    }
}
