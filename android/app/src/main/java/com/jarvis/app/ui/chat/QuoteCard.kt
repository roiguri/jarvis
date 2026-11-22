package com.jarvis.app.ui.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.ReplyThumbnail
import com.jarvis.app.ui.chat.attachments.CellPlayDisc
import com.jarvis.app.ui.chat.attachments.attachmentImageRequest
import com.jarvis.app.ui.chat.attachments.attachmentUrl
import com.jarvis.app.ui.chat.attachments.decodeBlurPreview
import com.jarvis.app.ui.theme.LocalJarvisColors
import coil3.compose.LocalPlatformContext
import androidx.compose.ui.graphics.painter.BitmapPainter

private val QUOTE_MIN_HEIGHT = 56.dp
private val QUOTE_THUMB_SIZE = 44.dp
private val QUOTE_PLAY_DISC = 22.dp

/**
 * The quote a reply carries, in the composer pill — the link preview's slot and container (same
 * ground, same ✕), told apart from it by the accent bar and the sender header. [quote] is drawn
 * as it is; the ✕ cancels the reply.
 */
@Composable
internal fun QuoteInset(
    quote: ReplyQuote,
    baseUrl: String?,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    QuoteRow(
        quote = quote,
        baseUrl = baseUrl,
        imageLoader = imageLoader,
        shape = RoundedCornerShape(16.dp),
        endPadding = 0.dp,
        modifier = modifier,
        trailing = { DismissButton(contentDescription = "Cancel reply", onClick = onDismiss) },
    )
}

/**
 * What a tap on a sent bubble's quote does: [open] while nothing is selected, nothing once
 * selection is active. With no handler the card carries no click at all, so the tap reaches the
 * bubble's own toggle exactly as it would on plain text.
 */
internal fun quoteTapHandler(selectionActive: Boolean, open: (() -> Unit)?): (() -> Unit)? =
    if (selectionActive) null else open

/**
 * The quote on a sent bubble: the same row on the bubble's own ground, with nothing to dismiss.
 * [onClick] opens the original; null leaves the card inert so the bubble's gestures own the touch.
 * [onLongPress] is forwarded to the bubble's selection entry, because a clickable consumes the
 * press the bubble's detector would otherwise have seen.
 */
@Composable
internal fun QuoteCard(
    quote: ReplyQuote,
    baseUrl: String?,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
) {
    QuoteRow(
        quote = quote,
        baseUrl = baseUrl,
        imageLoader = imageLoader,
        shape = RoundedCornerShape(14.dp),
        endPadding = 10.dp,
        // Clipped first, so the press feedback is bounded by the card's own shape.
        modifier = if (onClick != null) {
            modifier.clip(RoundedCornerShape(14.dp)).combinedClickable(
                onClickLabel = "Go to original",
                onLongClickLabel = "Select message",
                onLongClick = onLongPress,
                onClick = onClick,
            )
        } else {
            modifier
        },
    )
}

@Composable
private fun QuoteRow(
    quote: ReplyQuote,
    baseUrl: String?,
    imageLoader: ImageLoader,
    shape: RoundedCornerShape,
    endPadding: Dp,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = LocalJarvisColors.current
    val author = quoteAuthor(quote)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.chipBackground)
            .heightIn(min = QUOTE_MIN_HEIGHT)
            .height(IntrinsicSize.Min)
            // No start padding: the accent bar is the card's leading edge, flush with it and
            // rounded only by the card's own clip.
            .padding(end = endPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                // One announcement for the quote — whose words and what they were — rather than
                // fragments; the bar and thumbnail are decoration. The ✕ stays outside it, a control
                // of its own.
                .semantics(mergeDescendants = true) { contentDescription = "Replying to $author: ${quote.excerpt}" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(4.dp)
                    .background(MaterialTheme.colorScheme.primary),
            )
            Spacer(Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = author,
                    style = TextStyle(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
                Text(
                    text = quote.excerpt,
                    // A Hebrew excerpt runs right-to-left inside its own lines, whatever the layout
                    // direction around it.
                    style = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, textDirection = TextDirection.Content),
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            quote.thumbnail?.let { thumbnail ->
                Spacer(Modifier.width(10.dp))
                QuoteThumbnail(thumbnail, baseUrl, imageLoader)
            }
        }
        trailing?.invoke()
    }
}

/**
 * The one picture a quote draws, on the right. A photo is fetched like any inline image, under its
 * blur until the bytes arrive; a video has no image to fetch, so it is its first-frame blur under
 * a play mark. Nothing is drawn behind a missing preview but the card's own ground.
 */
@Composable
private fun QuoteThumbnail(thumbnail: ReplyThumbnail, baseUrl: String?, imageLoader: ImageLoader) {
    val colors = LocalJarvisColors.current
    val blur by produceState<ImageBitmap?>(initialValue = null, thumbnail.blurPreview) {
        value = thumbnail.blurPreview?.let { decodeBlurPreview(it) }
    }
    Box(
        modifier = Modifier
            .size(QUOTE_THUMB_SIZE)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.borderCard),
        contentAlignment = Alignment.Center,
    ) {
        if (thumbnail.isVideo) {
            blur?.let {
                Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxHeight().fillMaxWidth())
            }
            CellPlayDisc(discSize = QUOTE_PLAY_DISC)
        } else if (baseUrl != null) {
            // Also the error painter: a failed or offline fetch keeps the blur instead of dropping
            // to a bare ground box.
            val blurPainter = blur?.let { BitmapPainter(it) }
            AsyncImage(
                model = attachmentImageRequest(LocalPlatformContext.current, attachmentUrl(baseUrl, thumbnail.attachmentId)),
                contentDescription = null,
                imageLoader = imageLoader,
                placeholder = blurPainter,
                error = blurPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxHeight().fillMaxWidth(),
            )
        } else {
            blur?.let {
                Image(bitmap = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxHeight().fillMaxWidth())
            }
        }
    }
}
