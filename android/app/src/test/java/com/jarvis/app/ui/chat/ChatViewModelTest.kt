package com.jarvis.app.ui.chat

import com.jarvis.app.data.linkpreview.LinkPreview
import com.jarvis.app.data.linkpreview.LinkPreviewSource
import com.jarvis.app.ui.chat.attachments.PEN_COLORS
import com.jarvis.app.ui.chat.attachments.PenSize
import com.jarvis.app.ui.chat.attachments.PenStroke
import com.jarvis.app.ui.chat.attachments.ImageEdit
import android.content.Context
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.jarvis.app.data.actions.ActionsApi
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.Pin
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.composer.ComposerDraft
import com.jarvis.app.data.composer.ComposerLanding
import com.jarvis.app.data.composer.ComposerRequest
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
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.outbox.Outbox
import com.jarvis.app.data.push.NotifiedCursorStore
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import com.jarvis.app.data.voice.VOICE_NOTE_MAX_DURATION_MS
import com.jarvis.app.data.voice.VOICE_NOTE_TICK_MS
import com.jarvis.app.data.voice.VoiceRecorder
import com.jarvis.app.data.voice.VoiceRecorderEngine
import com.jarvis.app.ui.chat.attachments.PickedFile
import com.jarvis.app.ui.chat.attachments.TrimRange
import com.jarvis.app.ui.chat.attachments.attachmentCacheFolder
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.coroutines.flow.first
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlinx.serialization.json.JsonObject

/**
 * The composer's own send button, against a real cache and a real WorkManager (the same
 * combination [com.jarvis.app.data.outbox.OutboxTest] and
 * [com.jarvis.app.data.outbox.MessageSenderTest] already use) — what matters here is what a send
 * does *to the row and to the staged-document list*, not the HTTP round-trip [MessageSender]'s
 * own tests already cover. [EventStream]/[CommandsCache] are real too (both are cheap to
 * construct and neither runs network I/O outside a method this suite never calls); only
 * [SessionRepository]/[HistoryApi]/[CommandsApi] are faked, since nothing here needs a network.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatViewModelTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var workManager: WorkManager
    private lateinit var vm: ChatViewModel
    private val draftStore = InMemoryDraftStore()
    private val previewFetches = mutableListOf<String>()
    private lateinit var composerDraft: ComposerDraft
    private val photoEditRenderer = FakePhotoEditRenderer()
    private val videoEditor = FakeVideoEditor()
    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "chat-view-model-test-${System.nanoTime()}")

    /** [VoiceRecorderTest]'s own fake — no real encoder, so the voice orchestration tests below
     * run as plain JVM tests too. */
    private class FakeVoiceRecorderEngine : VoiceRecorderEngine {
        var lastFile: File? = null
            private set
        var released = false
            private set

        /** Flipped by a test that needs `pauseVoiceTake`/`resumeVoiceTake` to hit the engine's own
         * hard-failure branch — mutable, not a constructor parameter, since every test in this
         * suite shares the one [fakeVoiceEngine] instance. */
        var failOnPause = false
        var failOnResume = false

        override fun start(file: File) {
            lastFile = file
            file.writeBytes(byteArrayOf(1))
        }

        override fun stop() {}

        override fun release() {
            released = true
        }

        override fun pause() {
            if (failOnPause) throw RuntimeException("pause failed")
        }

        override fun resume() {
            if (failOnResume) throw RuntimeException("resume failed")
        }

        override fun maxAmplitude(): Int = 0
    }

    private val fakeVoiceEngine = FakeVoiceRecorderEngine()

    /** The clock the fake recorder and [ChatViewModel]'s own tick loop both read — driven by
     * hand, never real or virtual time, so "the elapsed clock tracks capture" is something a test
     * can actually pin rather than take on faith. */
    private var voiceClockMs = 0L

    /** [Dispatchers.setMain]'s own dispatcher, held onto so [voiceIoDispatcher] below can share
     * its [kotlinx.coroutines.test.TestCoroutineScheduler] — an [UnconfinedTestDispatcher] built
     * on any other scheduler would run the waveform poller's `delay` in real wall-clock time
     * instead of the virtual time every `advanceTimeBy`/`runCurrent` call here drives. */
    private val mainDispatcher = StandardTestDispatcher()

    private class FakeSessionRepository : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()

        override suspend fun currentSession(): ActiveSession = ActiveSession(
            connection = Connection(
                baseUrl = "https://jarvis.example.com",
                userId = "alex",
                displayName = "Alex",
                deviceId = "d_1",
            ),
            token = "tok",
        )

        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ) = throw NotImplementedError()

        override suspend fun signOut() = throw NotImplementedError()
    }

    private class FakeHistoryApi : HistoryApi {
        override suspend fun page(
            baseUrl: String,
            token: String,
            sinceId: Int?,
            beforeId: Int?,
            limit: Int,
        ): NetworkOutcome<HistoryPage> = throw NotImplementedError("not exercised: this suite never collects `messages`")
    }

    private class FakeCommandsApi : CommandsApi {
        override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<CommandDto>> =
            throw NotImplementedError("not exercised: no test here loads the slash menu")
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
     * never reads or writes this — see [com.jarvis.app.ui.chat.ChatViewModelRebuiltHubTest] for
     * the suite that actually exercises it. */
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
            // Room's suspend DAO calls otherwise hop onto its own executor threads, invisible to
            // `StandardTestDispatcher` — `advanceUntilIdle()` only drains what its own scheduler
            // already knows about, so a `viewModelScope.launch` that fires a send and is never
            // itself awaited can return to the assertion before the DB call actually lands
            // (`ChatViewModelTest`'s own flaky "list is empty" failures). Running both executors
            // synchronously on the calling thread — the same thing `allowMainThreadQueries()`
            // already signals this test wants — folds every DB call into the coroutine
            // `advanceUntilIdle()` is already driving, instead of a real background thread it
            // cannot see.
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        cache = RoomMessageCache(
            db,
            cacheDir = { cacheRoot },
            // Unconfined, not the real Dispatchers.IO default: `confirmMessageDiscard` fires its
            // discard from a fire-and-forget `viewModelScope.launch`, never itself awaited here —
            // a real dispatcher hop inside it is invisible to `advanceUntilIdle()` below, the
            // exact class of problem the query/transaction executors above are already forced
            // synchronous to avoid.
            ioDispatcher = Dispatchers.Unconfined,
        )
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        workManager = WorkManager.getInstance(context)
        val session = FakeSessionRepository()
        val history = FakeHistoryApi()
        val eventStream = EventStream(cache, history, session, ChatEventHandler(cache))
        val commandsCache = CommandsCache(FakeCommandsApi())
        composerDraft = testComposerDraft(mainDispatcher, draftStore)
        vm = ChatViewModel(
            cache, history, session, Outbox(workManager), eventStream, commandsCache, FakeActionsApi(),
            healthApi = object : HealthApi { override suspend fun check(baseUrl: String) = ConnectResult.Unreachable },
            historyEpochStore = FakeHistoryEpochStore(),
            notifiedCursorStore = FakeNotifiedCursorStore(),
            composerDraft = composerDraft,
            photoEditRenderer = photoEditRenderer,
            videoEditor = videoEditor,
            // The fake engine and hand-driven clock are the same reasoning `VoiceRecorderTest`
            // gives its own `recorder()` helper — no real encoder, no real elapsed-time read, so
            // this suite stays a plain JVM/Robolectric test. An `UnconfinedTestDispatcher` sharing
            // `mainDispatcher`'s own scheduler, not the real `Dispatchers.Unconfined` — the
            // waveform poller launched on this dispatcher runs a `delay()` loop of its own, and a
            // real `Unconfined` would let that `delay` run in actual wall-clock time rather than
            // the virtual time every `advanceTimeBy`/`runCurrent` call here drives, leaving a real
            // background timer looping for any test that never reaches a terminal voice action.
            voiceRecorderFactory = { dir ->
                VoiceRecorder(cacheDir = dir, engineFactory = { fakeVoiceEngine }, elapsedRealtimeMs = { voiceClockMs })
            },
            voiceIoDispatcher = UnconfinedTestDispatcher(mainDispatcher.scheduler),
            linkPreviews = LinkPreviewSource { url -> previewFetches += url; LinkPreview(url, "t", "s", null, 0) },
            linkPreviewParseDispatcher = UnconfinedTestDispatcher(mainDispatcher.scheduler),
        )
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
        cacheRoot.deleteRecursively()
    }

    private suspend fun allRows() = db.messages().all()

    /** The live (non-cancelled) work for a send — same helper [OutboxTest] uses. */
    private fun liveWork(clientMsgId: String) =
        workManager.getWorkInfosForUniqueWork(Outbox.uniqueName(clientMsgId)).get()
            .filter { it.state != WorkInfo.State.CANCELLED }

    private fun pendingDocument(localId: String) = PendingAttachment(
        localId = localId,
        uri = "content://docs/$localId",
        mimeType = "application/pdf",
        kind = "file",
        displayName = "doc_$localId.pdf",
    )

    // ---------------------------------------------------------------- send

    @Test
    fun `blank text with nothing staged is a no-op — nothing queued, nothing enqueued`() = runTest {
        vm.draft.setTextAndPlaceCursorAtEnd("   ")

        vm.send()
        advanceUntilIdle()

        assertTrue(allRows().isEmpty())
    }

    @Test
    fun `a documents-only send with blank text still enqueues — a bare-attachment message is valid`() = runTest {
        vm.addStagedDocuments(listOf(PickedFile(pendingDocument("1"))))
        vm.draft.setTextAndPlaceCursorAtEnd("   ")

        vm.send()
        advanceUntilIdle()

        val row = allRows().single()
        assertEquals("", row.text)
        assertEquals(listOf("1"), row.pendingAttachments.map { it.localId })
        assertEquals(1, liveWork(row.clientMsgId!!).size)
    }

    @Test
    fun `sending clears the composer's own staged document chip row`() = runTest {
        vm.addStagedDocuments(listOf(PickedFile(pendingDocument("1"))))
        vm.draft.setTextAndPlaceCursorAtEnd("hello")

        vm.send()
        advanceUntilIdle()

        assertTrue(vm.stagedDocuments.value.isEmpty())
    }

    // ---------------------------------------------------------------- draft

    /**
     * Lets the ViewModel's collectors see the field. A `snapshotFlow` over a [androidx.compose.foundation.text.input.TextFieldState]
     * wakes on snapshot apply notifications, which nothing sends without a composition — so the
     * test sends them itself, before and after each round of the scheduler.
     */
    private fun TestScope.settle() {
        advanceUntilIdle()
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
    }

    private fun draftText() = vm.draft.text.toString()

    @Test
    fun `the restore fills the draft from disk`() = runTest {
        draftStore.value = "remind me about "

        settle()

        assertEquals("remind me about ", draftText())
    }

    @Test
    fun `nothing is saved before the restore completes, and a key typed meanwhile follows the restored text`() = runTest {
        draftStore.value = "remind me"
        val gate = CompletableDeferred<Unit>()
        draftStore.readGate = gate
        settle()

        vm.draft.setTextAndPlaceCursorAtEnd("typed")
        settle()
        assertEquals(emptyList<String>(), draftStore.saves)

        gate.complete(Unit)
        settle()

        assertEquals("remind me typed", draftText())
        assertEquals(listOf("remind me typed"), draftStore.saves)
    }

    @Test
    fun `a stage that runs before the restore completes still lends the restored text`() = runTest {
        draftStore.value = "look at this"
        val gate = CompletableDeferred<Unit>()
        draftStore.readGate = gate
        settle()

        val staging = launch { vm.applyComposerRequest(sharedPhotos("from a share", mediaPick("a"))) }
        settle()
        assertNull(vm.mediaPreview.value)

        gate.complete(Unit)
        settle()
        staging.join()

        assertTrue(vm.mediaPreview.value!!.draftLent)
        assertEquals("look at this from a share", captionText())
    }

    @Test
    fun `send clears the field and the saved copy at once`() = runTest {
        draftStore.value = "restored"
        settle()
        vm.draft.setTextAndPlaceCursorAtEnd("hello")
        settle()
        assertEquals("hello", draftStore.value)

        vm.send()
        advanceUntilIdle()

        assertEquals("", draftText())
        assertEquals("", draftStore.value)
        assertEquals("hello", allRows().single().text)
    }

    // ---------------------------------------------------------------- reply

    private suspend fun syncedJarvisMessage(id: Int = 41, text: String = "Dentist, 15:00"): CachedMessage {
        cache.adopt(Message(id = id, role = Role.ASSISTANT, createdAt = "2026-10-18T11:02:00Z", text = text))
        return allRows().single { it.serverId == id }
    }

    @Test
    fun `starting a reply shows its quote and saves it beside the draft`() = runTest {
        val original = syncedJarvisMessage()

        vm.startReply(original)
        settle()

        assertEquals(ReplyQuote(41, "assistant", "Dentist, 15:00"), vm.reply.value)
        assertEquals(vm.reply.value, draftStore.reply)
    }

    @Test
    fun `an unsent message cannot start a reply`() = runTest {
        vm.draft.setTextAndPlaceCursorAtEnd("hello")
        vm.send()
        advanceUntilIdle()

        vm.startReply(allRows().single())
        settle()

        assertNull(vm.reply.value)
        assertNull(draftStore.reply)
    }

    @Test
    fun `the x drops the reply from the screen and from disk at once`() = runTest {
        vm.startReply(syncedJarvisMessage())
        settle()

        vm.cancelReply()
        settle()

        assertNull(vm.reply.value)
        assertNull(draftStore.reply)
    }

    @Test
    fun `sending a reply carries the quote on the row and clears it everywhere`() = runTest {
        vm.startReply(syncedJarvisMessage())
        vm.draft.setTextAndPlaceCursorAtEnd("done, thanks")
        settle()

        vm.send()
        advanceUntilIdle()

        val sent = allRows().single { it.serverId == null }
        assertEquals("done, thanks", sent.text)
        assertEquals(41, sent.replyTo!!.id)
        assertNull(vm.reply.value)
        assertNull(draftStore.reply)
    }

    @Test
    fun `a send with nothing to send leaves a started reply alone`() = runTest {
        vm.startReply(syncedJarvisMessage())
        settle()

        vm.send()
        advanceUntilIdle()

        assertEquals(41, vm.reply.value!!.id)
        assertEquals(41, draftStore.reply!!.id)
    }

    @Test
    fun `a message sent after a reply is not itself a reply`() = runTest {
        vm.startReply(syncedJarvisMessage())
        vm.draft.setTextAndPlaceCursorAtEnd("first")
        settle()
        vm.send()
        advanceUntilIdle()

        vm.draft.setTextAndPlaceCursorAtEnd("second")
        settle()
        vm.send()
        advanceUntilIdle()

        val second = allRows().single { it.text == "second" }
        assertNull(second.replyTo)
    }

    @Test
    fun `the restore puts a saved reply back, silently`() = runTest {
        draftStore.reply = ReplyQuote(41, "assistant", "Dentist, 15:00")

        settle()

        assertEquals(41, vm.reply.value!!.id)
        assertEquals("", draftText())
    }

    @Test
    fun `a reply started and sent while the restore reads does not bring the saved one back`() = runTest {
        draftStore.reply = ReplyQuote(7, "user", "an older reply, never sent")
        val gate = CompletableDeferred<Unit>()
        draftStore.replyReadGate = gate
        settle()

        vm.startReply(syncedJarvisMessage())
        vm.draft.setTextAndPlaceCursorAtEnd("done, thanks")
        settle()
        vm.send()
        advanceUntilIdle()

        gate.complete(Unit)
        settle()

        assertNull(vm.reply.value)
        assertEquals(41, allRows().single { it.serverId == null }.replyTo!!.id)
    }

    @Test
    fun `a whitespace-only draft is cleared from the field and from disk, though nothing is sent`() = runTest {
        draftStore.value = "   "
        settle()
        assertEquals("   ", draftText())

        vm.send()
        advanceUntilIdle()

        assertEquals("", draftText())
        assertEquals("", draftStore.value)
        assertTrue(allRows().isEmpty())
    }

    @Test
    fun `the restored text stays untouched until the first edit that changes it`() = runTest {
        draftStore.value = "/rem"
        settle()
        assertTrue(vm.isUntouchedRestore("/rem"))

        vm.draft.setTextAndPlaceCursorAtEnd("/rem")
        settle()
        assertTrue(vm.isUntouchedRestore(draftText()))

        vm.draft.setTextAndPlaceCursorAtEnd("/remi")
        settle()
        vm.draft.setTextAndPlaceCursorAtEnd("/rem")
        settle()

        assertFalse(vm.isUntouchedRestore("/rem"))
    }

    @Test
    fun `a restored draft previews its link`() = runTest {
        draftStore.value = "see https://a.example.com"
        settle()
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(listOf("https://a.example.com"), previewFetches)
        assertTrue(vm.linkPreview.value is ComposerPreview.Ready)
    }

    @Test
    fun `a dismissed link gets a preview again after the draft is sent`() = runTest {
        settle()
        vm.draft.setTextAndPlaceCursorAtEnd("https://a.example.com")
        settle()
        advanceTimeBy(1_000)
        runCurrent()
        vm.dismissLinkPreview("https://a.example.com")
        runCurrent()
        assertEquals(ComposerPreview.Hidden, vm.linkPreview.value)

        vm.send()
        settle()
        vm.draft.setTextAndPlaceCursorAtEnd("again https://a.example.com")
        settle()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(vm.linkPreview.value is ComposerPreview.Ready)
    }

    /** The save collector's first emission is the restored text itself. Writing it back would be a
     * save nobody asked for, and once a sign-out has cleared the disk it would put the words back. A
     * caret-only change cannot reach the collector at all — it observes the text alone — so this is
     * the one emission the `text == written` guard exists for. */
    @Test
    fun `the restored text is never saved back, so a clear stays cleared`() = runTest {
        draftStore.value = "restored"
        settle()

        composerDraft.clear()
        settle()
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(emptyList<String>(), draftStore.saves)
        assertEquals("", draftStore.value)
    }

    @Test
    fun `accepting a slash command writes it into the draft with the argument space`() = runTest {
        vm.acceptSlashCommand("remind")

        assertEquals("/remind ", draftText())
    }

    // ---------------------------------------------------------------- the draft lent to a preview

    private suspend fun TestScope.openPreviewLentDraft(draftWords: String) {
        vm.draft.setTextAndPlaceCursorAtEnd(draftWords)
        settle()
        vm.stage(sharedPhotos("", mediaPick("a")))
        settle()
    }

    @Test
    fun `a send clears a lent draft, in the field and, at once, on disk`() = runTest {
        openPreviewLentDraft("look at this")
        assertEquals("look at this", draftStore.value)
        val saves = draftStore.saves.size
        val clears = draftStore.clears

        vm.sendMediaPreview()
        // No time passes and no snapshot notifications are sent: the batched save cannot have run,
        // so the saved copy is gone only because the send itself cleared it.
        runCurrent()

        assertEquals("", draftText())
        assertEquals("", draftStore.value)
        assertEquals(saves, draftStore.saves.size)
        assertEquals(clears + 1, draftStore.clears)
        settle()
        assertEquals("look at this", allRows().single().text)
    }

    @Test
    fun `a second send after the preview has closed sends nothing more and leaves the draft`() = runTest {
        openPreviewLentDraft("look at this")
        vm.sendMediaPreview()
        settle()
        vm.draft.setTextAndPlaceCursorAtEnd("typed since")
        settle()

        vm.sendMediaPreview()
        settle()

        assertEquals(1, allRows().size)
        assertEquals("typed since", draftText())
    }

    @Test
    fun `a discard returns the caption as the user left it, edits included`() = runTest {
        openPreviewLentDraft("look at this")
        vm.captionField.value!!.setTextAndPlaceCursorAtEnd("look at this sunset")

        vm.closeMediaPreview()
        settle()

        assertEquals("look at this sunset", draftText())
        assertEquals("look at this sunset", draftStore.value)
        assertTrue(allRows().isEmpty())
    }

    @Test
    fun `removing the last photo is a discard`() = runTest {
        openPreviewLentDraft("look at this")
        vm.captionField.value!!.setTextAndPlaceCursorAtEnd("look at this sunset")

        vm.removeCurrentMediaPreviewPick()
        settle()

        assertNull(vm.mediaPreview.value)
        assertEquals("look at this sunset", draftText())
    }

    @Test
    fun `removing one of several photos leaves the draft and the preview alone`() = runTest {
        openPreviewLentDraft("look at this")
        vm.stage(sharedPhotos("", mediaPick("b")))

        vm.removeCurrentMediaPreviewPick()
        settle()

        assertEquals(1, vm.mediaPreview.value!!.picks.size)
        assertEquals("look at this", draftText())
    }

    @Test
    fun `a preview that borrowed nothing leaves the draft alone on a send`() = runTest {
        vm.stage(sharedPhotos("", mediaPick("a")))
        vm.draft.setTextAndPlaceCursorAtEnd("typed meanwhile")
        settle()
        vm.captionField.value!!.setTextAndPlaceCursorAtEnd("a caption")

        vm.sendMediaPreview()
        settle()

        assertEquals("typed meanwhile", draftText())
        assertEquals("typed meanwhile", draftStore.value)
    }

    @Test
    fun `a preview that borrowed nothing leaves the draft alone on a discard`() = runTest {
        vm.stage(sharedPhotos("", mediaPick("a")))
        vm.draft.setTextAndPlaceCursorAtEnd("typed meanwhile")
        settle()
        vm.captionField.value!!.setTextAndPlaceCursorAtEnd("a caption")

        vm.closeMediaPreview()
        settle()

        assertEquals("typed meanwhile", draftText())
    }

    // ---------------------------------------------------------------- sendVoiceNote

    private fun pendingVoiceNote(localId: String, durationMs: Int = 4_000) = PendingAttachment(
        localId = localId,
        uri = "file:///cache/voice_notes/$localId.ogg",
        mimeType = "audio/ogg",
        kind = "audio",
        durationMs = durationMs,
    )

    @Test
    fun `sendVoiceNote enqueues a bare-attachment message with no text`() = runTest {
        vm.sendVoiceNote(pendingVoiceNote("v1"))
        advanceUntilIdle()

        val row = allRows().single()
        assertEquals("", row.text)
        assertEquals(listOf("v1"), row.pendingAttachments.map { it.localId })
        assertEquals(1, liveWork(row.clientMsgId!!).size)
    }

    @Test
    fun `sendVoiceNote never touches the composer's own staged document chip row`() = runTest {
        vm.addStagedDocuments(listOf(PickedFile(pendingDocument("staged-doc"))))

        vm.sendVoiceNote(pendingVoiceNote("v1"))
        advanceUntilIdle()

        // The voice note landed as its own row; the staged document is untouched, both in the
        // chip row and off the voice note's own row.
        assertEquals(listOf(pendingDocument("staged-doc")), vm.stagedDocuments.value.map { it.attachment })
        val row = allRows().single()
        assertEquals(listOf("v1"), row.pendingAttachments.map { it.localId })
    }

    // ---------------------------------------------------------------- sendMediaPreview / mutual exclusion

    @Test
    fun `sendMediaPreview never touches documents staged in the composer's own chip row`() = runTest {
        val stagedDoc = PickedFile(pendingDocument("staged-doc"))
        vm.addStagedDocuments(listOf(stagedDoc))

        val mediaPick = PendingAttachment(
            localId = "media-1",
            uri = "content://media/1",
            mimeType = "image/jpeg",
            kind = "image",
            width = 100,
            height = 100,
        )
        vm.stage(sharedPhotos("", mediaPick))
        vm.sendMediaPreview()
        advanceUntilIdle()

        // The media send landed as its own row, with only the media pick — the staged document
        // never joined it (the two paths cannot collide "by construction", not by a check).
        val row = allRows().single()
        assertEquals(listOf("media-1"), row.pendingAttachments.map { it.localId })

        // And the document is still exactly where it was staged, untouched by the media send.
        assertEquals(listOf(stagedDoc), vm.stagedDocuments.value)
    }

    // -------------------------------------------- the caption has one owner (design/chat.md)

    // ---------------------------------------------------------------- photo editor

    private suspend fun TestScope.openPreviewOn(vararg picks: PendingAttachment) {
        vm.stage(sharedPhotos("", *picks))
        settle()
    }

    private fun TestScope.editCurrent(clockwise: Boolean = true) {
        vm.openPhotoEditor()
        vm.rotatePhotoEdit(clockwise)
        vm.finishPhotoEdit()
        settle()
    }

    @Test
    fun `Done renders the original and swaps the result into the same slot`() = runTest {
        openPreviewOn(mediaPick("a"), mediaPick("b"))
        editCurrent()

        val state = vm.mediaPreview.value!!
        assertNull(state.editor)
        assertEquals(listOf("a", "b"), state.picks.map { it.localId })
        assertEquals(mediaPick("a"), photoEditRenderer.rendered.single().first)
        assertEquals(ImageEdit(quarterTurns = 1), photoEditRenderer.rendered.single().second)
        assertTrue(state.picks[0].uri.startsWith("file:///cache/edited_images/"))
    }

    @Test
    fun `a second edit renders from the original, never from the first edit's output`() = runTest {
        openPreviewOn(mediaPick("a"))
        editCurrent()
        val firstCopy = vm.mediaPreview.value!!.picks.single()

        editCurrent()

        assertEquals(mediaPick("a"), photoEditRenderer.rendered[1].first)
        assertEquals(ImageEdit(quarterTurns = 2), photoEditRenderer.rendered[1].second)
        assertEquals(listOf(firstCopy), photoEditRenderer.discarded)
    }

    @Test
    fun `turning back to upright restores the original and deletes the edited copy`() = runTest {
        openPreviewOn(mediaPick("a"))
        editCurrent()
        val copy = vm.mediaPreview.value!!.picks.single()

        editCurrent(clockwise = false)

        assertEquals(mediaPick("a"), vm.mediaPreview.value!!.picks.single())
        assertEquals("the identity renders nothing", 1, photoEditRenderer.rendered.size)
        assertEquals(listOf(copy), photoEditRenderer.discarded)
    }

    @Test
    fun `a failed render keeps the editor open and leaves the pick alone`() = runTest {
        openPreviewOn(mediaPick("a"))
        photoEditRenderer.failNext = true
        editCurrent()

        val state = vm.mediaPreview.value!!
        assertTrue(state.editor!!.saveFailed)
        assertEquals(mediaPick("a"), state.picks.single())
    }

    @Test
    fun `Cancel with changes asks, and Discard leaves the pick as it was`() = runTest {
        openPreviewOn(mediaPick("a"))
        vm.openPhotoEditor()
        vm.rotatePhotoEdit(clockwise = true)
        vm.cancelPhotoEdit()
        settle()
        assertTrue(vm.mediaPreview.value!!.editor!!.discardPending)

        vm.discardPhotoEdit()
        settle()

        assertNull(vm.mediaPreview.value!!.editor)
        assertEquals(mediaPick("a"), vm.mediaPreview.value!!.picks.single())
        assertTrue(photoEditRenderer.rendered.isEmpty())
    }

    @Test
    fun `Keep editing returns to the editor with the changes intact`() = runTest {
        openPreviewOn(mediaPick("a"))
        vm.openPhotoEditor()
        vm.rotatePhotoEdit(clockwise = true)
        vm.cancelPhotoEdit()
        vm.keepPhotoEdit()
        settle()

        val editor = vm.mediaPreview.value!!.editor!!
        assertFalse(editor.discardPending)
        assertEquals(ImageEdit(quarterTurns = 1), editor.work)
    }

    @Test
    fun `a drawn stroke is what Done renders`() = runTest {
        openPreviewOn(mediaPick("a"))
        vm.openPhotoEditor()
        val line = PenStroke(color = PEN_COLORS[1], width = PenSize.Large.fraction, points = listOf(0.1f, 0.1f, 0.9f, 0.9f))
        vm.addPhotoEditStroke(line)
        vm.finishPhotoEdit()
        settle()

        assertEquals(listOf(line), photoEditRenderer.rendered.single().second.strokes)
        assertEquals(listOf(line), vm.mediaPreview.value!!.edits["a"]!!.strokes)
    }

    @Test
    fun `Revert then Done restores the original and deletes the edited copy`() = runTest {
        openPreviewOn(mediaPick("a"))
        editCurrent()
        val copy = vm.mediaPreview.value!!.picks.single()

        vm.openPhotoEditor()
        vm.revertPhotoEdit()
        vm.finishPhotoEdit()
        settle()

        assertEquals(mediaPick("a"), vm.mediaPreview.value!!.picks.single())
        assertTrue(vm.mediaPreview.value!!.edits.isEmpty())
        assertEquals(listOf(copy), photoEditRenderer.discarded)
    }

    @Test
    fun `discarding the preview deletes its edited copies`() = runTest {
        openPreviewOn(mediaPick("a"), mediaPick("b"))
        editCurrent()
        val copy = vm.mediaPreview.value!!.picks[0]

        vm.closeMediaPreview()
        settle()

        assertEquals(listOf(copy), photoEditRenderer.discarded)
    }

    @Test
    fun `removing an edited photo deletes its copy, and removing an unedited one deletes nothing`() = runTest {
        openPreviewOn(mediaPick("a"), mediaPick("b"))
        editCurrent()
        val copy = vm.mediaPreview.value!!.picks[0]

        vm.setMediaPreviewIndex(1)
        vm.removeCurrentMediaPreviewPick()
        settle()
        assertTrue(photoEditRenderer.discarded.isEmpty())

        vm.removeCurrentMediaPreviewPick()
        settle()
        assertEquals(listOf(copy), photoEditRenderer.discarded)
    }

    @Test
    fun `sending an edited photo sends the edited bytes, keeps them, and lets the original go`() = runTest {
        openPreviewOn(mediaPick("a"), mediaPick("b"))
        editCurrent()
        val copy = vm.mediaPreview.value!!.picks[0]

        vm.sendMediaPreview()
        settle()

        assertEquals(listOf(copy.uri, "content://media/b"), allRows().single().pendingAttachments.map { it.uri })
        assertFalse("a sent copy is what the queued bubble draws", copy in photoEditRenderer.discarded)
        assertEquals(
            "only the edited pick's original is handed over; the renderer refuses one it does not own",
            listOf(mediaPick("a")),
            photoEditRenderer.discarded,
        )
    }

    @Test
    fun `a pick removed while its render runs has the new copy deleted, not swapped in`() = runTest {
        openPreviewOn(mediaPick("a"), mediaPick("b"))
        val gate = CompletableDeferred<Unit>()
        photoEditRenderer.renderGate = gate
        vm.openPhotoEditor()
        vm.rotatePhotoEdit(clockwise = true)
        vm.finishPhotoEdit()
        settle()
        // Only reachable by a path that bypasses the open editor; the guard is what keeps a
        // late render from writing into a preview that no longer has its pick.
        vm.closeMediaPreview()
        gate.complete(Unit)
        settle()

        assertNull(vm.mediaPreview.value)
        assertEquals(1, photoEditRenderer.discarded.size)
        assertTrue(photoEditRenderer.discarded.single().uri.startsWith("file:///cache/edited_images/"))
    }

    // ---------------------------------------------------------------- video trim

    private fun videoPick(localId: String, megabytes: Long, seconds: Int) = PendingAttachment(
        localId = localId,
        uri = "content://media/$localId",
        mimeType = "video/mp4",
        kind = "file",
        sizeBytes = megabytes * 1024 * 1024,
        durationMs = seconds * 1000,
    )

    @Test
    fun `a video over the cap opens the trim editor on itself, once`() = runTest {
        openPreviewOn(mediaPick("a"), videoPick("v", megabytes = 148, seconds = 192))

        val state = vm.mediaPreview.value!!
        assertEquals(1, state.currentIndex)
        assertEquals("v", state.trimEditor!!.localId)
        assertEquals(TrimRange(0, 61_621), state.trimEditor!!.work)

        vm.cancelTrim()
        vm.stage(sharedPhotos("", mediaPick("b")))
        settle()
        assertNull("backing out is not asked again", vm.mediaPreview.value!!.trimEditor)
    }

    @Test
    fun `a video under the cap does not open the editor by itself`() = runTest {
        openPreviewOn(videoPick("v", megabytes = 18, seconds = 24))
        assertNull(vm.mediaPreview.value!!.trimEditor)
    }

    @Test
    fun `Done cuts the original to the range and swaps the cut in`() = runTest {
        openPreviewOn(videoPick("v", megabytes = 148, seconds = 192))
        vm.setTrimRange(TrimRange(10_000, 60_000))
        vm.finishTrim()
        settle()

        val state = vm.mediaPreview.value!!
        assertNull(state.trimEditor)
        assertEquals(videoPick("v", 148, 192) to TrimRange(10_000, 60_000), videoEditor.trimmed.single())
        assertTrue(state.picks.single().uri.startsWith("file:///cache/trimmed_videos/"))
        assertEquals(TrimRange(10_000, 60_000), state.trims["v"])
    }

    @Test
    fun `a second trim cuts the original again and deletes the first cut`() = runTest {
        openPreviewOn(videoPick("v", megabytes = 148, seconds = 192))
        vm.finishTrim()
        settle()
        val firstCut = vm.mediaPreview.value!!.picks.single()

        vm.openTrimEditor()
        settle()
        vm.setTrimRange(TrimRange(30_000, 60_000))
        vm.finishTrim()
        settle()

        assertEquals(videoPick("v", 148, 192), videoEditor.trimmed[1].first)
        assertEquals(listOf(firstCut), photoEditRenderer.discarded)
    }

    @Test
    fun `keeping the whole of a short video cuts nothing`() = runTest {
        openPreviewOn(videoPick("v", megabytes = 18, seconds = 24))
        vm.openTrimEditor()
        settle()
        vm.finishTrim()
        settle()

        assertTrue(videoEditor.trimmed.isEmpty())
        assertEquals(videoPick("v", 18, 24), vm.mediaPreview.value!!.picks.single())
    }

    @Test
    fun `removing a trimmed video deletes its cut`() = runTest {
        openPreviewOn(mediaPick("a"), videoPick("v", megabytes = 148, seconds = 192))
        vm.finishTrim()
        settle()
        val cut = vm.mediaPreview.value!!.picks[1]

        vm.setMediaPreviewIndex(1)
        vm.removeCurrentMediaPreviewPick()
        settle()

        assertEquals(listOf(cut), photoEditRenderer.discarded)
    }

    @Test
    fun `a failed cut keeps the trim editor open and the video as it was`() = runTest {
        openPreviewOn(videoPick("v", megabytes = 148, seconds = 192))
        videoEditor.failNext = true
        vm.finishTrim()
        settle()

        val state = vm.mediaPreview.value!!
        assertTrue(state.trimEditor!!.saveFailed)
        assertEquals(videoPick("v", 148, 192), state.picks.single())
    }

    @Test
    fun `a running cut shows its progress, and Cancel stops it without closing the editor`() = runTest {
        openPreviewOn(videoPick("v", megabytes = 148, seconds = 192))
        videoEditor.hold = CompletableDeferred()
        vm.finishTrim()
        settle()
        assertEquals(0.5f, vm.mediaPreview.value!!.trimEditor!!.progress)

        vm.cancelTrim()
        settle()

        val session = vm.mediaPreview.value!!.trimEditor!!
        assertFalse(session.saving)
        assertNull(session.progress)
        assertEquals(videoPick("v", 148, 192), vm.mediaPreview.value!!.picks.single())
    }

    private fun mediaPick(localId: String) = PendingAttachment(
        localId = localId,
        uri = "content://media/$localId",
        mimeType = "image/jpeg",
        kind = "image",
        width = 100,
        height = 100,
    )

    /** A share of photos-plus-prose, the only producer that hands the composer words it did not
     * type. The picker and the camera reach the same landing carrying nothing. */
    private fun sharedPhotos(text: String, vararg picks: PendingAttachment) = ComposerRequest(
        text = text,
        attachments = picks.toList(),
        landing = ComposerLanding.Preview,
    )

    private fun captionText() = vm.captionField.value?.text?.toString()

    private fun wordsOnly(text: String) = ComposerRequest(text = text)

    @Test
    fun `with no preview open the words go to the draft`() = runTest {
        vm.applyComposerRequest(wordsOnly("look at this"))

        assertEquals("look at this", draftText())
        assertNull(vm.captionField.value)
    }

    @Test
    fun `words with no preview append to a draft already being typed`() = runTest {
        vm.draft.setTextAndPlaceCursorAtEnd("remind me")

        vm.applyComposerRequest(wordsOnly("about the plants"))

        assertEquals("remind me about the plants", draftText())
    }

    @Test
    fun `a share arriving before the restore completes lands after the restored text`() = runTest {
        draftStore.value = "remind me"
        val gate = CompletableDeferred<Unit>()
        draftStore.readGate = gate
        settle()

        val applying = launch { vm.applyComposerRequest(wordsOnly("about the plants")) }
        settle()
        assertEquals("", draftText())

        gate.complete(Unit)
        settle()
        applying.join()

        assertEquals("remind me about the plants", draftText())
    }

    @Test
    fun `a share opening a preview writes its words into the caption field itself`() = runTest {
        vm.applyComposerRequest(sharedPhotos("look at this", mediaPick("a")))

        assertEquals("look at this", captionText())
        assertEquals("", draftText())
    }

    @Test
    fun `a share landing on an ALREADY-OPEN preview reaches the caption, not nowhere`() = runTest {
        // The regression this rule exists for: the words used to be written to a copy the field
        // never re-read, so they were neither shown nor drafted — and were then sent unseen.
        vm.applyComposerRequest(sharedPhotos("", mediaPick("a")))

        vm.applyComposerRequest(sharedPhotos("and this one", mediaPick("b")))

        assertEquals("and this one", captionText())
        assertEquals("", draftText())
        assertEquals(listOf("a", "b"), vm.mediaPreview.value?.picks?.map { it.localId })
    }

    @Test
    fun `a share appends to a caption already being typed rather than overwriting it`() = runTest {
        vm.stage(sharedPhotos("", mediaPick("a")))
        vm.captionField.value!!.setTextAndPlaceCursorAtEnd("my own words")

        vm.applyComposerRequest(wordsOnly("from a share"))
        assertEquals("", draftText())
        assertEquals("my own words from a share", captionText())
    }

    @Test
    fun `the send carries the caption the user is looking at, trimmed`() = runTest {
        vm.stage(sharedPhotos("", mediaPick("a")))
        vm.captionField.value!!.setTextAndPlaceCursorAtEnd("  what the photo is  ")

        vm.sendMediaPreview()
        advanceUntilIdle()

        assertEquals("what the photo is", allRows().single().text)
    }

    @Test
    fun `closing the preview takes the caption with it, so the next opens blank`() = runTest {
        vm.stage(sharedPhotos("", mediaPick("a")))
        vm.captionField.value!!.setTextAndPlaceCursorAtEnd("words for the first bundle")

        vm.closeMediaPreview()
        assertNull(vm.captionField.value)

        vm.stage(sharedPhotos("", mediaPick("b")))
        assertEquals("", captionText())
    }

    @Test
    fun `emptying the bundle drops the caption too — that exit skips the discard confirm`() = runTest {
        vm.stage(sharedPhotos("", mediaPick("a")))
        vm.captionField.value!!.setTextAndPlaceCursorAtEnd("words")

        vm.removeCurrentMediaPreviewPick()

        assertNull(vm.mediaPreview.value)
        assertNull(vm.captionField.value)
    }

    @Test
    fun `opening a preview lends it the draft as its caption`() = runTest {
        vm.draft.setTextAndPlaceCursorAtEnd("look at this")
        vm.stage(sharedPhotos("", mediaPick("a")))

        assertEquals("look at this", captionText())
        assertTrue(vm.mediaPreview.value!!.draftLent)
    }

    @Test
    fun `a lent draft does not earn the opening keyboard — the user typed those words`() = runTest {
        vm.draft.setTextAndPlaceCursorAtEnd("look at this")
        vm.stage(sharedPhotos("", mediaPick("a")))

        assertFalse(vm.mediaPreview.value!!.captionFocusPending)
    }

    @Test
    fun `adding photos to an open preview does not lend the draft again`() = runTest {
        vm.draft.setTextAndPlaceCursorAtEnd("look at this")
        vm.stage(sharedPhotos("", mediaPick("a")))
        vm.captionField.value!!.setTextAndPlaceCursorAtEnd("look at this sunset")

        vm.stage(sharedPhotos("", mediaPick("b")))

        assertEquals("look at this sunset", captionText())
    }

    @Test
    fun `a blank draft is not lent`() = runTest {
        vm.draft.setTextAndPlaceCursorAtEnd("   ")
        vm.stage(sharedPhotos("", mediaPick("a")))

        assertEquals("", captionText())
        assertFalse(vm.mediaPreview.value!!.draftLent)
    }

    @Test
    fun `a share over a draft reads as the draft, then the share`() = runTest {
        vm.draft.setTextAndPlaceCursorAtEnd("look at this")
        vm.applyComposerRequest(sharedPhotos("from a share", mediaPick("a")))

        assertEquals("look at this from a share", captionText())
    }

    @Test
    fun `a share of nothing but whitespace does not earn the opening keyboard`() = runTest {
        vm.stage(sharedPhotos("   ", mediaPick("a")))

        assertFalse(vm.mediaPreview.value!!.captionFocusPending)
    }

    @Test
    fun `adding to an open preview never re-raises a keyboard already dismissed`() = runTest {
        vm.stage(sharedPhotos("look at this", mediaPick("a")))
        vm.onCaptionFocused()

        vm.stage(sharedPhotos("and this", mediaPick("b")))

        assertFalse(vm.mediaPreview.value!!.captionFocusPending)
    }

    // ---------------------------------------------------------------- pins

    @Test
    fun `undoing an unpin restores the identical pin, a lapsed expiry included`() = runTest {
        val rows = listOf(
            Pin(serverId = 5, expiresAt = 1_700_000_000_000L),
            Pin(serverId = 6, expiresAt = null),
            // Long past: restoring it must not special-case it.
            Pin(serverId = 7, expiresAt = 1L),
        )
        rows.forEach { cache.pin(it.serverId, it.expiresAt) }

        rows.forEach { vm.unpinMessage(it.serverId) }
        advanceUntilIdle()
        assertTrue(cache.pinsFlow().first().isEmpty())

        rows.forEach { vm.restorePin(it) }
        advanceUntilIdle()
        assertEquals(rows.sortedByDescending { it.serverId }, cache.pinsFlow().first())
    }

    // ---------------------------------------------------------------- discard

    private suspend fun stageFailedRow(clientMsgId: String, text: String): Long {
        val row = cache.stageOutgoing(clientMsgId, text)
        cache.markFailed(clientMsgId)
        return row.localId
    }

    @Test
    fun `requesting a discard raises the confirm target, nothing deleted yet`() = runTest {
        val localId = stageFailedRow("req-1", "never made it")

        vm.requestMessageDiscard(localId)

        assertEquals(localId, vm.discardTarget.value)
        assertEquals(1, allRows().size)
    }

    @Test
    fun `cancelling a discard drops the confirm and deletes nothing`() = runTest {
        val localId = stageFailedRow("req-1", "never made it")
        vm.requestMessageDiscard(localId)

        vm.cancelMessageDiscard()

        assertEquals(null, vm.discardTarget.value)
        assertEquals(1, allRows().size)
    }

    @Test
    fun `confirming a discard removes the row and clears the confirm target`() = runTest {
        val localId = stageFailedRow("req-1", "never made it")
        vm.requestMessageDiscard(localId)

        vm.confirmMessageDiscard()
        advanceUntilIdle()

        assertEquals(null, vm.discardTarget.value)
        assertTrue(allRows().isEmpty())
    }

    @Test
    fun `confirming with no pending target is a no-op`() = runTest {
        stageFailedRow("req-1", "never made it")

        vm.confirmMessageDiscard()
        advanceUntilIdle()

        // Nothing was ever requested, so nothing is removed.
        assertEquals(1, allRows().size)
    }

    @Test
    fun `discard never reaches a message that is still queued`() = runTest {
        val row = cache.stageOutgoing("req-1", "still trying")

        // The row is QUEUED, not FAILED — requesting/confirming a discard against it must not
        // delete it, mirroring the guard MessageCache.discard itself enforces.
        vm.requestMessageDiscard(row.localId)
        vm.confirmMessageDiscard()
        advanceUntilIdle()

        assertEquals(1, allRows().size)
    }

    @Test
    fun `confirming a discard releases an already-uploaded attachment's cached bytes`() = runTest {
        // The row-level guard is MessageCacheTest's job in detail; this is the one place that
        // proves the ViewModel's own confirm path actually reaches it, not just the row delete.
        val part = PendingAttachment(
            localId = "p1",
            uri = "content://docs/1",
            mimeType = "application/pdf",
            kind = "file",
            uploadedId = "att_1",
        )
        val row = cache.stageOutgoing("req-1", "", listOf(part))
        cache.markFailed("req-1")
        val folder = attachmentCacheFolder(cacheRoot, "att_1").apply { mkdirs() }
        File(folder, "invoice.pdf").writeText("bytes")

        vm.requestMessageDiscard(row.localId)
        vm.confirmMessageDiscard()
        advanceUntilIdle()

        assertFalse(folder.exists())
    }

    // ---------------------------------------------------------------- voice orchestration

    private val voiceCacheDir: () -> File = { cacheRoot }

    /** Starts a take and runs it up to the tick loop's first `delay()` — the recorder has
     * reached `Recording` by the time this returns, but no virtual or hand-driven time has
     * passed yet. */
    private fun TestScope.beginVoiceTake() {
        vm.startVoiceTake(voiceCacheDir)
        runCurrent()
    }

    @Test
    fun `start, release, send — a stopped take past the keep floor is sent`() = runTest {
        beginVoiceTake()
        voiceClockMs = 2_000L

        vm.releaseVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        val row = allRows().single()
        assertEquals("", row.text)
        assertEquals(1, row.pendingAttachments.size)
        assertEquals("audio", row.pendingAttachments.single().kind)
    }

    @Test
    fun `a release under the keep floor discards silently — nothing sent`() = runTest {
        beginVoiceTake()
        voiceClockMs = 500L

        vm.releaseVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        assertTrue(allRows().isEmpty())
    }

    @Test
    fun `cancelVoiceTake discards the take regardless of duration — nothing sent`() = runTest {
        beginVoiceTake()
        voiceClockMs = 4_000L

        vm.cancelVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        assertTrue(allRows().isEmpty())
        assertFalse(fakeVoiceEngine.lastFile!!.exists())
    }

    @Test
    fun `lockVoiceTake leaves the recorder running — the elapsed clock keeps advancing`() = runTest {
        beginVoiceTake()

        vm.lockVoiceTake()
        assertTrue(vm.voiceLocked.value)

        // Advance the clock the recorder itself reads, then move the scheduler far enough for
        // the tick loop's own `delay()` to wake and re-read it — the same clock start-up
        // already left the loop suspended on.
        voiceClockMs = 3_000L
        advanceTimeBy(250L)
        runCurrent()

        assertEquals(3_000L, vm.voiceElapsedMs.value)

        // The tick loop is still running (that is the point of this test) — left alive past the
        // test body, its own `while(true)` would keep scheduling itself against a hand-driven
        // clock that never reaches the cap, and `runTest`'s own end-of-test drain would spin
        // forever. Ending the take here is cleanup, not part of what this test asserts.
        vm.discardLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()
    }

    @Test
    fun `pauseVoiceTake pauses the recorder — voicePaused reflects it`() = runTest {
        beginVoiceTake()

        // `runCurrent()`, not `advanceUntilIdle()`: the tick loop is still running (pausing
        // never cancels it), so a full drain here would spin the same way the test above avoids.
        vm.pauseVoiceTake(voiceCacheDir)
        runCurrent()

        assertTrue(vm.voicePaused.value)

        vm.cancelVoiceTake(voiceCacheDir)
        advanceUntilIdle()
    }

    @Test
    fun `resumeVoiceTake resumes the recorder — voicePaused reflects it`() = runTest {
        beginVoiceTake()
        vm.pauseVoiceTake(voiceCacheDir)
        runCurrent()

        vm.resumeVoiceTake(voiceCacheDir)
        runCurrent()

        assertFalse(vm.voicePaused.value)

        vm.cancelVoiceTake(voiceCacheDir)
        advanceUntilIdle()
    }

    @Test
    fun `the elapsed clock freezes while paused and resumes climbing after resume`() = runTest {
        beginVoiceTake()
        voiceClockMs = 2_000L
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(2_000L, vm.voiceElapsedMs.value)

        vm.pauseVoiceTake(voiceCacheDir)
        runCurrent()

        // The clock the recorder reads moves 8s while paused; the tick loop keeps ticking against
        // it regardless (pausing never cancels the loop) — the frozen value is `elapsedMs()`'s own
        // doing, not a branch in the loop that skips ticking.
        voiceClockMs = 10_000L
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(2_000L, vm.voiceElapsedMs.value)

        vm.resumeVoiceTake(voiceCacheDir)
        runCurrent()

        voiceClockMs = 11_000L
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(3_000L, vm.voiceElapsedMs.value)

        vm.cancelVoiceTake(voiceCacheDir)
        advanceUntilIdle()
    }

    @Test
    fun `lock then discard — nothing sent`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        voiceClockMs = 5_000L

        vm.discardLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        assertFalse(vm.voiceLocked.value)
        assertTrue(allRows().isEmpty())
    }

    @Test
    fun `lock then send — the locked take is sent`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        voiceClockMs = 6_000L

        vm.sendLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        assertFalse(vm.voiceLocked.value)
        val row = allRows().single()
        assertEquals(listOf("audio"), row.pendingAttachments.map { it.kind })
    }

    @Test
    fun `the elapsed clock tracks the injected capture clock, not virtual scheduler time`() = runTest {
        beginVoiceTake()

        // The scheduler's own virtual clock moves; the injected capture clock does not — the
        // tick loop must not confuse the two.
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(0L, vm.voiceElapsedMs.value)

        voiceClockMs = 1_200L
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(1_200L, vm.voiceElapsedMs.value)

        // Same cleanup reasoning as the lock test above — the tick loop is still running.
        vm.cancelVoiceTake(voiceCacheDir)
        advanceUntilIdle()
    }

    @Test
    fun `onCleared releases a still-recording take — nothing sent, the engine is torn down`() = runTest {
        val store = ViewModelStore()
        store.put("chat", vm)
        beginVoiceTake()
        voiceClockMs = 2_000L

        store.clear()
        advanceUntilIdle()

        assertTrue(allRows().isEmpty())
        assertTrue(fakeVoiceEngine.released)
        assertFalse(fakeVoiceEngine.lastFile!!.exists())
    }

    @Test
    fun `one stopped take produces exactly one send, even if release fires twice`() = runTest {
        beginVoiceTake()
        voiceClockMs = 2_000L

        // Two release calls for the one gesture — a duplicate dispatch of the same up event, or
        // a recomposition re-invoking a stale lambda, is the shape this is standing in for.
        vm.releaseVoiceTake(voiceCacheDir)
        vm.releaseVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        assertEquals(1, allRows().size)
    }

    @Test
    fun `a stale release landing after a locked send still produces exactly one send`() = runTest {
        // `ChatScreen` reads `voiceLocked` via `collectAsState()`, which can lag a ViewModel-side
        // write by a frame — a release the composable dispatched before it caught up can still
        // reach `releaseVoiceTake` after `sendLockedVoiceTake` already finalized the same take.
        beginVoiceTake()
        vm.lockVoiceTake()
        voiceClockMs = 6_000L

        vm.sendLockedVoiceTake(voiceCacheDir)
        vm.releaseVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        assertEquals(1, allRows().size)
    }

    @Test
    fun `a release arriving after a lock does not stop or send the take`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        // Past the keep floor already, so a regression here sends for real rather than being
        // masked by the keep-floor discard `VoiceRecorder.stop` would otherwise apply at 0ms.
        voiceClockMs = 2_000L

        // `runCurrent()`, not `advanceUntilIdle()`: a guarded release returns without touching
        // the tick loop, which is still running past this point on a clock that never reaches
        // the cap — draining fully here would spin forever. `runCurrent()` still runs anything
        // actually queued, which is exactly a wrongful send if the guard were missing.
        vm.releaseVoiceTake(voiceCacheDir)
        runCurrent()
        assertTrue(allRows().isEmpty())

        // Untouched, not merely undelivered — provable by resolving it afterward exactly like
        // any other locked take, rather than finding it already gone.
        voiceClockMs = 4_000L
        vm.sendLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()
        val row = allRows().single()
        assertEquals(listOf("audio"), row.pendingAttachments.map { it.kind })
    }

    @Test
    fun `a stale discard after a locked send does not delete the staged take's file`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        voiceClockMs = 3_000L

        vm.sendLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        val sentFile = fakeVoiceEngine.lastFile!!
        assertTrue(sentFile.exists())
        val sentRow = allRows().single()

        // A discard dispatched from a composable that had not yet observed the send.
        vm.discardLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        assertTrue(sentFile.exists())
        assertEquals(listOf(sentRow.localId), allRows().map { it.localId })
    }

    @Test
    fun `a stale send after a discard remains a no-op`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        voiceClockMs = 3_000L

        vm.discardLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()
        assertTrue(allRows().isEmpty())

        // A send dispatched from a composable that had not yet observed the discard.
        vm.sendLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        assertTrue(allRows().isEmpty())
    }

    // ---------------------------------------------------------------- a locked take ending on its own

    @Test
    fun `voiceCaptureLive turns true once the encoder confirms recording`() = runTest {
        beginVoiceTake()
        try {
            assertTrue(vm.voiceCaptureLive.value)
        } finally {
            // The tick loop is still running past this point — same cleanup reasoning as
            // `lockVoiceTake leaves the recorder running`, above.
            vm.cancelVoiceTake(voiceCacheDir)
            advanceUntilIdle()
        }
    }

    @Test
    fun `reaching the cap while locked drops voiceCaptureLive without touching voiceLocked or sending`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()

        voiceClockMs = VOICE_NOTE_MAX_DURATION_MS
        advanceTimeBy(VOICE_NOTE_TICK_MS)
        runCurrent()

        assertTrue(vm.voiceLocked.value)
        assertFalse(vm.voiceCaptureLive.value)
        assertEquals(VOICE_NOTE_MAX_DURATION_MS, vm.voiceElapsedMs.value)
        assertTrue(allRows().isEmpty())

        // Send and discard both still resolve the take the cap already stopped — the same
        // `stop()` idempotence `VoiceRecorderTest`'s own cap tests pin at the recorder level.
        vm.sendLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()
        val row = allRows().single()
        assertEquals(listOf("audio"), row.pendingAttachments.map { it.kind })
    }

    @Test
    fun `stopVoiceTakeOnBackground stops capture but leaves the take locked and unsent`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        voiceClockMs = 4_000L

        vm.stopVoiceTakeOnBackground(voiceCacheDir)
        advanceUntilIdle()

        assertTrue(vm.voiceLocked.value)
        assertFalse(vm.voiceCaptureLive.value)
        assertEquals(4_000L, vm.voiceElapsedMs.value)
        assertTrue(allRows().isEmpty())
    }

    @Test
    fun `stopVoiceTakeOnBackground is a no-op on an unlocked take`() = runTest {
        beginVoiceTake()
        voiceClockMs = 2_000L

        vm.stopVoiceTakeOnBackground(voiceCacheDir)
        try {
            assertTrue(vm.voiceCaptureLive.value)
        } finally {
            // Still running — the no-op left the tick loop exactly as it was.
            vm.cancelVoiceTake(voiceCacheDir)
            advanceUntilIdle()
        }
    }

    @Test
    fun `stopVoiceTakeOnBackground with nothing locked or recording is a safe no-op`() = runTest {
        vm.stopVoiceTakeOnBackground(voiceCacheDir)
        advanceUntilIdle()

        assertFalse(vm.voiceLocked.value)
        assertTrue(allRows().isEmpty())
    }

    @Test
    fun `discard still resolves a take the background already stopped`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        voiceClockMs = 4_000L
        vm.stopVoiceTakeOnBackground(voiceCacheDir)
        advanceUntilIdle()
        val backgroundedFile = fakeVoiceEngine.lastFile!!

        vm.discardLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        assertFalse(vm.voiceLocked.value)
        assertTrue(allRows().isEmpty())
        assertFalse(backgroundedFile.exists())
    }

    @Test
    fun `send still resolves a take the background already stopped`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        voiceClockMs = 4_000L
        vm.stopVoiceTakeOnBackground(voiceCacheDir)
        advanceUntilIdle()

        vm.sendLockedVoiceTake(voiceCacheDir)
        advanceUntilIdle()

        assertFalse(vm.voiceLocked.value)
        val row = allRows().single()
        assertEquals(listOf("audio"), row.pendingAttachments.map { it.kind })
    }

    @Test
    fun `a hard failure on pause drops voiceCaptureLive and voiceLocked, not just voicePaused`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        fakeVoiceEngine.failOnPause = true

        vm.pauseVoiceTake(voiceCacheDir)
        runCurrent()

        // The recorder tore the take down to Idle and deleted the file — a bar still claiming a
        // live pause control, or still up at all, would be lying about what is left to send.
        assertFalse(vm.voicePaused.value)
        assertFalse(vm.voiceCaptureLive.value)
        assertFalse(vm.voiceLocked.value)

        // Cleanup, same reasoning as the ordinary pause test above — the tick loop never noticed
        // the recorder tore itself down and would otherwise keep scheduling against a clock that
        // never reaches the cap.
        vm.cancelVoiceTake(voiceCacheDir)
        advanceUntilIdle()
    }

    @Test
    fun `a hard failure on resume drops voiceCaptureLive and voiceLocked, not just voicePaused`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        vm.pauseVoiceTake(voiceCacheDir)
        runCurrent()
        fakeVoiceEngine.failOnResume = true

        vm.resumeVoiceTake(voiceCacheDir)
        runCurrent()

        assertFalse(vm.voiceCaptureLive.value)
        assertFalse(vm.voiceLocked.value)

        vm.cancelVoiceTake(voiceCacheDir)
        advanceUntilIdle()
    }

    @Test
    fun `stopVoiceTakeOnBackground on a take under the keep floor clears voiceLocked too`() = runTest {
        beginVoiceTake()
        vm.lockVoiceTake()
        voiceClockMs = 500L

        vm.stopVoiceTakeOnBackground(voiceCacheDir)
        advanceUntilIdle()

        // The recorder discarded the file rather than landing in Stopped — the ordinary
        // background-stop test above pins the bar staying up over a real file; this pins it NOT
        // staying up over one that no longer exists.
        assertFalse(vm.voiceLocked.value)
        assertFalse(vm.voiceCaptureLive.value)
        assertTrue(allRows().isEmpty())
    }

    // A release arriving after a lock does not stop or send the take (the test above) — checked
    // by `releaseVoiceTake` itself, not left to `ChatScreen`'s own `!voiceLocked` guard, since a
    // stale `collectAsState()` read can lag a ViewModel-side write by a frame and let one through
    // regardless. On top of that, one stopped take is never sent twice, and a stale discard can
    // never delete a file a send has already claimed, which is exactly what the dedup and
    // claimed-file tests above pin.
}
