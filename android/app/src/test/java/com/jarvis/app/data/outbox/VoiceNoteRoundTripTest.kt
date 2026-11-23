package com.jarvis.app.data.outbox

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.audio.AudioEngine
import com.jarvis.app.data.audio.AudioPlaybackController
import com.jarvis.app.data.audio.AudioPlayerState
import com.jarvis.app.data.audio.RecordedAudioCache
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.chat.MessagesApi
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * The whole point of [RecordedAudioCache]'s promotion, walked end to end: [MessageSenderTest]
 * and [MessageSenderAttachmentTest] prove the write side (the temp file lands at
 * `attachmentCacheFile`'s own path); a pre-existing [AudioPlaybackController] test proves the
 * read side (a cache hit skips the fetch). Neither, alone, proves the two actually meet — this
 * is the missing middle: a real send promotes a real file, and the confirmed attachment then
 * plays from it with the downloader stubbed to fail, so a regression on either side (promotion
 * stops running, or the cache lookup stops finding what promotion wrote) turns this red.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceNoteRoundTripTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "voice-note-round-trip-test-${System.nanoTime()}")
    private val dispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(dispatcher)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries()
            // Folds Room's own executor threads onto the calling thread — otherwise a DAO write
            // is invisible to the test's virtual scheduler (see ChatViewModelTest's own note on
            // this exact race), and the assertion below can read `playback.state` before the
            // send this test just awaited has actually landed.
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
    }

    @After
    fun tearDown() {
        db.close()
        cacheRoot.deleteRecursively()
    }

    @Test
    fun `a promoted recording plays back with zero network calls`() = testScope.runTest {
        val source = File(cacheRoot, "voice_notes/take.ogg").apply { parentFile?.mkdirs(); writeBytes(byteArrayOf(4, 5, 6)) }
        val pending = PendingAttachment(
            localId = "v1",
            uri = "file://${source.absolutePath}",
            mimeType = "audio/ogg",
            kind = "audio",
            sizeBytes = source.length(),
            durationMs = 4_000,
        )
        cache.stageOutgoing("req-1", "", listOf(pending))
        val uploaded = Attachment(id = "att_v1", kind = "audio", mimeType = "audio/ogg", size = 3, durationMs = 4_000)
        val api = FakeVoiceRoundTripApi(
            uploadResult = NetworkOutcome.Success(uploaded),
            sendResult = NetworkOutcome.Success(
                Message(id = 1, role = Role.USER, createdAt = "2026-07-11T12:00:00Z", text = "", clientMsgId = "req-1"),
            ),
        )
        val sender = MessageSender(
            cache,
            api,
            signedInSession(),
            fakeAttachmentSource(),
            unusedBlurEncoder(),
            RecordedAudioCache(cacheDir = { cacheRoot }),
            unusedSentFileCache(),
        )

        // A real send: the upload response's id lands, and MessageSender's own promotion moves
        // the temp file into the attachment cache — nothing here calls RecordedAudioCache directly.
        val outcome = sender.send("req-1", "2026-07-11T12:00:00Z", "")
        assertEquals(SendOutcome.Sent, outcome)

        // The confirmed attachment, played the ordinary way — toggle() against the wire id and a
        // downloader that fails outright if it is ever reached.
        var downloadCalled = false
        val engines = mutableListOf<FakeAudioEngine>()
        val playback = AudioPlaybackController(
            scope = backgroundScope,
            cacheDir = { cacheRoot },
            download = { _, _, _ -> downloadCalled = true; false },
            engineFactory = { FakeAudioEngine().also { engines.add(it) } },
            ioDispatcher = dispatcher,
        )

        playback.toggle(uploaded, "https://hub.example/v1/attachments/att_v1/file")

        assertFalse("a promoted recording must never re-fetch its own bytes", downloadCalled)
        assertEquals(AudioPlayerState.Playing(0, 4_000), playback.state.value)
        assertTrue("the engine must actually have started playing", engines.single().started)
    }
}

// -------------------------------------------------------------------------- fakes

private class FakeVoiceRoundTripApi(
    private val uploadResult: NetworkOutcome<Attachment>,
    private val sendResult: NetworkOutcome<Message>,
) : MessagesApi {
    override suspend fun send(
        baseUrl: String,
        token: String,
        clientMsgId: String,
        clientTs: String,
        text: String,
        attachmentIds: List<String>,
        replyTo: Int?,
    ): NetworkOutcome<Message> = sendResult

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
    ): NetworkOutcome<Attachment> = uploadResult
}

/** A controllable [AudioEngine] — no real decoder. Mirrors [AudioPlaybackControllerTest]'s own
 * fake; kept local rather than shared, the same "each test file owns its fakes" shape
 * [MessageSenderTest]/[MessageSenderAttachmentTest] already follow side by side. */
private class FakeAudioEngine(private val prepareResult: Result<Int> = Result.success(4_000)) : AudioEngine {
    var started = false
    override suspend fun prepare(path: String): Int = prepareResult.getOrThrow()
    override fun start() { started = true }
    override fun pause() {}
    override fun seekTo(positionMs: Int) {}
    override fun currentPositionMs(): Int = 0
    override fun setOnCompletionListener(onCompletion: () -> Unit) {}
    override fun release() {}
}

private fun fakeAttachmentSource(): AttachmentUploadSource =
    AttachmentUploadSource { uri -> ByteArrayInputStream(uri.toByteArray()) }

private fun unusedBlurEncoder(): BlurPreviewEncoder =
    BlurPreviewEncoder { error("no image pick in this file's fixtures") }

private fun unusedSentFileCache(): SentFileCache =
    SentFileCache(cacheDir = { error("no file pick in this file's fixtures") }, attachmentSource = fakeAttachmentSource())

private fun signedInSession(): SessionRepository = object : SessionRepository {
    override suspend fun resolveStartup() = error("unused")
    override suspend fun currentSession() = ActiveSession(
        Connection(baseUrl = "https://hub.example", userId = "u", displayName = "U", deviceId = "d"),
        token = "tok",
    )
    override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String): Nothing =
        error("unused")
    override suspend fun signOut() {}
}
