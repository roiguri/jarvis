package com.jarvis.app.data.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/** [normalizedBarHeight] — a raw `MediaRecorder.getMaxAmplitude()` reading turned into a 0f..1f
 * bar height. */
class WaveformTest {

    @Test
    fun `silence normalizes to zero`() {
        assertEquals(0f, normalizedBarHeight(0), 0f)
    }

    @Test
    fun `a mid-range reading normalizes proportionally`() {
        // Half of 32767, rounded down — proportional within a hair of 0.5.
        assertEquals(0.5f, normalizedBarHeight(16_384), 0.001f)
    }

    @Test
    fun `the documented ceiling normalizes to one`() {
        assertEquals(1f, normalizedBarHeight(32_767), 0f)
    }

    @Test
    fun `a reading past the documented ceiling still clips to one`() {
        // The platform makes no promise a reading never exceeds its own documented ceiling.
        assertEquals(1f, normalizedBarHeight(40_000), 0f)
    }
}
