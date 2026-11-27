package com.jarvis.app.data.audio

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * [AudioPlaybackController]'s single-player state machine — idle→downloading→playing→paused→
 * seek, the "starting clip B stops clip A" guarantee, and the download-first fetch's own
 * failure→retry path. [AudioEngine] is faked throughout (there is no JVM decoder to run a real
 * [android.media.MediaPlayer] against); [FakeAudioEngine] stands in for it.
 *
 * Both the controller's own coroutine scope and its `ioDispatcher` are given the same
 * [UnconfinedTestDispatcher] so every `withContext` hop the controller makes stays on the test's
 * own virtual clock rather than hopping onto a real thread pool — otherwise assertions right
 * after calling [AudioPlaybackController]'s methods would race genuinely concurrent I/O.
 *
 * The scope handed to the controller is [TestScope.backgroundScope], never the [runTest] body's
 * own coroutine — [AudioPlaybackController] deliberately runs work (the position ticker chief
 * among it) that outlives any one caller by design, the same "outlives the screen" property this
 * class exists for in production. Handing it the test coroutine's own scope would make `runTest`
 * demand that background work finish before the test can pass, which a perpetually-rescheduling
 * ticker never does; `backgroundScope`'s children are simply cancelled when the test ends,
 * exactly like the real app never explicitly stopping this controller at all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlaybackControllerTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(dispatcher)
    private val cacheRoot = File(System.getProperty("java.io.tmpdir"), "audio-controller-test-${System.nanoTime()}")

    @After
    fun cleanUp() {
        cacheRoot.deleteRecursively()
    }

    private fun attachment(id: String, durationMs: Int? = 4_000) =
        Attachment(id = id, kind = "audio", mimeType = "audio/ogg", size = 12_000, durationMs = durationMs)

    private fun TestScope.controller(
        download: suspend (String, File, (Float) -> Unit) -> Boolean = { _, destination, _ ->
            destination.parentFile?.mkdirs()
            destination.writeBytes(ByteArray(1))
            true
        },
        engines: MutableList<FakeAudioEngine> = mutableListOf(),
    ): AudioPlaybackController = AudioPlaybackController(
        scope = backgroundScope,
        cacheDir = { cacheRoot },
        download = download,
        engineFactory = { FakeAudioEngine().also { engines.add(it) } },
        ioDispatcher = dispatcher,
    )

    // ---------------------------------------------------------------- idle -> downloading -> playing

    @Test
    fun `toggle on a fresh attachment fetches then plays`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        val att = attachment("att_1")

        controller.toggle(att, "https://hub/att_1")

        assertEquals("att_1", controller.activeAttachmentId.value)
        assertEquals(AudioPlayerState.Playing(0, 4_000), controller.state.value)
        assertTrue("the engine must actually be started", engines.single().started)
    }

    @Test
    fun `a cache hit skips the fetch entirely and plays straight away`() = testScope.runTest {
        val att = attachment("att_cached")
        val destination = attachmentCacheFile(cacheRoot, att)
        destination.parentFile?.mkdirs()
        destination.writeBytes(ByteArray(1))
        var downloadCalled = false
        val controller = controller(download = { _, _, _ -> downloadCalled = true; true })

        controller.toggle(att, "https://hub/att_cached")

        assertFalse("an already-cached clip must not re-fetch", downloadCalled)
        assertEquals(AudioPlayerState.Playing(0, 4_000), controller.state.value)
    }

    // ---------------------------------------------------------------- playing <-> paused

    @Test
    fun `toggle while playing pauses`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        val att = attachment("att_1")
        controller.toggle(att, "https://hub/att_1")
        engines.single().position = 1_500

        controller.toggle(att, "https://hub/att_1")

        assertEquals(AudioPlayerState.Paused(1_500, 4_000), controller.state.value)
        assertTrue(engines.single().paused)
    }

    @Test
    fun `toggle while paused resumes from the same position`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        val att = attachment("att_1")
        controller.toggle(att, "https://hub/att_1")
        engines.single().position = 2_000
        controller.toggle(att, "https://hub/att_1") // -> paused at 2000

        controller.toggle(att, "https://hub/att_1") // -> resume

        assertEquals(AudioPlayerState.Playing(2_000, 4_000), controller.state.value)
    }

    // ---------------------------------------------------------------- backgrounding

    @Test
    fun `pauseForBackground pauses whatever is playing, retaining its position`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        controller.toggle(attachment("att_1"), "https://hub/att_1")
        engines.single().position = 2_500

        controller.pauseForBackground()

        assertEquals(AudioPlayerState.Paused(2_500, 4_000), controller.state.value)
        assertEquals("still the same active attachment, just paused rather than released", "att_1", controller.activeAttachmentId.value)
    }

    @Test
    fun `pauseForBackground is a no-op when nothing is playing`() = testScope.runTest {
        val controller = controller()

        controller.pauseForBackground()

        assertEquals(AudioPlayerState.Idle, controller.state.value)
        assertNull(controller.activeAttachmentId.value)
    }

    @Test
    fun `a clip that finishes on its own releases the engine and returns to Idle`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        controller.toggle(attachment("att_1"), "https://hub/att_1")

        engines.single().complete()

        assertEquals(AudioPlayerState.Idle, controller.state.value)
        assertNull(controller.activeAttachmentId.value)
        assertTrue(engines.single().released)
    }

    // ---------------------------------------------------------------- the position ticker

    @Test
    fun `the ticker advances position while playing and stops once paused`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        controller.toggle(attachment("att_1"), "https://hub/att_1")
        val engine = engines.single()

        engine.position = 1_000
        advanceTimeBy(250)
        runCurrent()
        assertEquals("a running ticker must pick up the engine's new position", AudioPlayerState.Playing(1_000, 4_000), controller.state.value)

        controller.toggle(attachment("att_1"), "https://hub/att_1") // -> paused
        engine.position = 3_000 // a still-running ticker would pick this up on its next tick
        advanceTimeBy(500)
        runCurrent()

        assertEquals(AudioPlayerState.Paused(1_000, 4_000), controller.state.value)
    }

    @Test
    fun `a backward blip from the engine does not move the displayed position backward`() = testScope.runTest {
        // Simulates MediaPlayer.getCurrentPosition() reporting a slightly earlier position on
        // a later poll than an earlier one already did, with no seek involved at all.
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        controller.toggle(attachment("att_1"), "https://hub/att_1")
        val engine = engines.single()

        engine.position = 1_000
        advanceTimeBy(200)
        runCurrent()
        assertEquals(AudioPlayerState.Playing(1_000, 4_000), controller.state.value)

        engine.position = 950 // the blip
        advanceTimeBy(200)
        runCurrent()

        assertEquals(
            "a backward blip must not move the displayed position back",
            AudioPlayerState.Playing(1_000, 4_000),
            controller.state.value,
        )
    }

    @Test
    fun `forward progress still publishes once a blip has passed`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        controller.toggle(attachment("att_1"), "https://hub/att_1")
        val engine = engines.single()

        engine.position = 1_000
        advanceTimeBy(200)
        runCurrent()
        engine.position = 950 // the blip
        advanceTimeBy(200)
        runCurrent()
        engine.position = 1_400 // playback resumes past where it was before the blip
        advanceTimeBy(200)
        runCurrent()

        assertEquals(AudioPlayerState.Playing(1_400, 4_000), controller.state.value)
    }

    @Test
    fun `pausing right on a backward blip does not show a position earlier than what was already displayed`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        val att = attachment("att_1")
        controller.toggle(att, "https://hub/att_1")
        val engine = engines.single()
        engine.position = 1_000
        advanceTimeBy(200)
        runCurrent()

        engine.position = 900 // as if polled by the pause tap right on a blip
        controller.toggle(att, "https://hub/att_1") // -> paused

        assertEquals(AudioPlayerState.Paused(1_000, 4_000), controller.state.value)
    }

    @Test
    fun `replaying a finished clip does not leave the old ticker still driving the replay's position`() = testScope.runTest {
        // The old and the replayed clip share the same attachment id, so the old ticker's own
        // "am I still the active attachment" check can't tell it apart from the replay — only
        // being cancelled when its clip is torn down keeps it from also reading the replay's
        // engine on every tick alongside the replay's own ticker.
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        controller.toggle(attachment("att_1"), "https://hub/att_1")
        engines.single().complete() // finishes -> Idle

        controller.toggle(attachment("att_1"), "https://hub/att_1") // replays the same attachment
        val replayEngine = engines[1]

        advanceTimeBy(250)
        runCurrent()

        assertEquals(
            "a leftover ticker from the finished clip would double up on the replay's own ticks",
            1,
            replayEngine.positionCalls,
        )
    }

    // ---------------------------------------------------------------- seek

    @Test
    fun `seekTo moves the position while playing`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        val att = attachment("att_1")
        controller.toggle(att, "https://hub/att_1")

        controller.seekTo("att_1", 3_000)

        assertEquals(AudioPlayerState.Playing(3_000, 4_000), controller.state.value)
        assertEquals(listOf(3_000), engines.single().seekPositions)
    }

    @Test
    fun `seekTo clamps into the known duration`() = testScope.runTest {
        val controller = controller()
        val att = attachment("att_1")
        controller.toggle(att, "https://hub/att_1")

        controller.seekTo("att_1", 999_999)

        assertEquals(AudioPlayerState.Playing(4_000, 4_000), controller.state.value)
    }

    @Test
    fun `an explicit backward seek is honoured even after the floor has risen`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        val att = attachment("att_1")
        controller.toggle(att, "https://hub/att_1")
        val engine = engines.single()
        engine.position = 2_000
        advanceTimeBy(200)
        runCurrent() // the floor is now 2_000

        controller.seekTo("att_1", 500) // drag backward, below the ticker's own floor

        assertEquals(
            "a deliberate backward seek must not be held at the ticker's prior floor",
            AudioPlayerState.Playing(500, 4_000),
            controller.state.value,
        )

        // the ticker's next poll must resume forward from the seeked position, not the old floor
        engine.position = 600
        advanceTimeBy(200)
        runCurrent()
        assertEquals(AudioPlayerState.Playing(600, 4_000), controller.state.value)
    }

    @Test
    fun `seekTo on an attachment that is not the active one does nothing`() = testScope.runTest {
        val controller = controller()
        controller.toggle(attachment("att_1"), "https://hub/att_1")

        controller.seekTo("att_someone_else", 1_000)

        assertEquals(AudioPlayerState.Playing(0, 4_000), controller.state.value)
    }

    // ---------------------------------------------------------------- one clip at a time

    @Test
    fun `starting clip B releases clip A and becomes the active attachment`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        controller.toggle(attachment("att_a"), "https://hub/att_a")
        val engineA = engines.single()

        controller.toggle(attachment("att_b"), "https://hub/att_b")

        assertTrue("clip A's engine must be released once clip B takes over", engineA.released)
        assertEquals("att_b", controller.activeAttachmentId.value)
        assertEquals(AudioPlayerState.Playing(0, 4_000), controller.state.value)
    }

    @Test
    fun `a new clip is not pinned by the previous clip's high-water mark`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        controller.toggle(attachment("att_a"), "https://hub/att_a")
        val engineA = engines[0]
        engineA.position = 3_500
        advanceTimeBy(200)
        runCurrent() // clip A's floor is now high

        controller.toggle(attachment("att_b"), "https://hub/att_b")

        assertEquals(
            "clip B starts at 0, unaffected by clip A's floor",
            AudioPlayerState.Playing(0, 4_000),
            controller.state.value,
        )

        val engineB = engines[1]
        engineB.position = 200
        advanceTimeBy(200)
        runCurrent()
        assertEquals(AudioPlayerState.Playing(200, 4_000), controller.state.value)
    }

    @Test
    fun `clip A's own stateFor reads Idle once clip B has taken over`() = testScope.runTest {
        val controller = controller()
        controller.toggle(attachment("att_a"), "https://hub/att_a")

        controller.toggle(attachment("att_b"), "https://hub/att_b")

        assertEquals(AudioPlayerState.Idle, controller.stateFor("att_a").first())
        assertEquals(AudioPlayerState.Playing(0, 4_000), controller.stateFor("att_b").first())
    }

    // ---------------------------------------------------------------- failure -> retry

    @Test
    fun `a failed fetch surfaces Error rather than a silently dead tap`() = testScope.runTest {
        val controller = controller(download = { _, _, _ -> false })

        controller.toggle(attachment("att_1"), "https://hub/att_1")

        assertEquals(AudioPlayerState.Error, controller.state.value)
        assertEquals("att_1", controller.activeAttachmentId.value)
    }

    @Test
    fun `retrying after a failed fetch runs the fetch again`() = testScope.runTest {
        var attempts = 0
        val controller = controller(
            download = { _, destination, _ ->
                attempts++
                if (attempts == 1) {
                    false
                } else {
                    destination.parentFile?.mkdirs()
                    destination.writeBytes(ByteArray(1))
                    true
                }
            },
        )
        val att = attachment("att_1")
        controller.toggle(att, "https://hub/att_1") // fails
        assertEquals(AudioPlayerState.Error, controller.state.value)

        controller.toggle(att, "https://hub/att_1") // retry

        assertEquals(2, attempts)
        assertEquals(AudioPlayerState.Playing(0, 4_000), controller.state.value)
    }

    @Test
    fun `a clip the decoder cannot open also surfaces Error and releases the engine`() = testScope.runTest {
        val failingEngine = FakeAudioEngine(prepareResult = Result.failure(IOException("bad codec")))
        val failingController = AudioPlaybackController(
            scope = backgroundScope,
            cacheDir = { cacheRoot },
            download = { _, destination, _ -> destination.parentFile?.mkdirs(); destination.writeBytes(ByteArray(1)); true },
            engineFactory = { failingEngine },
            ioDispatcher = dispatcher,
        )

        failingController.toggle(attachment("att_1"), "https://hub/att_1")

        assertEquals(AudioPlayerState.Error, failingController.state.value)
        assertTrue("the engine must be released once the decoder fails to open the clip", failingEngine.released)
    }

    @Test
    fun `clip B arriving while clip A is still warming up releases A and lets B become active`() = testScope.runTest {
        val prepareGateA = CompletableDeferred<Unit>()
        var engineCalls = 0
        lateinit var engineA: FakeAudioEngine
        val controller = AudioPlaybackController(
            scope = backgroundScope,
            cacheDir = { cacheRoot },
            download = { _, destination, _ -> destination.parentFile?.mkdirs(); destination.writeBytes(ByteArray(1)); true },
            engineFactory = {
                engineCalls++
                if (engineCalls == 1) FakeAudioEngine(prepareGate = prepareGateA).also { engineA = it } else FakeAudioEngine()
            },
            ioDispatcher = dispatcher,
        )

        controller.toggle(attachment("att_a"), "https://hub/att_a")
        assertEquals("A is parked mid-prepare, never having reached Playing", AudioPlayerState.Downloading(null), controller.state.value)

        controller.toggle(attachment("att_b"), "https://hub/att_b")
        runCurrent()

        assertTrue("A's engine must be released once B pre-empts it mid-prepare", engineA.released)
        assertEquals("att_b", controller.activeAttachmentId.value)
        assertEquals(AudioPlayerState.Playing(0, 4_000), controller.state.value)
    }

    @Test
    fun `Downloading tap is a no-op — the fetch is already running`() = testScope.runTest {
        // A fetch that never resolves on its own keeps the coroutine parked on the await
        // below, so the second toggle genuinely lands while state is Downloading rather than
        // racing past it — the gate is completed at the end so the test leaves no job behind.
        val downloadGate = CompletableDeferred<Boolean>()
        var downloadCalls = 0
        val controller = controller(download = { _, _, _ -> downloadCalls++; downloadGate.await() })
        val att = attachment("att_1")

        controller.toggle(att, "https://hub/att_1")
        assertEquals(AudioPlayerState.Downloading(null), controller.state.value)

        controller.toggle(att, "https://hub/att_1")

        assertEquals(1, downloadCalls)
        assertEquals(AudioPlayerState.Downloading(null), controller.state.value)
        downloadGate.complete(true)
    }

    // ---------------------------------------------------------------- durationMs: wire vs decoded

    @Test
    fun `the wire's own durationMs wins when both it and the decoded duration are present`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)

        controller.toggle(attachment("att_1", durationMs = 4_000), "https://hub/att_1")

        assertEquals(4_000, (controller.state.value as AudioPlayerState.Playing).durationMs)
    }

    @Test
    fun `a missing wire durationMs falls back to the decoded one`() = testScope.runTest {
        val controller = AudioPlaybackController(
            scope = backgroundScope,
            cacheDir = { cacheRoot },
            download = { _, destination, _ -> destination.parentFile?.mkdirs(); destination.writeBytes(ByteArray(1)); true },
            engineFactory = { FakeAudioEngine(prepareResult = Result.success(7_777)) },
            ioDispatcher = dispatcher,
        )

        controller.toggle(attachment("att_1", durationMs = null), "https://hub/att_1")

        assertEquals(7_777, (controller.state.value as AudioPlayerState.Playing).durationMs)
    }

    // ---------------------------------------------------------------- playLocal: the queued note's own entry point

    @Test
    fun `playLocal plays straight from the file, with the download callback never invoked`() = testScope.runTest {
        var downloadCalled = false
        val controller = controller(download = { _, _, _ -> downloadCalled = true; true })
        val file = File(cacheRoot, "voice_notes/take.ogg").apply { parentFile?.mkdirs(); writeBytes(ByteArray(1)) }

        controller.playLocal("local_1", file)

        assertFalse("a queued note has nothing to fetch — it must never reach the download step", downloadCalled)
        assertEquals("local_1", controller.activeAttachmentId.value)
        assertEquals(AudioPlayerState.Playing(0, 4_000), controller.state.value)
    }

    @Test
    fun `playLocal on the already-active local id pauses, same as toggle`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        val file = File(cacheRoot, "voice_notes/take.ogg").apply { parentFile?.mkdirs(); writeBytes(ByteArray(1)) }
        controller.playLocal("local_1", file)
        engines.single().position = 1_200

        controller.playLocal("local_1", file)

        assertEquals(AudioPlayerState.Paused(1_200, 4_000), controller.state.value)
        assertTrue(engines.single().paused)
    }

    @Test
    fun `starting a wire attachment while a local note is playing releases the local one`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        val controller = controller(engines = engines)
        val file = File(cacheRoot, "voice_notes/take.ogg").apply { parentFile?.mkdirs(); writeBytes(ByteArray(1)) }
        controller.playLocal("local_1", file)
        val localEngine = engines.single()

        controller.toggle(attachment("att_1"), "https://hub/att_1")

        assertTrue("the local clip's engine must be released once the wire clip takes over", localEngine.released)
        assertEquals("att_1", controller.activeAttachmentId.value)
    }

    // ---------------------------------------------------------------- downloadOnly: the audio cell's own download gate

    @Test
    fun `downloadOnly fetches the attachment without ever starting playback`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        var downloadCalled = false
        val controller = controller(download = { _, destination, _ -> downloadCalled = true; destination.parentFile?.mkdirs(); destination.writeBytes(ByteArray(1)); true }, engines = engines)
        val att = attachment("att_1")

        val ok = controller.downloadOnly(att, "https://hub/att_1")

        assertTrue("a successful fetch must report success", ok)
        assertTrue(downloadCalled)
        assertEquals("downloading must never claim the active slot", AudioPlayerState.Idle, controller.state.value)
        assertNull("downloading must never claim the active slot", controller.activeAttachmentId.value)
        assertTrue("nothing must have started an engine", engines.isEmpty())
    }

    @Test
    fun `downloadOnly on an already-cached attachment skips the fetch entirely`() = testScope.runTest {
        val att = attachment("att_cached")
        val destination = attachmentCacheFile(cacheRoot, att)
        destination.parentFile?.mkdirs()
        destination.writeBytes(ByteArray(1))
        var downloadCalled = false
        val controller = controller(download = { _, _, _ -> downloadCalled = true; true })

        val ok = controller.downloadOnly(att, "https://hub/att_cached")

        assertTrue(ok)
        assertFalse("an already-cached attachment must not re-fetch", downloadCalled)
    }

    @Test
    fun `a subsequent toggle after downloadOnly plays without re-fetching`() = testScope.runTest {
        var downloadCalls = 0
        val controller = controller(
            download = { _, destination, _ ->
                downloadCalls++
                destination.parentFile?.mkdirs()
                destination.writeBytes(ByteArray(1))
                true
            },
        )
        val att = attachment("att_1")

        controller.downloadOnly(att, "https://hub/att_1")
        controller.toggle(att, "https://hub/att_1")

        assertEquals("the play tap must find the bytes already there, not fetch a second time", 1, downloadCalls)
        assertEquals(AudioPlayerState.Playing(0, 4_000), controller.state.value)
    }

    @Test
    fun `a failed downloadOnly reports failure without touching playback state`() = testScope.runTest {
        val controller = controller(download = { _, _, _ -> false })

        val ok = controller.downloadOnly(attachment("att_1"), "https://hub/att_1")

        assertFalse(ok)
        assertEquals(AudioPlayerState.Idle, controller.state.value)
        assertNull(controller.activeAttachmentId.value)
    }

    @Test
    fun `downloadOnly for one attachment does not disturb a different clip already playing`() = testScope.runTest {
        val engines = mutableListOf<FakeAudioEngine>()
        var downloadCallsForB = 0
        val controller = controller(
            download = { url, destination, _ ->
                if (url.contains("att_b")) downloadCallsForB++
                destination.parentFile?.mkdirs()
                destination.writeBytes(ByteArray(1))
                true
            },
            engines = engines,
        )
        controller.toggle(attachment("att_a"), "https://hub/att_a")
        val engineA = engines.single()

        controller.downloadOnly(attachment("att_b"), "https://hub/att_b")

        assertEquals(1, downloadCallsForB)
        assertFalse("clip A's engine must not be released by an unrelated download", engineA.released)
        assertEquals("clip A must still be the active, playing attachment", "att_a", controller.activeAttachmentId.value)
        assertEquals(AudioPlayerState.Playing(0, 4_000), controller.state.value)
    }

    @Test
    fun `cancelling downloadOnly is the caller's own job, not the controller's`() = testScope.runTest {
        // `downloadOnly` has no job of its own to cancel — it runs entirely inside whatever
        // coroutine the caller launched it from, so cancelling THAT is what has to stop it.
        // `reachedAfterAwait` is the actual pin: completing the gate after cancelling would flip
        // it to true if cancellation had failed to interrupt the suspended fetch.
        val downloadGate = CompletableDeferred<Boolean>()
        var reachedAfterAwait = false
        val controller = controller(
            download = { _, _, _ ->
                val result = downloadGate.await()
                reachedAfterAwait = true
                result
            },
        )
        val att = attachment("att_1")

        val job = backgroundScope.launch { controller.downloadOnly(att, "https://hub/att_1") }
        runCurrent()
        job.cancel()
        downloadGate.complete(true)
        runCurrent()

        assertTrue("the caller's own job must actually be what stops the fetch", job.isCancelled)
        assertFalse("a cancelled download must not run to completion", reachedAfterAwait)
    }
}

/** A controllable [AudioEngine] — no real decoder, no real clock. [prepareGate], when given,
 * parks [prepare] until the test completes it — the only way to land a test in the middle of the
 * decoder warming up, since [prepare] otherwise returns [prepareResult] synchronously. */
private class FakeAudioEngine(
    private val prepareResult: Result<Int> = Result.success(4_000),
    private val prepareGate: CompletableDeferred<Unit>? = null,
) : AudioEngine {
    var started = false
    var paused = false
    var released = false
    var position = 0
    var positionCalls = 0
    val seekPositions = mutableListOf<Int>()
    private var onCompletion: (() -> Unit)? = null

    override suspend fun prepare(path: String): Int {
        prepareGate?.await()
        return prepareResult.getOrThrow()
    }

    override fun start() {
        started = true
        paused = false
    }

    override fun pause() {
        paused = true
    }

    override fun seekTo(positionMs: Int) {
        seekPositions.add(positionMs)
        position = positionMs
    }

    override fun currentPositionMs(): Int {
        positionCalls++
        return position
    }

    override fun setOnCompletionListener(onCompletion: () -> Unit) {
        this.onCompletion = onCompletion
    }


    override fun release() {
        released = true
    }

    fun complete() = onCompletion?.invoke()

    /** Lands the pending [seekTo] at its target and fires the completion callback — the fake's
     * stand-in for the real engine's seek finally catching up. */
}
