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
 * attachment's wire `kind` to its cell via [cellKindFor]: a photo or a video gets its bounded
 * inline cell when it is the message's only one, or a tile in the mosaic grid when there are 2+
 * ([MediaAttachmentGrid]); `file` gets the named chip, `audio` gets the inline player
 * ([AudioPlayerCell]); any other kind falls through to a plain placeholder.
 *
 * A message's photos and videos are ONE media list and render as ONE [MediaAttachmentGrid], not
 * one cell per item: it takes the position of the FIRST media attachment in the message, and
 * every other one is skipped in this loop (already accounted for inside it) — any other
 * attachment keeps rendering at its own original position, so a mixed message still reads in
 * wire order everywhere except its media, which read as the single block the grid already is.
 *
 * [baseUrl] is null only in the pathological case of a rendered message with no active
 * session — the attachment then has no URL to fetch and falls through to the same
 * placeholder an unsupported kind gets, rather than crashing on a null.
 *
 * [onMediaTap], when supplied, opens the fullscreen viewer for the tapped cell or tile — passed
 * this message's own photos and videos (in inline order, resolved to [GalleryItem]s once for every
 * cell/tile to share) and the tapped one's position among them, so the caller (`ChatScreen`) can
 * open the gallery pager at exactly that item without re-deriving either. Null is a valid,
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
    onMediaTap: ((items: List<GalleryItem>, startIndex: Int) -> Unit)? = null,
) {
    if (attachments.isEmpty()) return

    // Every photo and video in this message, in order, with its resolved URL — the gallery a tap
    // on any one of this message's media cells/tiles opens, starting at that one's own position.
    // `media` (kept alongside, not re-filtered) is what the grid renders from — it needs
    // `blurPreview` and a video's length, which `GalleryItem` deliberately doesn't carry.
    val media = attachments.filter { isMediaCell(cellKindFor(it)) }
    val galleryItems = if (baseUrl == null) {
        emptyList()
    } else {
        media.map { GalleryItem(it.id, attachmentUrl(baseUrl, it.id), isVideo = cellKindFor(it) == AttachmentCellKind.VIDEO) }
    }
    val useGrid = baseUrl != null && media.size > 1
    val firstMediaId = media.firstOrNull()?.id
    fun openAt(attachment: Attachment): (() -> Unit)? = onMediaTap?.let { tap ->
        {
            val index = galleryItems.indexOfFirst { it.attachmentId == attachment.id }
            tap(galleryItems, clampGalleryStartIndex(index, galleryItems.size))
        }
    }

    // No `fillMaxWidth()` here — every cell/grid/chip this loop can render is already its own
    // intrinsic width ([ImageAttachmentCell]'s 226dp, [MediaAttachmentGrid]'s 220dp,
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
                url != null && isMediaCell(cellKindFor(attachment)) && useGrid && attachment.id == firstMediaId ->
                    MediaAttachmentGrid(
                        media = media,
                        galleryItems = galleryItems,
                        imageLoader = imageLoader,
                        isOutbound = isOutbound,
                        onMediaTap = onMediaTap,
                    )
                url != null && isMediaCell(cellKindFor(attachment)) && useGrid ->
                    Unit // folded into the grid above, not a cell of its own
                url != null && cellKindFor(attachment) == AttachmentCellKind.IMAGE ->
                    ImageAttachmentCell(
                        attachment = attachment,
                        imageUrl = url,
                        imageLoader = imageLoader,
                        isOutbound = isOutbound,
                        onTap = openAt(attachment),
                    )
                url != null && cellKindFor(attachment) == AttachmentCellKind.VIDEO ->
                    VideoAttachmentCell(
                        attachment = attachment,
                        isOutbound = isOutbound,
                        onTap = openAt(attachment),
                    )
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
