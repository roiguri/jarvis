package com.jarvis.app.data.live

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-duplex Android 15+ (`minSdk 35`) VoIP audio engine for Jarvis Live Mode:
 * - Captures 16 kHz mono PCM16 with [MediaRecorder.AudioSource.VOICE_COMMUNICATION]
 *   and hardware [AcousticEchoCanceler] attached to the capture session.
 * - Plays 24 kHz mono PCM16 on [AudioAttributes.USAGE_VOICE_COMMUNICATION] (the voice-call
 *   stream Telecom expects) so hardware AEC subtracts Jarvis's own voice for hands-free barge-in.
 *
 * Owns no routing, audio focus or call mode: the session is a Telecom call ([LiveTelecom]), and
 * Telecom picks the output device and holds the call for a phone call. The engine only follows:
 * [setHeld] silences both directions, [setLocalEffects] drops the phone's own voice processing
 * on a Bluetooth headset that does its own.
 */
class LiveAudioEngine(
    private val context: Context,
    private val onMicChunk: (ByteArray) -> Unit,
    private val onMicLevel: (Float) -> Unit = {},
) {
    private val running = AtomicBoolean(false)
    private val userMuted = AtomicBoolean(false)
    private val held = AtomicBoolean(false)
    private val playbackLock = Any()

    private var record: AudioRecord? = null
    @Volatile private var aec: AcousticEchoCanceler? = null
    @Volatile private var ns: NoiseSuppressor? = null
    private var track: AudioTrack? = null
    private var captureThread: Thread? = null

    @Volatile private var localEffects = true

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            running.set(false)
            return false
        }
        return try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()

            val minRecBuf = AudioRecord.getMinBufferSize(
                MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(MIC_CHUNK_BYTES * 4)

            val audioRecord = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minRecBuf,
            )
            if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                audioRecord.release()
                stop()
                return false
            }
            record = audioRecord

            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(audioRecord.audioSessionId)?.apply { enabled = localEffects }
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(audioRecord.audioSessionId)?.apply { enabled = localEffects }
            }
            // Deliberately omit AutomaticGainControl: hardware AGC boosts quiet room hiss during
            // pauses, which triggers multilingual ASR hallucinations on Gemini Live.

            val minTrackBuf = AudioTrack.getMinBufferSize(
                PLAYBACK_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(9600)

            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(PLAYBACK_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(minTrackBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = audioTrack
            audioTrack.play()

            audioRecord.startRecording()
            captureThread = Thread(::captureLoop, "jarvis-live-mic").apply { start() }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start LiveAudioEngine", t)
            stop()
            false
        }
    }

    fun setMuted(muted: Boolean) {
        userMuted.set(muted)
    }

    /** On hold for a phone call: nothing captured, nothing played, queued speech dropped. */
    fun setHeld(isHeld: Boolean) {
        if (held.getAndSet(isHeld) != isHeld && isHeld) flushPlayback()
    }

    /**
     * Bluetooth HFP headsets run their own echo cancelling and noise suppression; doubling it
     * clips consonants, so the phone's effects run only on the speaker, earpiece and wired.
     */
    fun setLocalEffects(enabled: Boolean) {
        localEffects = enabled
        runCatching { aec?.enabled = enabled }
        runCatching { ns?.enabled = enabled }
    }

    fun writePlayback(pcm24k: ByteArray) {
        if (!running.get() || held.get() || pcm24k.isEmpty()) return
        synchronized(playbackLock) {
            val t = track ?: return
            if (t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                runCatching { t.play() }
            }
            t.write(pcm24k, 0, pcm24k.size)
        }
    }

    fun flushPlayback() {
        synchronized(playbackLock) {
            val t = track ?: return
            runCatching {
                t.pause()
                t.flush()
                if (running.get() && !held.get()) t.play()
            }
        }
    }

    fun stop() {
        running.set(false)
        held.set(false)
        // Stop AudioRecord FIRST to unblock any blocking read() on captureThread immediately,
        // before joining the thread and releasing native AudioRecord / effect handles.
        val rec = record
        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
        }
        try {
            captureThread?.interrupt()
            captureThread?.join(500)
        } catch (_: InterruptedException) {
        } finally {
            captureThread = null
        }

        try {
            aec?.release()
        } catch (_: Throwable) {
        } finally {
            aec = null
        }

        try {
            ns?.release()
        } catch (_: Throwable) {
        } finally {
            ns = null
        }

        try {
            rec?.release()
        } catch (_: Throwable) {
        } finally {
            record = null
        }

        synchronized(playbackLock) {
            try {
                track?.let {
                    runCatching { it.pause(); it.flush(); it.stop() }
                    it.release()
                }
            } catch (_: Throwable) {
            } finally {
                track = null
            }
        }
    }

    private fun captureLoop() {
        val buf = ByteArray(MIC_CHUNK_BYTES)
        var gateHangover = 0
        while (running.get()) {
            val rec = record ?: break
            val read = rec.read(buf, 0, buf.size)
            if (read < 0) {
                Log.w(TAG, "AudioRecord.read failed with error=$read; stopping capture loop")
                break
            }
            if (read == 0) continue
            if (userMuted.get() || held.get()) {
                gateHangover = 0
                onMicLevel(0f)
                continue
            }
            val rawRms = computeRawPcm16Rms(buf, read)
            if (rawRms >= NOISE_GATE_RMS) {
                gateHangover = NOISE_GATE_HANGOVER_CHUNKS
            } else if (gateHangover > 0) {
                gateHangover -= 1
            }
            if (gateHangover > 0) {
                onMicLevel((rawRms * 5.5f).coerceIn(0f, 1f))
                onMicChunk(buf.copyOf(read))
            } else {
                // Zero-fill quiet room hiss instead of dropping packets: server-side VAD requires
                // a continuous PCM stream to detect end-of-speech promptly.
                onMicLevel(0f)
                onMicChunk(ByteArray(read))
            }
        }
        onMicLevel(0f)
    }

    private fun computeRawPcm16Rms(bytes: ByteArray, length: Int): Float {
        val samples = length / 2
        if (samples <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i + 1 < length) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample / 32768.0
            sumSq += norm * norm
            i += 2
        }
        return kotlin.math.sqrt(sumSq / samples).toFloat()
    }

    companion object {
        private const val TAG = "LiveAudioEngine"
        const val MIC_SAMPLE_RATE = 16_000
        const val PLAYBACK_SAMPLE_RATE = 24_000
        // 40 ms chunks at 16 kHz * 2 bytes/sample = 1280 bytes
        const val MIC_CHUNK_BYTES = 1280
        // ~-42 dBFS floor: passes soft speech while zeroing idle room hiss; 400 ms hangover keeps word endings intact.
        private const val NOISE_GATE_RMS = 0.008f
        private const val NOISE_GATE_HANGOVER_CHUNKS = 10
    }
}
