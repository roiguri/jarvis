package com.jarvis.app.data.outbox

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.jarvis.app.data.audio.RecordedAudioCache
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.cache.SendState
import com.jarvis.app.data.chat.MessagesApi
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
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
 * The worker shell: that [SendWorkerFactory] actually builds a [SendWorker] with its sender,
 * and that a [SendOutcome] maps to the right WorkManager [ListenableWorker.Result]. Built
 * through the factory (not `new SendWorker`) so the wiring the manifest edit exists for is
 * itself under test, and driven against a real cache so success/failure land on the row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SendWorkerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var api: FakeApi
    private lateinit var factory: SendWorkerFactory

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java)
            .allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        api = FakeApi()
        val attachmentSource = AttachmentUploadSource { error("no pick in this file's fixtures") }
        val blurEncoder = BlurPreviewEncoder { error("no image pick in this file's fixtures") }
        val recordedAudioCache = RecordedAudioCache(cacheDir = { error("no audio pick in this file's fixtures") })
        val sentFileCache = SentFileCache(cacheDir = { error("no file pick in this file's fixtures") }, attachmentSource = attachmentSource)
        factory = SendWorkerFactory(
            MessageSender(cache, api, session(), attachmentSource, blurEncoder, recordedAudioCache, sentFileCache),
        )
    }

    @After
    fun tearDown() = db.close()

    private suspend fun run(
        clientMsgId: String? = "req-1",
        text: String? = "hello",
    ): ListenableWorker.Result {
        val data = workDataOf(
            SendWorker.KEY_CLIENT_MSG_ID to clientMsgId,
            SendWorker.KEY_CLIENT_TS to "2026-07-11T12:00:00Z",
            SendWorker.KEY_TEXT to text,
        )
        val worker = TestListenableWorkerBuilder<SendWorker>(context, inputData = data)
            .setWorkerFactory(factory)
            .build()
        return worker.doWork()
    }

    @Test
    fun `an accepted send succeeds and the row is SENT`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        api.next = NetworkOutcome.Success(
            Message(id = 1, role = Role.USER, createdAt = "2026-07-11T12:00:00Z", text = "hello", clientMsgId = "req-1"),
        )

        val result = run()

        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals(SendState.SENT.name, db.messages().all().single().sendState)
    }

    @Test
    fun `a rejected send succeeds as work but the row is FAILED`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        api.next = NetworkOutcome.HttpFailure(422, null)

        val result = run()

        // The work is done — the outcome (FAILED) is recorded; it must not retry a refusal.
        assertTrue(result is ListenableWorker.Result.Success)
        assertEquals(SendState.FAILED.name, db.messages().all().single().sendState)
    }

    @Test
    fun `no clean answer retries, leaving the row QUEUED`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        api.next = NetworkOutcome.Timeout

        val result = run()

        assertTrue(result is ListenableWorker.Result.Retry)
        assertEquals(SendState.QUEUED.name, db.messages().all().single().sendState)
    }

    @Test
    fun `missing input data fails rather than crashing`() = runTest {
        assertTrue(run(clientMsgId = null) is ListenableWorker.Result.Failure)
    }
}

// -------------------------------------------------------------------------- fakes

private class FakeApi : MessagesApi {
    var next: NetworkOutcome<Message> = NetworkOutcome.Offline
    override suspend fun send(
        baseUrl: String,
        token: String,
        clientMsgId: String,
        clientTs: String,
        text: String,
        attachmentIds: List<String>,
        replyTo: Int?,
    ): NetworkOutcome<Message> = next

    override suspend fun uploadAttachment(
        baseUrl: String,
        token: String,
        mimeType: String,
        filename: String?,
        sizeBytes: Long?,
        width: Int?,
        height: Int?,
        blurPreview: String?,
        durationMs: Int?,
        openBytes: () -> java.io.InputStream,
        onProgress: (Float) -> Unit,
    ): NetworkOutcome<Attachment> = error("no attachment in this file's fixtures")
}

private fun session(): SessionRepository = object : SessionRepository {
    private val active = ActiveSession(
        Connection(baseUrl = "https://hub.example", userId = "u", displayName = "U", deviceId = "d"),
        token = "tok",
    )

    override suspend fun resolveStartup() = error("unused")
    override suspend fun currentSession() = active
    override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String): Nothing =
        error("unused")
    override suspend fun signOut() {}
}
