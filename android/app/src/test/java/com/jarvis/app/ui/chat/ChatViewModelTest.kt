package com.jarvis.app.ui.chat

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.data.chat.CommandsApi
import com.jarvis.app.data.chat.CommandsCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.chat.HistoryPage
import com.jarvis.app.data.events.ChatEventHandler
import com.jarvis.app.data.events.EventStream
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.outbox.Outbox
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import com.jarvis.app.ui.chat.attachments.PickedFile
import com.jarvis.app.ui.chat.attachments.attachmentCacheFolder
import com.jarvis.app.ui.chat.attachments.mediaPreviewFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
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
import java.io.File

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
@Config(sdk = [34])
class ChatViewModelTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var workManager: WorkManager
    private lateinit var vm: ChatViewModel
    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "chat-view-model-test-${System.nanoTime()}")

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

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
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
        vm = ChatViewModel(cache, history, session, Outbox(workManager), eventStream, commandsCache)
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
        vm.send("")
        advanceUntilIdle()

        assertTrue(allRows().isEmpty())
    }

    @Test
    fun `a documents-only send with blank text still enqueues — a bare-attachment message is valid`() = runTest {
        vm.addStagedDocuments(listOf(PickedFile(pendingDocument("1"))))

        vm.send("")
        advanceUntilIdle()

        val row = allRows().single()
        assertEquals("", row.text)
        assertEquals(listOf("1"), row.pendingAttachments.map { it.localId })
        assertEquals(1, liveWork(row.clientMsgId!!).size)
    }

    @Test
    fun `sending clears the composer's own staged document chip row`() = runTest {
        vm.addStagedDocuments(listOf(PickedFile(pendingDocument("1"))))

        vm.send("")
        advanceUntilIdle()

        assertTrue(vm.stagedDocuments.value.isEmpty())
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
        vm.sendMediaPreview(mediaPreviewFor(listOf(mediaPick))!!)
        advanceUntilIdle()

        // The media send landed as its own row, with only the media pick — the staged document
        // never joined it (the two paths cannot collide "by construction", not by a check).
        val row = allRows().single()
        assertEquals(listOf("media-1"), row.pendingAttachments.map { it.localId })

        // And the document is still exactly where it was staged, untouched by the media send.
        assertEquals(listOf(stagedDoc), vm.stagedDocuments.value)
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
}
