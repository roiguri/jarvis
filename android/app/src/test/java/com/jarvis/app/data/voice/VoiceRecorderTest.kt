package com.jarvis.app.data.voice

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** A fake [VoiceRecorderEngine] — no real encoder, so this suite runs as plain JVM tests, the
 * same reasoning `AudioPlaybackControllerTest` gives for injecting a fake `AudioEngine`. Writes a
 * placeholder byte to [file] on [start], the same way a real `MediaRecorder` would leave SOME
 * bytes behind before either succeeding or throwing on `stop`. */
private class FakeVoiceRecorderEngine(
    private val failOnStart: Boolean = false,
    private val failOnStop: Boolean = false,
    private val failOnPause: Boolean = false,
    private val failOnResume: Boolean = false,
) : VoiceRecorderEngine {
    var lastFile: File? = null
        private set
    var released = false
        private set
    var pauseCount = 0
        private set
    var resumeCount = 0
        private set
    var amplitude = 0

    override fun start(file: File) {
        lastFile = file
        file.writeBytes(byteArrayOf(1))
        if (failOnStart) throw RuntimeException("start failed")
    }

    override fun stop() {
        if (failOnStop) throw RuntimeException("stop failed")
    }

    override fun release() {
        released = true
    }

    override fun pause() {
        pauseCount++
        if (failOnPause) throw RuntimeException("pause failed")
    }

    override fun resume() {
        resumeCount++
        if (failOnResume) throw RuntimeException("resume failed")
    }

    override fun maxAmplitude(): Int = amplitude
}

class VoiceRecorderTest {

    private lateinit var cacheDir: File
    private var clockMs = 0L
    private var engine: VoiceRecorderEngine = FakeVoiceRecorderEngine()

    private fun recorder() = VoiceRecorder(
        cacheDir = { cacheDir },
        engineFactory = { engine },
        elapsedRealtimeMs = { clockMs },
    )

    @Before
    fun setUp() {
        cacheDir = Files.createTempDirectory("voice-recorder-test").toFile()
    }

    @Test
    fun `start moves Idle to Recording`() = runTest {
        val recorder = recorder()

        recorder.start()

        assertEquals(VoiceRecorderState.Recording, recorder.current.value)
    }

    @Test
    fun `two takes never collide on the same cache file`() {
        val first = newVoiceNoteFile(cacheDir)
        val second = newVoiceNoteFile(cacheDir)

        assertNotEquals(first, second)
        assertEquals("voice_notes", first.parentFile?.name)
        assertTrue(first.parentFile?.isDirectory == true)
    }

    @Test
    fun `stop past the keep threshold lands in Stopped with the file and duration`() = runTest {
        val recorder = recorder()

        recorder.start()
        clockMs = 4_200
        val result = recorder.stop()

        assertTrue(result is VoiceRecorderState.Stopped)
        val stopped = result as VoiceRecorderState.Stopped
        assertEquals(4_200L, stopped.durationMs)
        assertTrue(stopped.file.exists())
        assertEquals(result, recorder.current.value)
    }

    @Test
    fun `a release under the keep threshold discards the file and returns to Idle`() = runTest {
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()

        recorder.start()
        clockMs = 500
        val result = recorder.stop()

        assertEquals(VoiceRecorderState.Idle, result)
        assertFalse(fake.lastFile!!.exists())
    }

    @Test
    fun `stop is idempotent once already Stopped`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 3_000
        val first = recorder.stop()

        val second = recorder.stop()

        assertEquals(first, second)
    }

    @Test
    fun `stop on Idle is a safe no-op`() = runTest {
        val recorder = recorder()

        val result = recorder.stop()

        assertEquals(VoiceRecorderState.Idle, result)
    }

    @Test
    fun `starting again after Stopped begins a fresh take`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 3_000
        recorder.stop()

        recorder.start()

        assertEquals(VoiceRecorderState.Recording, recorder.current.value)
    }

    @Test
    fun `a hard failure on start deletes the temp file and returns to Idle`() = runTest {
        val fake = FakeVoiceRecorderEngine(failOnStart = true)
        engine = fake
        val recorder = recorder()

        recorder.start()

        assertEquals(VoiceRecorderState.Idle, recorder.current.value)
        assertFalse(fake.lastFile!!.exists())
        assertTrue(fake.released)
    }

    @Test
    fun `a hard failure on stop past the keep threshold deletes the temp file and returns to Idle`() = runTest {
        val fake = FakeVoiceRecorderEngine(failOnStop = true)
        engine = fake
        val recorder = recorder()

        recorder.start()
        clockMs = 4_000
        val result = recorder.stop()

        assertEquals(VoiceRecorderState.Idle, result)
        assertFalse(fake.lastFile!!.exists())
    }

    @Test
    fun `a sub-second take is discarded even when the engine throws on stop`() = runTest {
        val fake = FakeVoiceRecorderEngine(failOnStop = true)
        engine = fake
        val recorder = recorder()

        recorder.start()
        clockMs = 300
        val result = recorder.stop()

        assertEquals(VoiceRecorderState.Idle, result)
        assertFalse(fake.lastFile!!.exists())
    }

    @Test
    fun `the cap and a release both calling the same stop is safe`() = runTest {
        // The cap's coroutine calls stop() first (finger still down); the up event that follows
        // calls it again. Both go through this one function — this proves the second call never
        // crashes or double-deletes.
        val recorder = recorder()
        recorder.start()
        clockMs = VOICE_NOTE_MAX_DURATION_MS
        val capped = recorder.stop()

        val released = recorder.stop()

        assertTrue(capped is VoiceRecorderState.Stopped)
        assertEquals(capped, released)
    }

    @Test
    fun `cancel mid-recording stops the engine, deletes the file, and lands in Cancelled`() = runTest {
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()

        recorder.start()
        clockMs = 2_000
        val result = recorder.cancel()

        assertEquals(VoiceRecorderState.Cancelled, result)
        assertEquals(result, recorder.current.value)
        assertFalse(fake.lastFile!!.exists())
        assertTrue(fake.released)
    }

    @Test
    fun `cancel after the cap deletes the already-stopped file`() = runTest {
        // The cap's own stop() has already released the engine and moved to Stopped by the time
        // a cancel can arrive: the gesture outlived the cap.
        val recorder = recorder()
        recorder.start()
        clockMs = VOICE_NOTE_MAX_DURATION_MS
        val capped = recorder.stop()
        val cappedFile = (capped as VoiceRecorderState.Stopped).file

        val result = recorder.cancel()

        assertEquals(VoiceRecorderState.Cancelled, result)
        assertFalse(cappedFile.exists())
    }

    @Test
    fun `Cancelled is terminal, a later stop cannot revive it`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.cancel()

        val result = recorder.stop()

        assertEquals(VoiceRecorderState.Cancelled, result)
    }

    @Test
    fun `cancel on Idle is a safe no-op`() = runTest {
        val recorder = recorder()

        val result = recorder.cancel()

        assertEquals(VoiceRecorderState.Idle, result)
    }

    @Test
    fun `cancel is idempotent once already Cancelled`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        val first = recorder.cancel()

        val second = recorder.cancel()

        assertEquals(first, second)
    }

    @Test
    fun `starting again after Cancelled begins a fresh take`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.cancel()

        recorder.start()

        assertEquals(VoiceRecorderState.Recording, recorder.current.value)
    }

    @Test
    fun `a hard failure stopping the engine on cancel still deletes the file`() = runTest {
        val fake = FakeVoiceRecorderEngine(failOnStop = true)
        engine = fake
        val recorder = recorder()

        recorder.start()
        clockMs = 2_000
        val result = recorder.cancel()

        assertEquals(VoiceRecorderState.Cancelled, result)
        assertFalse(fake.lastFile!!.exists())
    }

    // ---------------------------------------------------------------- pause / resume

    @Test
    fun `pause mid-recording moves Recording to Paused without touching the file`() = runTest {
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000

        val result = recorder.pause()

        assertEquals(VoiceRecorderState.Paused, result)
        assertEquals(result, recorder.current.value)
        assertEquals(1, fake.pauseCount)
        assertTrue(fake.lastFile!!.exists())
    }

    @Test
    fun `pause on Idle is a safe no-op`() = runTest {
        val recorder = recorder()

        assertEquals(VoiceRecorderState.Idle, recorder.pause())
    }

    @Test
    fun `pause on an already-Stopped take is a safe no-op`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 3_000
        val stopped = recorder.stop()

        assertEquals(stopped, recorder.pause())
    }

    @Test
    fun `pause on an already-Cancelled take is a safe no-op`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.cancel()

        assertEquals(VoiceRecorderState.Cancelled, recorder.pause())
    }

    @Test
    fun `pause is idempotent once already Paused`() = runTest {
        // `Paused` carries no data of its own, so comparing the two results alone cannot tell a
        // real no-op from a second call that quietly re-paused the engine — the count is what
        // actually proves it.
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        val first = recorder.pause()

        val second = recorder.pause()

        assertEquals(first, second)
        assertEquals(1, fake.pauseCount)
    }

    @Test
    fun `resume moves Paused back to Recording`() = runTest {
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.pause()

        val result = recorder.resume()

        assertEquals(VoiceRecorderState.Recording, result)
        assertEquals(1, fake.resumeCount)
    }

    @Test
    fun `resume on Idle is a safe no-op`() = runTest {
        val recorder = recorder()

        assertEquals(VoiceRecorderState.Idle, recorder.resume())
    }

    @Test
    fun `resume on a Recording take that was never paused is a safe no-op`() = runTest {
        // Same reasoning as the pause idempotence test above: `Recording` carries no data either,
        // so the count is what actually proves the engine was never asked to resume.
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()
        recorder.start()

        val result = recorder.resume()

        assertEquals(VoiceRecorderState.Recording, result)
        assertEquals(0, fake.resumeCount)
    }

    @Test
    fun `resume on an already-Stopped take is a safe no-op`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 3_000
        val stopped = recorder.stop()

        assertEquals(stopped, recorder.resume())
    }

    @Test
    fun `resume on an already-Cancelled take is a safe no-op`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.cancel()

        assertEquals(VoiceRecorderState.Cancelled, recorder.resume())
    }

    @Test
    fun `elapsedMs excludes a single paused span`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.pause()
        clockMs = 5_000
        recorder.resume()
        clockMs = 7_000

        // 2s active before the pause, 2s active after the resume — the 3s paused span excluded.
        assertEquals(4_000L, recorder.elapsedMs())
    }

    @Test
    fun `elapsedMs reflects a still-open pause without needing a resume first`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.pause()
        clockMs = 10_000

        // No resume call at all — the 8s since pause is still an open span, not yet folded into
        // the accumulated total, but excluded either way.
        assertEquals(2_000L, recorder.elapsedMs())
    }

    @Test
    fun `elapsedMs excludes several pause-resume cycles`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 1_000
        recorder.pause()
        clockMs = 4_000
        recorder.resume()
        clockMs = 5_000
        recorder.pause()
        clockMs = 9_000
        recorder.resume()
        clockMs = 11_000

        // 1s + 1s + 2s = 4s active; the two paused spans (3s, 4s) both excluded.
        assertEquals(4_000L, recorder.elapsedMs())
    }

    @Test
    fun `stop from Paused lands in Stopped with duration excluding the paused span`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.pause()
        clockMs = 6_000

        val result = recorder.stop()

        assertTrue(result is VoiceRecorderState.Stopped)
        assertEquals(2_000L, (result as VoiceRecorderState.Stopped).durationMs)
    }

    @Test
    fun `stop from Paused under the keep threshold discards the file same as from Recording`() = runTest {
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()
        recorder.start()
        clockMs = 300
        recorder.pause()
        clockMs = 50_000

        val result = recorder.stop()

        assertEquals(VoiceRecorderState.Idle, result)
        assertFalse(fake.lastFile!!.exists())
    }

    @Test
    fun `cancel from Paused stops the engine, deletes the file, and lands in Cancelled`() = runTest {
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.pause()

        val result = recorder.cancel()

        assertEquals(VoiceRecorderState.Cancelled, result)
        assertFalse(fake.lastFile!!.exists())
        assertTrue(fake.released)
    }

    @Test
    fun `a take paused for longer than five minutes total never reaches the cap`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 60_000
        recorder.pause()
        clockMs += 6 * 60 * 1_000L

        assertEquals(60_000L, recorder.elapsedMs())
        assertTrue(recorder.elapsedMs() < VOICE_NOTE_MAX_DURATION_MS)
    }

    @Test
    fun `five minutes of active recording across several resumes reaches the cap`() = runTest {
        val recorder = recorder()
        recorder.start()
        // Two active spans totalling five minutes, split by a long pause in between — neither
        // span alone reaches the cap, only their sum does.
        clockMs = 3 * 60 * 1_000L
        recorder.pause()
        clockMs += 60 * 60 * 1_000L
        recorder.resume()
        clockMs += 2 * 60 * 1_000L

        assertEquals(VOICE_NOTE_MAX_DURATION_MS, recorder.elapsedMs())
    }

    @Test
    fun `a hard failure on pause deletes the file and returns to Idle`() = runTest {
        val fake = FakeVoiceRecorderEngine(failOnPause = true)
        engine = fake
        val recorder = recorder()
        recorder.start()

        val result = recorder.pause()

        assertEquals(VoiceRecorderState.Idle, result)
        assertFalse(fake.lastFile!!.exists())
        assertTrue(fake.released)
    }

    @Test
    fun `a hard failure on resume deletes the file and returns to Idle`() = runTest {
        val fake = FakeVoiceRecorderEngine(failOnResume = true)
        engine = fake
        val recorder = recorder()
        recorder.start()
        recorder.pause()

        val result = recorder.resume()

        assertEquals(VoiceRecorderState.Idle, result)
        assertFalse(fake.lastFile!!.exists())
        assertTrue(fake.released)
    }

    // ---------------------------------------------------------------- waveform

    @Test
    fun `maxAmplitude reads the engine while Recording`() = runTest {
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()
        recorder.start()
        fake.amplitude = 12_345

        assertEquals(12_345, recorder.maxAmplitude())
    }

    @Test
    fun `maxAmplitude is null while Paused — the platform leaves it undefined there`() = runTest {
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()
        recorder.start()
        fake.amplitude = 9_000
        recorder.pause()

        assertEquals(null, recorder.maxAmplitude())
    }

    @Test
    fun `maxAmplitude is null on Idle`() {
        val recorder = recorder()

        assertEquals(null, recorder.maxAmplitude())
    }

    @Test
    fun `maxAmplitude is null once Stopped`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 3_000
        recorder.stop()

        assertEquals(null, recorder.maxAmplitude())
    }

    @Test
    fun `maxAmplitude is null once Cancelled`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.cancel()

        assertEquals(null, recorder.maxAmplitude())
    }

    @Test
    fun `permission denied signals, never silently doing nothing`() {
        var grantedCalled = false
        var deniedCalled = false

        onRecordAudioPermissionResult(granted = false, onGranted = { grantedCalled = true }, onDenied = { deniedCalled = true })

        assertFalse(grantedCalled)
        assertTrue(deniedCalled)
    }

    @Test
    fun `permission granted proceeds, not the denial signal`() {
        var grantedCalled = false
        var deniedCalled = false

        onRecordAudioPermissionResult(granted = true, onGranted = { grantedCalled = true }, onDenied = { deniedCalled = true })

        assertTrue(grantedCalled)
        assertFalse(deniedCalled)
    }

    @Test
    fun `stopAndClaim hands off the file once, resets to Idle, and returns null to a second caller`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_500

        val first = recorder.stopAndClaim()
        val second = recorder.stopAndClaim()

        assertTrue(first != null && first.file.exists())
        assertEquals(null, second)
        assertEquals(VoiceRecorderState.Idle, recorder.current.value)
    }

    @Test
    fun `cancel after stopAndClaim is a no-op and keeps the claimed file intact`() = runTest {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_500
        val claimed = recorder.stopAndClaim()!!

        val afterCancel = recorder.cancel()

        assertEquals(VoiceRecorderState.Idle, afterCancel)
        assertTrue("late cancel must not delete a file already handed to the outbox", claimed.file.exists())
    }
}
