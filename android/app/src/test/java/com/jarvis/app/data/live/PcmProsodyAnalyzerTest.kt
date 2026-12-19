package com.jarvis.app.data.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class PcmProsodyAnalyzerTest {

    private fun synthSinePcm16(freqHz: Float, durationSec: Float, amp: Float = 0.6f, sr: Int = 24_000): ByteArray {
        val count = (sr * durationSec).toInt()
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            val s = (sin(2.0 * PI * freqHz * i / sr) * amp * 32767.0).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun silenceStaysAtZeroEnergy() {
        val analyzer = PcmProsodyAnalyzer()
        val silence = ByteArray(24_000 / 25 * 2) // 40ms of zeros
        var now = 1_000_000_000L
        repeat(10) {
            analyzer.feedPcm16(silence, now)
            now += 40_000_000L
        }
        val snap = analyzer.sample(0.016f, now)
        assertEquals(0f, snap.energy, 0.01f)
    }

    @Test
    fun speechRaisesEnergyAndDecaysCleanlyWhenStale() {
        val analyzer = PcmProsodyAnalyzer()
        val chunk = synthSinePcm16(freqHz = 180f, durationSec = 0.04f, amp = 0.5f)
        var now = 1_000_000_000L
        repeat(6) {
            analyzer.feedPcm16(chunk, now)
            now += 40_000_000L
        }
        val active = analyzer.sample(0.016f, now)
        assertTrue("Expected high energy during speech, got ${active.energy}", active.energy > 60f)

        // Advance 500ms without new audio chunks -> energy should decay smoothly near zero.
        now += 150_000_000L
        var decayed = active
        repeat(35) {
            decayed = analyzer.sample(0.016f, now)
            now += 16_000_000L
        }
        assertTrue("Expected decayed energy < 5, got ${decayed.energy}", decayed.energy < 5f)
    }

    @Test
    fun spectralWidthDistinguishesLowVsHighFormants() {
        val lowAnalyzer = PcmProsodyAnalyzer()
        val highAnalyzer = PcmProsodyAnalyzer()
        val lowChunk = synthSinePcm16(freqHz = 440f, durationSec = 0.05f, amp = 0.5f)
        val highChunk = synthSinePcm16(freqHz = 2450f, durationSec = 0.05f, amp = 0.5f)

        var now = 1_000_000_000L
        repeat(8) {
            lowAnalyzer.feedPcm16(lowChunk, now)
            highAnalyzer.feedPcm16(highChunk, now)
            now += 50_000_000L
        }
        val lowSnap = lowAnalyzer.sample(0.016f, now)
        val highSnap = highAnalyzer.sample(0.016f, now)
        assertTrue(
            "Expected high-formant widthBias (${highSnap.widthBias}) > low-formant (${lowSnap.widthBias})",
            highSnap.widthBias > lowSnap.widthBias + 0.25f,
        )
    }

    @Test
    fun pitchNormTracksRisingPitchRelativeToBaseline() {
        val analyzer = PcmProsodyAnalyzer()
        val baseChunk = synthSinePcm16(freqHz = 140f, durationSec = 0.05f, amp = 0.5f)
        val highChunk = synthSinePcm16(freqHz = 210f, durationSec = 0.05f, amp = 0.5f)

        var now = 1_000_000_000L
        repeat(15) {
            analyzer.feedPcm16(baseChunk, now)
            now += 50_000_000L
        }
        val basePitch = analyzer.sample(0.016f, now).pitchNorm

        repeat(6) {
            analyzer.feedPcm16(highChunk, now)
            now += 50_000_000L
        }
        val highPitch = analyzer.sample(0.016f, now).pitchNorm
        assertTrue(
            "Expected rising pitchNorm ($highPitch) > baseline ($basePitch)",
            highPitch > basePitch + 0.3f,
        )
    }

    @Test
    fun resetClearsEnvelopeImmediately() {
        val analyzer = PcmProsodyAnalyzer()
        val chunk = synthSinePcm16(freqHz = 180f, durationSec = 0.05f, amp = 0.6f)
        analyzer.feedPcm16(chunk, 1_000_000_000L)
        assertTrue(analyzer.sample(0.016f, 1_000_000_000L).energy > 10f)

        analyzer.reset()
        val after = analyzer.sample(0.016f, 1_000_000_000L)
        assertEquals(0f, after.energy, 0.001f)
        assertEquals(0f, after.pitchNorm, 0.001f)
    }
}
