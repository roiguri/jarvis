package com.jarvis.app.ui.chat.attachments

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CLOSE_BUTTON_VISUAL_SIZE = 38.dp
private val CLOSE_ICON_SIZE = 18.dp
private val VIEWER_IMAGE_CORNER = 12.dp

/** [ImageZoomTransform]'s `rememberSaveable` saver — the other half of what survives a
 * rotation, alongside [ViewerTargetSaver]. Internal (not private) so its save/restore round
 * trip is unit-testable directly, the same way [ViewerTargetSaver] is. */
internal val ImageZoomTransformSaver: Saver<ImageZoomTransform, Any> = listSaver(
    save = { listOf(it.scale, it.offset.x, it.offset.y) },
    restore = { ImageZoomTransform(scale = it[0], offset = Offset(it[1], it[2])) },
)

/**
 * The single-image fullscreen viewer (design: lightbox `bOpen`/`closeLB`) — a near-black scrim,
 * the image filling it edge to edge, and a round close-X floating over the top-start corner
 * rather than sitting in a bar that reserves its own height — a reserved bar squeezed the image
 * noticeably in landscape, where the viewport is short. [target] is hoisted by the caller
 * (`ChatScreen`) in `rememberSaveable` ([ViewerTargetSaver]) rather than owned here, and this
 * composable's own zoom transform is saved the same way ([ImageZoomTransformSaver]) — that pair
 * is what survives a rotation rather than resetting the zoom or closing the viewer outright.
 * Keyed on [ViewerTarget.attachmentId], so opening a *different* image starts fresh at fit.
 *
 * Dismiss is exactly two paths: [onDismiss] from the close button, and Android Back via
 * [BackHandler] — no swipe-down.
 *
 * Zoom starts fit-to-screen ([VIEWER_FIT_SCALE]); double-tap toggles fit↔[VIEWER_DOUBLE_TAP_SCALE]
 * centered on the tap; pinch scales freely up to [VIEWER_MAX_SCALE]; pan only exists once zoomed
 * past fit ([clampPanOffset] zeroes it out at fit, so "pan only while zoomed in" needs no separate
 * gate here). The transform math itself is [applyPinch] and [toggleDoubleTapZoom] — this
 * composable only wires gestures to it and paints the result via `graphicsLayer`.
 *
 * The design's `lbMulti` gallery chrome — page counter, prev/next, thumbnail strip — is out of
 * scope for a single-image viewer; this shows exactly one image and nothing else. The design's
 * right-side expand glyph is omitted outright rather than kept as a dead affordance (§7b) —
 * floating the close button removes the row that would otherwise need it as a balance spacer.
 */
@Composable
internal fun FullscreenImageViewer(
    target: ViewerTarget,
    imageLoader: ImageLoader,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    BackHandler(onBack = onDismiss)

    var transform by rememberSaveable(target.attachmentId, stateSaver = ImageZoomTransformSaver) {
        mutableStateOf(ImageZoomTransform())
    }
    // The gesture math needs the region the image is actually drawn into, not the window — read
    // once the image `Box` is laid out and kept only for the currently open image.
    var viewportSize by remember(target.attachmentId) { mutableStateOf(Size.Zero) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.imageViewerScrim),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp)
                .onSizeChanged { viewportSize = Size(it.width.toFloat(), it.height.toFloat()) }
                .clip(RoundedCornerShape(VIEWER_IMAGE_CORNER))
                .pointerInput(target.attachmentId) {
                    detectTapGestures(
                        onDoubleTap = { tapPoint ->
                            transform = toggleDoubleTapZoom(transform, tapPoint, viewportSize)
                        },
                    )
                }
                .pointerInput(target.attachmentId) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        transform = applyPinch(transform, centroid, pan, zoom, viewportSize)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = target.imageUrl,
                contentDescription = "Image attachment",
                imageLoader = imageLoader,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = transform.scale
                        scaleY = transform.scale
                        translationX = transform.offset.x
                        translationY = transform.offset.y
                    },
            )
        }

        // Floats over the image rather than sitting in a bar that reserves its own height
        // above it (see the class KDoc) — `safeDrawingPadding` alone keeps it clear of the
        // status bar/cutout in portrait, and the extra 16/14dp is the design's own breathing
        // room around the glyph, applied on top of whatever inset that padding already added.
        ViewerCloseButton(
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.TopStart)
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}

/**
 * The close-X (design: 38dp round, `rgba(255,255,255,.12)` fill, light stroke). Its drawn circle
 * is [CLOSE_BUTTON_VISUAL_SIZE] — the design's own size — but `minimumInteractiveComponentSize`
 * is the OUTER modifier here, so the actual touch target grows to the platform's 48dp floor
 * around that smaller circle rather than shrinking the tap area down to match it.
 */
@Composable
private fun ViewerCloseButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(CLOSE_BUTTON_VISUAL_SIZE)
            .clip(CircleShape)
            .background(colors.imageViewerCloseFill)
            .border(1.dp, colors.imageViewerCloseStroke, CircleShape)
            .clickable(role = Role.Button, onClickLabel = "Close", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Close,
            contentDescription = null,
            tint = colors.imageViewerCloseStroke,
            modifier = Modifier.size(CLOSE_ICON_SIZE),
        )
    }
}
