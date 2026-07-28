package com.jarvis.app.data.voice

import android.media.MediaMetadataRetriever
import java.io.File

/**
 * Probes an encoded take's own real duration off the platform's decoder metadata — the
 * correction [VoiceRecorder]'s own elapsed-clock estimate needs. `elapsedRealtimeMs() -
 * startedAtMs` starts counting before `MediaRecorder` has actually begun encoding, so it
 * consistently overstates a take by the encoder's own startup lag (measured on-device against
 * the hub's own Ogg granule length for the same files: ~120-140ms high, roughly 5%). Injected
 * rather than called statically — there is no JVM decoder to probe against, so a test supplies a
 * fake instead, the same reasoning [VoiceRecorderEngine] gives [VoiceRecorder]'s own encoder seam.
 */
fun interface RecordedDurationProbe {
    /** Milliseconds, or null if the platform could not determine one — a hard decoder failure
     * folds into the same null, never thrown, since [resolveVoiceNoteDurationMs] treats both
     * identically. */
    fun probe(file: File): Long?
}

/** [RecordedDurationProbe] backed by a real [MediaMetadataRetriever] — never unit-tested
 * directly (there is no JVM decoder to run it against); [resolveVoiceNoteDurationMs]'s own tests
 * inject a fake instead. */
class MediaMetadataDurationProbe : RecordedDurationProbe {
    override fun probe(file: File): Long? = runCatching {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        }
    }.getOrNull()
}

/**
 * The duration a released take reports upstream — [probe]'s own answer when it has one,
 * [elapsedMs] (the recorder's elapsed-clock estimate) otherwise. A probe that fails, or a device
 * whose retriever cannot resolve a duration, is not a reason to lose the field entirely. Pulled
 * out as its own pure function, apart from [RecordedDurationProbe] itself, precisely so the
 * fallback edge is testable without a real decoder — the probe's own correctness is not.
 */
internal fun resolveVoiceNoteDurationMs(probe: RecordedDurationProbe, file: File, elapsedMs: Long): Int =
    (probe.probe(file) ?: elapsedMs).toInt()
