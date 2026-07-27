package com.jarvis.app.data.voice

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
) : VoiceRecorderEngine {
    var lastFile: File? = null
        private set
    var released = false
        private set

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
    fun `start moves Idle to Recording`() {
        val recorder = recorder()

        recorder.start()

        assertEquals(VoiceRecorderState.Recording, recorder.current)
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
    fun `stop past the keep threshold lands in Stopped with the file and duration`() {
        val recorder = recorder()

        recorder.start()
        clockMs = 4_200
        val result = recorder.stop()

        assertTrue(result is VoiceRecorderState.Stopped)
        val stopped = result as VoiceRecorderState.Stopped
        assertEquals(4_200L, stopped.durationMs)
        assertTrue(stopped.file.exists())
        assertEquals(result, recorder.current)
    }

    @Test
    fun `a release under the keep threshold discards the file and returns to Idle`() {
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
    fun `stop is idempotent once already Stopped`() {
        val recorder = recorder()
        recorder.start()
        clockMs = 3_000
        val first = recorder.stop()

        val second = recorder.stop()

        assertEquals(first, second)
    }

    @Test
    fun `stop on Idle is a safe no-op`() {
        val recorder = recorder()

        val result = recorder.stop()

        assertEquals(VoiceRecorderState.Idle, result)
    }

    @Test
    fun `starting again after Stopped begins a fresh take`() {
        val recorder = recorder()
        recorder.start()
        clockMs = 3_000
        recorder.stop()

        recorder.start()

        assertEquals(VoiceRecorderState.Recording, recorder.current)
    }

    @Test
    fun `a hard failure on start deletes the temp file and returns to Idle`() {
        val fake = FakeVoiceRecorderEngine(failOnStart = true)
        engine = fake
        val recorder = recorder()

        recorder.start()

        assertEquals(VoiceRecorderState.Idle, recorder.current)
        assertFalse(fake.lastFile!!.exists())
        assertTrue(fake.released)
    }

    @Test
    fun `a hard failure on stop past the keep threshold deletes the temp file and returns to Idle`() {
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
    fun `a sub-second take is discarded even when the engine throws on stop`() {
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
    fun `the cap and a release both calling the same stop is safe`() {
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
    fun `cancel mid-recording stops the engine, deletes the file, and lands in Cancelled`() {
        val fake = FakeVoiceRecorderEngine()
        engine = fake
        val recorder = recorder()

        recorder.start()
        clockMs = 2_000
        val result = recorder.cancel()

        assertEquals(VoiceRecorderState.Cancelled, result)
        assertEquals(result, recorder.current)
        assertFalse(fake.lastFile!!.exists())
        assertTrue(fake.released)
    }

    @Test
    fun `cancel after the cap deletes the already-stopped file`() {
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
    fun `Cancelled is terminal, a later stop cannot revive it`() {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.cancel()

        val result = recorder.stop()

        assertEquals(VoiceRecorderState.Cancelled, result)
    }

    @Test
    fun `cancel on Idle is a safe no-op`() {
        val recorder = recorder()

        val result = recorder.cancel()

        assertEquals(VoiceRecorderState.Idle, result)
    }

    @Test
    fun `cancel is idempotent once already Cancelled`() {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        val first = recorder.cancel()

        val second = recorder.cancel()

        assertEquals(first, second)
    }

    @Test
    fun `starting again after Cancelled begins a fresh take`() {
        val recorder = recorder()
        recorder.start()
        clockMs = 2_000
        recorder.cancel()

        recorder.start()

        assertEquals(VoiceRecorderState.Recording, recorder.current)
    }

    @Test
    fun `a hard failure stopping the engine on cancel still deletes the file`() {
        val fake = FakeVoiceRecorderEngine(failOnStop = true)
        engine = fake
        val recorder = recorder()

        recorder.start()
        clockMs = 2_000
        val result = recorder.cancel()

        assertEquals(VoiceRecorderState.Cancelled, result)
        assertFalse(fake.lastFile!!.exists())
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
}
