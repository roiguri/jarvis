package com.jarvis.app.data.voice

/** How many bars the locked bar's waveform keeps on screen at once — the mock's own count. Every
 * bar is one [VOICE_WAVEFORM_POLLS_PER_BAR] group folded down by [peakBarHeight], so the window's
 * whole depth in time is roughly bar-count × group-span, not bar-count × one poll. */
internal const val VOICE_WAVEFORM_BAR_COUNT = 18

/** How often the waveform poller reads [VoiceRecorder.maxAmplitude] — roughly 16 Hz, the rate a
 * span this file folds into one bar is meant to read as live rather than a slideshow. */
internal const val VOICE_WAVEFORM_POLL_MS = 62L

/** How many consecutive polls fold into one bar, cycled 3-then-2 rather than a fixed count: at
 * [VOICE_WAVEFORM_POLL_MS] that averages 2.5 polls (~155 ms) per bar, close to the ~150 ms/bar a
 * single fixed count of 2 or 3 alone would over- or undershoot. One bar per single poll gave the
 * strip only ~1.1s of memory (18 × 62 ms) — short enough that an ordinary pause in speech could
 * flush the whole window; grouping stretches that to ~2.7s (18 × ~155 ms) without changing the
 * mock's own bar count. */
internal val VOICE_WAVEFORM_POLLS_PER_BAR = intArrayOf(3, 2)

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

/**
 * Folds one poll span's raw [VoiceRecorder.maxAmplitude] readings into the single bar height the
 * span draws as — the loudest reading in the span, never the mean: a mean washes out a spoken
 * transient against its own span's quieter neighbours, which is exactly the "everything looks the
 * same height" flaw a voice-memo waveform does not have. [rawAmplitudes] is never empty in
 * practice — the poller only ever closes a span once it holds at least one real reading, the same
 * "skip rather than fabricate" rule that already keeps a fully-paused span from reaching here at
 * all — but a short, partial span (the last few polls before a take ends) folds down the same way
 * a full one does; there is nothing here that needs a full [VOICE_WAVEFORM_POLLS_PER_BAR] group to
 * behave correctly.
 */
internal fun peakBarHeight(rawAmplitudes: List<Int>): Float =
    normalizedBarHeight(rawAmplitudes.max())
