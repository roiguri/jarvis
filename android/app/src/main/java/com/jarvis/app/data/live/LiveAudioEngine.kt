package com.jarvis.app.data.live

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-duplex Android 15+ (`minSdk 35`) VoIP audio engine for Jarvis Live Mode:
 * - Captures 16 kHz mono PCM16 with [MediaRecorder.AudioSource.VOICE_COMMUNICATION]
 *   and hardware [AcousticEchoCanceler] attached to the capture session.
 * - Plays 24 kHz mono PCM16 on [AudioAttributes.USAGE_VOICE_COMMUNICATION] so
 *   hardware AEC subtracts Jarvis's own voice for true hands-free speakerphone barge-in.
 * - Uses API 31+ [AudioManager.getAvailableCommunicationDevices] and
 *   [AudioManager.setCommunicationDevice] (defaulting to Bluetooth if available
 *   and permitted, otherwise Speakerphone, with Earpiece toggle support).
 * - Handles phone calls cleanly:
 *   - Ringing (`AUDIOFOCUS_LOSS_TRANSIENT`): mutes mic & pauses playback while WS stays open.
 *   - Answered call (`MODE_IN_CALL` via [AudioManager.OnModeChangedListener]) or permanent
 *     `AUDIOFOCUS_LOSS`: invokes [onExternalCallAnswered] to cleanly end the Live session.
 */
class LiveAudioEngine(
    private val context: Context,
    private val onMicChunk: (ByteArray) -> Unit,
    private val onMicLevel: (Float) -> Unit = {},
    private val onRingMuteChanged: (Boolean) -> Unit,
    private val onExternalCallAnswered: () -> Unit,
    private val onRouteChanged: (LiveAudioRoute, Boolean, List<LiveAudioOption>) -> Unit,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val running = AtomicBoolean(false)
    private val userMuted = AtomicBoolean(false)
    private val ringMuted = AtomicBoolean(false)
    private val playbackLock = Any()

    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null
    private var track: AudioTrack? = null
    private var captureThread: Thread? = null
    private var focusRequest: AudioFocusRequest? = null
    private var modeListener: AudioManager.OnModeChangedListener? = null
    private var commDeviceListener: AudioManager.OnCommunicationDeviceChangedListener? = null
    private val modeExecutor = Executors.newSingleThreadExecutor()
    private var preferredRoute: LiveAudioRoute = LiveAudioRoute.SPEAKER

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                ringMuted.set(true)
                flushPlayback()
                onRingMuteChanged(true)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (ringMuted.compareAndSet(true, false)) {
                    onRingMuteChanged(false)
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                onExternalCallAnswered()
            }
        }
    }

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

            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req)

            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            val listener = AudioManager.OnModeChangedListener { mode ->
                if (mode == AudioManager.MODE_IN_CALL && running.get()) {
                    onExternalCallAnswered()
                }
            }
            modeListener = listener
            audioManager.addOnModeChangedListener(modeExecutor, listener)

            val devListener = AudioManager.OnCommunicationDeviceChangedListener { device ->
                if (!running.get()) return@OnCommunicationDeviceChangedListener
                val actual = deviceToRoute(device)
                val enableFx = (actual != LiveAudioRoute.BLUETOOTH)
                runCatching { aec?.enabled = enableFx }
                runCatching { ns?.enabled = enableFx }
                runCatching { agc?.enabled = enableFx }
                val devices = availableDevicesSafe()
                val hasBt = devices.any { isBluetoothDevice(it) }
                onRouteChanged(actual, hasBt, buildAudioOptions(device, actual, devices))
            }
            commDeviceListener = devListener
            audioManager.addOnCommunicationDeviceChangedListener(modeExecutor, devListener)

            // Route communication device BEFORE opening AudioRecord/AudioTrack so
            // both mic and playback bind to the same hardware endpoint (fixes BT
            // mic vs phone speaker split on Android 15).
            applyInitialRoute()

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

            val enableLocalFx = (preferredRoute != LiveAudioRoute.BLUETOOTH)
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(audioRecord.audioSessionId)?.apply {
                    // Bluetooth HFP headsets have built-in hardware DSP; avoid
                    // double-filtering consonants on BT while keeping local FX on Speaker/Earpiece.
                    enabled = enableLocalFx
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(audioRecord.audioSessionId)?.apply {
                    enabled = enableLocalFx
                }
            }
            if (AutomaticGainControl.isAvailable()) {
                agc = AutomaticGainControl.create(audioRecord.audioSessionId)?.apply {
                    enabled = enableLocalFx
                }
            }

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

    fun writePlayback(pcm24k: ByteArray) {
        if (!running.get() || ringMuted.get() || pcm24k.isEmpty()) return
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
                if (running.get()) t.play()
            }
        }
    }

    fun refreshRoute() {
        if (!running.get()) return
        applyInitialRoute()
    }

    fun refreshOptions() {
        if (!running.get()) return
        val devices = availableDevicesSafe()
        val active = runCatching { audioManager.communicationDevice }.getOrNull()
        val actual = deviceToRoute(active)
        val hasBt = devices.any { isBluetoothDevice(it) }
        onRouteChanged(actual, hasBt, buildAudioOptions(active, actual, devices))
    }

    fun selectOption(option: LiveAudioOption) {
        if (!option.enabled) return
        val devices = availableDevicesSafe()
        val byId = option.deviceId?.let { id -> devices.firstOrNull { it.id == id } }
        preferredRoute = option.route
        applyRoute(option.route, devices, explicitTarget = byId)
    }

    fun cycleRoute(): LiveAudioRoute {
        val devices = availableDevicesSafe()
        val hasBt = devices.any { isBluetoothDevice(it) }
        val next = when (preferredRoute) {
            LiveAudioRoute.BLUETOOTH -> LiveAudioRoute.SPEAKER
            LiveAudioRoute.SPEAKER -> LiveAudioRoute.EARPIECE
            LiveAudioRoute.EARPIECE -> if (hasBt) LiveAudioRoute.BLUETOOTH else LiveAudioRoute.SPEAKER
        }
        preferredRoute = next
        applyRoute(next, devices)
        return next
    }

    fun stop() {
        running.set(false)
        ringMuted.set(false)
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
            agc?.release()
        } catch (_: Throwable) {
        } finally {
            agc = null
        }

        try {
            record?.let {
                if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    runCatching { it.stop() }
                }
                it.release()
            }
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

        try {
            modeListener?.let { audioManager.removeOnModeChangedListener(it) }
        } catch (_: Throwable) {
        } finally {
            modeListener = null
        }

        try {
            commDeviceListener?.let { audioManager.removeOnCommunicationDeviceChangedListener(it) }
        } catch (_: Throwable) {
        } finally {
            commDeviceListener = null
        }

        try {
            audioManager.clearCommunicationDevice()
        } catch (_: Throwable) {
        }

        try {
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (_: Throwable) {
        }

        try {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } catch (_: Throwable) {
        } finally {
            focusRequest = null
        }
    }

    private fun captureLoop() {
        val buf = ByteArray(MIC_CHUNK_BYTES)
        while (running.get()) {
            val rec = record ?: break
            val read = rec.read(buf, 0, buf.size)
            if (read <= 0) continue
            if (userMuted.get() || ringMuted.get()) {
                onMicLevel(0f)
                continue
            }
            onMicLevel(computePcm16Rms(buf, read))
            onMicChunk(buf.copyOf(read))
        }
        onMicLevel(0f)
    }

    private fun computePcm16Rms(bytes: ByteArray, length: Int): Float {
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
        val rms = kotlin.math.sqrt(sumSq / samples).toFloat()
        return (rms * 5.5f).coerceIn(0f, 1f)
    }

    private fun applyInitialRoute() {
        val devices = availableDevicesSafe()
        val hasBt = devices.any { isBluetoothDevice(it) }
        preferredRoute = if (hasBt) LiveAudioRoute.BLUETOOTH else LiveAudioRoute.SPEAKER
        applyRoute(preferredRoute, devices)
    }

    private fun applyRoute(
        route: LiveAudioRoute,
        devices: List<AudioDeviceInfo>,
        explicitTarget: AudioDeviceInfo? = null,
    ) {
        val hasBt = devices.any { isBluetoothDevice(it) }
        val target = explicitTarget ?: when (route) {
            LiveAudioRoute.BLUETOOTH -> devices.firstOrNull { isBluetoothDevice(it) }
                ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            LiveAudioRoute.SPEAKER -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            LiveAudioRoute.EARPIECE -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
        }
        val actualRoute = deviceToRoute(target)
        if (target != null) {
            val ok = runCatching { audioManager.setCommunicationDevice(target) }.getOrDefault(false)
            synchronized(playbackLock) {
                runCatching { track?.preferredDevice = target }
            }
            val enableFx = (actualRoute != LiveAudioRoute.BLUETOOTH)
            runCatching { aec?.enabled = enableFx }
            runCatching { ns?.enabled = enableFx }
            runCatching { agc?.enabled = enableFx }
            Log.i(TAG, "Route -> $actualRoute (device=${target.type}, ok=$ok, avail=${devices.map { it.type }})")
        }
        onRouteChanged(actualRoute, hasBt, buildAudioOptions(target, actualRoute, devices))
    }

    private fun buildAudioOptions(
        activeDevice: AudioDeviceInfo?,
        activeRoute: LiveAudioRoute,
        devices: List<AudioDeviceInfo>,
    ): List<LiveAudioOption> {
        val out = mutableListOf<LiveAudioOption>()
        val btDevices = devices.filter { isBluetoothDevice(it) }
            .distinctBy { it.productName?.toString()?.trim()?.lowercase().orEmpty().ifEmpty { "bt_${it.id}" } }

        if (btDevices.isNotEmpty()) {
            btDevices.forEach { dev ->
                val name = dev.productName?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "Bluetooth"
                val isSelected = activeDevice?.id == dev.id ||
                    (activeDevice == null && activeRoute == LiveAudioRoute.BLUETOOTH && dev == btDevices.first())
                out += LiveAudioOption(
                    deviceId = dev.id,
                    route = LiveAudioRoute.BLUETOOTH,
                    label = name,
                    enabled = true,
                    selected = isSelected,
                )
            }
        } else {
            out += LiveAudioOption(
                deviceId = null,
                route = LiveAudioRoute.BLUETOOTH,
                label = "Bluetooth",
                enabled = false,
                selected = false,
            )
        }

        val speaker = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        out += LiveAudioOption(
            deviceId = speaker?.id,
            route = LiveAudioRoute.SPEAKER,
            label = "Speaker",
            enabled = speaker != null,
            selected = activeRoute == LiveAudioRoute.SPEAKER,
        )

        val earpiece = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
        out += LiveAudioOption(
            deviceId = earpiece?.id,
            route = LiveAudioRoute.EARPIECE,
            label = "Phone",
            enabled = earpiece != null,
            selected = activeRoute == LiveAudioRoute.EARPIECE,
        )
        return out
    }

    private fun deviceToRoute(device: AudioDeviceInfo?): LiveAudioRoute = when (device?.type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET -> LiveAudioRoute.BLUETOOTH
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> LiveAudioRoute.EARPIECE
        else -> LiveAudioRoute.SPEAKER
    }

    private fun availableDevicesSafe(): List<AudioDeviceInfo> {
        val hasBtPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED
        return runCatching {
            audioManager.availableCommunicationDevices.filter { dev ->
                hasBtPerm || !isBluetoothDevice(dev)
            }
        }.getOrDefault(emptyList())
    }

    private fun isBluetoothDevice(dev: AudioDeviceInfo): Boolean =
        dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET

    companion object {
        private const val TAG = "LiveAudioEngine"
        const val MIC_SAMPLE_RATE = 16_000
        const val PLAYBACK_SAMPLE_RATE = 24_000
        // 40 ms chunks at 16 kHz * 2 bytes/sample = 1280 bytes
        const val MIC_CHUNK_BYTES = 1280
    }
}
