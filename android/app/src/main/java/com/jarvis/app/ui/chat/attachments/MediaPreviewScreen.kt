package com.jarvis.app.ui.chat.attachments

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.jarvis.app.data.model.MAX_ATTACHMENTS_PER_MESSAGE
import com.jarvis.app.data.model.ATTACHMENT_MAX_BYTES
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.isVideoMime
import com.jarvis.app.ui.chat.HiddenContentIndicator
import com.jarvis.app.ui.components.ConfirmDialog
import com.jarvis.app.ui.components.TrashGlyph
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.launch

/** How long the screen takes to fade in from the scrim once it opens. */
private const val PREVIEW_FADE_MILLIS = 180

/** How long a dot's width takes to grow or shrink as the active page changes. */
private const val PREVIEW_DOT_ANIMATION_MILLIS = 180

/** How many lines the caption grows to before it scrolls internally. Deliberately shorter than
 * `ChatInputBar`'s own draft cap: the caption sits over the image it describes, so every line it
 * grows is a line of that image it covers. */
private const val PREVIEW_CAPTION_MAX_LINES = 3

private val PREVIEW_BACK_BUTTON_VISUAL_SIZE = 42.dp
private val PREVIEW_BACK_ICON_SIZE = 18.dp
private val PREVIEW_SLIDE_CORNER = 6.dp
private val PREVIEW_DOT_SIZE = 6.dp
private val PREVIEW_DOT_ACTIVE_WIDTH = 18.dp
private val PREVIEW_THUMBNAIL_SIZE = 52.dp

/** The add-another tiles' corner and glyph — the corner matches a thumbnail's so the row reads as
 * one run rather than two kinds of thing. */
private val PREVIEW_ADD_TILE_CORNER = 8.dp
private val PREVIEW_ADD_GLYPH_SIZE = 20.dp
private val PREVIEW_REMOVE_BADGE_VISUAL_SIZE = 21.dp
private val PREVIEW_REMOVE_ICON_SIZE = 11.dp

/** The platform's touch floor, which the drawn badge is well under — see [PreviewRemoveBadge] for
 * how the two are held apart. */
private val PREVIEW_REMOVE_TOUCH_SIZE = 48.dp
private val PREVIEW_SEND_FAB_SIZE = 52.dp
private val PREVIEW_SEND_ICON_SIZE = 20.dp
private val PREVIEW_COUNT_BADGE_MIN_SIZE = 18.dp
private val PREVIEW_COUNT_BADGE_RING_WIDTH = 1.dp
private val PREVIEW_COUNT_BADGE_HORIZONTAL_PADDING = 4.dp

/**
 * The fullscreen preview a Photo Picker bundle opens into (design "Jarvis Chat - Attachments",
 * the `previewOpen` block) — a swipeable carousel of the picks, a caption field, and a send FAB.
 * [state] and [captionField] are both `ChatViewModel`'s own, not remembered here, so a rotation
 * (which recreates this whole composable) reopens on the same picks, page and caption rather than
 * discarding them.
 *
 * A sibling of `Scaffold`, the same structural pattern [FullscreenMediaViewer] already uses: this
 * screen is full-bleed over the whole device, status bar included, and — like the viewer — the
 * photo owns that whole area while the chrome floats **over** it on [ChromeEdgeScrim] bands.
 * Stacked in a column instead, as this screen was first built, every bar's fixed height came out
 * of the picture; landscape shrinks the screen without shrinking the bars, which left a sliver.
 *
 * The bundle-only chrome (dots, prev/next arrows) renders only once [MediaPreviewState.picks]
 * holds more than one pick — a single pick has nothing to page between, so it would have nothing
 * to do (§7b). **The thumbnail strip is not bundle-only any more**: it carries the add-another
 * tiles, which a single-pick preview needs most — reaching a second photo used to mean backing
 * out through the discard confirm and losing the caption.
 *
 * Each slide pinches, pans and double-taps through the same [zoomableImageGestures] the sent-image
 * gallery uses, on the same pan-vs-page arbitration: the pager stops scrolling once the settled
 * page is zoomed past fit, and a one-finger drag belongs to the pager until then. Zoom is keyed by
 * a pick's own [PendingAttachment.localId], so removing a pick cannot leave its zoom behind on
 * whichever pick takes its place. Unlike the gallery, a plain tap does nothing here — this screen
 * has no chrome to hide, and the caption field below stays reachable either way.
 *
 * The send FAB is a plain hand-off to [onSend] — this screen does not know, or need to know,
 * whether that callback stages the bundle for the outbox or instead refuses it (the caller's own
 * size pre-check may keep the preview open with nothing sent). Either way this composable's own
 * job ends at the tap.
 *
 * Leaving the screen (the top-bar arrow or system Back, wired to [onRequestDiscard]) never closes
 * it directly: every pick staged here is real work with nowhere else it survives, so both routes
 * raise [MediaPreviewState.discardPending] instead, and the confirm dialog below settles it —
 * [onConfirmDiscard] to actually leave, [onCancelDiscard] to stay exactly where the user was. Not
 * [onSend]'s path: closing on send is the point, not a loss to guard against.
 */
@Composable
internal fun MediaPreviewScreen(
    state: MediaPreviewState,
    captionField: TextFieldState,
    imageLoader: ImageLoader,
    onIndexChange: (Int) -> Unit,
    onRemoveCurrent: () -> Unit,
    onCaptionFocusTaken: () -> Unit,
    onAddPhotos: () -> Unit,
    onCapturePhoto: () -> Unit,
    onEditPhoto: () -> Unit,
    onTrimVideo: () -> Unit,
    onRequestDiscard: () -> Unit,
    onConfirmDiscard: () -> Unit,
    onCancelDiscard: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onRequestDiscard)
    val colors = LocalJarvisColors.current

    // This screen covers the composer without unmounting it, so the draft field underneath keeps
    // both its focus and the keyboard it raised: the preview opens with a keyboard drawn across it,
    // and every key pressed lands in a draft the user can no longer see. `clearFocus()` runs before
    // `hide()` — hiding alone leaves that field focused and the IME reasserts itself, the same order
    // and the same reason [FullscreenMediaViewer] takes.
    //
    // Claimed once and SAVED, the mirror of the rule [MediaPreviewState.captionFocusPending]
    // follows: a rotation rebuilds this composable, and a plain `remember` would re-run this and
    // pull the keyboard out from under a caption being typed. A preview that merely gains picks —
    // from the picker, the camera, or a share landing on one already open — never re-enters the
    // composition at all, so it never reaches here to begin with. What a seeded preview owes its
    // caption is unaffected: that focus is requested a frame later, after this has run.
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var composerFocusReleased by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!composerFocusReleased) {
            composerFocusReleased = true
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    // Fades in once, the instant this screen first opens — never again on a recomposition
    // triggered by a page change, a caption edit, or a remove, and — `rememberSaveable`, not
    // `remember` — never again on a rotation either: a plain `remember` is lost when the
    // composable is torn down and rebuilt, so it would replay the fade from scratch every time
    // the device turns; the saved `true` restores immediately instead, before `AnimatedVisibility`
    // below ever observes a false-to-true edge to animate.
    val reducedMotion = rememberReducedMotion()
    var visible by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(if (reducedMotion) 0 else PREVIEW_FADE_MILLIS)),
        modifier = modifier.fillMaxSize(),
    ) {
        val isBundle = state.picks.size > 1
        val scope = rememberCoroutineScope()
        val pagerState = rememberPagerState(initialPage = state.currentIndex) { state.picks.size }

        // The pager is the live source of truth for "which page is open" — arrows, thumbnail
        // taps and swipes all resolve through it, and only its SETTLED page (never the live,
        // in-flight one) is reported back to the ViewModel, the same reasoning
        // `FullscreenMediaViewer`'s own `settledPage` effects follow.
        LaunchedEffect(pagerState.settledPage) {
            onIndexChange(pagerState.settledPage)
        }
        // The other direction: a remove can move the ViewModel's own index (clamping past the end
        // of a shrunken list) without the pager ever having scrolled there itself.
        LaunchedEffect(state.currentIndex) {
            if (pagerState.currentPage != state.currentIndex) {
                pagerState.scrollToPage(state.currentIndex)
            }
        }

        // Zoom, keyed by each pick's own local id rather than its page index — a removal
        // renumbers the pages, and an index-keyed zoom would land on whichever pick shifted into
        // the vacated slot. Saved, so a rotation reopens zoomed where it was.
        var pageTransforms by rememberSaveable(stateSaver = PageZoomMapSaver) {
            mutableStateOf(emptyMap<String, ImageZoomTransform>())
        }
        val pageKeys = remember(state.picks) { state.picks.map { it.localId } }
        // Leaving a slide returns it to fit, and a removed pick's entry goes with it — the settled
        // key is the only one kept, so nothing survives for a pick that is no longer in the list.
        LaunchedEffect(pagerState.settledPage, pageKeys) {
            pageTransforms = resetTransformsOnPageChange(pageTransforms, pageKeys.getOrNull(pagerState.settledPage))
        }
        // The playing video slide's position, and a seek asked of it from the bottom stack's line.
        var slidePlayback by remember { mutableStateOf<SlidePlayback?>(null) }
        var slideSeek by remember { mutableStateOf<Pair<String, Long>?>(null) }
        // Every page is laid out at this same size, so one measurement serves them all.
        var viewportSize by remember { mutableStateOf(Size.Zero) }

        // The photo owns the whole screen and the chrome floats over it, rather than the two
        // sharing a column: stacked, every bar's fixed height came out of the picture, and in
        // landscape — where the bars do not shrink but the screen does — that left a sliver.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.imageViewerScrim),
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                HorizontalPager(
                    state = pagerState,
                    // `settledPage`, never the live `currentPage` — see `settledPageScale` for the
                    // mid-drag cut-off that gating on the live scroll position causes.
                    userScrollEnabled = pagerScrollEnabled(
                        settledPageScale(pageKeys, pagerState.settledPage, pageTransforms),
                    ),
                    key = { state.picks[it].localId },
                    pageSpacing = 10.dp,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    val pickId = state.picks[page].localId
                    val transform = pageTransforms[pickId] ?: ImageZoomTransform()
                    if (isVideoMime(state.picks[page].mimeType)) {
                        // A video has no zoom: its slide is the player, and a swipe still pages.
                        val pageId = state.picks[page].localId
                        VideoPreviewSlide(
                            pick = state.picks[page],
                            // The editors draw over this screen rather than replacing it, so a slide
                            // still playing under one would go on playing, sound and all.
                            isSettledPage = page == pagerState.settledPage && state.trimEditor == null && state.editor == null,
                            seekToMs = slideSeek?.takeIf { it.first == pageId }?.second,
                            onPlayback = { playback ->
                                slidePlayback = playback ?: slidePlayback?.takeIf { it.localId != pageId }
                            },
                            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
                        )
                        return@HorizontalPager
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp)
                            // Measured here rather than on the pager: this is the box the image
                            // actually fills, and the pan bounds are derived from it.
                            .onSizeChanged { viewportSize = Size(it.width.toFloat(), it.height.toFloat()) }
                            // The getters read fresh on the frame a gesture fires — see
                            // [zoomableImageGestures] for why a captured value goes stale here.
                            // No `onTap`: this screen has no chrome overlay to toggle, and a bare
                            // tap on a staged photo should do nothing.
                            .zoomableImageGestures(
                                pageKey = pickId,
                                viewportSize = { viewportSize },
                                currentTransform = { pageTransforms[pickId] ?: ImageZoomTransform() },
                                onTransformChange = { updated ->
                                    pageTransforms = pageTransforms + (pickId to updated)
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        AsyncImage(
                            model = state.picks[page].uri,
                            contentDescription = "Photo attachment",
                            imageLoader = imageLoader,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(PREVIEW_SLIDE_CORNER))
                                .graphicsLayer {
                                    scaleX = transform.scale
                                    scaleY = transform.scale
                                    translationX = transform.offset.x
                                    translationY = transform.offset.y
                                },
                        )
                    }
                }

                if (isBundle) {
                    if (canGoToPreviousPage(pagerState.currentPage)) {
                        GalleryArrowButton(
                            direction = GalleryArrowDirection.PREVIOUS,
                            onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } },
                            modifier = Modifier.align(Alignment.CenterStart).arrowEdgeInset(),
                        )
                    }
                    if (canGoToNextPage(pagerState.currentPage, state.picks.size)) {
                        GalleryArrowButton(
                            direction = GalleryArrowDirection.NEXT,
                            onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) } },
                            modifier = Modifier.align(Alignment.CenterEnd).arrowEdgeInset(),
                        )
                    }
                }
            }

            // Both bands are drawn before the chrome that sits on them, and take no inset of their
            // own — see [ChromeEdgeScrim].
            ChromeEdgeScrim(top = true, modifier = Modifier.align(Alignment.TopCenter))
            ChromeEdgeScrim(top = false, modifier = Modifier.align(Alignment.BottomCenter))

            val currentPick = state.picks.getOrNull(pagerState.currentPage)
            val currentIsVideo = currentPick != null && isVideoMime(currentPick.mimeType)
            PreviewTopBar(
                meta = if (currentIsVideo) {
                    previewVideoMetaLabel(currentPick.displayName, currentPick.durationMs, currentPick.sizeBytes, pagerState.currentPage, state.picks.size)
                } else {
                    previewMetaLabel(currentPick?.displayName, pagerState.currentPage, state.picks.size)
                },
                editLabel = if (currentIsVideo) "Trim video" else "Edit photo",
                onBack = onRequestDiscard,
                // One pencil for either kind: a photo opens the editor, a video the trim editor —
                // and no pencil at all on a video whose length could not be read.
                onEdit = when {
                    !currentIsVideo -> onEditPhoto
                    canTrim(currentPick) -> onTrimVideo
                    else -> null
                },
                modifier = Modifier.align(Alignment.TopStart),
            )

            // The dots, the strip and the caption row travel together as one bottom stack, so the
            // keyboard lifts all three rather than sliding the caption out from under them.
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (isBundle) {
                    PreviewDotsIndicator(
                        count = state.picks.size,
                        currentIndex = pagerState.currentPage,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }

                // The current video's seek line, once it has been played — here rather than on the
                // video, whose bottom edge a tall clip puts under the strip.
                val playback = slidePlayback?.takeIf { it.localId == state.picks.getOrNull(pagerState.currentPage)?.localId }
                if (playback != null) {
                    SeekLine(
                        positionMs = playback.positionMs,
                        totalMs = playback.totalMs,
                        enabled = true,
                        onSeek = { to ->
                            slidePlayback = playback.copy(positionMs = to)
                            slideSeek = playback.localId to to
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    )
                }

                val thumbnailListState = rememberLazyListState()
                var thumbnailStripWidthPx by remember { mutableStateOf(0) }
                ThumbnailStripFollowsPager(
                    listState = thumbnailListState,
                    currentPage = pagerState.currentPage,
                    stripWidthPx = thumbnailStripWidthPx,
                    tileSize = PREVIEW_THUMBNAIL_SIZE,
                )
                // Says why Send will refuse, and offers the one way out — trimming.
                if (currentIsVideo && (currentPick.sizeBytes ?: 0) > ATTACHMENT_MAX_BYTES) {
                    OverCapNotice(
                        durationMs = currentPick.durationMs,
                        sizeBytes = currentPick.sizeBytes,
                        onTrim = if (canTrim(currentPick)) onTrimVideo else null,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                PreviewThumbnailStrip(
                    picks = state.picks,
                    editedIds = state.edits.keys + state.trims.keys,
                    currentIndex = pagerState.currentPage,
                    imageLoader = imageLoader,
                    listState = thumbnailListState,
                    canAddMore = state.picks.size < MAX_ATTACHMENTS_PER_MESSAGE,
                    onSelect = { index -> scope.launch { pagerState.animateScrollToPage(index) } },
                    onRemoveCurrent = onRemoveCurrent,
                    onAddPhotos = onAddPhotos,
                    onCapturePhoto = onCapturePhoto,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { thumbnailStripWidthPx = it.width }
                        .padding(vertical = 10.dp),
                )

                PreviewBottomBar(
                    captionField = captionField,
                    captionFocusPending = state.captionFocusPending,
                    onCaptionFocusTaken = onCaptionFocusTaken,
                    scopeHint = mediaPreviewScopeHint(state.picks.size),
                    sendBadgeCount = state.picks.size,
                    sendBlocked = oversizedPick(state.picks, ATTACHMENT_MAX_BYTES) != null,
                    onSend = onSend,
                )
            }
        }
    }

    // Outside the fade above: the confirm must stay up through whatever `visible` is doing, and
    // [MediaPreviewState.discardPending] — not a remembered flag — is what makes it survive a
    // rotation, the same way the rest of this screen's state does.
    if (state.discardPending) {
        ConfirmDialog(
            title = previewDiscardTitle(state.picks.size),
            body = previewDiscardBody(hasCaption = captionField.text.isNotBlank()),
            confirmLabel = "Discard",
            dismissLabel = "Keep editing",
            onConfirm = onConfirmDiscard,
            onDismiss = onCancelDiscard,
            icon = { tint -> TrashGlyph(tint) },
        )
    }
}

/** The back button + monospace meta line ("{name} · photo", plus a page count once it's a
 * bundle). Only the top edge (and the sides, for a landscape cutout) needs `safeDrawing` here —
 * unlike a floating, alignment-positioned button, a linear `Column` child would also pick up the
 * BOTTOM inset (the keyboard, once the caption field is focused) if this took the unrestricted
 * `safeDrawingPadding()`, pushing an unwanted gap in below it. */
@Composable
private fun PreviewTopBar(
    meta: String,
    editLabel: String,
    onBack: () -> Unit,
    onEdit: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(PREVIEW_BACK_BUTTON_VISUAL_SIZE)
                .clip(CircleShape)
                .background(colors.imageViewerPhotoChromeFill)
                .border(1.dp, colors.imageViewerCloseStroke, CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Close preview", onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = colors.imageViewerCloseStroke,
                modifier = Modifier.size(PREVIEW_BACK_ICON_SIZE),
            )
        }
        Text(
            text = meta,
            color = colors.imageViewerCloseStroke.copy(alpha = 0.6f),
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onEdit != null) EditPhotoButton(onClick = onEdit, onClickLabel = editLabel)
    }
}

/** The dot indicator (design `lbMulti`'s page dots) — the active page a wide pill, the rest
 * plain circles, width animating between the two so the run of dots never jump-cuts. */
@Composable
private fun PreviewDotsIndicator(count: Int, currentIndex: Int, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { index ->
            val isActive = index == currentIndex
            val width by animateDpAsState(
                targetValue = if (isActive) PREVIEW_DOT_ACTIVE_WIDTH else PREVIEW_DOT_SIZE,
                animationSpec = tween(PREVIEW_DOT_ANIMATION_MILLIS),
                label = "previewDotWidth",
            )
            Box(
                modifier = Modifier
                    .height(PREVIEW_DOT_SIZE)
                    .width(width)
                    .clip(RoundedCornerShape(50))
                    .background(colors.imageViewerCloseStroke.copy(alpha = if (isActive) 1f else 0.38f)),
            )
        }
    }
}

/** The bottom thumbnail strip — one [PREVIEW_THUMBNAIL_SIZE] tile per pick, the current tile at
 * full opacity with a border ([thumbnailAlpha] — the same current-vs-rest treatment
 * [FullscreenMediaViewer]'s own gallery strip uses) and carrying the ✕ remove badge; tapping any
 * other tile jumps the pager to it. */
@Composable
private fun PreviewThumbnailStrip(
    picks: List<PendingAttachment>,
    editedIds: Set<String>,
    currentIndex: Int,
    imageLoader: ImageLoader,
    listState: LazyListState,
    canAddMore: Boolean,
    onSelect: (Int) -> Unit,
    onRemoveCurrent: () -> Unit,
    onAddPhotos: () -> Unit,
    onCapturePhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        state = listState,
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        itemsIndexed(picks, key = { _, pick -> pick.localId }) { index, pick ->
            val isSelected = index == currentIndex
            // The ✕ is a sibling of the tile, not inside it: the tile dims itself when it is not
            // the open slide, and the badge must never inherit that — it only ever draws on the
            // selected one, at full strength.
            Box(modifier = Modifier.size(PREVIEW_THUMBNAIL_SIZE)) {
                MediaThumbnailTile(
                    selected = isSelected,
                    onClickLabel = "Photo ${index + 1}",
                    onClick = { onSelect(index) },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (isVideoMime(pick.mimeType)) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            VideoFrameImage(uri = pick.uri, modifier = Modifier.fillMaxSize(), maxEdge = THUMBNAIL_FRAME_EDGE)
                            VideoLengthBar(durationMs = pick.durationMs, modifier = Modifier.align(Alignment.BottomCenter))
                        }
                    } else {
                        AsyncImage(
                            model = pick.uri,
                            contentDescription = null,
                            imageLoader = imageLoader,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (pick.localId in editedIds) {
                    // Top-left on every tile: a video's bottom edge carries its length and the
                    // top-right carries the ✕, so this is the one corner free on both kinds.
                    EditedMark(modifier = Modifier.align(Alignment.TopStart).padding(3.dp))
                }
                if (isSelected) {
                    PreviewRemoveBadge(onClick = onRemoveCurrent, modifier = Modifier.align(Alignment.TopEnd))
                }
            }
        }
        // Two tiles rather than one: reaching the camera through a picker is the case ARCH calls
        // sharpest — "take another" — and burying it under a chooser would cost the common case a
        // tap to spare the rarer one. Both disappear at the cap rather than refusing on tap: a
        // control that cannot act is not offered (§7b).
        if (canAddMore) {
            item(key = "add-photos") {
                PreviewAddTile(onClickLabel = "Add more photos", onClick = onAddPhotos) { tint ->
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(PREVIEW_ADD_GLYPH_SIZE),
                    )
                }
            }
            item(key = "add-capture") {
                PreviewAddTile(onClickLabel = "Take another photo", onClick = onCapturePhoto) { tint ->
                    // The attach sheet's own camera glyph, not a second drawing of one — the two
                    // controls start the same capture.
                    CameraGlyph(tint = tint, modifier = Modifier.size(PREVIEW_ADD_GLYPH_SIZE))
                }
            }
        }
    }
}

/** Marks a thumbnail whose photo has been edited. Drawn beside the tile rather than inside it,
 * for the ✕'s reason: the tile dims when it is not the open slide, and the mark must not. */
@Composable
private fun EditedMark(modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(colors.imageViewerScrim)
            .border(1.dp, colors.imageViewerCloseStroke, CircleShape)
            .semantics { contentDescription = "Edited" },
        contentAlignment = Alignment.Center,
    ) {
        PencilGlyph(tint = colors.imageViewerCloseStroke, modifier = Modifier.size(10.dp))
    }
}

/** An add-another tile at the end of the strip — the same footprint and corner as a thumbnail so
 * the row reads as one run, but drawn as an outlined placeholder rather than a picture, since it
 * stands for a photo that does not exist yet. */
@Composable
private fun PreviewAddTile(
    onClickLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: @Composable (tint: Color) -> Unit,
) {
    val colors = LocalJarvisColors.current
    val shape = RoundedCornerShape(PREVIEW_ADD_TILE_CORNER)
    Box(
        modifier = modifier
            .size(PREVIEW_THUMBNAIL_SIZE)
            .clip(shape)
            .background(colors.imageViewerPhotoChromeFill)
            .border(1.dp, colors.imageViewerCloseStroke, shape)
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        glyph(colors.imageViewerCloseStroke)
    }
}

/**
 * The current thumbnail's own ✕ badge — a [PREVIEW_REMOVE_BADGE_VISUAL_SIZE] circle in the tile's
 * top-end corner, with a [PREVIEW_REMOVE_TOUCH_SIZE] target behind it.
 *
 * **Not `minimumInteractiveComponentSize()`**, which is what put the glyph in the middle of the
 * tile rather than its corner: that modifier reaches the floor by *reporting* a larger size and
 * centring its content inside it, so an `align(TopEnd)` inside a fixed-size parent positions the
 * 48dp box at the corner and leaves the drawn circle floating at that box's centre.
 *
 * So the size this node reports is the CIRCLE's — which is what `align(TopEnd)` then lands on the
 * corner — while the real target is placed behind it by hand. The target hangs down and inward
 * rather than being centred on the circle, and that is deliberate: centred, it would overhang the
 * tile's top edge and its neighbour, and hit-testing is gated by every ancestor's clip, so the
 * overhang would be dead area rather than a larger target — a 48dp target on paper and less than
 * that under a finger.
 *
 * Press feedback is moved back onto the circle by hand, the split
 * [com.jarvis.app.ui.apps.travel.TravelMapsButton] already uses: the target owns the tap with
 * `indication = null`, and the clipped circle carries the ripple through the same
 * [MutableInteractionSource]. Without that the ripple paints the target's own bounds — a press
 * blooming across most of the thumbnail instead of on the button that was pressed.
 */
@Composable
private fun PreviewRemoveBadge(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .layout { measurable, _ ->
                val touchPx = PREVIEW_REMOVE_TOUCH_SIZE.roundToPx()
                val visiblePx = PREVIEW_REMOVE_BADGE_VISUAL_SIZE.roundToPx()
                val placeable = measurable.measure(Constraints.fixed(touchPx, touchPx))
                layout(visiblePx, visiblePx) { placeable.place(visiblePx - touchPx, 0) }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = "Remove this photo",
                onClick = onClick,
            ),
        // Pairs with the `place` above to bring the circle back onto the reported box: the target
        // is placed left of it by exactly the difference, and this pushes the circle right by the
        // same amount.
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            modifier = Modifier
                .size(PREVIEW_REMOVE_BADGE_VISUAL_SIZE)
                .clip(CircleShape)
                .indication(interactionSource, ripple())
                .background(colors.imageViewerScrim)
                .border(1.dp, colors.imageViewerCloseStroke, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = null,
                tint = colors.imageViewerCloseStroke,
                modifier = Modifier.size(PREVIEW_REMOVE_ICON_SIZE),
            )
        }
    }
}

/** The caption field + send FAB. The bottom/keyboard inset is taken by the bottom stack this sits
 * in, not here: the dots, the strip and this row rise together when the keyboard opens, and an
 * inset claimed twice would double it.
 *
 * `verticalAlignment = Bottom` (the design's own `flex-end`): the caption field grows upward as
 * its text wraps past one line, and the FAB — fixed size, never taller than a couple of lines —
 * must stay pinned to the bottom of that growth rather than drifting toward the middle of an
 * increasingly tall row.
 */
@Composable
private fun PreviewBottomBar(
    captionField: TextFieldState,
    scopeHint: String?,
    captionFocusPending: Boolean,
    onCaptionFocusTaken: () -> Unit,
    sendBadgeCount: Int,
    sendBlocked: Boolean,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CaptionField(
            captionField = captionField,
            scopeHint = scopeHint,
            focusPending = captionFocusPending,
            onFocusTaken = onCaptionFocusTaken,
            modifier = Modifier.weight(1f),
        )
        // Dimmed while a pick is over the cap, but still tappable: the tap is what says why.
        PreviewSendFab(count = sendBadgeCount, onClick = onSend, modifier = Modifier.alpha(if (sendBlocked) 0.4f else 1f))
    }
}

/**
 * The caption field itself (design: light hairline border, 24dp corners) on the one fill every
 * control standing over the photo takes. Not the design's translucent *light* fill: cream text on
 * a cream pill vanished over a bright picture, and [ChromeEdgeScrim] cannot answer for it — the
 * bottom stack rides the keyboard inset up and off that band, which is the one state this field is
 * ever read in.
 *
 * The border is the cream stroke at full strength — the same colour and weight as the text inside
 * it, and as every other control's on this screen. Held down to a hairline alpha it was invisible
 * over a photo, and the fill alone read as a smudge laid on the picture rather than as a surface
 * standing over it; the edge is what draws that line.
 *
 * Grows up to [PREVIEW_CAPTION_MAX_LINES], then scrolls internally with a [HiddenContentIndicator]
 * thumb — exactly `ChatInputBar`'s own draft-field treatment, reused rather than a second
 * "cap, scroll, thumb" implementation. That reuse is *why* this needs the `TextFieldState`-based
 * `BasicTextField` overload instead of the plain `String` one the field used before: only the
 * state-based overload exposes the `ScrollState` the thumb reads.
 *
 * **[captionField] is the caption — this composable holds no copy of it** (design/chat.md). It is
 * `ChatViewModel`'s own object, rendered and edited in place, so there is nothing to seed, mirror
 * or reconcile: what a producer writes into it is on screen at once, and what the send reads is
 * what is on screen. A local `rememberTextFieldState(initialText = caption)` here is the shape this
 * replaces — it seeds once, so a share landing on an open preview updated a state the field never
 * re-read, and those words were then sent without ever being shown.
 */
@Composable
private fun CaptionField(
    captionField: TextFieldState,
    scopeHint: String?,
    focusPending: Boolean,
    onFocusTaken: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val light = colors.imageViewerCloseStroke

    // A preview handed words by something outside the app opens ready to finish them; one opened
    // from a picker starts blank and must NOT steal focus, since the photos are the thing to look
    // at. [focusPending] answers *where this preview came from* and is claimed once — asking
    // instead whether the caption currently has text would re-fire on every rotation, and would
    // fire in a picker-opened preview the moment the user typed one by hand.
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (focusPending) {
            onFocusTaken()
            withFrameNanos {}
            focusRequester.requestFocus()
        }
    }
    val scrollState = rememberScrollState()
    var viewportPx by remember { mutableStateOf(0) }

    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(colors.imageViewerPhotoChromeFill)
            .border(1.dp, light, RoundedCornerShape(24.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (captionField.text.isEmpty()) {
                Text(text = "Add a caption…", color = light.copy(alpha = 0.5f), fontSize = 15.5.sp)
            }
            BasicTextField(
                state = captionField,
                // The paragraph direction resolves from the caption's own text, so a Hebrew
                // caption's caret sits on its right edge instead of the left. The placeholder and
                // the empty field still read LTR — matching `ChatInputBar` exactly, limitation
                // included, rather than resolving direction on one of the two fields only.
                textStyle = LocalTextStyle.current.copy(
                    color = light,
                    fontSize = 15.5.sp,
                    textDirection = TextDirection.Content,
                ),
                cursorBrush = SolidColor(light),
                // Grow with the text up to the cap, then scroll inside — see
                // `PREVIEW_CAPTION_MAX_LINES`'s own note on why the cap is what it is.
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = PREVIEW_CAPTION_MAX_LINES),
                scrollState = scrollState,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onSizeChanged { viewportPx = it.height },
            )
            HiddenContentIndicator(scrollState = scrollState, viewportPx = viewportPx, thumbColor = light)
        }
        if (scopeHint != null) {
            Text(
                text = scopeHint,
                color = light.copy(alpha = 0.5f),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/** The send FAB — the same accent circle + arrow glyph `ChatInputBar`'s own send button already
 * draws, at the design's larger 52dp size; a bundle's count rides in [PreviewCountBadge]. */
@Composable
private fun PreviewSendFab(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(PREVIEW_SEND_FAB_SIZE)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .clickable(role = Role.Button, onClickLabel = "Send", onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(PREVIEW_SEND_ICON_SIZE),
            )
        }
        if (count > 1) {
            PreviewCountBadge(count = count, modifier = Modifier.align(Alignment.TopEnd))
        }
    }
}

/**
 * The send FAB's bundle-count badge — a light fill and accent text (the inverse of the FAB
 * itself), ringed in the screen's own scrim colour so it reads as a cutout sitting on top of the
 * FAB rather than a shape merging into it.
 *
 * A `percent`-based corner radius, not a fixed [CircleShape], on a [defaultMinSize] floor rather
 * than a fixed [size] — the same "radius tracks the smaller dimension" technique
 * [PreviewDotsIndicator]'s own dots use for their width change: a single digit's content is
 * narrower than the floor, so the floor wins and draws a plain circle, while two digits ("10")
 * widen the box past the floor and the shape follows into a pill, rather than clipping.
 *
 * The digit itself uses the same font-padding/line-height fix `ui/components/`'s shared
 * [com.jarvis.app.ui.components.UnreadBadge] already applies — Compose's default text metrics
 * otherwise sit a lone glyph visibly low in a box this small, which is what made the count read
 * as off-centre.
 */
@Composable
private fun PreviewCountBadge(count: Int, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = PREVIEW_COUNT_BADGE_MIN_SIZE, minHeight = PREVIEW_COUNT_BADGE_MIN_SIZE)
            .clip(shape)
            .background(MaterialTheme.colorScheme.onPrimary)
            .border(PREVIEW_COUNT_BADGE_RING_WIDTH, colors.imageViewerScrim, shape)
            .padding(horizontal = PREVIEW_COUNT_BADGE_HORIZONTAL_PADDING),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            fontSize = 9.sp,
            lineHeight = 9.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            style = TextStyle(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = LineHeightStyle(
                    alignment = LineHeightStyle.Alignment.Center,
                    trim = LineHeightStyle.Trim.Both,
                ),
            ),
        )
    }
}
