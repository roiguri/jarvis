package com.jarvis.app.data.attachments

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import com.jarvis.app.ui.chat.attachments.encodeBlurPreview
import com.jarvis.app.ui.chat.attachments.sizeWithinEdge
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** What the app reads off a video when it is picked: its upright size, its length, and
 * a `blur_preview` from its first frame — the passthrough fields the hub carries for any kind. */
data class VideoInfo(val width: Int?, val height: Int?, val durationMs: Int?, val blurPreview: String?)

/**
 * Reads videos: the platform's `MediaMetadataRetriever` for facts and frames. Reading is disk and
 * decode work and runs on [ioDispatcher]. A `file://` path and a picker's `content://` URI are both
 * opened through the resolver's file descriptor for reading.
 */
class VideoMedia(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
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
    }
}
