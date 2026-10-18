package com.jarvis.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.jarvis.app.R
import com.jarvis.app.data.linkpreview.LinkPreview
import com.jarvis.app.data.linkpreview.LinkPreviewSource
import com.jarvis.app.ui.theme.LocalJarvisColors

private val THUMB_SIZE = 52.dp

/** What a sent bubble needs to draw its card: where previews come from, and the loader their
 * thumbnails go through. */
internal class BubblePreviews(val source: LinkPreviewSource, val imageLoader: ImageLoader)

/** Provided where the chat is; absent elsewhere, and absent means a bubble draws no card. */
internal val LocalBubblePreviews = staticCompositionLocalOf<BubblePreviews?> { null }

/**
 * The preview inset inside the composer pill: thumbnail on the left, title and site beside it,
 * and the ✕ on its own at the right edge — the image and the ✕ never share a corner.
 *
 * [preview] is [ComposerPreview.Loading] or [ComposerPreview.Ready]; the caller draws nothing for
 * [ComposerPreview.Hidden]. While loading, the site shows at once (it is known from the URL) and
 * the title and thumbnail are placeholders the same size as what replaces them.
 */
@Composable
internal fun LinkPreviewInset(
    preview: ComposerPreview,
    imageLoader: ImageLoader,
    onDismiss: (url: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val url = when (preview) {
        is ComposerPreview.Loading -> preview.url
        is ComposerPreview.Ready -> preview.url
        ComposerPreview.Hidden -> return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.chipBackground)
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (preview) {
            is ComposerPreview.Ready -> PreviewBody(preview.preview, imageLoader, Modifier.weight(1f))
            is ComposerPreview.Loading -> LoadingBody(preview.domain, Modifier.weight(1f))
            ComposerPreview.Hidden -> Unit
        }
        DismissButton(contentDescription = "Dismiss link preview", onClick = { onDismiss(url) })
    }
}

/** The link a message's card previews: the first previewable one, and only in the user's own
 * message — Jarvis's links are drawn, never fetched. */
internal fun bubblePreviewUrl(role: String, text: String): String? =
    if (role == "user") previewableLinks(text).firstOrNull() else null

/** A sent bubble's card, with the loader its thumbnail goes through. */
internal class BubbleLinkPreview(val preview: LinkPreview, val imageLoader: ImageLoader)

/**
 * The card for one of your own sent messages: its first previewable link's preview — the one the
 * composer fetched, or fetched now when the phone does not have it (after a reinstall). The
 * link in Jarvis's reply is never fetched ([bubblePreviewUrl]).
 *
 * Null while there is nothing to show — no link, a page with no preview, or no previews here at
 * all — so the bubble draws as plain text. A card already in memory is there on the first frame.
 */
@Composable
internal fun rememberBubbleLinkPreview(role: String, text: String): BubbleLinkPreview? {
    val previews = LocalBubblePreviews.current ?: return null
    val url = remember(role, text) { bubblePreviewUrl(role, text) } ?: return null
    val preview by produceState(previews.source.cached(url), url, previews) {
        value = previews.source.preview(url)
    }
    return preview?.let { BubbleLinkPreview(it, previews.imageLoader) }
}

/**
 * The card a sent message carries — the inset's body without its ✕, on the bubble's own ground.
 */
@Composable
internal fun LinkPreviewCard(preview: LinkPreview, imageLoader: ImageLoader, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.chipBackground)
            .padding(start = 8.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PreviewBody(preview, imageLoader, Modifier.weight(1f))
    }
}

@Composable
private fun PreviewBody(preview: LinkPreview, imageLoader: ImageLoader, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (preview.imageUrl != null) {
            AsyncImage(
                model = preview.imageUrl,
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(THUMB_SIZE)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.chipBackground),
            )
            Spacer(Modifier.size(10.dp))
        } else {
            // No image: the text starts where the thumbnail would have, less the gap beside it.
            Spacer(Modifier.size(4.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = preview.title,
                style = TextStyle(
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    // A Hebrew title runs right-to-left inside its own line, whatever the
                    // layout direction around it.
                    textDirection = TextDirection.Content,
                ),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            SiteLabel(preview.site)
        }
    }
}

@Composable
private fun LoadingBody(domain: String, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(THUMB_SIZE).clip(RoundedCornerShape(10.dp)).background(colors.chipBackground))
        Spacer(Modifier.size(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier
                    .fillMaxWidth(0.8f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.chipBackground),
            )
            SiteLabel(domain)
        }
    }
}

@Composable
private fun SiteLabel(site: String) {
    Text(
        text = site,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = LocalJarvisColors.current.textTertiary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * A 26 dp disc inside a 48 dp target. The target is the invisible box and carries no
 * indication of its own; the press ripple is put back on the disc through the shared
 * [MutableInteractionSource], so the drawn shape neither grows at rest nor paints a square on
 * press.
 */
@Composable
internal fun DismissButton(contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(48.dp)
            .clickable(interactionSource = interactions, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(colors.chipBackground)
                .indication(interactions, ripple()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = contentDescription,
                tint = colors.textSecondary,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}
