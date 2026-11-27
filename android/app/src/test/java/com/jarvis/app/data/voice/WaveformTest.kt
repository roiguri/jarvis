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

/** [peakBarHeight] — one poll span's raw readings folded into the single bar height the span
 * draws as. */
class PeakBarHeightTest {

    @Test
    fun `a group of readings yields the peak, not the mean`() {
        // The mean of these three is 400 — normalizedBarHeight(400) would be a different, much
        // smaller number, which is exactly the "washes out the transient" failure this pins.
        assertEquals(normalizedBarHeight(1_000), peakBarHeight(listOf(100, 1_000, 100)), 0f)
    }

    @Test
    fun `a group of silence yields silence`() {
        assertEquals(0f, peakBarHeight(listOf(0, 0, 0)), 0f)
    }

    @Test
    fun `a single-reading partial group folds down the same as a full one`() {
        // The last span before a take ends may hold fewer than a full group's readings — nothing
        // here should need a minimum count to behave.
        assertEquals(normalizedBarHeight(500), peakBarHeight(listOf(500)), 0f)
    }

    @Test
    fun `the peak wins regardless of where it falls in the span`() {
        assertEquals(normalizedBarHeight(2_000), peakBarHeight(listOf(2_000, 50, 75)), 0f)
    }
}
