package com.jarvis.app.ui.chat.attachments

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a video page stands: not yet opened, fetching its bytes, ready to play, or unable to. */
private sealed interface VideoPageStage {
    data object Waiting : VideoPageStage
    data class Downloading(val fraction: Float?) : VideoPageStage
    data class Ready(val uri: String) : VideoPageStage
    data object DownloadFailed : VideoPageStage
    data class CannotPlay(val uri: String) : VideoPageStage
}

/** What the viewer's chrome needs from the video on screen: whether it plays, and where it is. */
internal data class VideoPageState(val attachmentId: String, val playing: Boolean, val ready: Boolean, val positionMs: Long)

/**
 * A video's page in the full-screen viewer. It plays from the attachment cache — where every
 * video sent from this phone already is — and otherwise downloads the whole file first, counting
 * the bytes, before playing (ARCH §9: download first, never stream). A video this phone cannot
 * decode says so and offers another app rather than an empty black screen.
 *
 * Nothing is fetched and no player is built until the pager settles on this page
 * ([isSettledPage]): the pager composes its neighbours too, and swiping past a video must spend
 * neither its bytes nor a player. Landing on it plays it; leaving pauses it where it was, and the
 * player is released until it is landed on again.
 *
 * The seek line is the viewer's, not this page's ([onState] says where it is, [seekToMs] moves
 * it), so it can sit in the viewer's bottom chrome above the thumbnails instead of under them. The
 * play button fades with the rest of the chrome ([chromeVisible]); a tap anywhere on the page is
 * the viewer's chrome toggle ([onTap]).
 */
@Composable
internal fun GalleryVideoPage(
    attachment: Attachment,
    url: String,
    downloader: AttachmentFileDownloader,
    isSettledPage: Boolean,
    chromeVisible: Boolean,
    seekToMs: Long?,
    onState: (VideoPageState) -> Unit,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = LocalJarvisColors.current
    val light = colors.imageViewerCloseStroke
    val scope = rememberCoroutineScope()
    var opened by remember(attachment.id) { mutableStateOf(false) }
    var stage by remember(attachment.id) { mutableStateOf<VideoPageStage>(VideoPageStage.Waiting) }
    var attempt by remember(attachment.id) { mutableStateOf(0) }
    var playing by remember(attachment.id) { mutableStateOf(false) }
    var position by remember(attachment.id) { mutableLongStateOf(0L) }
    // Where to pick up when the page is landed on again — its player was released on leaving.
    var resumeAt by remember(attachment.id) { mutableStateOf<Long?>(null) }
    val currentOnState by rememberUpdatedState(onState)
    val currentOnTap by rememberUpdatedState(onTap)

    LaunchedEffect(isSettledPage) {
        if (isSettledPage) {
            opened = true
            playing = true
        } else if (playing || position > 0) {
            playing = false
            resumeAt = position
        }
    }
    LaunchedEffect(attachment.id, opened, attempt) {
        if (!opened) return@LaunchedEffect
        val file = withContext(Dispatchers.IO) { attachmentCacheFile(context.cacheDir, attachment) }
        val cached = withContext(Dispatchers.IO) { file.exists() }
        if (cached) {
            stage = VideoPageStage.Ready(localFileUri(file))
            return@LaunchedEffect
        }
        stage = VideoPageStage.Downloading(null)
        val ok = downloader.download(url, file) { fraction -> stage = VideoPageStage.Downloading(fraction) }
        stage = if (ok) VideoPageStage.Ready(localFileUri(file)) else VideoPageStage.DownloadFailed
    }
    val ready = stage is VideoPageStage.Ready
    LaunchedEffect(isSettledPage, playing, ready, position) {
        if (isSettledPage) currentOnState(VideoPageState(attachment.id, playing, ready, position))
    }

    Box(
        modifier = modifier.pointerInput(Unit) { detectTapGestures { currentOnTap() } },
        contentAlignment = Alignment.Center,
    ) {
        val aspect = videoAspect(attachment.width, attachment.height)
        Box(
            modifier = Modifier
                // No fillMaxWidth: it pins the width, and a wide video in a short space (landscape)
                // would then be stretched to fill it instead of shrinking to fit.
                .aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f)
                .clip(RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            SentVideoPoster(attachment, Modifier.fillMaxSize())
            when (val s = stage) {
                VideoPageStage.Waiting -> Unit
                is VideoPageStage.Ready -> {
                    if (isSettledPage) {
                        VideoSurface(
                            uri = s.uri,
                            playing = playing,
                            modifier = Modifier.fillMaxSize(),
                            seekToMs = seekToMs ?: resumeAt,
                            onPosition = { position = it },
                            onEnded = {
                                playing = false
                                position = 0
                                resumeAt = null
                            },
                            onError = { stage = VideoPageStage.CannotPlay(s.uri) },
                            onInterrupted = { playing = false },
                        )
                    }
                    AnimatedVisibility(visible = chromeVisible, enter = fadeIn(), exit = fadeOut()) {
                        PlayPauseButton(playing = playing, onClick = { playing = !playing })
                    }
                }
                is VideoPageStage.Downloading -> PageNotice {
                    val fraction = s.fraction
                    if (fraction == null) {
                        CircularProgressIndicator(color = light, strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
                    } else {
                        CircularProgressIndicator(progress = { fraction }, color = light, strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
                    }
                    Text(
                        text = "Downloading · " + (fraction?.let { formatMegabytes((attachment.size * it).toLong()) + " of " } ?: "") +
                            formatMegabytes(attachment.size.toLong()),
                        color = light,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                VideoPageStage.DownloadFailed -> PageNotice {
                    Text(text = "Couldn't download this video", color = light, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                    NoticeButton(label = "Try again") { attempt++ }
                }
                is VideoPageStage.CannotPlay -> PageNotice {
                    Text(text = "Can't play this video here", color = light, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                    Text(text = "Its format isn't supported on this phone.", color = light.copy(alpha = 0.75f), fontSize = 12.5.sp)
                    NoticeButton(label = "Open in another app") {
                        scope.launch {
                            val file = withContext(Dispatchers.IO) { attachmentCacheFile(context.cacheDir, attachment) }
                            val uri = withContext(Dispatchers.IO) { attachmentFileProviderUri(context, file) }
                            try {
                                context.startActivity(viewFileIntent(uri, attachment.mimeType))
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, "No app on this phone can play this video", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A video page whose message has left the loaded part of the thread: there is nothing to play. */
@Composable
internal fun MissingVideoPage(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        PageNotice {
            Text(
                text = "This video is no longer available here",
                color = LocalJarvisColors.current.imageViewerCloseStroke,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}

@Composable
private fun PageNotice(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(LocalJarvisColors.current.imageViewerPhotoChromeFill)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun NoticeButton(label: String, onClick: () -> Unit) {
    val light = LocalJarvisColors.current.imageViewerCloseStroke
    Text(
        text = label,
        color = light,
        fontSize = 14.sp,
        fontWeight = FontWeight.ExtraBold,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .border(1.dp, light, RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
    )
}
