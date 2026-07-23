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
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The attachment slot in a message container — below `text`, above `blocks` (architecture
 * §5; there are no blocks yet, so this is the bottom of the row for now). Maps each
 * attachment's wire `kind` to its cell via [cellKindFor]: `image` gets the bounded inline
 * cell; every other kind falls through to a plain placeholder — the real per-kind cell (a
 * file chip and its own offline-retry) is a later, thin reuse of this same slot, the DTO, and
 * the mapping below, not a rebuild of any of them. Multiple images stack vertically, each its
 * own bounded cell — a grid is a later, separate layout, not built here.
 *
 * [baseUrl] is null only in the pathological case of a rendered message with no active
 * session — the attachment then has no URL to fetch and falls through to the same
 * placeholder an unsupported kind gets, rather than crashing on a null.
 */
@Composable
fun AttachmentSlot(
    attachments: List<Attachment>,
    baseUrl: String?,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
) {
    if (attachments.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (attachment in attachments) {
            val url = baseUrl?.let { attachmentUrl(it, attachment.id) }
            if (url != null && cellKindFor(attachment) == AttachmentCellKind.IMAGE) {
                ImageAttachmentCell(attachment = attachment, imageUrl = url, imageLoader = imageLoader)
            } else {
                UnsupportedAttachmentPlaceholder(attachment)
            }
        }
    }
}

/** Every non-image kind, for now: names the attachment rather than rendering it. */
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
