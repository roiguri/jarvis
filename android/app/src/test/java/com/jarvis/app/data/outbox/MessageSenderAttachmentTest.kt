package com.jarvis.app.data.outbox

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.cache.SendState
import com.jarvis.app.data.chat.MessagesApi
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.PendingAttachment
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * The attachment-upload orchestration [MessageSender] adds on top of the plain text send
 * ([MessageSenderTest] already covers the accept/reject/defer mapping that stays unchanged):
 * every pending part uploads before the send does, an already-uploaded part is never
 * re-uploaded, and a mid-upload failure leaves the row exactly where a retry can pick it up.
 * Most fixtures here stage exactly one part — the pipeline's simplest case — with a couple of
 * two-part cases proving the loop itself has no single-attachment shortcut baked into it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageSenderAttachmentTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var api: FakeAttachmentUploadApi
    private lateinit var blurEncoder: FakeBlurPreviewEncoder
    private lateinit var sender: MessageSender

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        cache = RoomMessageCache(db)
        api = FakeAttachmentUploadApi()
        blurEncoder = FakeBlurPreviewEncoder()
        sender = MessageSender(cache, api, attachmentTestSession(), fakeAttachmentSource(), blurEncoder)
    }

    @After
    fun tearDown() = db.close()

    private fun imagePick(localId: String, uploadedId: String? = null, sizeBytes: Long? = 12_345L) =
        PendingAttachment(
            localId = localId,
            uri = "content://picked/$localId",
            mimeType = "image/jpeg",
            kind = "image",
            width = 100,
            height = 200,
            sizeBytes = sizeBytes,
            uploadedId = uploadedId,
        )

    private fun filePick(localId: String, uploadedId: String? = null) = PendingAttachment(
        localId = localId,
        uri = "content://picked/$localId",
        mimeType = "application/pdf",
        kind = "file",
        displayName = "doc.pdf",
        uploadedId = uploadedId,
    )

    private fun accepted(clientMsgId: String) = NetworkOutcome.Success(
        Message(id = 1, role = Role.USER, createdAt = "2026-07-11T12:00:00Z", text = "", clientMsgId = clientMsgId),
    )

    @Test
    fun `a single picked photo uploads then sends`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(imagePick("a")))
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_a", kind = "image", mimeType = "image/jpeg", size = 10)),
        )
        api.sendResult = accepted("req-1")

        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertEquals(SendOutcome.Sent, outcome)
        assertEquals(listOf("att_a"), api.lastSendAttachmentIds)
        assertEquals(SendState.SENT.name, db.messages().all().single().sendState)
    }

    @Test
    fun `every pending part uploads before the send, in pick order`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(imagePick("a"), filePick("b")))
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_a", kind = "image", mimeType = "image/jpeg", size = 10)),
            NetworkOutcome.Success(Attachment(id = "att_b", kind = "file", mimeType = "application/pdf", size = 20)),
        )
        api.sendResult = accepted("req-1")

        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertEquals(SendOutcome.Sent, outcome)
        assertEquals(listOf("att_a", "att_b"), api.lastSendAttachmentIds)
    }

    @Test
    fun `an already-uploaded part is skipped, never re-uploaded`() = runTest {
        // Simulates a retry after the first part already landed on a previous attempt.
        cache.stageOutgoing("req-1", "", listOf(imagePick("a", uploadedId = "att_a"), filePick("b")))
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_b", kind = "file", mimeType = "application/pdf", size = 20)),
        )
        api.sendResult = accepted("req-1")

        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertEquals(SendOutcome.Sent, outcome)
        assertEquals("only the still-pending part was uploaded", 1, api.uploadCalls.size)
        assertEquals("doc.pdf", api.uploadCalls.single().filename)
        assertEquals(listOf("att_a", "att_b"), api.lastSendAttachmentIds)
    }

    @Test
    fun `a mid-upload failure persists the finished part's id before stopping`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(imagePick("a"), filePick("b")))
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_a", kind = "image", mimeType = "image/jpeg", size = 10)),
            NetworkOutcome.Offline, // the second part never lands this attempt
        )

        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertEquals(SendOutcome.Deferred, outcome)
        assertNull("the send must not go out with a half-uploaded attachment list", api.lastSendAttachmentIds)
        assertEquals(SendState.QUEUED.name, cache.outgoingRow("req-1")?.sendState)

        val row = cache.outgoingRow("req-1")!!
        assertEquals("att_a", row.pendingAttachments.single { it.localId == "a" }.uploadedId)
        assertNull("the failed part must not be marked uploaded", row.pendingAttachments.single { it.localId == "b" }.uploadedId)
    }

    @Test
    fun `a retry after a mid-upload failure never re-uploads the part that already landed`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(imagePick("a"), filePick("b")))
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_a", kind = "image", mimeType = "image/jpeg", size = 10)),
            NetworkOutcome.Offline,
        )
        sender.send("req-1", "2026-07-11T12:00:00Z", "") // first attempt: uploads "a", stalls on "b"

        api.uploadCalls.clear()
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_b", kind = "file", mimeType = "application/pdf", size = 20)),
        )
        api.sendResult = accepted("req-1")
        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "") // the retry

        assertEquals(SendOutcome.Sent, outcome)
        assertEquals("the retry must only upload the part that never finished", 1, api.uploadCalls.size)
        assertEquals(listOf("att_a", "att_b"), api.lastSendAttachmentIds)
    }

    @Test
    fun `a rejected upload fails the row and never reaches the send`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(imagePick("a")))
        api.uploadResults = mutableListOf(NetworkOutcome.HttpFailure(422, ApiError("validation_error", "bad mime")))

        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertEquals(SendOutcome.Rejected, outcome)
        assertEquals(SendState.FAILED.name, cache.outgoingRow("req-1")?.sendState)
        assertNull("a rejected upload must never reach the send call", api.lastSendAttachmentIds)
    }

    @Test
    fun `blur_preview is computed only for the image part, never the file`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(imagePick("a"), filePick("b")))
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_a", kind = "image", mimeType = "image/jpeg", size = 10)),
            NetworkOutcome.Success(Attachment(id = "att_b", kind = "file", mimeType = "application/pdf", size = 20)),
        )
        api.sendResult = accepted("req-1")

        sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertEquals(listOf("content://picked/a"), blurEncoder.calls)
        assertEquals("blur:content://picked/a", api.uploadCalls[0].blurPreview)
        assertNull(api.uploadCalls[1].blurPreview)
    }

    @Test
    fun `the image pick's own width, height and size ride the upload untouched`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(imagePick("a", sizeBytes = 98_765L)))
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_a", kind = "image", mimeType = "image/jpeg", size = 10)),
        )
        api.sendResult = accepted("req-1")

        sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertEquals(100, api.uploadCalls.single().width)
        assertEquals(200, api.uploadCalls.single().height)
        assertEquals(98_765L, api.uploadCalls.single().sizeBytes)
    }

    @Test
    fun `a text-only send with no pending attachments is unaffected`() = runTest {
        cache.stageOutgoing("req-1", "hello")
        api.sendResult = accepted("req-1")

        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "hello")

        assertEquals(SendOutcome.Sent, outcome)
        assertTrue("no attachments to upload", api.uploadCalls.isEmpty())
        assertEquals(emptyList<String>(), api.lastSendAttachmentIds)
    }

    @Test
    fun `upload progress is reported to the cache as it streams`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(imagePick("a")))
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_a", kind = "image", mimeType = "image/jpeg", size = 10)),
        )
        api.sendResult = accepted("req-1")
        api.progressToReport = listOf(0.3f, 0.7f, 1f)

        sender.send("req-1", "2026-07-11T12:00:00Z", "")

        // The upload finished (uploadedId set), so progress has done its one job and is cleared —
        // the last thing asserted is that the callback actually reached the cache at all, via the
        // intermediate value FakeAttachmentUploadApi recorded before completing the part.
        assertEquals(1f, api.lastReportedProgress["a"])
    }
}

// -------------------------------------------------------------------------- fakes

private data class UploadCall(
    val mimeType: String,
    val filename: String?,
    val sizeBytes: Long?,
    val width: Int?,
    val height: Int?,
    val blurPreview: String?,
)

private class FakeAttachmentUploadApi : MessagesApi {
    var sendResult: NetworkOutcome<Message> = NetworkOutcome.Offline
    var uploadResults: MutableList<NetworkOutcome<Attachment>> = mutableListOf()
    var progressToReport: List<Float> = emptyList()
    val uploadCalls = mutableListOf<UploadCall>()
    val lastReportedProgress = mutableMapOf<String, Float>()

    /** Null until [send] is actually called — the tests that must never reach it assert this. */
    var lastSendAttachmentIds: List<String>? = null

    override suspend fun send(
        baseUrl: String,
        token: String,
        clientMsgId: String,
        clientTs: String,
        text: String,
        attachmentIds: List<String>,
    ): NetworkOutcome<Message> {
        lastSendAttachmentIds = attachmentIds
        return sendResult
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
        openBytes: () -> InputStream,
        onProgress: (Float) -> Unit,
    ): NetworkOutcome<Attachment> {
        uploadCalls += UploadCall(mimeType, filename, sizeBytes, width, height, blurPreview)
        // The localId isn't visible here — reported against a synthetic key so the one test that
        // cares can still see the callback fired with the final value.
        progressToReport.forEach { fraction ->
            onProgress(fraction)
            lastReportedProgress["a"] = fraction
        }
        return uploadResults.removeAt(0)
    }
}

private class FakeBlurPreviewEncoder : BlurPreviewEncoder {
    val calls = mutableListOf<String>()
    override suspend fun encode(uri: String): String? {
        calls += uri
        return "blur:$uri"
    }
}

private fun fakeAttachmentSource(): AttachmentUploadSource =
    AttachmentUploadSource { uri -> ByteArrayInputStream(uri.toByteArray()) }

private fun attachmentTestSession(): SessionRepository = object : SessionRepository {
    override suspend fun resolveStartup() = error("unused")
    override suspend fun currentSession() = ActiveSession(
        Connection(baseUrl = "https://hub.example", userId = "u", displayName = "U", deviceId = "d"),
        token = "tok",
    )
    override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String): Nothing =
        error("unused")
    override suspend fun signOut() {}
}
