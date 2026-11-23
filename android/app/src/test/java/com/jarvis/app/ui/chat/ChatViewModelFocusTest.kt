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
import com.jarvis.app.data.cache.Pin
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
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.outbox.Outbox
import com.jarvis.app.data.push.NotifiedCursorStore
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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

/**
 * [ChatViewModel.focusMessage] — the orchestration that ties the walk and the absolute position
 * together. Each collaborator is tested on its own; what is pinned here is the glue,
 * because the glue is where this feature's shipped bugs actually lived and none of those
 * collaborators' suites could see them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatViewModelFocusTest {

    private val mainDispatcher = StandardTestDispatcher()
    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var vm: ChatViewModel
    private val cacheRoot = File("build/tmp/focus-test-cache").apply { mkdirs() }

    @Before fun setUp() = Dispatchers.setMain(mainDispatcher)

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
        cacheRoot.deleteRecursively()
    }

    private fun message(id: Int) =
        Message(id = id, role = Role.USER, createdAt = "2026-08-06T10:00:00+00:00", text = "m$id")

    private fun buildVm(history: HistoryApi, session: SessionRepository = FakeSession(SESSION)) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        cache = RoomMessageCache(db, cacheDir = { cacheRoot }, ioDispatcher = Dispatchers.Unconfined)
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context, Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        vm = ChatViewModel(
            cache, history, session, Outbox(WorkManager.getInstance(context)),
            EventStream(cache, history, session, ChatEventHandler(cache)),
            CommandsCache(InertCommandsApi()), InertActionsApi(),
            healthApi = InertHealthApi(),
            historyEpochStore = InertEpochStore(),
            notifiedCursorStore = InertCursorStore(),
            composerDraft = testComposerDraft(mainDispatcher),
            photoEditRenderer = FakePhotoEditRenderer(),
            videoEditor = FakeVideoEditor(),
        )
    }

    private fun assertAt(id: Int, position: Int) {
        val focus = vm.focus.value as FocusRequest.At
        assertEquals(id, focus.id)
        assertEquals(position, focus.position)
    }

    // ── the outcomes ─────────────────────────────────────────────────────

    @Test
    fun `a jump ends a pending open landing so only one landing drives the list`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))
        assertFalse(vm.hasLanded.value)

        vm.focusMessage(45)

        assertTrue(vm.hasLanded.value)
    }

    @Test
    fun `a cached target publishes its absolute position`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))

        vm.focusMessage(45)
        advanceUntilIdle()

        // 46..60 sort ahead of 45 in the newest-first order, so it sits at position 15 — the
        // number the list is scrolled to, with no window to rebuild first.
        assertAt(45, 15)
    }

    @Test
    fun `the newest message is at position zero`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))

        vm.focusMessage(60)
        advanceUntilIdle()

        assertAt(60, 0)
    }

    @Test
    fun `a walk that reaches the target lands on it at its position after the walk`() = runTest {
        // 37..39 arrive from the hub; the target 38 is cached only once the walk has merged them.
        buildVm(ScriptedHistory(page(37, 38, 39)))
        cache.merge((40..60).map(::message))

        vm.focusMessage(38)
        advanceUntilIdle()

        assertAt(38, 22)
    }

    @Test
    fun `a walk that cannot reach reports so`() = runTest {
        buildVm(ScriptedHistory(page()))
        cache.merge((40..60).map(::message))

        vm.focusMessage(5)
        advanceUntilIdle()

        assertTrue(vm.focus.value is FocusRequest.Unavailable)
    }

    @Test
    fun `a failed walk carries the failure's own message`() = runTest {
        buildVm(ScriptedHistory(NetworkOutcome.Timeout))
        cache.merge((40..60).map(::message))

        vm.focusMessage(5)
        advanceUntilIdle()

        val focus = vm.focus.value
        assertTrue(focus is FocusRequest.Unavailable)
        assertTrue((focus as FocusRequest.Unavailable).message.isNotBlank())
    }

    @Test
    fun `no session is unavailable without a walk`() = runTest {
        val history = NeverCalledHistory()
        buildVm(history, session = FakeSession(null))

        vm.focusMessage(5)
        advanceUntilIdle()

        assertTrue(vm.focus.value is FocusRequest.Unavailable)
        assertFalse(history.called)
    }

    @Test
    fun `clearFocus drops the request`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))
        vm.focusMessage(45)
        advanceUntilIdle()

        vm.clearFocus()

        assertEquals(null, vm.focus.value)
    }

    // ── the confirm step: an arrival between the count and the scroll ────

    @Test
    fun `an arrival mid-landing moves the position the re-query reports`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))
        vm.focusMessage(45)
        advanceUntilIdle()
        assertAt(45, 15)

        // A live message lands before the screen scrolls: every older message moves one down.
        cache.merge(listOf(message(61)))

        assertEquals(16, vm.positionOf(45))
    }

    @Test
    fun `a message that has left the cache has no position`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))

        assertEquals(null, vm.positionOf(999))
    }

    /** A repeat tap on the same target must not collapse into the request already published. */
    @Test
    fun `a repeat tap on the same target publishes a request unequal to the standing one`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))
        vm.focusMessage(45)
        advanceUntilIdle()
        val first = vm.focus.value

        // The first landing never resolved (its request is still standing); tap again.
        vm.focusMessage(45)
        advanceUntilIdle()

        assertTrue(first is FocusRequest.At)
        assertTrue(vm.focus.value !== first)
        assertTrue(vm.focus.value != first)
        assertAt(45, 15)
    }

    @Test
    fun `a finishing landing cannot clear the tap published after it`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))
        vm.focusMessage(45)
        advanceUntilIdle()
        val first = vm.focus.value!!
        vm.focusMessage(50)
        advanceUntilIdle()

        vm.clearFocus(first)

        assertAt(50, 10)
    }

    // ── the race the verify flagged ──────────────────────────────────────

    @Test
    fun `a second tap cancels a slow first walk, so the slower answer cannot land last`() = runTest {
        // First target needs a slow page; the second is already cached and resolves at once.
        // Without the cancel, the first walk finishes AFTER and overwrites the focus with the
        // abandoned target's.
        buildVm(SlowThenNeverHistory(delayMs = 5_000))
        cache.merge((40..60).map(::message))

        vm.focusMessage(5)   // needs the slow walk
        advanceTimeBy(10)
        vm.focusMessage(45)  // cached — resolves immediately
        advanceUntilIdle()

        assertAt(45, 15)
    }

    @Test
    fun `a quote tap lands the original at its absolute position`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))

        vm.onQuoteTap(ReplyQuote(45, "assistant", "Dentist, 15:00"))
        advanceUntilIdle()

        assertAt(45, 15)
    }

    @Test
    fun `a quote tap on a message out of reach reports it`() = runTest {
        buildVm(ScriptedHistory(page()))
        cache.merge((40..60).map(::message))

        vm.onQuoteTap(ReplyQuote(5, "assistant", "gone"))
        advanceUntilIdle()

        assertTrue(vm.focus.value is FocusRequest.Unavailable)
    }

    // ── fakes ────────────────────────────────────────────────────────────

    private fun page(vararg ids: Int) =
        NetworkOutcome.Success(HistoryPage(ids.map(::message), hasMore = ids.isNotEmpty()))

    private class NeverCalledHistory : HistoryApi {
        var called = false
        override suspend fun page(
            baseUrl: String, token: String, sinceId: Int?, beforeId: Int?, limit: Int,
        ): NetworkOutcome<HistoryPage> {
            called = true
            return NetworkOutcome.Success(HistoryPage(emptyList(), hasMore = false))
        }
    }

    private inner class ScriptedHistory(private vararg val outcomes: Any) : HistoryApi {
        private var index = 0
        override suspend fun page(
            baseUrl: String, token: String, sinceId: Int?, beforeId: Int?, limit: Int,
        ): NetworkOutcome<HistoryPage> {
            @Suppress("UNCHECKED_CAST")
            return outcomes[minOf(index++, outcomes.lastIndex)] as NetworkOutcome<HistoryPage>
        }
    }

    private inner class SlowThenNeverHistory(private val delayMs: Long) : HistoryApi {
        override suspend fun page(
            baseUrl: String, token: String, sinceId: Int?, beforeId: Int?, limit: Int,
        ): NetworkOutcome<HistoryPage> {
            delay(delayMs)
            return NetworkOutcome.Success(HistoryPage(emptyList(), hasMore = false))
        }
    }

    private class FakeSession(private val session: ActiveSession?) : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession? = session
        override suspend fun signIn(
            baseUrl: String, username: String, password: String, deviceName: String,
        ) = throw NotImplementedError()

        override suspend fun signOut() = throw NotImplementedError()
    }

    private class InertCommandsApi : CommandsApi {
        override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<CommandDto>> =
            throw NotImplementedError("not exercised")
    }

    private class InertActionsApi : ActionsApi {
        override suspend fun post(
            baseUrl: String, token: String, messageId: Int, actionId: String,
            values: kotlinx.serialization.json.JsonObject?,
        ): NetworkOutcome<Unit> = throw NotImplementedError("not exercised")
    }

    private class InertHealthApi : HealthApi {
        override suspend fun check(baseUrl: String): ConnectResult =
            throw NotImplementedError("not exercised")
    }

    private class InertEpochStore : HistoryEpochStore {
        override suspend fun epoch(): String? = null
        override suspend fun store(epoch: String) = Unit
    }

    private class InertCursorStore : NotifiedCursorStore {
        override suspend fun lastNotifiedId(): Int = 0
        override suspend fun markNotified(id: Int) = Unit
        override suspend fun reset() = Unit
    }

    private companion object {
        val SESSION = ActiveSession(
            connection = Connection(
                baseUrl = "https://jarvis.example.com",
                userId = "alex",
                displayName = "Alex",
                deviceId = "d_1",
            ),
            token = "tok",
        )
    }

    @Test
    fun `a bar tap lands the shown pin then steps to the next older, wrapping`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))
        cache.pin(55, null)
        cache.pin(45, null)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.shownPin.collect {} }
        advanceUntilIdle()
        assertEquals(55, vm.shownPin.value?.pinned?.pin?.serverId)

        vm.onPinnedBarTap()
        advanceUntilIdle()
        assertAt(55, 5)
        assertEquals(45, vm.shownPin.value?.pinned?.pin?.serverId)
        assertEquals(2, vm.shownPin.value?.position)

        vm.clearFocus()
        vm.onPinnedBarTap()
        advanceUntilIdle()
        assertAt(45, 15)
        assertEquals(55, vm.shownPin.value?.pinned?.pin?.serverId)
    }

    private suspend fun TestScope.pinTwoAndWatch() {
        cache.merge((40..60).map(::message))
        cache.pin(55, null)
        cache.pin(45, null)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.shownPin.collect {} }
        advanceUntilIdle()
    }

    @Test
    fun `a bar tap on the last remaining pin steps to itself`() = runTest {
        buildVm(NeverCalledHistory())
        cache.merge((40..60).map(::message))
        cache.pin(55, null)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.shownPin.collect {} }
        advanceUntilIdle()

        vm.onPinnedBarTap()
        advanceUntilIdle()

        assertEquals(55, vm.shownPin.value?.pinned?.pin?.serverId)
    }

    @Test
    fun `pinning a message resets the bar to the newest pin`() = runTest {
        buildVm(NeverCalledHistory())
        pinTwoAndWatch()
        vm.onPinnedBarTap()
        advanceUntilIdle()
        assertEquals(45, vm.shownPin.value?.pinned?.pin?.serverId)

        vm.pinMessage(50, PinDuration.UNTIL_UNPINNED)
        advanceUntilIdle()

        assertEquals(55, vm.shownPin.value?.pinned?.pin?.serverId)
    }

    @Test
    fun `restoring a pin shows the restored pin`() = runTest {
        buildVm(NeverCalledHistory())
        pinTwoAndWatch()
        assertEquals(55, vm.shownPin.value?.pinned?.pin?.serverId)

        vm.restorePin(Pin(48, null))
        advanceUntilIdle()

        assertEquals(48, vm.shownPin.value?.pinned?.pin?.serverId)
    }
}
