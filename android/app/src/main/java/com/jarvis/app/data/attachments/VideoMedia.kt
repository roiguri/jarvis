package com.jarvis.app.data.attachments

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.ui.chat.attachments.TrimRange
import com.jarvis.app.ui.chat.attachments.encodeBlurPreview
import com.jarvis.app.ui.chat.attachments.localFileUri
import com.jarvis.app.ui.chat.attachments.sizeWithinEdge
import com.jarvis.app.ui.chat.attachments.stagedAttachmentFile
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** What the app reads off a video when it is picked or trimmed: its upright size, its length, and
 * a `blur_preview` from its first frame — the passthrough fields the hub carries for any kind. */
data class VideoInfo(val width: Int?, val height: Int?, val durationMs: Int?, val blurPreview: String?)

/**
 * Reads and cuts videos: the platform's `MediaMetadataRetriever` for facts and frames, Media3's
 * `Transformer` for the cut (ARCH §9). Reading is disk and decode work and runs on
 * [ioDispatcher]; the cut is driven from Main, where `Transformer` must be called, and does its
 * own work on threads of its own.
 *
 * A `file://` path and a picker's `content://` URI are both opened through the resolver's file
 * descriptor for reading, and handed to Media3 as a URI, which it resolves itself.
 */
class VideoMedia(
    private val context: Context,
    private val cacheDir: () -> File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : VideoEditor {
    private val resolver: ContentResolver = context.contentResolver

    /** Frames already taken, by URI, time and size — a strip and a poster ask for the same frames
     * again on every recomposition and rotation. Bounded by bytes, not count. */
    private val frames = object : LruCache<String, Bitmap>(FRAME_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    suspend fun probe(uri: String): VideoInfo = withContext(ioDispatcher) {
        runCatching {
            withRetriever(uri) { retriever ->
                val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                // A frame comes back upright, so the size a viewer sees is the stored one turned.
                val turned = rotation % 180 != 0
                val frame = scaledFrame(retriever, 0, POSTER_EDGE)
                VideoInfo(
                    width = if (turned) h else w,
                    height = if (turned) w else h,
                    durationMs = duration?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt(),
                    blurPreview = frame?.let(::encodeBlurPreview),
                )
            }
        }.getOrElse { VideoInfo(null, null, null, null) }
    }

    /** The frame nearest [atMs], no larger than [maxEdge] on its longer side; null when the video
     * cannot be read. */
    suspend fun frame(uri: String, atMs: Long, maxEdge: Int): Bitmap? {
        val key = "$uri@$atMs#$maxEdge"
        frames.get(key)?.let { return it }
        return withContext(ioDispatcher) {
            // Two at a time: a strip asks for ten frames at once, and each holds a hardware
            // decoder while it reads — more than a couple and some come back empty.
            frameReaders.withPermit {
                runCatching { withRetriever(uri) { retriever -> scaledFrame(retriever, atMs, maxEdge) } }.getOrNull()
            }?.also { frames.put(key, it) }
        }
    }

    private val frameReaders = Semaphore(2)

    /**
     * The frame nearest [atMs], scaled to fit [maxEdge] **with its own proportions**: the size
     * asked of the platform is worked out here from the stored size and rotation, rather than
     * trusting it to keep the aspect inside a square box.
     */
    private fun scaledFrame(retriever: MediaMetadataRetriever, atMs: Long, maxEdge: Int): Bitmap? {
        val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
        val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (w == null || h == null || w <= 0 || h <= 0) {
            return retriever.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
        val (uw, uh) = if (rotation % 180 != 0) h to w else w to h
        val fitted = sizeWithinEdge(uw, uh, maxEdge)
        return retriever.getScaledFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, fitted.width, fitted.height)
    }

    /**
     * [original] cut to [range], starting on exactly the frame asked for. Media3's trim
     * optimisation re-encodes from the start to the next keyframe and copies the rest; where the
     * two cannot be stitched it re-encodes the whole cut instead, which is slower — [onProgress]
     * reports 0..1 as it goes. The result is an MP4 the app owns, read back for its size, length
     * and poster like a fresh pick; a cut that fails or is cancelled leaves no file behind.
     */
    override suspend fun trim(original: PendingAttachment, range: TrimRange, onProgress: (Float) -> Unit): PendingAttachment {
        val out = withContext(ioDispatcher) { stagedAttachmentFile(cacheDir(), TRIMMED_VIDEO_CACHE_DIR, "${UUID.randomUUID()}.mp4") }
        try {
            cut(original.uri, range, out, onProgress)
            val facts = probe(localFileUri(out))
            val bytes = withContext(ioDispatcher) { out.length() }
            return original.copy(
                uri = localFileUri(out),
                mimeType = TRIMMED_VIDEO_MIME,
                kind = "file",
                displayName = trimmedDisplayName(original.displayName),
                width = facts.width ?: original.width,
                height = facts.height ?: original.height,
                sizeBytes = bytes,
                durationMs = facts.durationMs,
                blurPreview = facts.blurPreview,
                uploadedId = null,
                progress = null,
            )
        } catch (e: Throwable) {
            withContext(NonCancellable + ioDispatcher) { out.delete() }
            throw e
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun cut(uri: String, range: TrimRange, out: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.Main) {
        val done = CompletableDeferred<Unit>()
        val transformer = Transformer.Builder(context)
            .experimentalSetTrimOptimizationEnabled(true)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    done.complete(Unit)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    done.completeExceptionally(exportException)
                }
            })
            .build()
        val item = MediaItem.Builder()
            .setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(range.startMs)
                    .setEndPositionMs(range.endMs)
                    .build(),
            )
            .build()
        transformer.start(EditedMediaItem.Builder(item).build(), out.path)
        try {
            val holder = ProgressHolder()
            while (withTimeoutOrNull(PROGRESS_POLL_MILLIS) { done.await() } == null) {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
            }
        } catch (e: CancellationException) {
            transformer.cancel()
            throw e
        }
    }

    private inline fun <T> withRetriever(uri: String, block: (MediaMetadataRetriever) -> T): T {
        val retriever = MediaMetadataRetriever()
        try {
            resolver.openFileDescriptor(Uri.parse(uri), "r").use { pfd ->
                requireNotNull(pfd) { "no bytes behind $uri" }
                retriever.setDataSource(pfd.fileDescriptor)
                return block(retriever)
            }
        } finally {
            retriever.release()
        }
    }

    companion object {
        /** The longer side of the frame a poster and its blur preview are taken from. */
        const val POSTER_EDGE = 480
        private const val FRAME_CACHE_BYTES = 24 * 1024 * 1024
        /** How often a running cut's progress is read — the editor shows it as a percentage. */
        private const val PROGRESS_POLL_MILLIS = 250L
        private const val TRIMMED_VIDEO_CACHE_DIR = "trimmed_videos"
        private const val TRIMMED_VIDEO_MIME = "video/mp4"
    }
}

/** What the preview's trim editor needs from the platform — an interface so its orchestration can
 * be tested without a real video. Deleting a cut nothing points at any more goes through
 * [PhotoEditRenderer.discard], which already deletes any file the app owns. */
interface VideoEditor {
    suspend fun trim(original: PendingAttachment, range: TrimRange, onProgress: (Float) -> Unit = {}): PendingAttachment
}

/** The name a trimmed video carries: the original's, as an MP4. */
internal fun trimmedDisplayName(original: String?): String? {
    if (original.isNullOrBlank()) return original
    val dot = original.lastIndexOf('.')
    val stem = if (dot > 0) original.substring(0, dot) else original
    return "$stem.mp4"
}
