package com.jarvis.app.data.voice

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * [resolveVoiceNoteDurationMs]'s own fallback logic — the probe's real decoder
 * ([MediaMetadataDurationProbe]) has no JVM counterpart to run it against and is not covered
 * here; what's tested is only the plain "prefer the probe, fall back to elapsed" rule, with a
 * fake [RecordedDurationProbe] standing in the same way [FakeVoiceRecorderEngine] stands in for
 * a real encoder in [VoiceRecorderTest].
 */
class RecordedDurationProbeTest {

    private val file = File("/take.ogg")

    @Test
    fun `the probe's own answer wins when it has one`() {
        val durationMs = resolveVoiceNoteDurationMs(probe = { 2_419L }, file = file, elapsedMs = 2_558L)

        assertEquals(2_419, durationMs)
    }

    @Test
    fun `a probe that returns null falls back to the elapsed estimate`() {
        val durationMs = resolveVoiceNoteDurationMs(probe = { null }, file = file, elapsedMs = 2_558L)

        assertEquals(2_558, durationMs)
    }
}
