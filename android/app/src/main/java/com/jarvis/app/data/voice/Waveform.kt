package com.jarvis.app.data.voice

/** How many bars the locked bar's waveform keeps on screen at once — the mock's own count. Every
 * poll pushes one fresh bar in and drops the oldest, so this is also the window's whole depth in
 * time: at [VOICE_WAVEFORM_POLL_MS]'s own rate, roughly a bar per 1/16th of a second. */
internal const val VOICE_WAVEFORM_BAR_COUNT = 18

/** How often the waveform poller reads [VoiceRecorder.maxAmplitude] — roughly 16 Hz, the rate the
 * bar it drives is meant to read as live rather than a slideshow. */
internal const val VOICE_WAVEFORM_POLL_MS = 62L

/** The ceiling `MediaRecorder.getMaxAmplitude()` is documented against — the loudest a 16-bit PCM
 * sample can register. */
private const val MAX_RECORDER_AMPLITUDE = 32_767

/**
 * Turns one raw [VoiceRecorder.maxAmplitude] reading into a bar height the locked bar's waveform
 * can draw directly: 0f at silence, 1f at the loudest the platform will ever report. Linear
 * against [MAX_RECORDER_AMPLITUDE] rather than perceptual, since nothing here claims to model
 * loudness — it only has to move with the input. Coerced because the platform makes no promise a
 * reading never exceeds its own documented ceiling.
 */
internal fun normalizedBarHeight(rawAmplitude: Int): Float =
    (rawAmplitude.toFloat() / MAX_RECORDER_AMPLITUDE).coerceIn(0f, 1f)
