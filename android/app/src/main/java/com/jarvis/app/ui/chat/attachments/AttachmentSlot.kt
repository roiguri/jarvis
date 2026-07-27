package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.jarvis.app.data.audio.AudioPlaybackController
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The attachment slot in a message container — below `text`, above `blocks` (architecture
 * §5; there are no blocks yet, so this is the bottom of the row for now). Maps each
 * attachment's wire `kind` to its cell via [cellKindFor]: `image` gets the bounded inline
 * cell (a lone image) or the mosaic grid (2+ — see [ImageAttachmentGrid]), `file` gets the
 * named chip, `audio` gets the inline player ([AudioPlayerCell]); any other kind falls
 * through to a plain placeholder.
 *
 * Multiple images render as ONE [ImageAttachmentGrid], not one cell per image: it takes the
 * position of the FIRST image attachment in the message, and every other image is skipped in
 * this loop (already accounted for inside it) — any non-image attachment keeps rendering at its
 * own original position, so a mixed message still reads in wire order everywhere except the
 * images, which read as the single block the grid already is.
 *
 * [baseUrl] is null only in the pathological case of a rendered message with no active
 * session — the attachment then has no URL to fetch and falls through to the same
 * placeholder an unsupported kind gets, rather than crashing on a null.
 *
 * [onImageTap], when supplied, opens the fullscreen viewer for the tapped image cell or tile —
 * passed this message's own images (in inline order, resolved to [GalleryImage]s once for every
 * cell/tile to share) and the tapped one's position among them, so the caller (`ChatScreen`) can
 * open the gallery pager at exactly that image without re-deriving either. Null is a valid,
 * working state (see [ImageAttachmentCell]'s own `onTap`): nothing here gets an open-tap affordance.
 *
 * [isOutbound] (this message's own `role == "user"`, from `ChatComponents.MessageRow`) reaches
 * every cell here. Every image cell, the grid, the file chip, and the voice note all pick their
 * fill through the shared [attachmentSurfaceFor] — white for received, beige for sent, the same
 * role signal a sent text bubble already carries. The file chip carries one further,
 * unrelated difference: a sent chip has nothing to ask the user to "download" — it is already
 * theirs, so [FileAttachmentCell] fetches transparently and opens rather than offering the
 * received chip's explicit download step (its own KDoc has the full reasoning).
 */
@Composable
fun AttachmentSlot(
    attachments: List<Attachment>,
    baseUrl: String?,
    imageLoader: ImageLoader,
    fileDownloader: AttachmentFileDownloader,
    audioPlayback: AudioPlaybackController,
    modifier: Modifier = Modifier,
    isOutbound: Boolean = false,
    onImageTap: ((images: List<GalleryImage>, startIndex: Int) -> Unit)? = null,
) {
    if (attachments.isEmpty()) return

    // Every image attachment in this message, in order, with its resolved URL — the gallery a
    // tap on any one of this message's image cells/tiles opens, starting at that one's own
    // position. `imageAttachments` (kept alongside, not re-filtered) is what the grid renders
    // from — it needs `blurPreview`, which `GalleryImage` deliberately doesn't carry.
    val imageAttachments = attachments.filter { cellKindFor(it) == AttachmentCellKind.IMAGE }
    val galleryImages = if (baseUrl == null) {
        emptyList()
    } else {
        imageAttachments.map { GalleryImage(it.id, attachmentUrl(baseUrl, it.id)) }
    }
    val useGrid = baseUrl != null && imageAttachments.size > 1
    val firstImageId = imageAttachments.firstOrNull()?.id

    // No `fillMaxWidth()` here — every cell/grid/chip this loop can render is already its own
    // intrinsic width ([ImageAttachmentCell]'s 226dp, [ImageAttachmentGrid]'s 220dp,
    // [FileAttachmentCell]'s `widthIn(max = 290dp)`, none of them relying on this Column being
    // any particular size), so a Column that only wraps its content sizes to whichever of those
    // is present and lets the PARENT `MessageRow` Column's own `horizontalAlignment` place the
    // whole slot — the same edge the text bubble sits at, for either role. A full-width Column
    // would default its children to `Alignment.Start` regardless of the parent, which was invisible
    // for every attachment this app has ever rendered (all inbound, already left-aligned) until
    // sending an image made a right-aligned instance of this slot exist for the first time.
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (attachment in attachments) {
            val url = baseUrl?.let { attachmentUrl(it, attachment.id) }
            when {
                url != null && cellKindFor(attachment) == AttachmentCellKind.IMAGE && useGrid &&
                    attachment.id == firstImageId ->
                    ImageAttachmentGrid(
                        imageAttachments = imageAttachments,
                        galleryImages = galleryImages,
                        imageLoader = imageLoader,
                        isOutbound = isOutbound,
                        onImageTap = onImageTap,
                    )
                url != null && cellKindFor(attachment) == AttachmentCellKind.IMAGE && useGrid ->
                    Unit // folded into the grid above, not a cell of its own
                url != null && cellKindFor(attachment) == AttachmentCellKind.IMAGE -> {
                    val indexInGallery = galleryImages.indexOfFirst { it.attachmentId == attachment.id }
                    ImageAttachmentCell(
                        attachment = attachment,
                        imageUrl = url,
                        imageLoader = imageLoader,
                        isOutbound = isOutbound,
                        onTap = onImageTap?.let { tap ->
                            {
                                tap(galleryImages, clampGalleryStartIndex(indexInGallery, galleryImages.size))
                            }
                        },
                    )
                }
                url != null && cellKindFor(attachment) == AttachmentCellKind.FILE ->
                    FileAttachmentCell(
                        attachment = attachment,
                        fileUrl = url,
                        downloader = fileDownloader,
                        isOutbound = isOutbound,
                    )
                url != null && cellKindFor(attachment) == AttachmentCellKind.AUDIO ->
                    AudioPlayerCell(
                        attachment = attachment,
                        audioUrl = url,
                        playback = audioPlayback,
                        isOutbound = isOutbound,
                    )
                else -> UnsupportedAttachmentPlaceholder(attachment)
            }
        }
    }
}

/**
 * Any kind this build has no cell for — a future hub sending something this APK predates — names
 * the attachment rather than rendering it.
 *
 * No `fillMaxWidth()` — same reasoning as this file's own [AttachmentSlot] Column above: a
 * content-hugging Column lets the PARENT `MessageRow` Column's own `horizontalAlignment` place
 * this placeholder at the same edge every other cell/chip sits at. A picked file's own MIME type
 * is arbitrary, so an outbound message can carry a kind this slot has no cell for too, and
 * `fillMaxWidth()` would default its text to `Start` regardless of which side that outbound row
 * sits on.
 */
@Composable
private fun UnsupportedAttachmentPlaceholder(attachment: Attachment, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = attachment.mimeType, fontSize = 13.sp, color = colors.textSecondary)
    }
}
