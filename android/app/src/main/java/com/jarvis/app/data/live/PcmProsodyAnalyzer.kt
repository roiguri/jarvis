package com.jarvis.app.data.live

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Immutable snapshot of causal speech prosody extracted from Jarvis's outgoing 24 kHz PCM16 voice.
 *
 * Matches `avatar/contract.json` (`v2.1.0`):
 * - [energy]: 0..100 causal loudness envelope (40ms attack / 85ms release)
 * - [widthBias]: 0..1 2-band spectral vowel balance (0 = round O/U, 1 = wide E/I/S)
 * - [pitchNorm]: -1..+1 normalized F0 pitch relative to the speaker's running baseline
 */
data class ProsodySnapshot(
    val energy: Float = 0f,
    val widthBias: Float = 0.5f,
    val pitchNorm: Float = 0f,
)

/**
 * Pure-Kotlin, zero-allocation-per-sample causal prosody analyzer for 24 kHz mono PCM16 audio.
 *
 * Thread-safe: [feedPcm16] is typically called from the WebSocket audio thread while [sample]
 * is polled from the Compose `withFrameNanos` UI loop.
 */
class PcmProsodyAnalyzer(
    private val sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
) {
    private val lock = Any()

    // 42.7ms rolling window (1024 samples at 24 kHz) — captures 4+ cycles of a 100 Hz voice.
    private val windowSize: Int = ((sampleRateHz * 0.0427f).toInt()).coerceIn(256, 2048)
    private val ring = FloatArray(windowSize)
    private var ringPos = 0
    private var ringFilled = 0

    // Scratch buffers reused across calls to keep GC pressure near zero.
    private val ordered = FloatArray(windowSize)
    private val decimated = FloatArray(windowSize / 2 + 1)

    // Envelope & prosody state.
    private var adaptivePeak = INITIAL_ADAPTIVE_PEAK
    private var envelope = 0f
    private var widthSmooth = 0.5f
    private var f0Base = DEFAULT_F0_BASE_HZ
    private var pitchSmooth = 0f
    private var lastFeedNanos = 0L

    // Representative Goertzel probe frequencies (Hz) for 2-band vowel width:
    // Low formant band (200–900 Hz, round O/U) vs High formant band (1200–3500 Hz, wide E/I/S).
    private val lowBandCoeffs = buildGoertzelCoeffs(floatArrayOf(260f, 440f, 650f, 850f))
    private val highBandCoeffs = buildGoertzelCoeffs(floatArrayOf(1350f, 1850f, 2450f, 3200f))

    private fun buildGoertzelCoeffs(freqsHz: FloatArray): FloatArray = FloatArray(freqsHz.size) { i ->
        val omega = 2.0 * PI * freqsHz[i].toDouble() / sampleRateHz.toDouble()
        (2.0 * cos(omega)).toFloat()
    }

    /** Feed raw little-endian 16-bit mono PCM bytes from Gemini 4 Live. */
    fun feedPcm16(pcmBytes: ByteArray, nowNanos: Long = System.nanoTime()) {
        val sampleCount = pcmBytes.size / 2
        if (sampleCount <= 0) return
        val samples = FloatArray(sampleCount)
        for (i in 0 until sampleCount) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val s = (hi shl 8) or lo
            samples[i] = s / 32768f
        }
        feedSamples(samples, nowNanos)
    }

    /** Feed normalized [-1f, 1f] mono float samples. */
    fun feedSamples(samples: FloatArray, nowNanos: Long = System.nanoTime()) {
        if (samples.isEmpty()) return
        synchronized(lock) {
            // Chunk duration drives dt-independent smoothing.
            val chunkDt = (samples.size.toFloat() / sampleRateHz.toFloat()).coerceIn(0.005f, 0.12f)
            var sumSq = 0.0
            for (s in samples) {
                sumSq += (s * s).toDouble()
                ring[ringPos] = s
                ringPos = (ringPos + 1) % windowSize
                if (ringFilled < windowSize) ringFilled++
            }
            lastFeedNanos = nowNanos

            val rms = sqrt(sumSq / samples.size.toDouble()).toFloat()
            if (rms > adaptivePeak) {
                adaptivePeak = rms
            } else {
                adaptivePeak = max(MIN_ADAPTIVE_PEAK, adaptivePeak * 0.996f.pow(chunkDt * 60f))
            }

            val floor = adaptivePeak * 0.10f
            val norm = if (adaptivePeak > floor) max(0f, (rms - floor) / (adaptivePeak - floor)) else 0f
            val target = min(1f, norm.pow(0.80f))
            val alpha = if (target > envelope) {
                1f - exp(-chunkDt / ATTACK_SEC)
            } else {
                1f - exp(-chunkDt / RELEASE_SEC)
            }
            envelope += alpha * (target - envelope)
            if (envelope < 0.004f) envelope = 0f

            // Populate contiguous analysis window when we have enough samples.
            val n = ringFilled
            if (n >= 128) {
                val start = if (ringFilled < windowSize) 0 else ringPos
                for (i in 0 until n) {
                    ordered[i] = ring[(start + i) % windowSize]
                }

                // 2-band vowel width via Goertzel probe energies.
                val loAvg = averageBandMagnitude(ordered, n, lowBandCoeffs)
                val hiAvg = averageBandMagnitude(ordered, n, highBandCoeffs)
                val rawWidth = (hiAvg + 0.03f) / (loAvg + hiAvg + 0.06f)
                val wAlpha = 1f - exp(-chunkDt / WIDTH_SMOOTH_SEC)
                widthSmooth += wAlpha * (rawWidth.coerceIn(0f, 1f) - widthSmooth)

                // Normalized autocorrelation F0 pitch relative to running baseline.
                var pTgt = 0f
                if (rms > floor * 1.4f && n >= 256) {
                    val f0 = estimateF0Hz(ordered, n)
                    if (f0 != null) {
                        f0Base += (1f - exp(-chunkDt / F0_BASELINE_SEC)) * (f0 - f0Base)
                        val span = max(20f, 0.28f * f0Base)
                        pTgt = ((f0 - f0Base) / span).coerceIn(-1f, 1f)
                    }
                }
                pitchSmooth += (1f - exp(-chunkDt / PITCH_SMOOTH_SEC)) * (pTgt - pitchSmooth)
            }
        }
    }

    /**
     * Returns the current [ProsodySnapshot], applying smooth release decay if no audio chunks
     * have arrived recently (e.g. pause between utterances or end of turn).
     */
    fun sample(dtSec: Float, nowNanos: Long = System.nanoTime()): ProsodySnapshot {
        val dt = dtSec.coerceIn(0f, 0.06f)
        synchronized(lock) {
            val staleNs = if (lastFeedNanos == 0L) Long.MAX_VALUE else nowNanos - lastFeedNanos
            if (staleNs > STALE_RELEASE_NANOS && dt > 0f) {
                val rel = 1f - exp(-dt / RELEASE_SEC)
                envelope += rel * (0f - envelope)
                if (envelope < 0.004f) envelope = 0f
                pitchSmooth += (1f - exp(-dt / PITCH_SMOOTH_SEC)) * (0f - pitchSmooth)
            }
            return ProsodySnapshot(
                energy = (envelope * 100f).coerceIn(0f, 100f),
                widthBias = widthSmooth.coerceIn(0f, 1f),
                pitchNorm = pitchSmooth.coerceIn(-1f, 1f),
            )
        }
    }

    /** Immediately zero mouth/pitch state (called on barge-in interruption or session end). */
    fun reset(resetBaseline: Boolean = false) {
        synchronized(lock) {
            envelope = 0f
            pitchSmooth = 0f
            widthSmooth = 0.5f
            ringPos = 0
            ringFilled = 0
            lastFeedNanos = 0L
            if (resetBaseline) {
                adaptivePeak = INITIAL_ADAPTIVE_PEAK
                f0Base = DEFAULT_F0_BASE_HZ
            }
        }
    }

    private fun averageBandMagnitude(buf: FloatArray, n: Int, coeffs: FloatArray): Float {
        var total = 0f
        for (coeff in coeffs) {
            var s0 = 0f
            var s1 = 0f
            var s2 = 0f
            for (i in 0 until n) {
                s0 = buf[i] + coeff * s1 - s2
                s2 = s1
                s1 = s0
            }
            val power = s1 * s1 + s2 * s2 - coeff * s1 * s2
            total += sqrt(max(0f, power)) / n.toFloat()
        }
        return total / coeffs.size.toFloat()
    }

    private fun estimateF0Hz(buf: FloatArray, n: Int): Float? {
        val step = if (sampleRateHz >= 20_000) 2 else 1
        val effSr = sampleRateHz.toFloat() / step.toFloat()
        val m = n / step
        if (m < 64) return null

        var mean = 0f
        for (i in 0 until m) mean += buf[i * step]
        mean /= m.toFloat()

        var totalE = 0f
        for (i in 0 until m) {
            val v = buf[i * step] - mean
            decimated[i] = v
            totalE += v * v
        }
        if (totalE < 1e-4f) return null

        val lagMin = max(1, (effSr / MAX_F0_HZ).toInt())
        val lagMax = min(m - 24, (effSr / MIN_F0_HZ).toInt())
        if (lagMax <= lagMin) return null

        var bestLag = -1
        var bestNorm = 0f
        for (lag in lagMin..lagMax) {
            var sum = 0f
            var e0 = 0f
            var eLag = 0f
            val limit = m - lag
            for (i in 0 until limit) {
                val a = decimated[i]
                val b = decimated[i + lag]
                sum += a * b
                e0 += a * a
                eLag += b * b
            }
            val denom = sqrt(max(1e-12f, e0 * eLag))
            val norm = sum / denom
            if (norm > bestNorm) {
                bestNorm = norm
                bestLag = lag
            }
        }
        if (bestLag < 0 || bestNorm < MIN_AUTOCORR_CONFIDENCE) return null
        return effSr / bestLag.toFloat()
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE_HZ = 24_000
        private const val INITIAL_ADAPTIVE_PEAK = 0.12f
        private const val MIN_ADAPTIVE_PEAK = 0.025f
        private const val DEFAULT_F0_BASE_HZ = 135f
        private const val ATTACK_SEC = 0.040f
        private const val RELEASE_SEC = 0.085f
        private const val WIDTH_SMOOTH_SEC = 0.070f
        private const val F0_BASELINE_SEC = 1.8f
        private const val PITCH_SMOOTH_SEC = 0.110f
        private const val MIN_F0_HZ = 75f
        private const val MAX_F0_HZ = 340f
        private const val MIN_AUTOCORR_CONFIDENCE = 0.42f
        private const val STALE_RELEASE_NANOS = 90_000_000L // 90ms without new audio chunks
    }
}
