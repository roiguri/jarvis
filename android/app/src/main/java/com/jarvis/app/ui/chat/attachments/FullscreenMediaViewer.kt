package com.jarvis.app.ui.chat.attachments

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.jarvis.app.data.attachments.AttachmentSaveOutcome
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.launch

private val CLOSE_BUTTON_VISUAL_SIZE = 38.dp
private val CLOSE_ICON_SIZE = 18.dp
private val VIEWER_IMAGE_CORNER = 12.dp

/** How far the image sits from the screen's own edges — small on purpose (design feedback: the
 * prior 12dp read as too much dead scrim beside the photo). Not zero: the rounded corner
 * ([VIEWER_IMAGE_CORNER]) still needs a sliver of scrim around it to read as rounded at all. */
private val VIEWER_IMAGE_EDGE_INSET = 2.dp
private val ARROW_BUTTON_VISUAL_SIZE = 38.dp
private val ARROW_ICON_SIZE = 20.dp
private val SAVE_BUTTON_VISUAL_SIZE = 38.dp
private val SAVE_ICON_SIZE = 18.dp
private val SAVE_RING_STROKE_WIDTH = 2.dp
private val THUMBNAIL_SIZE = 44.dp
private val GALLERY_COUNTER_FONT_SIZE = 14.sp
private val THUMBNAIL_PLAY_SIZE = 20.dp

/** Every attachment id this viewer instance has actually finished saving — the save button's own
 * memory of "you just did this", never anything a later session or a fresh open of the same
 * gallery inherits (a fresh [FullscreenMediaViewer] composition starts this empty again, the same
 * way it starts [pageTransforms] empty). Internal, not private, so its round trip is
 * unit-testable directly, the same way [PageZoomMapSaver] is. */
internal val SavedAttachmentIdsSaver: Saver<Set<String>, Any> = listSaver(
    save = { it.toList() },
    restore = { saved -> saved.toSet() },
)

/**
 * The fullscreen viewer over a message's photos and videos (design: lightbox `bOpen`/`closeLB`
 * for one image, `lbMulti` for the gallery chrome) — a near-black scrim, each item paged
 * full-bleed behind a floating close-X, and — only once [GalleryTarget.items] holds more than one
 * item — a top-center page counter, prev/next arrows, and a bottom thumbnail strip. A photo page
 * zooms; a video page plays ([GalleryVideoPage]), with its seek line in the bottom chrome above
 * the thumbnails. [mediaFor] looks a video's attachment up by id (its length, size and shape);
 * [downloader] fetches one not on this phone yet. A single-image
 * gallery renders none of the gallery-only chrome: there is nothing to page or pick between, so
 * only the close-X shows (§7b — chrome with nothing to do is a dead affordance).
 *
 * ALL of that chrome — close-X included — is one overlay a single tap on the image fades in or
 * out ([overlayVisible], `rememberSaveable` so a rotation keeps whatever the reader last chose).
 * Double-tap must still zoom, and a tap that is really the tail end of a pan or pinch must not
 * toggle anything: both fall out of `detectTapGestures` itself, which only fires `onTap` when the
 * gesture never crossed touch slop and nothing consumed it first — no extra coordination needed
 * beyond giving it both callbacks. Hidden chrome is not merely faded: `AnimatedVisibility` removes
 * it from composition once the fade-out finishes, so a hidden arrow or thumbnail cannot be tapped.
 *
 * [target] is hoisted by the caller (`ChatScreen`) in `rememberSaveable` ([GalleryTargetSaver])
 * rather than owned here. The CURRENT PAGE is not separately saved here: `rememberPagerState`
 * carries its own `Saver`, so `pagerState.currentPage` already survives a rotation on its own.
 * What this composable does save is every page's own zoom ([PageZoomMapSaver]), keyed by
 * [GalleryItem.attachmentId] — an index is only ever meaningful relative to one particular
 * [target], so keying by the image's own identity is what keeps swiping away and back from
 * bleeding one image's zoom onto another, regardless of how the pages are ordered.
 *
 * Paging and per-image pan compete for the same horizontal drag, so only one may own it, via two
 * mechanisms working together (the pager can only page a drag nobody upstream already consumed,
 * so neither alone is enough): the pager's own `userScrollEnabled` ([pagerScrollEnabled]) disables
 * its drag once the SETTLED page — [settledPageScale] reads `pagerState.settledPage`, deliberately
 * never `currentPage`, which is the live scroll position and flips mid-drag before a swipe settles
 * — is zoomed past fit; and, separately, [zoomableImageGestures]'s own detector stops that same
 * page's pan from EATING a fit-scale one-finger drag before the pager ever sees it. The second
 * mechanism has no settled-vs-current distinction to get wrong in the first place: each page's own
 * gesture detector gates on THAT page's own zoom (closed over its own [GalleryItem.attachmentId]
 * from the pager's `pageContent` slot), never on which page the pager currently reports as active.
 *
 * Dismiss is exactly two paths: [onDismiss] from the close button, and Android Back via
 * [BackHandler] — no swipe-down. Zoom itself — fit↔[VIEWER_DOUBLE_TAP_SCALE] double-tap, pinch to
 * [VIEWER_MAX_SCALE], pan bounds — is unchanged from the single-image case; see [applyPinch] and
 * [toggleDoubleTapZoom].
 *
 * While a video is on screen and not playing, the chrome stays up regardless of [overlayVisible]:
 * paused, downloading or failed, its controls are what the page is for.
 *
 * The save button joins the same [overlayVisible] fade as the close-X rather than inventing a
 * second piece of chrome, and shows regardless of [target.items]' size — unlike the gallery-only
 * chrome above, a lone image is exactly the case this button exists for. It always has something
 * to do (§7b), so it is never hidden the way an arrow at the end of the gallery is.
 *
 * This composable owns the button's own state entirely — which page's save is in flight, its
 * progress, and which pages have already finished ([imageSaveAffordance] is the pure read of all
 * three). [onSave] does the actual work (fetch-or-cache, then the MediaStore write) and hands back
 * whether it actually landed; this composable never inspects bytes, only the outcome, which is
 * what decides whether that page's button freezes on "done" rather than going back to idle. `null`
 * is a real, distinct return — the caller never even reached the point of attempting a save (its
 * own attachment lookup came back empty) — and reads exactly like any non-[AttachmentSaveOutcome.Saved]
 * outcome here: nothing about the button's state changes, so a tap that found nothing to save is
 * as fully retryable as a tap that tried and failed. That "done" memory is exactly as long-lived
 * as this composable's own state elsewhere (`pageTransforms`, `overlayVisible`): dismissing the
 * viewer tears down the whole composition, so reopening it — even on the very same message's
 * images — starts every page's own memory of "already saved" over from nothing.
 */
@Composable
internal fun FullscreenMediaViewer(
    target: GalleryTarget,
    imageLoader: ImageLoader,
    mediaFor: (attachmentId: String) -> Attachment?,
    downloader: AttachmentFileDownloader,
    onDismiss: () -> Unit,
    onSave: suspend (item: GalleryItem, onProgress: (Float?) -> Unit) -> AttachmentSaveOutcome?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    BackHandler(onBack = onDismiss)

    // The viewer takes over the whole screen, so a keyboard left open behind it reads as broken.
    // `clearFocus()` runs first: on top of hiding the IME as a side effect, it also stops whatever
    // field was focused from re-requesting it — `hide()` alone would leave that field focused, and
    // the IME could reassert itself. Keyed on `Unit` so it fires once when the viewer appears,
    // never again on zoom or page-change recompositions (both of which touch state read elsewhere
    // in this composable).
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    val pagerState = rememberPagerState(initialPage = target.startIndex) { target.items.size }
    val scope = rememberCoroutineScope()

    var pageTransforms by rememberSaveable(stateSaver = PageZoomMapSaver) {
        mutableStateOf(emptyMap<String, ImageZoomTransform>())
    }
    // Leaving an image resets its zoom — keyed on the SETTLED page (never a live/in-flight one,
    // same reasoning as `settledPageScale`) so this fires once a swipe, arrow tap, or thumbnail
    // tap actually lands on a new page, and never while the reader is still on the page they just
    // zoomed.
    LaunchedEffect(pagerState.settledPage) {
        val settledId = target.items.getOrNull(pagerState.settledPage)?.attachmentId
        pageTransforms = resetTransformsOnPageChange(pageTransforms, settledId)
    }
    // The pager's own content area — every page is laid out at this same size, so it is measured
    // once here rather than once per page.
    var viewportSize by remember { mutableStateOf(Size.Zero) }

    // Whether the close-X / counter / arrows / thumbnails are shown — one flag for all of them
    // (see the class KDoc); starts shown, a tap on the image flips it.
    var overlayVisible by rememberSaveable { mutableStateOf(true) }

    // The video on screen, as its page last reported it, and the seek its line last asked for —
    // both dropped when the pager settles elsewhere, so a seek meant for one video never lands on
    // the next.
    var videoState by remember { mutableStateOf<VideoPageState?>(null) }
    var videoSeek by remember { mutableStateOf<Pair<String, Long>?>(null) }
    LaunchedEffect(pagerState.settledPage) {
        val settledId = target.items.getOrNull(pagerState.settledPage)?.attachmentId
        if (videoState?.attachmentId != settledId) videoState = null
        if (videoSeek?.first != settledId) videoSeek = null
    }

    // The save button's own state (class KDoc): which attachment (if any) has a save running,
    // its progress, and which attachments have already finished one. `savingAttachmentId`/
    // `saveProgress` are not `rememberSaveable` — a save in flight across a rotation is an
    // accepted gap the same size as every other in-flight coroutine this screen doesn't resume
    // (`shareEnabled`'s own disk read, for one). `savedAttachmentIds` IS `rememberSaveable`: a
    // real success must survive a rotation, or the button would silently forget it and allow the
    // exact duplicate-file tap this state exists to prevent.
    var savingAttachmentId by remember { mutableStateOf<String?>(null) }
    var saveProgress by remember { mutableStateOf<Float?>(null) }
    var savedAttachmentIds by rememberSaveable(stateSaver = SavedAttachmentIdsSaver) {
        mutableStateOf(emptySet<String>())
    }

    // The thumbnail strip's own scroll position, driven to follow the open page below — not
    // saved: a rotation reopens on the same page, and the effect re-centers on it from scratch.
    val thumbnailListState = rememberLazyListState()
    var thumbnailStripWidthPx by remember { mutableStateOf(0) }

    // This gallery's pages keyed the way its zoom map is keyed, hoisted so the gate below does not
    // rebuild the list on every recomposition a zoom triggers.
    val pageKeys = remember(target.items) { target.items.map { it.attachmentId } }

    /** Whether the gallery-only chrome has anything to do — see the class KDoc. */
    val isGallery = target.items.size > 1

    // `settledPage`, not `currentPage` — see `settledPageScale`'s own KDoc for the bug that comes
    // from gating on the live scroll position instead.
    val settledPageScale = settledPageScale(pageKeys, pagerState.settledPage, pageTransforms)

    // The live page, as the chrome reads it (see the save button below for why not `settledPage`).
    val currentItem = target.items[pagerState.currentPage]
    val currentVideo = currentItem.takeIf { it.isVideo }
    val currentVideoState = videoState?.takeIf { it.attachmentId == currentVideo?.attachmentId }
    val chromeShown = overlayVisible || (currentVideo != null && currentVideoState?.playing != true)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.imageViewerScrim),
    ) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = pagerScrollEnabled(settledPageScale),
            key = { target.items[it].attachmentId },
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = VIEWER_IMAGE_EDGE_INSET)
                .onSizeChanged { viewportSize = Size(it.width.toFloat(), it.height.toFloat()) },
        ) { page ->
            val item = target.items[page]
            if (item.isVideo) {
                val attachment = mediaFor(item.attachmentId)
                if (attachment == null) {
                    MissingVideoPage(Modifier.fillMaxSize())
                } else {
                    GalleryVideoPage(
                        attachment = attachment,
                        url = item.url,
                        downloader = downloader,
                        isSettledPage = page == pagerState.settledPage,
                        chromeVisible = chromeShown,
                        seekToMs = videoSeek?.takeIf { it.first == item.attachmentId }?.second,
                        onState = { videoState = it },
                        onTap = { overlayVisible = toggleOverlayVisible(chromeShown) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                ZoomablePhotoPage(
                    item = item,
                    imageLoader = imageLoader,
                    transform = pageTransforms[item.attachmentId] ?: ImageZoomTransform(),
                    viewportSize = { viewportSize },
                    currentTransform = { pageTransforms[item.attachmentId] ?: ImageZoomTransform() },
                    onTransformChange = { updated -> pageTransforms = pageTransforms + (item.attachmentId to updated) },
                    onTap = { overlayVisible = toggleOverlayVisible(overlayVisible) },
                )
            }
        }

        // One overlay, one fade, for every piece of chrome (see the class KDoc) — a tap on any
        // page flips `overlayVisible`; `AnimatedVisibility` both animates the fade and, once
        // hidden, drops this whole subtree from composition so nothing in it is tappable.
        AnimatedVisibility(
            visible = chromeShown,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Drawn first, so every control below sits ON these rather than under them. They
                // deliberately take no `safeDrawingPadding`: a band that stopped at the status bar
                // would draw its own edge across the photo, which is the hard line the gradient
                // exists to avoid. The bottom band is gallery-only, matching the strip and counter
                // it grounds — a single-image viewer shows neither, so it would darken a corner of
                // the photo for nothing.
                ChromeEdgeScrim(top = true, modifier = Modifier.align(Alignment.TopCenter))
                if (isGallery || currentVideo != null) {
                    ChromeEdgeScrim(top = false, modifier = Modifier.align(Alignment.BottomCenter))
                }

                ViewerCloseButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .safeDrawingPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                )

                // Present regardless of gallery size (class KDoc) — always keyed on the CURRENT,
                // live page, never `settledPage`: unlike the pager's own drag-vs-zoom gating, there
                // is no in-flight ambiguity here to protect against, and the button should track a
                // swipe as it happens the same way the thumbnail strip already does.
                ViewerSaveButton(
                    label = if (currentItem.isVideo) "Save video" else "Save image",
                    affordance = imageSaveAffordance(currentItem.attachmentId, savingAttachmentId, savedAttachmentIds),
                    progress = saveProgress,
                    onClick = {
                        val attachmentId = currentItem.attachmentId
                        savingAttachmentId = attachmentId
                        saveProgress = null
                        scope.launch {
                            val outcome = onSave(currentItem) { fraction -> saveProgress = fraction }
                            savingAttachmentId = null
                            saveProgress = null
                            // Only a genuine success freezes the button on "done" — a failure,
                            // or `null` (nothing was even found to save), must leave Save exactly
                            // as tappable as before it ran, or a retry would have no way back in
                            // (§7b).
                            if (outcome == AttachmentSaveOutcome.Saved) {
                                savedAttachmentIds = savedAttachmentIds + attachmentId
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .safeDrawingPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                )

                // Gallery-only chrome — a single-image target renders none of it (class KDoc).
                if (isGallery) {
                    Text(
                        text = pageCounterLabel(pagerState.currentPage, target.items.size),
                        color = colors.imageViewerCloseStroke,
                        fontSize = GALLERY_COUNTER_FONT_SIZE,
                        fontWeight = FontWeight.Bold,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .safeDrawingPadding()
                            .padding(vertical = 14.dp),
                    )

                    if (canGoToPreviousPage(pagerState.currentPage)) {
                        GalleryArrowButton(
                            direction = GalleryArrowDirection.PREVIOUS,
                            onClick = {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                            },
                            modifier = Modifier.align(Alignment.CenterStart).arrowEdgeInset(),
                        )
                    }
                    if (canGoToNextPage(pagerState.currentPage, target.items.size)) {
                        GalleryArrowButton(
                            direction = GalleryArrowDirection.NEXT,
                            onClick = {
                                scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                            },
                            modifier = Modifier.align(Alignment.CenterEnd).arrowEdgeInset(),
                        )
                    }

                    ThumbnailStripFollowsPager(
                        listState = thumbnailListState,
                        currentPage = pagerState.currentPage,
                        stripWidthPx = thumbnailStripWidthPx,
                        tileSize = THUMBNAIL_SIZE,
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .safeDrawingPadding(),
                ) {
                    val total = currentVideo?.let { mediaFor(it.attachmentId)?.durationMs?.toLong() } ?: 0L
                    if (currentVideo != null) {
                        SeekLine(
                            positionMs = currentVideoState?.positionMs ?: 0L,
                            totalMs = total,
                            enabled = currentVideoState?.ready == true && total > 0,
                            onSeek = { to ->
                                videoState = currentVideoState?.copy(positionMs = to)
                                videoSeek = currentVideo.attachmentId to to
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = if (isGallery) 0.dp else 16.dp),
                        )
                    }
                    if (isGallery) {
                        GalleryThumbnailStrip(
                            items = target.items,
                            currentPage = pagerState.currentPage,
                            imageLoader = imageLoader,
                            mediaFor = mediaFor,
                            listState = thumbnailListState,
                            onSelect = { index -> scope.launch { pagerState.animateScrollToPage(index) } },
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(vertical = 12.dp)
                                .onSizeChanged { thumbnailStripWidthPx = it.width },
                        )
                    }
                }
            }
        }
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
            .background(colors.imageViewerPhotoChromeFill)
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

/**
 * The save affordance — same round translucent chrome as [ViewerCloseButton], mirrored to the
 * opposite top corner: [ImageSaveAffordance.IDLE] draws [DownloadGlyph] (the exact glyph
 * `FileAttachmentCell`'s own download button draws, reused rather than a second hand-drawn arrow);
 * [ImageSaveAffordance.SAVING] swaps it for a [CircularProgressIndicator] — determinate once
 * [progress] is known, indeterminate while it is `null` (a fetch whose length isn't known yet,
 * same reasoning [FileAttachmentCell]'s own downloading ring gives — never a faked percentage,
 * §7b).
 *
 * [ImageSaveAffordance.DISABLED] and [ImageSaveAffordance.SAVED] both drop the `.clickable` but
 * must not look alike — they answer different questions. DISABLED (dimmed, idle glyph) says
 * "not right now, something else is running"; SAVED (full opacity, [SavedGlyph]) says "already
 * done" — a dimmed control reads as broken or busy, and a completed save is neither. Neither state
 * hides the button outright: unlike an arrow at the end of the gallery, this button always has
 * something true to show on its OWN page, whether that is "tap to save", "saving", "already
 * saved", or "wait your turn".
 */
@Composable
private fun ViewerSaveButton(
    label: String,
    affordance: ImageSaveAffordance,
    progress: Float?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(SAVE_BUTTON_VISUAL_SIZE)
            .alpha(if (affordance == ImageSaveAffordance.DISABLED) THUMBNAIL_DIMMED_ALPHA else 1f)
            .clip(CircleShape)
            .background(colors.imageViewerPhotoChromeFill)
            .border(1.dp, colors.imageViewerCloseStroke, CircleShape)
            .then(
                if (affordance == ImageSaveAffordance.IDLE) {
                    Modifier.clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        when (affordance) {
            ImageSaveAffordance.SAVING -> if (progress != null) {
                CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.size(SAVE_ICON_SIZE),
                    color = colors.imageViewerCloseStroke,
                    strokeWidth = SAVE_RING_STROKE_WIDTH,
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(SAVE_ICON_SIZE),
                    color = colors.imageViewerCloseStroke,
                    strokeWidth = SAVE_RING_STROKE_WIDTH,
                )
            }
            ImageSaveAffordance.SAVED -> SavedGlyph(tint = colors.imageViewerCloseStroke, visualSize = SAVE_ICON_SIZE)
            ImageSaveAffordance.IDLE, ImageSaveAffordance.DISABLED -> DownloadGlyph(
                tint = colors.imageViewerCloseStroke,
                visualSize = SAVE_ICON_SIZE,
            )
        }
    }
}

/**
 * A checkmark, drawn rather than an icon-font glyph — the craft [DownloadGlyph] and
 * `RetryGlyph` (`ui/components/InlineBanner.kt`) already use, for the same reason: it sits dead
 * centre in its circle regardless of what fonts are installed. Reads as "finished", never as
 * "disabled" — [ViewerSaveButton] is what keeps this from ever being dimmed the way the idle
 * glyph is under [ImageSaveAffordance.DISABLED].
 */
@Composable
private fun SavedGlyph(tint: Color, modifier: Modifier = Modifier, visualSize: Dp = 13.dp) {
    Canvas(modifier = modifier.size(visualSize)) {
        val stroke = 1.6.dp.toPx()
        val w = size.width
        val h = size.height
        drawLine(
            color = tint,
            start = Offset(w * 0.18f, h * 0.55f),
            end = Offset(w * 0.42f, h * 0.78f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.42f, h * 0.78f),
            end = Offset(w * 0.84f, h * 0.28f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

internal enum class GalleryArrowDirection { PREVIOUS, NEXT }

/** One prev/next arrow (design `lbPrev`/`lbNext`) — dark translucent circle, chevron glyph. Not
 * shown at all at either end of the gallery (no wrap-around) — see [canGoToPreviousPage] /
 * [canGoToNextPage] at the call site — rather than shown disabled, so there is never a visible
 * button with nothing to do (§7b). Internal, not private: [MediaPreviewScreen]'s own bundle
 * chrome reuses this exact button rather than a second translucent-arrow implementation. */
@Composable
internal fun GalleryArrowButton(
    direction: GalleryArrowDirection,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val icon = if (direction == GalleryArrowDirection.PREVIOUS) {
        Icons.AutoMirrored.Filled.KeyboardArrowLeft
    } else {
        Icons.AutoMirrored.Filled.KeyboardArrowRight
    }
    val label = if (direction == GalleryArrowDirection.PREVIOUS) "Previous image" else "Next image"
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(ARROW_BUTTON_VISUAL_SIZE)
            .clip(CircleShape)
            .background(colors.imageViewerPhotoChromeFill)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.imageViewerCloseStroke,
            modifier = Modifier.size(ARROW_ICON_SIZE),
        )
    }
}

/** The bottom thumbnail strip (design `lbThumbs`) — one [THUMBNAIL_SIZE] tile per image, the
 * current page bordered and at full opacity, the rest dimmed ([thumbnailAlpha]); tapping a tile
 * jumps the pager to it. Scrolls horizontally rather than wrapping or clipping once the strip is
 * wider than the screen. [listState] is owned by the caller, which drives it to follow the open
 * page — this composable only renders against whatever position it currently holds. */
@Composable
private fun GalleryThumbnailStrip(
    items: List<GalleryItem>,
    currentPage: Int,
    imageLoader: ImageLoader,
    mediaFor: (attachmentId: String) -> Attachment?,
    listState: LazyListState,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        state = listState,
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        itemsIndexed(items, key = { _, item -> item.attachmentId }) { index, item ->
            MediaThumbnailTile(
                selected = index == currentPage,
                onClickLabel = (if (item.isVideo) "Video " else "Image ") + (index + 1),
                onClick = { onSelect(index) },
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(THUMBNAIL_SIZE),
            ) {
                if (item.isVideo) {
                    mediaFor(item.attachmentId)?.let { SentVideoPoster(it, Modifier.fillMaxSize(), maxEdge = THUMBNAIL_FRAME_EDGE) }
                    CellPlayDisc(discSize = THUMBNAIL_PLAY_SIZE, modifier = Modifier.align(Alignment.Center))
                } else {
                    AsyncImage(
                        model = attachmentImageRequest(LocalPlatformContext.current, item.url),
                        contentDescription = null,
                        imageLoader = imageLoader,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/**
 * A photo's page: fitted, zoomed and panned by its own gestures. The getters read the transform
 * map and viewport fresh on the frame a gesture fires, rather than the [transform] captured for
 * drawing — see [zoomableImageGestures] for why a captured value would go stale here.
 */
@Composable
private fun ZoomablePhotoPage(
    item: GalleryItem,
    imageLoader: ImageLoader,
    transform: ImageZoomTransform,
    viewportSize: () -> Size,
    currentTransform: () -> ImageZoomTransform,
    onTransformChange: (ImageZoomTransform) -> Unit,
    onTap: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(VIEWER_IMAGE_CORNER))
            .zoomableImageGestures(
                pageKey = item.attachmentId,
                viewportSize = viewportSize,
                currentTransform = currentTransform,
                onTransformChange = onTransformChange,
                onTap = onTap,
            ),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = attachmentImageRequest(LocalPlatformContext.current, item.url),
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
}
