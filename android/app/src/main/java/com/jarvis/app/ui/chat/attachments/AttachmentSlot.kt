package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The attachment slot in a message container — below `text`, above `blocks` (architecture
 * §5; there are no blocks yet, so this is the bottom of the row for now). Maps each
 * attachment's wire `kind` to its cell via [cellKindFor]: `image` gets the bounded inline
 * cell, `file` gets the named chip; `audio` — its player is a later, separate feature — falls
 * through to a plain placeholder, the same seam [AttachmentCellKind.FILE] just left behind.
 * Multiple images stack vertically, each its own bounded cell — a grid is a later, separate
 * layout, not built here.
 *
 * [baseUrl] is null only in the pathological case of a rendered message with no active
 * session — the attachment then has no URL to fetch and falls through to the same
 * placeholder an unsupported kind gets, rather than crashing on a null.
 *
 * [onImageTap], when supplied, opens the fullscreen viewer for the tapped image cell — passed
 * the same [Attachment] and URL this slot already resolved, so the caller (`ChatScreen`) never
 * re-derives either. Null is a valid, working state (see [ImageAttachmentCell]'s own `onTap`):
 * the cell simply has no open-tap affordance.
 */
@Composable
fun AttachmentSlot(
    attachments: List<Attachment>,
    baseUrl: String?,
    imageLoader: ImageLoader,
    fileDownloader: AttachmentFileDownloader,
    modifier: Modifier = Modifier,
    onImageTap: ((Attachment, String) -> Unit)? = null,
) {
    if (attachments.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (attachment in attachments) {
            val url = baseUrl?.let { attachmentUrl(it, attachment.id) }
            when {
                url != null && cellKindFor(attachment) == AttachmentCellKind.IMAGE ->
                    ImageAttachmentCell(
                        attachment = attachment,
                        imageUrl = url,
                        imageLoader = imageLoader,
                        onTap = onImageTap?.let { tap -> { tap(attachment, url) } },
                    )
                url != null && cellKindFor(attachment) == AttachmentCellKind.FILE ->
                    FileAttachmentCell(attachment = attachment, fileUrl = url, downloader = fileDownloader)
                else -> UnsupportedAttachmentPlaceholder(attachment)
            }
        }
    }
}

/** `audio` and any unrecognised kind: names the attachment rather than rendering it. */
@Composable
private fun UnsupportedAttachmentPlaceholder(attachment: Attachment, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = attachment.mimeType, fontSize = 13.sp, color = colors.textSecondary)
    }
}
