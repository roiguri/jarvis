package com.jarvis.app.ui.chat.attachments

import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.jarvis.app.data.attachments.VideoMedia
import kotlinx.coroutines.delay

/** How often a playing video reports where it is — often enough for a scrub bar to move smoothly,
 * rarely enough to cost nothing. */
private const val POSITION_POLL_MILLIS = 100L

/**
 * The app's one video reader, provided at the chat screen's root rather than threaded through
 * every row and cell between it and the few places that draw a frame or play a video.
 */
internal val LocalVideoMedia = staticCompositionLocalOf<VideoMedia> {
    error("LocalVideoMedia is provided by ChatScreen")
}

/**
 * A video, played by Media3's ExoPlayer onto a texture surface (ARCH §9). The caller owns
 * play/pause through [playing] and is told where playback is through [onPosition].
 *
 * [rangeMs], when given, bounds playback to that part of the video: it starts there, and on
 * reaching the end — or the video's own end, whichever comes first — it either [loop]s back to the
 * start or pauses and calls [onEnded]. A change to the range (a trim handle dragged) seeks to its
 * new start. The range is held by seeking rather than by clipping the media item, so a handle
 * dragged across the strip moves the playhead instead of re-preparing the player on every step.
 * [seekToMs] moves the playhead when it changes.
 *
 * ExoPlayer loads and decodes on its own threads, so nothing here touches disk on Main. The app
 * leaving the foreground pauses it and calls [onInterrupted], so the caller's own play state
 * stays the truth; after an error it calls [onError] and is left alone.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoSurface(
    uri: String,
    playing: Boolean,
    modifier: Modifier = Modifier,
    rangeMs: LongRange? = null,
    loop: Boolean = false,
    seekToMs: Long? = null,
    onPosition: (Long) -> Unit = {},
    onEnded: () -> Unit = {},
    onError: () -> Unit = {},
    onInterrupted: () -> Unit = {},
) {
    val context = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
        }
    }
    var ready by remember(uri) { mutableStateOf(false) }
    var failed by remember(uri) { mutableStateOf(false) }
    val usable = ready && !failed
    val currentOnPosition by rememberUpdatedState(onPosition)
    val currentOnEnded by rememberUpdatedState(onEnded)
    val currentOnError by rememberUpdatedState(onError)
    val currentOnInterrupted by rememberUpdatedState(onInterrupted)
    val currentRange by rememberUpdatedState(rangeMs)
    val currentLoop by rememberUpdatedState(loop)

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> if (!ready) {
                        currentRange?.let { player.seekTo(it.first) }
                        ready = true
                    }
                    // The video's own end. Inside a loop, back to the range's start and on —
                    // play-when-ready is still set, so the seek alone resumes it.
                    Player.STATE_ENDED -> {
                        val r = currentRange
                        if (currentLoop && r != null) {
                            player.seekTo(r.first)
                        } else {
                            player.playWhenReady = false
                            player.seekTo(r?.first ?: 0)
                            currentOnEnded()
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                failed = true
                currentOnError()
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && player.playWhenReady) {
                player.playWhenReady = false
                currentOnInterrupted()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(usable, playing) {
        if (!usable) return@LaunchedEffect
        if (!playing) {
            player.playWhenReady = false
            return@LaunchedEffect
        }
        currentRange?.let { r ->
            if (player.currentPosition < r.first || player.currentPosition >= r.last) player.seekTo(r.first)
        }
        player.playWhenReady = true
        while (true) {
            val position = player.currentPosition
            currentOnPosition(position)
            val r = currentRange
            if (r != null && position >= r.last) {
                if (currentLoop) {
                    player.seekTo(r.first)
                } else {
                    player.playWhenReady = false
                    currentOnEnded()
                    break
                }
            }
            delay(POSITION_POLL_MILLIS)
        }
    }
    LaunchedEffect(usable, rangeMs?.first) {
        val start = rangeMs?.first ?: return@LaunchedEffect
        if (usable) {
            player.seekTo(start)
            currentOnPosition(start)
        }
    }
    LaunchedEffect(usable, seekToMs) {
        val to = seekToMs ?: return@LaunchedEffect
        if (usable) player.seekTo(to)
    }

    // A texture rather than a SurfaceView: the video sits inside clipped, rounded boxes and a
    // pager, which a SurfaceView's separate window does not follow.
    PlayerSurface(player = player, modifier = modifier, surfaceType = SURFACE_TYPE_TEXTURE_VIEW)
}

/** A frame of the video at [uri], read off the main thread through [LocalVideoMedia]; null until
 * it is read, and if it cannot be. */
@Composable
internal fun rememberVideoFrame(uri: String, atMs: Long = 0, maxEdge: Int = VideoMedia.POSTER_EDGE): ImageBitmap? {
    val media = LocalVideoMedia.current
    val frame by produceState<ImageBitmap?>(initialValue = null, uri, atMs, maxEdge) {
        value = media.frame(uri, atMs, maxEdge)?.asImageBitmap()
    }
    return frame
}

/** A frame of the video, cropped to fill [modifier]'s bounds; draws nothing until it is read. */
@Composable
internal fun VideoFrameImage(uri: String, modifier: Modifier = Modifier, atMs: Long = 0, maxEdge: Int = VideoMedia.POSTER_EDGE) {
    val frame = rememberVideoFrame(uri, atMs, maxEdge) ?: return
    Image(bitmap = frame, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
}
