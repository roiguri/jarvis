package com.jarvis.app.ui.apps.collections

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.jarvis.app.data.audio.AudioPlaybackController
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.chat.attachments.AudioPlayerCell
import com.jarvis.app.ui.chat.attachments.FileAttachmentCell
import com.jarvis.app.ui.chat.attachments.attachmentImageRequest
import com.jarvis.app.ui.chat.attachments.attachmentUrl
import com.jarvis.app.ui.chat.attachments.formatAttachmentSize
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * Renders one visual image/video field inside a bounded box, triggering lazy `collections/file`
 * resolution via [onRequestFile] and loading bytes through the shared authed [imageLoader].
 */
@Composable
internal fun CollectionVisualTile(
    file: FieldValue.File,
    resolution: FileResolution?,
    baseUrl: String?,
    imageLoader: ImageLoader,
    onRequestFile: (String, Boolean) -> Unit,
    onClick: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    overflowCount: Int = 0,
    compact: Boolean = false,
) {
    val colors = LocalJarvisColors.current
    val context = LocalPlatformContext.current

    LaunchedEffect(file.id) {
        onRequestFile(file.id, false)
    }

    val readyAttachment = (resolution as? FileResolution.Ready)?.attachment
    val blurBitmap = remember(readyAttachment?.blurPreview) {
        readyAttachment?.blurPreview?.let { decodeBlur(it) }
    }
    val imageUrl = remember(baseUrl, readyAttachment?.id) {
        if (baseUrl != null && readyAttachment != null) {
            attachmentUrl(baseUrl, readyAttachment.id)
        } else {
            null
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(shape)
            .background(colors.chipBackground)
            .border(1.dp, colors.borderCard, shape)
            .clickable(role = Role.Button, onClick = {
                if (resolution is FileResolution.Failed) {
                    onRequestFile(file.id, true)
                } else {
                    onClick()
                }
            }),
    ) {
        if (blurBitmap != null) {
            Image(
                bitmap = blurBitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (imageUrl != null && file.isImage) {
            AsyncImage(
                model = attachmentImageRequest(context, imageUrl),
                imageLoader = imageLoader,
                contentDescription = file.filename ?: "Image",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        when {
            resolution == null || resolution is FileResolution.Loading -> {
                CircularProgressIndicator(
                    strokeWidth = if (compact) 1.75.dp else 2.dp,
                    color = colors.textTertiary,
                    modifier = Modifier.size(if (compact) 16.dp else 22.dp),
                )
            }
            resolution is FileResolution.Failed -> {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = "Retry",
                    tint = colors.textTertiary,
                    modifier = Modifier.size(if (compact) 16.dp else 22.dp),
                )
            }
            file.isVideo && overflowCount == 0 -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(if (compact) 22.dp else 40.dp)
                        .clip(CircleShape)
                        .background(colors.imageGridOverflowScrim),
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = "Play video",
                        tint = colors.imageViewerCloseStroke,
                        modifier = Modifier.size(if (compact) 14.dp else 24.dp),
                    )
                }
            }
        }

        if (overflowCount > 0) {
            if (compact) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(2.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(colors.imageViewerScrim.copy(alpha = 0.75f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = "+$overflowCount",
                        fontSize = 9.5.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.imageViewerCloseStroke,
                    )
                }
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.imageGridOverflowScrim),
                ) {
                    Text(
                        text = "+$overflowCount",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.imageViewerCloseStroke,
                    )
                }
            }
        } else if (!badgeText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.imageViewerScrim.copy(alpha = 0.65f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = badgeText,
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.imageViewerCloseStroke,
                )
            }
        }
    }
}

/**
 * Resolves and renders an inline non-visual file field inside [CollectionItemSheet] —
 * [AudioPlayerCell] for audio, [FileAttachmentCell] for PDFs/documents/other files.
 */
@Composable
internal fun CollectionSheetFileWidget(
    file: FieldValue.File,
    resolution: FileResolution?,
    baseUrl: String?,
    downloader: AttachmentFileDownloader,
    audioPlayback: AudioPlaybackController,
    onRequestFile: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    LaunchedEffect(file.id) {
        onRequestFile(file.id, false)
    }

    val ready = (resolution as? FileResolution.Ready)?.attachment
    if (ready != null && baseUrl != null) {
        val url = attachmentUrl(baseUrl, ready.id)
        if (file.isAudio) {
            AudioPlayerCell(
                attachment = ready,
                audioUrl = url,
                playback = audioPlayback,
                modifier = modifier.fillMaxWidth(),
            )
        } else {
            FileAttachmentCell(
                attachment = ready,
                fileUrl = url,
                downloader = downloader,
                modifier = modifier.fillMaxWidth(),
            )
        }
        return
    }

    val shape = RoundedCornerShape(16.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, shape)
            .clickable(enabled = resolution is FileResolution.Failed) {
                onRequestFile(file.id, true)
            }
            .padding(horizontal = 13.dp, vertical = 12.dp),
    ) {
        if (resolution is FileResolution.Failed) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = "Retry",
                tint = colors.textSecondary,
                modifier = Modifier.size(20.dp),
            )
        } else {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                color = colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.filename ?: file.kind.replaceFirstChar { it.uppercase() },
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            val subtitle = when (resolution) {
                is FileResolution.Failed -> "${resolution.message} · tap to retry"
                else -> buildString {
                    append(file.kind.replaceFirstChar { it.uppercase() })
                    if (file.size > 0L) {
                        append(" · ")
                        append(formatAttachmentSize(file.size.toInt()))
                    }
                }
            }
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = colors.textSecondary,
                maxLines = 1,
            )
        }
    }
}

private fun decodeBlur(base64: String) = try {
    val bytes = Base64.decode(base64, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
} catch (_: IllegalArgumentException) {
    null
}
