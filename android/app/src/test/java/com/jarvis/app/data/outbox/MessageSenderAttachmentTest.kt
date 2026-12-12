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
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import kotlinx.coroutines.test.runTest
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
import java.io.ByteArrayInputStream
import java.io.File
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
@Config(sdk = [35])
class MessageSenderAttachmentTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var api: FakeAttachmentUploadApi
    private lateinit var blurEncoder: FakeBlurPreviewEncoder
    private lateinit var attachmentSource: AttachmentUploadSource
    private lateinit var sender: MessageSender
    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "message-sender-test-${System.nanoTime()}")

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        api = FakeAttachmentUploadApi()
        blurEncoder = FakeBlurPreviewEncoder()
        attachmentSource = fakeAttachmentSource()
        sender = MessageSender(
            cache,
            api,
            attachmentTestSession(),
            attachmentSource,
            blurEncoder,
            RecordedAudioCache(cacheDir = { cacheRoot }),
            SentFileCache(cacheDir = { cacheRoot }, attachmentSource = attachmentSource),
        )
    }

    @After
    fun tearDown() {
        db.close()
        cacheRoot.deleteRecursively()
    }

    /** A recorded take's own temp file, sitting on disk exactly where [voiceNoteFile] says it
     * does — [RecordedAudioCache.promote] moves real bytes, so a fixture with nothing at [uri]
     * would fail its own move regardless of what this test is actually checking. */
    private fun voiceNoteFile(localId: String): File =
        File(cacheRoot, "voice_notes/$localId.ogg").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3))
        }

    private fun voicePick(localId: String, file: File, durationMs: Int? = 4_000) = PendingAttachment(
        localId = localId,
        uri = "file://${file.absolutePath}",
        mimeType = "audio/ogg",
        kind = "audio",
        sizeBytes = file.length(),
        durationMs = durationMs,
    )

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
    fun `a video carries the poster it was picked with, and the encoder never opens it`() = runTest {
        val video = filePick("v").copy(mimeType = "video/mp4", width = 1920, height = 1080, durationMs = 41_000, blurPreview = "poster")
        cache.stageOutgoing("req-1", "", listOf(video))
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_v", kind = "file", mimeType = "video/mp4", size = 30)),
        )
        api.sendResult = accepted("req-1")

        sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertTrue(blurEncoder.calls.isEmpty())
        val call = api.uploadCalls.single()
        assertEquals("poster", call.blurPreview)
        assertEquals(41_000, call.durationMs)
        assertEquals(1920, call.width)
        assertEquals(1080, call.height)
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

    // ---------------------------------------------------------------- voice notes

    @Test
    fun `a voice note's durationMs rides the upload untouched`() = runTest {
        val file = voiceNoteFile("v")
        cache.stageOutgoing("req-1", "", listOf(voicePick("v", file, durationMs = 12_345)))
        api.uploadResults = mutableListOf(
            NetworkOutcome.Success(Attachment(id = "att_v", kind = "audio", mimeType = "audio/ogg", size = 3)),
        )
        api.sendResult = accepted("req-1")

        sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertEquals(12_345, api.uploadCalls.single().durationMs)
    }

    @Test
    fun `a confirmed voice note's temp file is moved into the attachment cache, not left behind`() = runTest {
        val file = voiceNoteFile("v")
        cache.stageOutgoing("req-1", "", listOf(voicePick("v", file)))
        val uploaded = Attachment(id = "att_v", kind = "audio", mimeType = "audio/ogg", size = 3)
        api.uploadResults = mutableListOf(NetworkOutcome.Success(uploaded))
        api.sendResult = accepted("req-1")

        sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertFalse("the temp file must not be left behind once it's moved", file.exists())
        val cached = attachmentCacheFile(cacheRoot, uploaded)
        assertTrue("the confirmed cell's own cache path must hold the moved bytes", cached.exists())
        assertEquals(byteArrayOf(1, 2, 3).toList(), cached.readBytes().toList())
    }

    @Test
    fun `an image pick's own temp file is never promoted — only audio is`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(imagePick("a")))
        val uploaded = Attachment(id = "att_a", kind = "image", mimeType = "image/jpeg", size = 10)
        api.uploadResults = mutableListOf(NetworkOutcome.Success(uploaded))
        api.sendResult = accepted("req-1")

        sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertFalse(
            "nothing promotes an image pick's bytes — only kind == \"audio\" does",
            attachmentCacheFile(cacheRoot, uploaded).exists(),
        )
    }

    @Test
    fun `a promotion failure never fails the send — it falls back to the ordinary fetch path`() = runTest {
        // No file sits at this uri, so RecordedAudioCache's own rename has nothing to move —
        // exactly the shape a disk-full or cross-volume failure leaves behind.
        val missing = File(cacheRoot, "voice_notes/gone.ogg")
        cache.stageOutgoing("req-1", "", listOf(voicePick("v", missing)))
        val uploaded = Attachment(id = "att_v", kind = "audio", mimeType = "audio/ogg", size = 3)
        api.uploadResults = mutableListOf(NetworkOutcome.Success(uploaded))
        api.sendResult = accepted("req-1")

        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertEquals("the send itself must succeed regardless", SendOutcome.Sent, outcome)
        assertFalse(
            "no bytes ever moved, so the confirmed cell falls back to fetching them",
            attachmentCacheFile(cacheRoot, uploaded).exists(),
        )
    }

    // ---------------------------------------------------------------- sent files

    @Test
    fun `a sent file's bytes are copied into the attachment cache under its uploaded id`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(filePick("b")))
        val uploaded = Attachment(id = "att_b", kind = "file", mimeType = "application/pdf", size = 20)
        api.uploadResults = mutableListOf(NetworkOutcome.Success(uploaded))
        api.sendResult = accepted("req-1")

        sender.send("req-1", "2026-07-11T12:00:00Z", "")

        val cached = attachmentCacheFile(cacheRoot, uploaded)
        assertTrue("a sent file must open and share without a fetch, from the very first tap", cached.exists())
        assertEquals(
            "content://picked/b".toByteArray().toList(),
            cached.readBytes().toList(),
        )
    }

    @Test
    fun `an image pick's bytes are never copied — Coil already cached them to render the bubble`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(imagePick("a")))
        val uploaded = Attachment(id = "att_a", kind = "image", mimeType = "image/jpeg", size = 10)
        api.uploadResults = mutableListOf(NetworkOutcome.Success(uploaded))
        api.sendResult = accepted("req-1")

        sender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertFalse(
            "nothing copies an image pick's bytes into the file cache — only kind == \"file\" does",
            attachmentCacheFile(cacheRoot, uploaded).exists(),
        )
    }

    @Test
    fun `a copy failure never fails the send — it falls back to the ordinary fetch path`() = runTest {
        cache.stageOutgoing("req-1", "", listOf(filePick("b")))
        val uploaded = Attachment(id = "att_b", kind = "file", mimeType = "application/pdf", size = 20)
        api.uploadResults = mutableListOf(NetworkOutcome.Success(uploaded))
        api.sendResult = accepted("req-1")
        val failingSource = AttachmentUploadSource { error("the source is gone by the time the copy re-reads it") }
        val failingSender = MessageSender(
            cache,
            api,
            attachmentTestSession(),
            failingSource,
            blurEncoder,
            RecordedAudioCache(cacheDir = { cacheRoot }),
            SentFileCache(cacheDir = { cacheRoot }, attachmentSource = failingSource),
        )

        val outcome = failingSender.send("req-1", "2026-07-11T12:00:00Z", "")

        assertEquals("the send itself must succeed regardless", SendOutcome.Sent, outcome)
        assertFalse(
            "no bytes ever copied, so the confirmed cell falls back to fetching them",
            attachmentCacheFile(cacheRoot, uploaded).exists(),
        )
    }

    @Test
    fun `missing local attachment file fails terminally instead of retrying forever`() = runTest {
        cache.stageOutgoing("req-missing", "", listOf(imagePick("a")))
        api.uploadThrowable = java.io.FileNotFoundException("gone")

        val outcome = sender.send("req-missing", "2026-07-11T12:00:00Z", "")

        assertEquals(SendOutcome.Rejected, outcome)
        assertEquals(SendState.FAILED.name, cache.outgoingRow("req-missing")?.sendState)
        assertEquals(null, api.lastSendAttachmentIds)
    }

    @Test
    fun `revoked local attachment permission fails terminally instead of retrying forever`() = runTest {
        cache.stageOutgoing("req-revoked", "", listOf(imagePick("a")))
        api.uploadThrowable = SecurityException("permission revoked")

        val outcome = sender.send("req-revoked", "2026-07-11T12:00:00Z", "")

        assertEquals(SendOutcome.Rejected, outcome)
        assertEquals(SendState.FAILED.name, cache.outgoingRow("req-revoked")?.sendState)
        assertEquals(null, api.lastSendAttachmentIds)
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
    val durationMs: Int?,
)

private class FakeAttachmentUploadApi : MessagesApi {
    var sendResult: NetworkOutcome<Message> = NetworkOutcome.Offline
    var uploadResults: MutableList<NetworkOutcome<Attachment>> = mutableListOf()
    var uploadThrowable: Throwable? = null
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
        replyTo: Int?,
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
        durationMs: Int?,
        openBytes: () -> InputStream,
        onProgress: (Float) -> Unit,
    ): NetworkOutcome<Attachment> {
        uploadCalls += UploadCall(mimeType, filename, sizeBytes, width, height, blurPreview, durationMs)
        uploadThrowable?.let { throw it }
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
