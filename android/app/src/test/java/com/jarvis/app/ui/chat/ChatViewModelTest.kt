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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
        cache = RoomMessageCache(db)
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
        vm.addStagedDocuments(listOf(PickedFile(pendingDocument("1"), lastModified = null)))

        vm.send("")
        advanceUntilIdle()

        val row = allRows().single()
        assertEquals("", row.text)
        assertEquals(listOf("1"), row.pendingAttachments.map { it.localId })
        assertEquals(1, liveWork(row.clientMsgId!!).size)
    }

    @Test
    fun `sending clears the composer's own staged document chip row`() = runTest {
        vm.addStagedDocuments(listOf(PickedFile(pendingDocument("1"), lastModified = null)))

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
        vm.addStagedDocuments(listOf(PickedFile(pendingDocument("staged-doc"), lastModified = null)))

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
        val stagedDoc = PickedFile(pendingDocument("staged-doc"), lastModified = null)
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
}
