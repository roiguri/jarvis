package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.components.RetryGlyph
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The cell's corners (design: "B · media — single") — the message-bubble treatment: 18dp
 * everywhere except a smaller ~6dp "tail" corner nearest the sender, bottom-start for an
 * inbound (left-aligned) image. Jarvis's own prose has no bubble to match — it renders as
 * flat text with no container (see `MessageRow`) — so this shape is the design's own for
 * media, not one borrowed from an existing bubble.
 */
private val IMAGE_CELL_SHAPE = RoundedCornerShape(
    topStart = 18.dp,
    topEnd = 18.dp,
    bottomEnd = 18.dp,
    bottomStart = 6.dp,
)

private val IMAGE_CELL_BORDER_WIDTH = 1.dp

/**
 * An inbound image, inline, bounded to the design's fixed cell width ([IMAGE_CELL_WIDTH]) —
 * never the message column's full width. [imageCellSize] gives the height: wire
 * [Attachment.width]/[Attachment.height] reserve an exact aspect that never moves once laid
 * out; missing dimensions start at [DEFAULT_ASPECT_RATIO] and adopt the real decoded image's
 * aspect once Coil reports it (`onSuccess`) — a brief reflow for that one image, never a hard
 * error. The image always `Crop`s into the bounded, clipped box.
 *
 * No tap-to-fullscreen here — fullscreen, pinch/double-tap zoom, and the multi-image grid are
 * deferred; the only tap this cell recognises is retrying an uncached+offline load (below).
 *
 * [Attachment.blurPreview], when present, decodes off the main thread ([decodeBlurPreview])
 * into a blurred placeholder Coil crossfades from while the bytes download; missing or
 * undecodable blur leaves the plain reserved-space placeholder, never a crash.
 *
 * Deliberately a plain [AsyncImage], not `SubcomposeAsyncImage` — this cell lives in a
 * scrolling list, where subcomposition's extra measure pass is the kind of per-item cost that
 * adds up across a long thread.
 */
@Composable
fun ImageAttachmentCell(
    attachment: Attachment,
    imageUrl: String,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val hasWireDimensions = attachment.width != null && attachment.height != null

    // The missing-dimensions case: starts unmeasured (null — [imageCellSize] falls back to
    // [DEFAULT_ASPECT_RATIO]) and is written exactly once, from the loaded image's own pixel
    // size, the first time a load succeeds — see the `onSuccess` callback below. Remembered
    // per attachment identity, so a retry or a later recomposition never re-measures (or
    // un-measures) it. Never written at all when the wire already carries exact dimensions.
    var measuredAspectRatio by remember(attachment.id) { mutableStateOf<Float?>(null) }

    val size = remember(attachment.width, attachment.height, measuredAspectRatio) {
        imageCellSize(attachment.width, attachment.height, measuredAspectRatio)
    }

    val blurBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = attachment.blurPreview) {
        value = attachment.blurPreview?.let { decodeBlurPreview(it) }
    }

    var loadState by remember(attachment.id) { mutableStateOf<AsyncImagePainter.State?>(null) }
    // Bumped to force Coil to re-issue the request on a tap-to-retry — see the `key(...)`
    // wrap below. A local counter, not a cache-bust query param: the URL is the attachment's
    // identity (architecture §6) and must not vary between attempts.
    var retryTrigger by remember(attachment.id) { mutableStateOf(0) }

    Box(
        modifier = modifier
            .width(size.width)
            .height(size.height)
            .clip(IMAGE_CELL_SHAPE)
            .background(colors.chipBackground)
            .border(IMAGE_CELL_BORDER_WIDTH, colors.borderDivider, IMAGE_CELL_SHAPE)
            // No affordance where there is nothing to do (§7b): only an error state offers a
            // tap, and only then does this become clickable at all.
            .then(
                if (loadState is AsyncImagePainter.State.Error) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = "Retry",
                        onClick = { retryTrigger++ },
                    )
                } else {
                    Modifier
                },
            ),
    ) {
        key(retryTrigger) {
            AsyncImage(
                model = imageUrl,
                contentDescription = "Image attachment",
                imageLoader = imageLoader,
                placeholder = blurBitmap?.let { BitmapPainter(it) },
                contentScale = ContentScale.Crop,
                onLoading = { loadState = it },
                onSuccess = { state ->
                    loadState = state
                    // Only the missing-dims path measures — the wire reservation is exact and
                    // must never move once it has been laid out.
                    if (!hasWireDimensions) {
                        val image = state.result.image
                        if (image.width > 0 && image.height > 0) {
                            measuredAspectRatio = clampedAspectRatio(image.width, image.height)
                        }
                    }
                },
                onError = { loadState = it },
                modifier = Modifier.fillMaxSize(),
            )
        }

        when (loadState) {
            is AsyncImagePainter.State.Error -> RetryOverlay(spinning = false)
            is AsyncImagePainter.State.Loading -> if (retryTrigger > 0) RetryOverlay(spinning = true)
            else -> Unit
        }
    }
}

/**
 * The uncached+offline treatment (architecture — bytes-handling decisions): a scrim over the
 * blur/placeholder, a retry glyph while idle, an in-place spinner the moment a retry is
 * actually in flight ([spinning]) — never a bare "broken image" box.
 */
@Composable
private fun RetryOverlay(spinning: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.chipBackground.copy(alpha = 0.9f)),
        contentAlignment = Alignment.Center,
    ) {
        if (spinning) {
            CircularProgressIndicator(color = colors.textSecondary, strokeWidth = 2.dp)
        } else {
            RetryGlyph(tint = colors.textSecondary)
        }
    }
}
