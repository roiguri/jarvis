package com.jarvis.app.data.outbox

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.audio.RecordedAudioCache
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.cache.SendState
import com.jarvis.app.data.chat.MessagesApi
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The send outcome mapping, against a real cache — because what matters is what a send
 * does *to the row*: SENT on accept, FAILED only on a hub rejection, and untouched
 * (still QUEUED) when there was no clean answer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageSenderTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var api: FakeMessagesApi
    private lateinit var sender: MessageSender

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        api = FakeMessagesApi()
        sender = MessageSender(cache, api, signedInSession(), unusedAttachmentSource(), unusedBlurEncoder(), unusedRecordedAudioCache(), unusedSentFileCache())
    }

    @After
    fun tearDown() = db.close()

    private suspend fun stateOf(clientMsgId: String) =
        db.messages().all().single { it.clientMsgId == clientMsgId }.sendState

    private fun accepted(clientMsgId: String, text: String) = NetworkOutcome.Success(
        Message(id = 1, role = Role.USER, createdAt = "2026-07-11T12:00:00Z", text = text, clientMsgId = clientMsgId),
    )

    @Test
    fun `an accepted send adopts the row to SENT, never a duplicate`() = runTest {
        cache.stageOutgoing("req-1", "water the plants")
        api.next = accepted("req-1", "water the plants")

        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "water the plants")

        assertEquals(SendOutcome.Sent, outcome)
        val rows = db.messages().all()
        assertEquals("adopted onto the queued row, not appended", 1, rows.size)
        assertEquals(SendState.SENT.name, rows.single().sendState)
    }

    @Test
    fun `a staged reply sends the id of the message it answers`() = runTest {
        cache.stageOutgoing("req-1", "done", replyTo = ReplyQuote(41, "assistant", "Dentist, 15:00"))
        api.next = accepted("req-1", "done")

        sender.send("req-1", "2026-07-11T12:00:00Z", "done")

        assertEquals(41, api.lastReplyTo)
    }

    @Test
    fun `a reply queued before a restart still sends its link afterwards`() = runTest {
        cache.stageOutgoing("req-1", "done", replyTo = ReplyQuote(41, "assistant", "Dentist, 15:00"))
        // A new process: nothing carried over but the database file's rows.
        val restartedCache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        val restarted = MessageSender(
            restartedCache, api, signedInSession(), unusedAttachmentSource(), unusedBlurEncoder(),
            unusedRecordedAudioCache(), unusedSentFileCache(),
        )
        api.next = accepted("req-1", "done")

        restarted.send("req-1", "2026-07-11T12:00:00Z", "done")

        assertEquals(41, api.lastReplyTo)
    }

    @Test
    fun `a message that is not a reply sends no reply id`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        api.next = accepted("req-1", "hello")

        sender.send("req-1", "2026-07-11T12:00:00Z", "hello")

        assertNull(api.lastReplyTo)
    }

    @Test
    fun `the hub's snapshot replaces the quote staged on the row`() = runTest {
        cache.stageOutgoing("req-1", "done", replyTo = ReplyQuote(41, "assistant", "staged excerpt"))
        api.next = NetworkOutcome.Success(
            Message(
                id = 9, role = Role.USER, createdAt = "2026-07-11T12:00:00Z", text = "done", clientMsgId = "req-1",
                replyTo = ReplyQuote(41, "assistant", "the hub's excerpt"),
            ),
        )

        sender.send("req-1", "2026-07-11T12:00:00Z", "done")

        assertEquals("the hub's excerpt", db.messages().all().single().replyTo!!.excerpt)
    }

    @Test
    fun `a hub rejection marks the row FAILED`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        api.next = NetworkOutcome.HttpFailure(422, ApiError("validation_error", "no"))

        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "hello")

        assertEquals(SendOutcome.Rejected, outcome)
        assertEquals(SendState.FAILED.name, stateOf("req-1"))
    }

    @Test
    fun `a network failure or server error leaves the row QUEUED for another attempt`() = runTest {
        cache.stageOutgoing("req-1", "hello")

        val transients = listOf(
            NetworkOutcome.Timeout,
            NetworkOutcome.Unreachable,
            NetworkOutcome.Offline,
            NetworkOutcome.UnexpectedBody,
            // A 5xx is the hub breaking, not refusing — transient, so it retries.
            NetworkOutcome.HttpFailure(503, null),
        )
        for (transient in transients) {
            api.next = transient
            val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "hello")
            assertEquals("$transient must not fail the send", SendOutcome.Deferred, outcome)
            assertEquals("$transient must leave the row queued", SendState.QUEUED.name, stateOf("req-1"))
        }
    }

    @Test
    fun `re-sending the same id reconciles onto the one row`() = runTest {
        cache.stageOutgoing("req-1", "cancel my 3pm")
        api.next = accepted("req-1", "cancel my 3pm")
        sender.send("req-1", "2026-07-11T12:00:00Z", "cancel my 3pm")

        // The retry path: the hub replays the same row for the same id (idempotent), so a
        // second send must not double it.
        api.next = accepted("req-1", "cancel my 3pm")
        sender.send("req-1", "2026-07-11T12:00:00Z", "cancel my 3pm")

        assertEquals(1, db.messages().count())
    }

    @Test
    fun `no session fails the send rather than sending unauthenticated`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        sender = MessageSender(cache, api, signedOutSession(), unusedAttachmentSource(), unusedBlurEncoder(), unusedRecordedAudioCache(), unusedSentFileCache())

        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "hello")

        assertEquals(SendOutcome.Rejected, outcome)
        assertEquals(SendState.FAILED.name, stateOf("req-1"))
        assertNull("must not have called the API", api.lastToken)
    }
}

// -------------------------------------------------------------------------- fakes

private class FakeMessagesApi : MessagesApi {
    var next: NetworkOutcome<Message> = NetworkOutcome.Offline
    var lastToken: String? = null
    var lastReplyTo: Int? = null

    override suspend fun send(
        baseUrl: String,
        token: String,
        clientMsgId: String,
        clientTs: String,
        text: String,
        attachmentIds: List<String>,
        replyTo: Int?,
    ): NetworkOutcome<Message> {
        lastToken = token
        lastReplyTo = replyTo
        return next
    }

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

// No pick in this file's fixtures ever reaches the attachment path — every fake here is a
// text-only send — so all four just refuse to be called rather than doing anything real.
private fun unusedAttachmentSource(): AttachmentUploadSource =
    AttachmentUploadSource { error("no pick in this file's fixtures") }

private fun unusedBlurEncoder(): BlurPreviewEncoder =
    BlurPreviewEncoder { error("no image pick in this file's fixtures") }

private fun unusedRecordedAudioCache(): RecordedAudioCache =
    RecordedAudioCache(cacheDir = { error("no audio pick in this file's fixtures") })

private fun unusedSentFileCache(): SentFileCache =
    SentFileCache(cacheDir = { error("no file pick in this file's fixtures") }, attachmentSource = unusedAttachmentSource())

private fun signedInSession(): SessionRepository = fakeSession(
    ActiveSession(
        Connection(baseUrl = "https://hub.example", userId = "u", displayName = "U", deviceId = "d"),
        token = "tok",
    ),
)

private fun signedOutSession(): SessionRepository = fakeSession(null)

private fun fakeSession(session: ActiveSession?): SessionRepository = object : SessionRepository {
    override suspend fun resolveStartup() = error("unused")
    override suspend fun currentSession() = session
    override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String): Nothing =
        error("unused")
    override suspend fun signOut() {}
}
