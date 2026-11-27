package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.attachments.VideoMedia
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.ui.chat.messageBubbleShape
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The poster's play disc, smaller than the full-screen one. */
private val CELL_PLAY_SIZE = 46.dp

/**
 * A video in the thread (design "Jarvis Chat - Video"): the same bubble shape and size rule as a
 * photo, its poster ([SentVideoPoster]) under a play disc, and its length in a pill. A message
 * with more than one photo or video draws its videos as grid tiles instead ([MediaAttachmentGrid]).
 *
 * A tap opens the message's media in the full-screen viewer at this video ([onTap]), which plays
 * it, or downloads it first.
 */
@Composable
internal fun VideoAttachmentCell(
    attachment: Attachment,
    isOutbound: Boolean,
    onTap: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val shape = messageBubbleShape(isOutbound)
    val size = imageCellSize(attachment.width, attachment.height, measuredAspectRatio = null)
    Box(
        modifier = modifier
            .size(size.width, size.height)
            .clip(shape)
            .background(attachmentSurfaceFor(isOutbound))
            .border(1.dp, colors.borderCard, shape)
            .then(if (onTap != null) Modifier.clickable(role = Role.Button, onClickLabel = "Play video", onClick = onTap) else Modifier)
            .semantics { contentDescription = "Video" + (attachment.durationMs?.let { ", " + formatClock(it.toLong()) } ?: "") },
        contentAlignment = Alignment.Center,
    ) {
        SentVideoPoster(attachment, Modifier.fillMaxSize())
        CellPlayDisc()
        attachment.durationMs?.let { LengthPill(it.toLong(), Modifier.align(Alignment.BottomStart).padding(8.dp)) }
    }
}

/**
 * A sent video's still, cropped to fill [modifier]: a real frame when the video is on this phone
 * already — every video sent from here is, promoted into the attachment cache on upload — and
 * otherwise its `blur_preview`, until it is downloaded. The blur sits under the frame, so a frame
 * that cannot be read — a codec this phone lacks, a copy still downloading — still leaves the
 * poster's colours rather than nothing.
 */
@Composable
internal fun SentVideoPoster(attachment: Attachment, modifier: Modifier = Modifier, maxEdge: Int = VideoMedia.POSTER_EDGE) {
    val context = LocalContext.current
    // The cached copy, when there is one — looked up off the main thread (a stat on disk).
    val localUri by produceState<String?>(initialValue = null, attachment.id) {
        value = withContext(Dispatchers.IO) {
            attachmentCacheFile(context.cacheDir, attachment).takeIf { it.exists() }?.let(::localFileUri)
        }
    }
    val blur by produceState<ImageBitmap?>(initialValue = null, attachment.blurPreview) {
        value = attachment.blurPreview?.let { decodeBlurPreview(it) }
    }
    Box(modifier = modifier) {
        blur?.let { Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        localUri?.let { VideoFrameImage(uri = it, modifier = Modifier.fillMaxSize(), maxEdge = maxEdge) }
    }
}

/**
 * A video still on its way up — the queued bubble's cell. Its poster comes from the picked file
 * itself, dimmed while it uploads, with a ring and the bytes sent under it: a video is large
 * enough that "still going" needs a number, not just a spinner (§7b). A failed send stops the
 * ring; the row's own footer says it failed and offers the retry.
 */
@Composable
internal fun PendingVideoAttachmentCell(pending: PendingAttachment, messageFailed: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val shape = messageBubbleShape(isOutbound = true)
    val size = imageCellSize(pending.width, pending.height, measuredAspectRatio = null)
    val uploading = pending.uploadedId == null && !messageFailed
    Column(horizontalAlignment = Alignment.End, modifier = modifier) {
        Box(
            modifier = Modifier
                .size(size.width, size.height)
                .clip(shape)
                .background(attachmentSurfaceFor(isOutbound = true))
                .border(1.dp, colors.borderCard, shape),
            contentAlignment = Alignment.Center,
        ) {
            VideoFrameImage(uri = pending.uri, modifier = Modifier.fillMaxSize().alpha(if (uploading) 0.6f else 1f))
            if (uploading) {
                Box(
                    modifier = Modifier.size(CELL_PLAY_SIZE).clip(CircleShape).background(colors.imageViewerPhotoChromeFill),
                    contentAlignment = Alignment.Center,
                ) {
                    val fraction = pending.progress
                    if (fraction == null) {
                        CircularProgressIndicator(color = colors.imageViewerCloseStroke, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
                    } else {
                        CircularProgressIndicator(progress = { fraction }, color = colors.imageViewerCloseStroke, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
                    }
                }
            } else {
                CellPlayDisc()
            }
            pending.durationMs?.let { LengthPill(it.toLong(), Modifier.align(Alignment.BottomStart).padding(8.dp)) }
        }
        val total = pending.sizeBytes
        val fraction = pending.progress
        if (uploading && total != null) {
            Text(
                text = "Sending · " + (fraction?.let { formatMegabytes((total * it).toLong()) + " of " } ?: "") + formatMegabytes(total),
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** The play disc on a video's poster — not a control of its own: the tap belongs to the poster. */
@Composable
internal fun CellPlayDisc(discSize: Dp = CELL_PLAY_SIZE, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier.size(discSize).clip(CircleShape).background(colors.imageViewerPhotoChromeFill),
        contentAlignment = Alignment.Center,
    ) {
        PlayPauseGlyph(playing = false, tint = colors.imageViewerCloseStroke, modifier = Modifier.size(discSize * 0.39f))
    }
}

@Composable
internal fun LengthPill(durationMs: Long, modifier: Modifier = Modifier, fontSize: TextUnit = 11.5.sp) {
    val colors = LocalJarvisColors.current
    Text(
        text = formatClock(durationMs),
        color = colors.imageViewerCloseStroke,
        fontSize = fontSize,
        fontWeight = FontWeight.Bold,
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.imageViewerPhotoChromeFill)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    )
}
