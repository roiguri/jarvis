package com.jarvis.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.data.voice.VOICE_WAVEFORM_BAR_COUNT
import com.jarvis.app.ui.chat.attachments.CircularAttachmentAffordance
import com.jarvis.app.ui.chat.attachments.DocumentChipRow
import com.jarvis.app.ui.chat.attachments.PickedFile
import com.jarvis.app.ui.chat.attachments.formatAudioDuration
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The composer pill's own horizontal inset. Shared with [SlashMenuPopover]'s side margin, so the
 * popover's edges land flush with the pill's rather than two independent literals silently
 * drifting apart.
 */
internal val COMPOSER_HORIZONTAL_INSET = 12.dp

/** The staged-document line's own appear/collapse — its own duration, but the same
 * `AnimatedVisibility` + `expandVertically`/`shrinkVertically` + fade shape the attach tray
 * already uses, reduced motion included. */
private const val DOCUMENT_CHIP_ROW_ANIMATION_MILLIS = 200

/**
 * The composer.
 *
 * **A text field, a `+`, and one trailing control that is either Send or the mic.** The two are
 * mirror-image [AnimatedVisibility] slots keyed off [hasContent]: type or stage a document and
 * Send appears, empty the field and the mic takes its place, so the trailing position is never
 * empty and never carries both. The `+` opens the attach sheet. The placeholder stays plain — it
 * does not advertise `/` — because the discovery affordance lives in the field itself: start
 * typing a command and the inline ghost-text completion below answers it, which a static hint in
 * an empty field cannot.
 *
 * **While holding, the leading half of the pill is replaced** by a pulsing dot and the elapsed
 * count, and the trailing mic **stays mounted** — not for looks, but because it owns the
 * press-and-hold gesture: unmounting the node holding a still-down pointer makes Compose cancel
 * that gesture, which would end the take on the frame it began. Anything that reworks this row
 * must keep the mic composed for the whole press.
 *
 * **Once locked, the mic is gone instead** — [LockedBar] replaces the whole pill, not just its
 * leading half, and the drag that got it there is dropped along with the node that ran it. That
 * is safe precisely because capture no longer depends on the pointer stream by then: a lock
 * hands the take off to state that lives above this composable and keeps running on its own, so
 * losing the gesture that arrived here loses nothing the take needs.
 *
 * [attachSheetOpen] does not render anything here — the tray itself docks below this composer,
 * one level up in `ChatScreen`'s own bottom `Column`. It reaches this composable for one
 * reason: so [AttachButton] can show which state it's in. Opening the tray leaves the keyboard
 * exactly as it is — up or down — since the field stays enabled and never grows a tap-catcher of
 * its own; the tray and the keyboard may both be on screen at once, sharing the bottom between
 * them. Typing, and opening `/`, work exactly the same whether the tray is open or not.
 *
 * [documents], unlike the tray, DOES render here: a Files pick stages in the composer's own chip
 * row, docked directly above the pill (the *document* half of the design's two composition
 * paths — media stages in the fullscreen preview instead, never here). [onSend] is a single
 * `send` button either way; whether a staged document rides along with the typed text is decided
 * where `documents` is held, not by this composable. A staged document is also what lets the send
 * button appear on a blank draft (see [hasContent]) — a bare-attachment message is valid
 * (architecture §5), so an empty field is not the same thing as nothing to send.
 *
 * The field carries `TextDirection.Content`, so the text *run* flows by its own script; the
 * box, caret and placeholder alignment stay LTR until the shared bidi renderer lands and
 * resolves paragraph direction here the way it does for the messages.
 *
 * Built on the state-based `BasicTextField`: the `TextFieldState` owns the draft (so the caller
 * does not thread value/onValueChange), and its `scrollState` is what lets the composer show a
 * scroll thumb when a tall draft has text out of view — see [HiddenContentIndicator].
 *
 * [slashMenu] is rendered as a [SlashMenuPopover] anchored to this composer's own measured
 * width, not the screen's — `onGloballyPositioned` on the wrapping `Box` is what a popup
 * needs to size and centre the card against, since a popup's content is otherwise laid out
 * with no relation to what it floats above.
 *
 * On a sole match, [ghostSuffix] also renders inline: the completion's remaining letters, in
 * the placeholder's own tertiary gray, right after the caret. It is drawn as an invisible copy
 * of the draft (reserving exactly the width the real text occupies) followed by the visible
 * suffix, rather than measured off a `TextLayoutResult` — command names are short and never
 * wrap inside this field, so the copy's width tracks the real text's closely enough. A
 * horizontal swipe across that same region accepts it through [onSlashCommandSelected], the
 * one insert path this shares with a popup-row tap; the gesture detector only exists in the
 * tree while the ghost is showing, so ordinary typing, tap-to-place-caret and long-press-to-
 * select never share a frame with it.
 */
private const val LINK_PREVIEW_ANIMATION_MILLIS = 150

internal enum class VoiceCaptureState {
    /** No take running; the pill shows the field. */
    Idle,

    /** A finger is down and a take is running; the pill shows [RecordingReadout] and the drag can
     * still cancel or lock. */
    Holding,

    /** The drag latched a lock; [LockedBar] owns the whole pill and the take keeps running with
     * no finger on it. */
    Locked,
}

@Composable
internal fun ChatInputBar(
    state: TextFieldState,
    focusRequester: FocusRequester,
    onSend: () -> Unit,
    slashMenu: SlashMenu,
    commands: List<CommandDto>,
    onSlashCommandSelected: (CommandDto) -> Unit,
    onSlashMenuDismissed: () -> Unit,
    onAddAttachmentsClick: () -> Unit,
    attachSheetOpen: Boolean,
    documents: List<PickedFile>,
    onRemoveDocument: (localId: String) -> Unit,
    captureState: VoiceCaptureState,
    recordingElapsedMs: Long,
    onRecordPress: () -> Unit,
    onRecordRelease: () -> Unit,
    onRecordCancel: () -> Unit,
    onRecordLock: () -> Unit,
    voicePaused: Boolean,
    voiceCaptureLive: Boolean,
    voiceWaveformSamples: List<Float>,
    onLockedDiscard: () -> Unit,
    onLockedPause: () -> Unit,
    onLockedResume: () -> Unit,
    onLockedSend: () -> Unit,
    linkPreview: ComposerPreview,
    linkPreviewImageLoader: ImageLoader,
    onDismissLinkPreview: (url: String) -> Unit,
    reply: ReplyQuote?,
    replyBaseUrl: String?,
    replyImageLoader: ImageLoader,
    onCancelReply: () -> Unit,
    onStartLive: (() -> Unit)? = null,
    liveActive: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    // A staged document is content to send even with a blank draft (architecture §5: a
    // bare-attachment message is valid) — the send button's own visibility answers "is there
    // anything to send", not "is there text".
    val hasContent = state.text.isNotBlank() || documents.isNotEmpty()
    // How far the thumb has carried the mic from home, in px. Owned here rather than inside the
    // mic because the recording bar's hint travels on the same drag, and two copies of a live
    // gesture's position drift apart.
    // An `Animatable` rather than an animated state, because the two directions want opposite
    // treatment: outbound it must sit exactly under the thumb, so it snaps; homebound there is no
    // finger to track and a spring reads as the take being tossed back into place. Driving both
    // through one animation spec would either lag the drag or flatten the return.
    val micDrag = remember { Animatable(0f) }
    // The rise's own twin — same reason as `micDrag`: the lock rail's own progress is driven by
    // this drag, so it is read outside the mic that measures it.
    val micDragY = remember { Animatable(0f) }
    // Starts invisible: at first composition no take has run, and an alpha of 1 here would paint
    // a puck sitting over an idle mic.
    val micPuckAlpha = remember { Animatable(0f) }
    val micDragScope = rememberCoroutineScope()
    val micOffsetX = micDrag.value
    val micOffsetY = micDragY.value
    LaunchedEffect(captureState) {
        when (captureState) {
            VoiceCaptureState.Holding -> {
                micDrag.snapTo(0f)
                micDragY.snapTo(0f)
                micPuckAlpha.snapTo(1f)
            }
            // A lock never runs `onDragSettle` — there is no row left to animate it home into
            // (see `MicButton`'s own KDoc) — so without this, whatever the drag last read stays
            // exactly where it was. That stale offset and alpha would otherwise be what the mic
            // reads back the moment it remounts after a discard or a send, instead of at rest.
            // A hard snap, not a spring: nothing is visibly animating home here, since the puck
            // this belongs to is gone from the tree on this very frame.
            VoiceCaptureState.Locked -> {
                micDrag.snapTo(0f)
                micDragY.snapTo(0f)
                micPuckAlpha.snapTo(0f)
            }
            VoiceCaptureState.Idle -> Unit
        }
    }
    val density = LocalDensity.current
    val cancelSlidePx = with(density) { VOICE_NOTE_CANCEL_SLIDE.toPx() }
    val lockRisePx = with(density) { VOICE_NOTE_LOCK_RISE.toPx() }
    val cancelProgress = (-micOffsetX / cancelSlidePx).coerceIn(0f, 1f)
    val lockProgress = (-micOffsetY / lockRisePx).coerceIn(0f, 1f)
    // The puck outlives `Holding` by exactly the length of its journey home: a cancel ends the
    // take on the frame it fires, and unmounting the puck there would mean the return animation
    // never has anything to draw. A lock never plays this animation — see `onDragSettle`'s own
    // call site below — so this only ever matters for a cancel or an ordinary release.
    val puckVisible = micPuckAlpha.value > 0.01f
    val scrollState = rememberScrollState()
    var anchorWidthPx by remember { mutableStateOf(0) }
    // Where the lock rail centres itself, in the composer `Box`'s own coordinate space — measured
    // off the mic's own trailing slot rather than a fixed inset from the pill's edge, so the rail
    // tracks wherever the mic actually sits instead of an inset tuned against one width.
    //
    // **Both sides must be checked `isAttached` before `localPositionOf`, not just non-null.** A
    // `LayoutCoordinates` is a live handle to a node still in the tree; once that node leaves
    // composition the handle stays in this `mutableStateOf` (nothing clears it) but querying it
    // — even for a coordinate that used to be perfectly valid — throws
    // `IllegalArgumentException: layouts are not part of the same hierarchy`, because there is no
    // longer a common ancestor to walk to. This composer's own Locked branch (`return@Column`,
    // above) unmounts the whole pill — including the trailing slot this is measured from — so
    // the handle captured before a lock is exactly this kind of leftover the moment the take is
    // discarded or sent and the pill remounts. `isAttached` is what tells the two apart from a
    // plain "not measured yet", the same way the null-check already does for the first frame —
    // this is that check's own missing other half, not a guard bolted on after the fact.
    var outerBoxCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var trailingSlotCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val micCenterXPx = outerBoxCoordinates?.takeIf { it.isAttached }?.let { outer ->
        trailingSlotCoordinates?.takeIf { it.isAttached }?.let { slot ->
            outer.localPositionOf(slot, Offset(slot.size.width / 2f, 0f)).x
        }
    }

    Column(modifier = modifier) {
        // `send()` clears `documents` synchronously, before the shrink below even starts — held
        // here so the exit animation still has the chips it is collapsing, rather than an
        // already-empty row.
        var heldDocuments by remember { mutableStateOf(documents) }
        LaunchedEffect(documents) {
            if (documents.isNotEmpty()) heldDocuments = documents
        }
        val reducedMotion = rememberReducedMotion()
        val chipRowAnimationMillis = if (reducedMotion) 0 else DOCUMENT_CHIP_ROW_ANIMATION_MILLIS
        AnimatedVisibility(
            visible = documents.isNotEmpty(),
            enter = expandVertically(
                animationSpec = tween(chipRowAnimationMillis, easing = LinearOutSlowInEasing),
                expandFrom = Alignment.Top,
            ) + fadeIn(tween(chipRowAnimationMillis, easing = LinearOutSlowInEasing)),
            exit = shrinkVertically(
                animationSpec = tween(chipRowAnimationMillis, easing = LinearOutSlowInEasing),
                shrinkTowards = Alignment.Top,
            ) + fadeOut(tween(chipRowAnimationMillis, easing = LinearOutSlowInEasing)),
        ) {
            DocumentChipRow(
                documents = heldDocuments,
                onRemove = onRemoveDocument,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        if (captureState == VoiceCaptureState.Locked) {
            // Its own full pill, not content inside this one — see this composable's own KDoc on
            // why the mic (and everything nested under it below) is gone rather than hidden.
            LockedBar(
                elapsedMs = recordingElapsedMs,
                paused = voicePaused,
                captureLive = voiceCaptureLive,
                waveformSamples = voiceWaveformSamples,
                onDiscard = onLockedDiscard,
                onPause = onLockedPause,
                onResume = onLockedResume,
                onSend = onLockedSend,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = COMPOSER_HORIZONTAL_INSET, vertical = 6.dp),
            )
            return@Column
        }
        Box(
            modifier = Modifier.onGloballyPositioned {
                anchorWidthPx = it.size.width
                outerBoxCoordinates = it
            },
        ) {
            // Composed — and so drawn — before the pill below: the puck lives inside that pill's
            // own content (see `TrailingComposerControl`/`MicButton`), and Compose draws siblings
            // in composition order, so the rail must go first for the puck to end up on top of it
            // wherever the two overlap. At REST they never do — this rail sits well clear of the
            // pill's own bounds — so ordering is a no-op until the puck RISES into the rail's own
            // territory; a plain compose-before-not-after handles that already, no `zIndex` needed.
            if (captureState == VoiceCaptureState.Holding) {
                LockRail(
                    lockProgress = lockProgress,
                    cancelProgress = cancelProgress,
                    // The mic is always composed and measured by the time a hold can begin — a
                    // press can only land on a visible mic — so this is non-null in every case
                    // that matters; the fallback only covers the one theoretical frame before
                    // that measurement exists.
                    centerXPx = micCenterXPx ?: (anchorWidthPx - with(density) {
                        (LOCK_RAIL_FALLBACK_END_INSET + LOCK_RAIL_PILL_SIZE / 2).toPx()
                    }),
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }

            // The pill's own outer margin from the composer's edges — shared by both layers
            // below, so the paint layer and the content layer agree on where the pill sits
            // without either one driving the other's bounds.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = COMPOSER_HORIZONTAL_INSET, vertical = 6.dp),
            ) {
                // The pill's paint only — clipped so the rounded fill and border read correctly,
                // but never the layer anything is laid out in. `matchParentSize` tracks the
                // content Row below without this box ever being what decides that size (a plain
                // `Row.clip(...)` here would double as the layout node too, and clip is not just
                // a paint rule then — it also silently defeats anything drawn outside those
                // bounds, which is exactly what was cutting the rising puck off at this pill's own
                // top edge; hit-testing follows the clip, not whatever size a child reports).
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, colors.borderInput, RoundedCornerShape(24.dp)),
                )
                // The preview sits inside the pill, above the text: one surface for the draft and
                // what its link will look like, rather than a second card floating over the thread.
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Expands and collapses rather than popping, so a card arriving, a ✕ and an
                    // edited link all move the pill smoothly. The last card shown is held so it can
                    // still be drawn while it collapses away.
                    val previewMillis = if (reducedMotion) 0 else LINK_PREVIEW_ANIMATION_MILLIS
                    // The quote of a reply started from the selection menu, above any link preview:
                    // the last one shown is held so it can still be drawn while it collapses away.
                    val shownReply = remember { arrayOf<ReplyQuote?>(null) }
                    if (reply != null) shownReply[0] = reply
                    AnimatedVisibility(
                        visible = reply != null && captureState == VoiceCaptureState.Idle,
                        enter = expandVertically(tween(previewMillis), expandFrom = Alignment.Top) + fadeIn(tween(previewMillis)),
                        exit = shrinkVertically(tween(previewMillis), shrinkTowards = Alignment.Top) + fadeOut(tween(previewMillis)),
                    ) {
                        shownReply[0]?.let { quote ->
                            QuoteInset(
                                quote = quote,
                                baseUrl = replyBaseUrl,
                                // Hub attachments require the authenticated loader; linkPreviewImageLoader
                                // is credential-free for third-party hosts and fails hub fetches with 401.
                                imageLoader = replyImageLoader,
                                onDismiss = onCancelReply,
                                modifier = Modifier
                                    .padding(start = 6.dp, end = 6.dp, top = 6.dp)
                                    .animateContentSize(tween(previewMillis)),
                            )
                        }
                    }
                    val shownPreview = remember { arrayOf<ComposerPreview>(ComposerPreview.Hidden) }
                    if (linkPreview != ComposerPreview.Hidden) shownPreview[0] = linkPreview
                    AnimatedVisibility(
                        visible = linkPreview != ComposerPreview.Hidden && captureState == VoiceCaptureState.Idle,
                        enter = expandVertically(tween(previewMillis), expandFrom = Alignment.Top) + fadeIn(tween(previewMillis)),
                        exit = shrinkVertically(tween(previewMillis), shrinkTowards = Alignment.Top) + fadeOut(tween(previewMillis)),
                    ) {
                        LinkPreviewInset(
                            preview = shownPreview[0],
                            imageLoader = linkPreviewImageLoader,
                            onDismiss = onDismissLinkPreview,
                            modifier = Modifier
                                .padding(start = 6.dp, end = 6.dp, top = 6.dp)
                                .animateContentSize(tween(previewMillis)),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            // Symmetric now that both ends carry a control (`+` leading, send trailing) —
                            // each brings its own optical margin, so the pill no longer needs the text to
                            // start flush against its edge the way it did with only a trailing button.
                            .padding(start = 6.dp, end = 6.dp, top = 5.dp, bottom = 5.dp)
                            // The content row's own height is what the paint layer above tracks: the content is
                            // always at least the send button's 48dp touch target. Otherwise a single line of text
                            // is shorter than the button, and the bar's height jumps the moment the button appears
                            // on the first keystroke. A `min`, so a multi-line draft grows past it — the field's own
                            // line limit drives the height (below), and because this composer is the chat Column's
                            // last child it grows UPWARD, bottom edge pinned above the keyboard. Deliberately NOT
                            // height-animated: animating a growing box clips the very text it is revealing.
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        // While held (not yet locked) this replaces the leading half of the pill: the
                        // `+` and the field have nothing to offer mid-capture, and the design draws the
                        // elapsed count in their place. The trailing slot below is deliberately OUTSIDE
                        // this branch — see this composable's own KDoc on why the mic must stay composed.
                        if (captureState == VoiceCaptureState.Holding) {
                            RecordingReadout(
                                elapsedMs = recordingElapsedMs,
                                hintOffsetX = micOffsetX,
                                cancelProgress = cancelProgress,
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            AttachButton(active = attachSheetOpen, onClick = onAddAttachmentsClick)

                            // The field's own viewport height, captured so the scroll thumb can size itself against
                            // the content it is scrolling.
                            var viewportPx by remember { mutableStateOf(0) }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp)
                                    .padding(vertical = 8.dp),
                            ) {
                                if (state.text.isEmpty()) {
                                    Text(text = "Message Jarvis…", fontSize = 16.sp, color = colors.textTertiary)
                                }

                                // Shared with the real field below, so the invisible copy's glyphs measure at the
                                // same width as what the field actually draws.
                                val fieldTextStyle = LocalTextStyle.current.merge(
                                    TextStyle(
                                        fontSize = 16.sp,
                                        // Resolve the paragraph direction from the text itself, so the caret
                                        // sits on the correct edge rather than at the left of a Hebrew line.
                                        textDirection = TextDirection.Content,
                                    ),
                                )

                                // Single-match only (see `ghostSuffix`): a "top pick" among several matches is
                                // undefined, so anything else shows nothing here.
                                val draftText = state.text.toString()
                                val ghost = ghostSuffix(slashMenu, draftText)

                                if (ghost != null) {
                                    Row(modifier = Modifier.fillMaxWidth()) {
                                        // Invisible: its only job is to occupy exactly the width the real text
                                        // does, so the visible suffix after it lands right after the caret.
                                        Text(
                                            text = draftText,
                                            style = fieldTextStyle.copy(color = Color.Transparent),
                                            maxLines = 1,
                                            overflow = TextOverflow.Clip,
                                        )
                                        Text(
                                            text = ghost,
                                            style = fieldTextStyle.copy(color = colors.textTertiary),
                                            maxLines = 1,
                                            overflow = TextOverflow.Clip,
                                        )
                                    }
                                }

                                val linkAccent = MaterialTheme.colorScheme.primary
                                val commandAccent = colors.commandAccent
                            val accentTransformation = remember(linkAccent, commandAccent, commands) {
                                ComposerAccentTransformation(linkAccent, commandAccent, commands)
                            }
                                BasicTextField(
                                    state = state,
                                    inputTransformation = ListContinuationTransformation,
                                    outputTransformation = accentTransformation,
                                    textStyle = fieldTextStyle.copy(color = MaterialTheme.colorScheme.onBackground),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    // Grow with the text up to five lines, then scroll inside — the relayout is instant,
                                    // which is what every native chat composer does (WhatsApp, Jetchat). Unbounded, a
                                    // long paste would swallow the whole screen.
                                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
                                    scrollState = scrollState,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester)
                                        .onSizeChanged { viewportPx = it.height },
                                )

                                HiddenContentIndicator(
                                    scrollState = scrollState,
                                    viewportPx = viewportPx,
                                    thumbColor = colors.textTertiary,
                                )

                                // Exists in the tree ONLY while the ghost shows, which is what keeps it out of
                                // every ordinary keystroke, tap and long-press: there is nothing here to
                                // arbitrate against when there is no ghost to accept.
                                //
                                // `detectHorizontalDragGestures` does the arbitration itself: it resolves the
                                // drag's orientation against touch slop before ever firing, so a tap (no
                                // movement) or a long-press (held, no movement) never crosses that threshold and
                                // this detector never consumes anything for either — the field's own
                                // tap-to-place-caret and long-press-to-select see those events exactly as if this
                                // modifier were absent. Only a drag that reads as dominantly horizontal past slop
                                // fires `onDragStart`, and only from that point does it consume, so a vertical or
                                // diagonal drag (e.g. one meant to scroll something else) is left alone too.
                                // `rememberUpdatedState` is what lets the one-time `pointerInput(Unit)` coroutine
                                // read the CURRENT match on whichever frame the drag actually resolves, rather
                                // than whatever match was live when this box first entered composition.
                                if (ghost != null) {
                                    val latestSlashMenu by rememberUpdatedState(slashMenu)
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .pointerInput(Unit) {
                                                detectHorizontalDragGestures(
                                                    onDragStart = { _ ->
                                                        latestSlashMenu.matches.singleOrNull()
                                                            ?.let(onSlashCommandSelected)
                                                    },
                                                    onHorizontalDrag = { change, _ -> change.consume() },
                                                )
                                            },
                                    )
                                }
                            }
                        }

                        TrailingComposerControl(
                            hasContent = hasContent,
                            isHoldingVoice = captureState == VoiceCaptureState.Holding,
                            micOffsetX = micOffsetX,
                            micOffsetY = micOffsetY,
                            cancelProgress = cancelProgress,
                            lockProgress = lockProgress,
                            puckVisible = puckVisible,
                            puckAlpha = micPuckAlpha.value,
                            onSend = onSend,
                            onStartLive = onStartLive,
                            liveActive = liveActive,
                            onRecordPress = onRecordPress,
                            onRecordRelease = onRecordRelease,
                            onRecordCancel = onRecordCancel,
                            onRecordLock = onRecordLock,
                            onMicDrag = { x, y -> micDragScope.launch { micDrag.snapTo(x); micDragY.snapTo(y) } },
                            onMicDragSettle = {
                                val homeward = tween<Float>(PUCK_RETURN_MS, easing = LinearOutSlowInEasing)
                                micDragScope.launch { micDrag.animateTo(0f, homeward) }
                                micDragScope.launch { micDragY.animateTo(0f, homeward) }
                                micDragScope.launch { micPuckAlpha.animateTo(0f, homeward) }
                            },
                            onTrailingSlotPositioned = { trailingSlotCoordinates = it },
                        )
                    }
                }
            }

            // anchorWidthPx starts at 0 before the first layout pass; skipping the popover for that
            // one frame is cheaper than sizing it off a width that was never measured.
            val popoverVisible = slashMenu.isOpen && anchorWidthPx > 0

            // Held here, OUTSIDE the popup's own (separately windowed) content, so a filter
            // keystroke narrowing `matches` — which recomposes that content — can never read this
            // as freshly false: it only resets on the actual closed→open edge, via the effect below.
            var hasEnteredOnce by remember { mutableStateOf(false) }
            LaunchedEffect(popoverVisible) {
                if (!popoverVisible) hasEnteredOnce = false
            }

            if (popoverVisible) {
                SlashMenuPopover(
                    matches = slashMenu.matches,
                    anchorWidthPx = anchorWidthPx,
                    onSelect = onSlashCommandSelected,
                    onDismissRequest = onSlashMenuDismissed,
                    hasEnteredOnce = hasEnteredOnce,
                    onEntered = { hasEnteredOnce = true },
                )
            }
        }
    }
}

/**
 * The composer's trailing control: Send when there is something to send, the mic when there is
 * not.
 *
 * **They share one fixed-size slot, stacked, rather than sitting side by side in the pill's Row.**
 * As Row siblings each holds its own width for the length of the swap, so the arriving button
 * lands *beside* the leaving one and then slides across as the other collapses. Stacked in a Box
 * sized to the target both already use, the crossfade happens in place and the row's width never
 * changes.
 *
 * Lifted out of the pill's `Row` for a second reason the layout does not show: inside a `Box`
 * nested in `RowScope`, `AnimatedVisibility` resolves to the `RowScope` overload and will not
 * compile against the inner receiver. Its own composable has neither scope to trip over.
 */
@Composable
private fun TrailingComposerControl(
    hasContent: Boolean,
    isHoldingVoice: Boolean,
    micOffsetX: Float,
    micOffsetY: Float,
    cancelProgress: Float,
    lockProgress: Float,
    puckVisible: Boolean,
    puckAlpha: Float,
    onSend: () -> Unit,
    onStartLive: (() -> Unit)?,
    liveActive: Boolean,
    onRecordPress: () -> Unit,
    onRecordRelease: () -> Unit,
    onRecordCancel: () -> Unit,
    onRecordLock: () -> Unit,
    onMicDrag: (dx: Float, dy: Float) -> Unit,
    onMicDragSettle: () -> Unit,
    onTrailingSlotPositioned: (LayoutCoordinates) -> Unit,
) {
    if (onStartLive == null) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .onGloballyPositioned(onTrailingSlotPositioned),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedVisibility(
                visible = hasContent,
                enter = fadeIn() + scaleIn(initialScale = 0.8f),
                exit = fadeOut() + scaleOut(targetScale = 0.8f),
            ) {
                SendButton(onClick = onSend)
            }
            AnimatedVisibility(
                visible = !hasContent,
                enter = fadeIn() + scaleIn(initialScale = 0.8f),
                exit = fadeOut() + scaleOut(targetScale = 0.8f),
            ) {
                MicButton(
                    puckVisible = puckVisible,
                    puckAlpha = puckAlpha,
                    offsetX = micOffsetX,
                    offsetY = micOffsetY,
                    cancelProgress = cancelProgress,
                    lockProgress = lockProgress,
                    onPress = onRecordPress,
                    onRelease = onRecordRelease,
                    onCancel = onRecordCancel,
                    onLock = onRecordLock,
                    onDrag = onMicDrag,
                    onDragSettle = onMicDragSettle,
                )
            }
        }
        return
    }

    // With Live enabled: MicButton smoothly collapses horizontally when typing
    // (keeping its own stable slot while Holding so drag/LockRail never shift),
    // and the far-right 40dp accent disc smoothly morphs Live <-> Send in place.
    Row(verticalAlignment = Alignment.CenterVertically) {
        AnimatedVisibility(
            visible = !hasContent,
            enter = fadeIn(tween(140)) + expandHorizontally(tween(180), expandFrom = Alignment.End),
            exit = fadeOut(tween(110)) + shrinkHorizontally(tween(160), shrinkTowards = Alignment.End),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .onGloballyPositioned(onTrailingSlotPositioned),
                contentAlignment = Alignment.Center,
            ) {
                MicButton(
                    puckVisible = puckVisible,
                    puckAlpha = puckAlpha,
                    offsetX = micOffsetX,
                    offsetY = micOffsetY,
                    cancelProgress = cancelProgress,
                    lockProgress = lockProgress,
                    onPress = onRecordPress,
                    onRelease = onRecordRelease,
                    onCancel = onRecordCancel,
                    onLock = onRecordLock,
                    onDrag = onMicDrag,
                    onDragSettle = onMicDragSettle,
                )
            }
        }

        val liveAlpha by animateFloatAsState(
            targetValue = if (isHoldingVoice && !hasContent) 0.25f else 1f,
            animationSpec = tween(durationMillis = 150),
            label = "live-btn-hold-dim",
        )
        Box(
            modifier = Modifier
                .size(48.dp)
                .graphicsLayer { alpha = liveAlpha },
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = hasContent,
                enter = fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.85f),
                exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.85f),
            ) {
                SendButton(onClick = onSend)
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = !hasContent,
                enter = fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.85f),
                exit = fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 0.85f),
            ) {
                val colors = LocalJarvisColors.current
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(
                            enabled = !isHoldingVoice,
                            role = Role.Button,
                            onClick = onStartLive,
                        )
                        .semantics {
                            contentDescription = if (liveActive) "Return to Live voice" else "Start Live voice"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (liveActive) {
                        val pulseTransition = rememberInfiniteTransition(label = "live-btn-pulse")
                        val pulseAlpha by pulseTransition.animateFloat(
                            initialValue = 0.18f,
                            targetValue = 0.42f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(900),
                                repeatMode = RepeatMode.Reverse,
                            ),
                            label = "live-btn-halo",
                        )
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(colors.success.copy(alpha = pulseAlpha)),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(if (liveActive) colors.success else MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        LiveWaveGlyph(
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The composer's send button — a 48dp touch target around a 40dp accent disc, the design's own
 * treatment. Its own composable rather than inline in [TrailingComposerControl], because
 * [LockedBar] draws the identical button unconditionally (the mock's own "send, the composer's
 * own send button unchanged") and a second copy is exactly how this file's attachment cells once
 * drifted into three different surfaces for the same role.
 */
@Composable
private fun LiveWaveGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = size.width * 0.11f
        val cy = size.height / 2f
        val heights = floatArrayOf(0.28f, 0.58f, 0.88f, 0.58f, 0.28f)
        val xs = floatArrayOf(0.14f, 0.32f, 0.50f, 0.68f, 0.86f)
        for (i in heights.indices) {
            val half = size.height * heights[i] / 2f
            val x = size.width * xs[i]
            drawLine(
                color = tint,
                start = Offset(x, cy - half),
                end = Offset(x, cy + half),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun SendButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = "Send",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** The recording dot's diameter, and the gap between it and the elapsed count. */
private val RECORDING_DOT_SIZE = 10.dp
private val RECORDING_DOT_GAP = 10.dp

/** The puck's journey home: it decelerates into place and stops exactly there. A spring was
 * tried and overshot — for a control that has just thrown a recording away, settling past the
 * mark and bouncing back reads as indecision. It fades out over the same span, so it is gone by
 * the time it lands rather than blinking out on arrival. */
private const val PUCK_RETURN_MS = 260

/** How much of the thumb's travel the hint follows — attached to the gesture, not racing it. */
private const val HINT_DRAG_FOLLOW_FRACTION = 0.4f

/** One full dim-and-back cycle of the recording dot. */
private const val RECORDING_PULSE_PERIOD_MS = 1_000

/**
 * What the pill shows in place of the `+` and the field while a take is running: a pulsing dot,
 * the elapsed count, and the cancel hint. The dot pulses rather than blinks — it never reaches
 * zero alpha, so "recording" is legible in a still screenshot as well as in motion.
 *
 * `fontFeatureSettings = "tnum"` fixes every digit to the same width, so a ticking count does not
 * shuffle its own glyphs each second — the same treatment the audio cell's elapsed label gets.
 *
 */
@Composable
private fun RecordingReadout(
    elapsedMs: Long,
    hintOffsetX: Float,
    cancelProgress: Float,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = modifier.padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RECORDING_DOT_GAP),
    ) {
        PulsingRecordingDot()
        Text(
            text = formatAudioDuration(elapsedMs.toInt()),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
        // Travels with the thumb at a fraction of its speed — enough to read as attached to the
        // gesture without racing it off the bar — and fades as the cancel closes in, so the words
        // are gone by the time they would be describing something already decided.
        Text(
            text = "‹ slide to cancel · release to send",
            modifier = Modifier
                .weight(1f)
                .offset { IntOffset((hintOffsetX * HINT_DRAG_FOLLOW_FRACTION).roundToInt(), 0) }
                .alpha(1f - cancelProgress),
            textAlign = TextAlign.End,
            fontSize = 13.sp,
            color = colors.textTertiary,
        )
    }
}

/**
 * The pulsing accent-danger dot that marks a take in progress — never reaching zero alpha, so
 * "recording" is legible in a still screenshot as well as in motion. Its own composable because
 * [RecordingReadout] and [LockedBar] both need it: pulled out the moment a second call site
 * appeared, rather than each animating its own copy of the same cycle out of step with the other.
 *
 * [paused] holds it still at full opacity in `colors.textQuaternary` instead — nothing is
 * actively capturing, so nothing here should read as still pulsing. Only [LockedBar] ever passes
 * `true`: an ordinary hold has no pause to reach.
 */
@Composable
private fun PulsingRecordingDot(modifier: Modifier = Modifier, size: Dp = RECORDING_DOT_SIZE, paused: Boolean = false) {
    val colors = LocalJarvisColors.current
    val pulse = rememberInfiniteTransition(label = "recordingDot")
    val dotAlpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = RECORDING_PULSE_PERIOD_MS / 2),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "recordingDotAlpha",
    )
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (paused) colors.textQuaternary else MaterialTheme.colorScheme.error.copy(alpha = dotAlpha)),
    )
}

/** How far left a hold must slide before the take is thrown away. Deliberately a long reach:
 * crossing it destroys the take outright, with no release to reconsider on. The design mock's
 * own figure is a much shorter -92dp; tried on glass, a reach that short fired off an ordinary
 * recording gesture, not just a deliberate cancel. A shorter intermediate value was tried next
 * and still triggered too easily. 170dp is where a real hold stopped crossing it by accident —
 * a deliberate departure from the mock, not a number to reconcile back to it. */
private val VOICE_NOTE_CANCEL_SLIDE = 170.dp

/**
 * How far *up* a hold must rise to latch a lock, short of half the cancel reach — see
 * [voiceDragOutcome]. The mock's own figure was 74dp; on a real hold it latched almost the moment
 * a thumb left the glyph, the same way [VOICE_NOTE_CANCEL_SLIDE]'s own mock figure fired too
 * easily before it was moved. 130dp is a first move in that same direction, not yet a confirmed
 * stopping point the way 170dp is — the trade runs the same both directions: too short and an
 * ordinary hold latches before the thumb meant it to, too long and the gesture stops being
 * reachable one-handed.
 */
private val VOICE_NOTE_LOCK_RISE = 130.dp

/** How far the puck may travel from home, so a long sweep never drags it off the input bar. */
private val VOICE_NOTE_PUCK_MAX_TRAVEL_X = 200.dp

/** How far the puck may follow the thumb upward — a fraction of the raw rise (see
 * [PUCK_VERTICAL_FOLLOW_FRACTION]). Raised from an original 18dp, which was picked to keep the
 * puck inside the composer pill's own clip — reasoning that stopped applying the moment the puck
 * moved to the pill's unclipped paint-layer split (see the composer `Row`'s own comment on why),
 * and which a real drag read as "the puck cannot move" rather than as a design choice. This is
 * the clamp's whole job now: capping an unusually long rise, not hiding the puck inside a
 * boundary it no longer respects. Still a first move, same as [VOICE_NOTE_LOCK_RISE] above. */
private val VOICE_NOTE_PUCK_MAX_TRAVEL_Y = 36.dp

/** How much of the thumb's rise the puck follows — its own fraction, not [HINT_DRAG_FOLLOW_FRACTION]:
 * the two happen to share a value today, but one drives a puck's position and the other a hint
 * text's, and nothing ties them together. */
private const val PUCK_VERTICAL_FOLLOW_FRACTION = 0.4f

/** The puck's own diameter, and the glyph inside it. */
private val VOICE_NOTE_PUCK_SIZE = 44.dp
private val VOICE_NOTE_PUCK_GLYPH_SIZE = 21.dp

/** The puck's ring thickness at rest and fully risen — it thickens as the lock gets closer,
 * mirroring the rail's own scale-up, so both affordances read as approaching the same threshold
 * together. */
private val VOICE_NOTE_PUCK_RING_GAP_MIN = 9.dp
private val VOICE_NOTE_PUCK_RING_GAP_MAX = 14.dp

/** The puck's own scale gain at a full lock rise — echoes [LOCK_RAIL_SCALE_GAIN] for the same
 * reason the ring gap does. */
private const val VOICE_NOTE_PUCK_LOCK_SCALE_GAIN = 0.1f

/**
 * The drag's own three-way verdict: whether the thumb's current position, measured from the
 * press, throws the take away, latches it hands-free, or means nothing yet.
 */
internal enum class VoiceDragOutcome { NONE, CANCEL, LOCK }

/**
 * [dx] and [dy] are the raw drag distance from the press, already clamped to the
 * leftward/upward quadrant the way [MicButton]'s own loop clamps them; [cancelSlidePx] and
 * [lockRisePx] are [VOICE_NOTE_CANCEL_SLIDE] and [VOICE_NOTE_LOCK_RISE] in pixels.
 *
 * **Cancel wins the region it already owned**, regardless of how far the thumb also rose: a
 * drag that has crossed the full cancel reach throws the take away even above the lock rise,
 * because that territory was cancel's before lock existed and nothing here narrows it. Lock
 * claims a disjoint region instead — risen past [lockRisePx] AND short of *half* the cancel
 * reach — so the two can never both fire for the same drag. A thumb that has risen enough to
 * lock but drifted past half the cancel reach without crossing all of it yields neither: still
 * just a hold, until the next move resolves it one way or the other.
 *
 * Both boundaries are inclusive on the side that already had a caller depending on it: cancel's
 * own `<=` is unchanged from before this verdict existed, and lock's rise re-uses the same `<=`
 * on the mock's own condition. Lock's *other* edge, the half-reach guard, is a strict `>` per the
 * mock — a thumb sitting exactly on that line falls through to [VoiceDragOutcome.NONE].
 */
internal fun voiceDragOutcome(dx: Float, dy: Float, cancelSlidePx: Float, lockRisePx: Float): VoiceDragOutcome =
    when {
        dx <= -cancelSlidePx -> VoiceDragOutcome.CANCEL
        dy <= -lockRisePx && dx > -cancelSlidePx / 2 -> VoiceDragOutcome.LOCK
        else -> VoiceDragOutcome.NONE
    }

/**
 * The mic: a hand-drawn glyph in a 48dp touch target, borderless like [AttachButton] beside it.
 * Drawn rather than imported — `Mic` is not among the icons `material-icons-core` ships, and the
 * alternative is a whole extended-icon artifact for one glyph.
 *
 * **Press-and-hold, resolved from the raw pointer stream.** `awaitFirstDown` fires [onPress] on
 * the down itself: no touch slop and no long-press delay, because a recorder that starts a beat
 * after the finger lands loses the first syllable. [onRelease] fires on the up *and* on a
 * cancellation, so a take can never be left running by a gesture the system took away.
 *
 * **While holding, the glyph becomes a filled puck that follows the thumb** — it is the thing
 * being dragged, so it has to be visible under a finger, and its horizontal travel is clamped so
 * a long sweep never carries it off the input bar. It reddens on the way to a cancel (see
 * [cancelProgress]): crossing that line is irreversible, so the approach is the only warning
 * there is. It also rises and grows on the way to a lock (see [lockProgress]) — a fraction of the
 * thumb's own rise, clamped short of the pill's own rounded top edge. Letting go, crossing the
 * cancel line, or latching the lock all end this puck's life one way or another: the first two
 * spring it home, the third simply stops existing (see below).
 *
 * **The same loop measures the drag on both axes**, clamped to the leftward/upward quadrant, and
 * hands both to [voiceDragOutcome] for the verdict. On [VoiceDragOutcome.CANCEL] it fires
 * [onCancel] once and springs the puck home, same as before this gesture also had a lock to
 * reach. On [VoiceDragOutcome.LOCK] it fires [onLock] once and does **not** spring anything home:
 * the caller answers a lock by unmounting this whole composable (its own KDoc explains why that
 * is safe), so there is nothing left here to animate back into place. Either verdict is terminal
 * for the gesture — checked once per move, first one to fire wins, and neither fires twice.
 * [onRelease] still fires on the eventual up regardless of which verdict (or none) preceded it;
 * the caller decides what that means once a cancel or a lock has already gone through.
 */
@Composable
private fun MicButton(
    puckVisible: Boolean,
    puckAlpha: Float,
    offsetX: Float,
    offsetY: Float,
    cancelProgress: Float,
    lockProgress: Float,
    onPress: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
    onLock: () -> Unit,
    onDrag: (dx: Float, dy: Float) -> Unit,
    onDragSettle: () -> Unit,
) {
    val colors = LocalJarvisColors.current
    val latestPress by rememberUpdatedState(onPress)
    val latestRelease by rememberUpdatedState(onRelease)
    val latestCancel by rememberUpdatedState(onCancel)
    val latestLock by rememberUpdatedState(onLock)
    val latestDrag by rememberUpdatedState(onDrag)
    val latestSettle by rememberUpdatedState(onDragSettle)

    Box(
        // No `clip` here, deliberately: a circular clip the size of the touch target slices the
        // puck off the moment it is dragged, which is the one thing this control has to be able
        // to do. There is no ripple to contain either — the gesture is raw pointer work.
        modifier = Modifier
            .size(48.dp)
            .pointerInput(Unit) {
                val cancelSlide = VOICE_NOTE_CANCEL_SLIDE.toPx()
                val lockRise = VOICE_NOTE_LOCK_RISE.toPx()
                val maxTravelX = VOICE_NOTE_PUCK_MAX_TRAVEL_X.toPx()
                awaitEachGesture {
                    // Unconsumed-or-not: this is a leaf with nothing above it competing for the
                    // down, so waiting for an unclaimed one would only ever drop a legitimate press.
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    latestPress()
                    // Follow THIS pointer to its up, wherever on the screen it travels.
                    // `waitForUpOrCancellation` cannot be used here: it reports a cancellation the
                    // moment the finger leaves this node's bounds, which would end a take as soon
                    // as the thumb slid off the glyph — and a thumb that leaves the mic while still
                    // pressed is a normal part of holding, not an abandoned gesture. A pointer the
                    // system takes away entirely drops out of `changes` and ends the loop, so a
                    // real cancellation still releases rather than leaving a take running.
                    var pointer = down
                    var settled = false
                    while (pointer.pressed) {
                        pointer = awaitPointerEvent().changes
                            .firstOrNull { it.id == down.id } ?: break
                        pointer.consume()
                        if (settled) continue
                        // Leftward and upward travel is what the puck and the lock rail follow.
                        // Pulling right or down past the start reads as coming back, not as going
                        // somewhere else.
                        val dx = (pointer.position.x - down.position.x).coerceIn(-maxTravelX, 0f)
                        val dy = (pointer.position.y - down.position.y).coerceAtMost(0f)
                        latestDrag(dx, dy)
                        when (voiceDragOutcome(dx, dy, cancelSlide, lockRise)) {
                            VoiceDragOutcome.CANCEL -> {
                                settled = true
                                latestSettle()
                                latestCancel()
                            }
                            VoiceDragOutcome.LOCK -> {
                                settled = true
                                latestLock()
                            }
                            VoiceDragOutcome.NONE -> {}
                        }
                    }
                    // A cancel has already sent the puck home; a lock is about to unmount it
                    // instead (see this function's own KDoc). Only a gesture that settled neither
                    // way still owes the puck its return.
                    if (!settled) latestSettle()
                    latestRelease()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (puckVisible) {
            MicPuck(
                cancelProgress = cancelProgress,
                lockProgress = lockProgress,
                modifier = Modifier
                    .offset {
                        val followY = (offsetY * PUCK_VERTICAL_FOLLOW_FRACTION)
                            .coerceAtLeast(-VOICE_NOTE_PUCK_MAX_TRAVEL_Y.toPx())
                        IntOffset(x = offsetX.roundToInt(), y = followY.roundToInt())
                    }
                    .alpha(puckAlpha),
            )
        } else {
            MicGlyph(tint = colors.textSecondary, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * The mic while a take is running: an accent disc under a soft ring of its own colour, carrying
 * the same glyph in the surface tone. [cancelProgress] runs 0→1 across the cancel sweep and
 * carries the fill from accent to the error token, so how close the thumb is to throwing the take
 * away is legible without reading anything. [lockProgress] runs 0→1 across the rise instead, and
 * grows both the ring (see [VOICE_NOTE_PUCK_RING_GAP_MIN]/`_MAX`) and the whole puck's own scale —
 * the same approach-the-threshold language [LockRail] answers from above.
 *
 * The ring is drawn as a wider translucent circle behind the disc rather than a shadow or a
 * border, so it can grow without moving the disc or changing what the row measures.
 */
@Composable
private fun MicPuck(cancelProgress: Float, lockProgress: Float, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val fill = lerp(accent, MaterialTheme.colorScheme.error, cancelProgress)
    val ringGap = VOICE_NOTE_PUCK_RING_GAP_MIN +
        (VOICE_NOTE_PUCK_RING_GAP_MAX - VOICE_NOTE_PUCK_RING_GAP_MIN) * lockProgress
    val scale = 1f + VOICE_NOTE_PUCK_LOCK_SCALE_GAIN * lockProgress
    Box(
        modifier = modifier
            .size(VOICE_NOTE_PUCK_SIZE)
            .graphicsLayer { scaleX = scale; scaleY = scale },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .background(fill.copy(alpha = 0.18f)),
        )
        Box(
            modifier = Modifier
                .size(VOICE_NOTE_PUCK_SIZE - ringGap)
                .clip(CircleShape)
                .background(fill),
            contentAlignment = Alignment.Center,
        ) {
            MicGlyph(
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(VOICE_NOTE_PUCK_GLYPH_SIZE),
            )
        }
    }
}

/** A capsule, a stem and a base — the mic the design draws, at whatever size [modifier] gives it. */
@Composable
private fun MicGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.1f, cap = StrokeCap.Round)
        // The capsule the voice goes into: centred, half the glyph's width, rounded to its own ends.
        val capsuleWidth = w * 0.34f
        val capsuleHeight = h * 0.5f
        drawRoundRect(
            color = tint,
            topLeft = Offset(x = (w - capsuleWidth) / 2f, y = h * 0.08f),
            size = Size(capsuleWidth, capsuleHeight),
            cornerRadius = CornerRadius(capsuleWidth / 2f),
        )
        // The stem down to the base line.
        drawLine(
            color = tint,
            start = Offset(w / 2f, h * 0.7f),
            end = Offset(w / 2f, h * 0.9f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.28f, h * 0.9f),
            end = Offset(w * 0.72f, h * 0.9f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
    }
}

/** How far above the composer `Box`'s own bottom edge the lock rail sits — applied below as an
 * `.offset(...)`, deliberately never a `.padding(...)`: an offset only moves where an already-
 * measured child is drawn, while padding adds to what the parent `Box` measures it as needing,
 * and a floating overlay must never make the row it floats above grow to make room for it. The
 * mock's own figure (`bottom:70px`) — clear of the mic by a wide margin, which is the gap this
 * keeps: horizontally the rail now centres on the mic's own measured position (see
 * [ChatInputBar]'s own `micCenterXPx`) rather than a fixed inset from the trailing edge, so it
 * tracks the mic wherever it sits instead of an inset tuned against one width. Also the gap
 * between the rail's pill and its chevron, and how far it rises as the lock gets closer. */
private val LOCK_RAIL_BOTTOM_INSET = 70.dp

/** [LockRail]'s own horizontal position when [ChatInputBar]'s live measurement of the mic isn't
 * available yet (composition's very first frame, before any layout pass has run) — a rough stand-
 * in for the alignment above, not a value this file otherwise leans on. */
private val LOCK_RAIL_FALLBACK_END_INSET = 19.dp

private val LOCK_RAIL_GAP = 5.dp
private val LOCK_RAIL_RISE = 8.dp
private val LOCK_RAIL_PILL_SIZE = 36.dp

/** Past this fraction of the lock reach, the rail flips from an outlined pill to an accent-filled
 * one — the same "close enough to commit" language [MicPuck]'s own reddening cancel warns with. */
private const val LOCK_RAIL_NEAR_THRESHOLD = 0.6f
private const val LOCK_RAIL_SCALE_GAIN = 0.08f
private const val LOCK_RAIL_COLOR_TRANSITION_MS = 120
private const val LOCK_RAIL_CHEVRON_NUDGE_MS = 1_100
private val LOCK_RAIL_CHEVRON_NUDGE_DISTANCE = 3.dp

/**
 * The affordance that appears above the mic while holding, not yet locked: a pill carrying the
 * lock glyph, a chevron nudging above it. [lockProgress] drives its own rise and scale — nearer
 * the lock, the pill lifts and grows, and past [LOCK_RAIL_NEAR_THRESHOLD] of the reach it flips
 * from outlined to accent-filled, the same threshold-crossing language the rest of this gesture
 * already uses. [cancelProgress] fades it out instead: a thumb closing in on a cancel is not
 * closing in on a lock, however far it also rose, so showing both live at once would be a lie
 * about which one is about to fire.
 *
 * [centerXPx] is the mic's own measured horizontal centre, in [modifier]'s coordinate space (see
 * [ChatInputBar]'s own `micCenterXPx`) — this pill centres on it directly rather than being
 * inset from an edge, so [modifier] carries [Alignment.BottomStart], not `BottomEnd`.
 */
@Composable
private fun LockRail(lockProgress: Float, cancelProgress: Float, centerXPx: Float, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val lockNear = lockProgress > LOCK_RAIL_NEAR_THRESHOLD
    val fill by animateColorAsState(
        targetValue = if (lockNear) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        animationSpec = tween(LOCK_RAIL_COLOR_TRANSITION_MS),
        label = "lockRailFill",
    )
    val glyphTint by animateColorAsState(
        targetValue = if (lockNear) MaterialTheme.colorScheme.onPrimary else colors.textSecondary,
        animationSpec = tween(LOCK_RAIL_COLOR_TRANSITION_MS),
        label = "lockRailGlyph",
    )
    Column(
        modifier = modifier
            .offset {
                IntOffset(
                    x = (centerXPx - LOCK_RAIL_PILL_SIZE.toPx() / 2f).roundToInt(),
                    y = -LOCK_RAIL_BOTTOM_INSET.roundToPx(),
                )
            }
            .graphicsLayer {
                val scale = 1f + LOCK_RAIL_SCALE_GAIN * lockProgress
                scaleX = scale
                scaleY = scale
                translationY = -LOCK_RAIL_RISE.toPx() * lockProgress
                alpha = (0.5f + 0.5f * lockProgress - 0.5f * cancelProgress).coerceIn(0f, 1f)
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LOCK_RAIL_GAP),
    ) {
        Box(
            modifier = Modifier
                .size(LOCK_RAIL_PILL_SIZE)
                .shadow(elevation = 4.dp, shape = CircleShape)
                .clip(CircleShape)
                .background(fill)
                .border(1.dp, colors.borderField, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            LockGlyph(tint = glyphTint, modifier = Modifier.size(15.dp))
        }
        LockRailChevron(tint = colors.textQuaternary, modifier = Modifier.size(13.dp))
    }
}

/** A padlock — a rounded body under an open shackle arc, hand-drawn for the same reason
 * [MicGlyph] is: there is no lock icon in `material-icons-core`. */
@Composable
private fun LockGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val bodyWidth = w * 0.7f
        val bodyTop = h * 0.42f
        val bodyHeight = h * 0.5f
        drawRoundRect(
            color = tint,
            topLeft = Offset((w - bodyWidth) / 2f, bodyTop),
            size = Size(bodyWidth, bodyHeight),
            cornerRadius = CornerRadius(w * 0.1f),
        )
        drawArc(
            color = tint,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.24f, h * 0.04f),
            size = Size(w * 0.52f, h * 0.56f),
            style = Stroke(width = w * 0.12f, cap = StrokeCap.Round),
        )
    }
}

/** The rail's own chevron, nudging up and down on a loop while it is shown — the "keep going"
 * cue the pill's rise alone does not carry once a drag has been held still for a beat. */
@Composable
private fun LockRailChevron(tint: Color, modifier: Modifier = Modifier) {
    val reducedMotion = rememberReducedMotion()
    val nudge = rememberInfiniteTransition(label = "lockRailChevron")
    val nudgeProgress by nudge.animateFloat(
        initialValue = 0f,
        targetValue = if (reducedMotion) 0f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(LOCK_RAIL_CHEVRON_NUDGE_MS / 2),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "lockRailChevronNudge",
    )
    Canvas(
        modifier = modifier.offset {
            IntOffset(0, -(nudgeProgress * LOCK_RAIL_CHEVRON_NUDGE_DISTANCE.toPx()).roundToInt())
        },
    ) {
        val stroke = Stroke(width = size.width * 0.16f, cap = StrokeCap.Round)
        val path = Path().apply {
            moveTo(size.width * 0.18f, size.height * 0.68f)
            lineTo(size.width * 0.5f, size.height * 0.28f)
            lineTo(size.width * 0.82f, size.height * 0.68f)
        }
        drawPath(path, color = tint, style = stroke)
    }
}

/**
 * The `+` affordance: a borderless glyph in a 48dp touch target, no drawn ring or fill of its
 * own even when idle. Idle, the glyph draws in a muted token; [active] (the sheet is open)
 * takes the accent token and turns 45° into an "×", so the same control reads as "open" and
 * "close" without needing a second glyph. A plain text glyph, not a Material icon: `Add`/
 * `Close` are not among the handful this app already limits itself to from
 * `material-icons-core` (see `SelectionBar.kt`'s own note on `Close`), and a hand-drawn "+" is
 * one line, not a new dependency.
 */
@Composable
private fun AttachButton(active: Boolean, onClick: () -> Unit) {
    val colors = LocalJarvisColors.current
    val accent = MaterialTheme.colorScheme.primary
    val rotation by animateFloatAsState(targetValue = if (active) 45f else 0f, label = "attachButtonRotation")
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "+",
            fontSize = 24.sp,
            color = if (active) accent else colors.textSecondary,
            modifier = Modifier.graphicsLayer { rotationZ = rotation },
        )
    }
}

/** [LockedBar]'s own corner radius, the gap between its children, its internal padding
 * (`top/end/bottom/start`, mirroring the mock's own `5/6/5/12`), and its fade-in entrance. */
private val LOCKED_BAR_CORNER = 24.dp
private val LOCKED_BAR_GAP = 9.dp
private val LOCKED_BAR_PADDING_TOP = 5.dp
private val LOCKED_BAR_PADDING_END = 6.dp
private val LOCKED_BAR_PADDING_BOTTOM = 5.dp
private val LOCKED_BAR_PADDING_START = 12.dp
private const val LOCKED_BAR_ENTRANCE_MS = 180

/** [LockedBar]'s discard and pause/resume buttons share this visual disc size — the mock's own
 * note on the two of them being the same 34px figure — wrapped by a 48dp touch target each (see
 * [CircularAttachmentAffordance]). */
private val LOCKED_BAR_ACTION_VISUAL_SIZE = 34.dp
private val LOCKED_BAR_TRASH_GLYPH_SIZE = 16.dp
private val LOCKED_BAR_PAUSE_GLYPH_SIZE = 15.dp

/** [Waveform]'s own height and the gap between its bars — the mock's own `22px`/`3px` figures. */
private val VOICE_WAVEFORM_HEIGHT = 22.dp
private val VOICE_WAVEFORM_BAR_GAP = 3.dp

/** A ceiling on each bar's own width, tuned low enough that it is *always* the binding constraint
 * — not just in landscape, but in portrait whether [LockedBar]'s pause/resume button is present or
 * gone. [captureLive] going false drops that 48dp button plus its own gap from the row, which
 * hands [Waveform] more width the same way a landscape row does; without a bound tight enough to
 * already be biting in the narrower, button-present case, that extra width would go straight into
 * fatter bars, and the strip would visibly resize the instant the button disappeared. Bounding the
 * bar rather than the container is what makes this the same fix as the extra width, not a second
 * one: the strip's total width falls out of the bar count and this one number, so gaining or
 * losing room anywhere in the row only ever changes the empty space [Waveform] centres the strip
 * in, never the bars themselves. 4dp is under the narrowest measured natural width (portrait, with
 * the pause button, ~4.9dp on a Pixel 10 Pro) with a safety margin for other screens; landscape
 * (~29dp natural) is nowhere near it either way. */
private val VOICE_WAVEFORM_MAX_BAR_WIDTH = 4.dp

/** A silent bar still draws this fraction of [VOICE_WAVEFORM_HEIGHT] — a hairline rather than
 * nothing, so a flat stretch of real silence reads as the strip holding still, not as the strip
 * having vanished. */
private const val VOICE_WAVEFORM_MIN_HEIGHT_FRACTION = 0.08f

/** [Waveform]'s own paused treatment — dims, never scales. The mock's own 40% height figure
 * described *its* bars, which were decorative and always tall (32-100%); real amplitude is
 * already low, and scaling it further crushes most bars down to the same 8% floor a genuinely
 * silent one draws at, reading as "the strip went flat" rather than "capture paused." Pausing
 * stops capture, it does not erase what was captured, so nothing about the strip changes except
 * that it stops moving — dimming alone says that; a squashed shape said something no longer true. */
private const val VOICE_WAVEFORM_PAUSED_ALPHA = 0.55f

/**
 * The bar a locked take replaces the whole composer pill with: a discard button, the same
 * pulsing dot [RecordingReadout] draws, a live timer, a centred [Waveform], a pause/resume
 * button, and the composer's own [SendButton].
 *
 * Its own full pill rather than content inside the composer's — [ChatInputBar]'s own call site
 * gives it the same outer margin the ordinary pill gets, but the border, fill and corner radius
 * are drawn here, not shared with it, because nothing about this bar's shape needs to match a
 * text field's.
 *
 * Enters on a short fade rather than appearing instantly: a lock is a state the user just
 * committed to with a gesture, not a value that was already on screen, so it earns the same
 * "arriving" treatment new content elsewhere in this app gets. Opacity only, deliberately no
 * accompanying translate — the mock's own entrance pairs the fade with a 6px rise, but at this
 * bar's own scale even that reads as a slide up from below rather than a settle, so the fade
 * carries the whole thing alone.
 *
 * [captureLive] hides the pause/resume button entirely rather than merely disabling it: once the
 * 5-minute cap or the app leaving the foreground has already stopped the encoder, there is
 * nothing left for a tap to do — `VoiceRecorder.pause()` is already a no-op from anything but a
 * live recording — and a control that visibly does nothing is worse than no control at all. The
 * dot and the waveform take the same [paused] treatment once capture has ended this way — see
 * `visuallyPaused`, below.
 */
@Composable
private fun LockedBar(
    elapsedMs: Long,
    paused: Boolean,
    captureLive: Boolean,
    waveformSamples: List<Float>,
    onDiscard: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    // The dot's whole job is to say "capturing, right now" and the waveform's is to show what
    // it's hearing — both would keep making that claim after the cap or a background-stop has
    // already ended capture, since neither reads `captureLive` on its own. Once capture has
    // ended there is nothing left for either to honestly report, so they take the SAME stilled/
    // dimmed look `paused` already gives them — a real pause and an ended take describe the same
    // fact to the user (nothing is being recorded right now), not two facts that happen to look
    // alike.
    val visuallyPaused = paused || !captureLive
    val reducedMotion = rememberReducedMotion()
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entrance.animateTo(
            1f,
            tween(if (reducedMotion) 0 else LOCKED_BAR_ENTRANCE_MS, easing = LinearOutSlowInEasing),
        )
    }
    Row(
        modifier = modifier
            .graphicsLayer { alpha = entrance.value }
            .fillMaxWidth()
            .clip(RoundedCornerShape(LOCKED_BAR_CORNER))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderInput, RoundedCornerShape(LOCKED_BAR_CORNER))
            .padding(
                start = LOCKED_BAR_PADDING_START,
                top = LOCKED_BAR_PADDING_TOP,
                end = LOCKED_BAR_PADDING_END,
                bottom = LOCKED_BAR_PADDING_BOTTOM,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LOCKED_BAR_GAP),
    ) {
        CircularAttachmentAffordance(
            onClick = onDiscard,
            onClickLabel = "Discard recording",
            modifier = Modifier.size(48.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(LOCKED_BAR_ACTION_VISUAL_SIZE)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                TrashGlyph(tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(LOCKED_BAR_TRASH_GLYPH_SIZE))
            }
        }
        PulsingRecordingDot(paused = visuallyPaused)
        Text(
            text = formatAudioDuration(elapsedMs.toInt()),
            fontSize = 14.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onBackground,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
        Waveform(
            samples = waveformSamples,
            paused = visuallyPaused,
            modifier = Modifier
                .weight(1f)
                .height(VOICE_WAVEFORM_HEIGHT),
        )
        if (captureLive) {
            CircularAttachmentAffordance(
                onClick = if (paused) onResume else onPause,
                onClickLabel = if (paused) "Resume recording" else "Pause recording",
                modifier = Modifier.size(48.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(LOCKED_BAR_ACTION_VISUAL_SIZE)
                        .clip(CircleShape)
                        // Deepens while paused rather than a second, separate fill — the same
                        // "derive from Ink, don't invent a fresh neutral" reasoning
                        // `ImageGridOverflowScrim` already gives this app's palette file.
                        .background(MaterialTheme.colorScheme.onBackground.copy(alpha = if (paused) 0.12f else 0.06f)),
                    contentAlignment = Alignment.Center,
                ) {
                    PauseResumeGlyph(
                        paused = paused,
                        tint = colors.iconPrimary,
                        modifier = Modifier.size(LOCKED_BAR_PAUSE_GLYPH_SIZE),
                    )
                }
            }
        }
        SendButton(onClick = onSend)
    }
}

/**
 * [LockedBar]'s waveform — a scrolling window onto [ChatViewModel.voiceWaveformSamples], oldest
 * first, one bar per entry: a poll pushes a fresh bar in at the right and the oldest falls off
 * the left, and a bar drawn once never changes again, so speech piles bars up and silence leaves
 * a visibly flat run scrolling through. [samples] holding fewer than
 * [VOICE_WAVEFORM_BAR_COUNT] entries — the first fraction of a second of a fresh take — draws
 * only that many bars, right-aligned, rather than padding in fabricated silence on the left.
 *
 * Bar width is always [VOICE_WAVEFORM_MAX_BAR_WIDTH] and the strip is centred in whatever width
 * the row hands this — that bound's own doc has why it is tuned to be the binding constraint in
 * every case this composable is asked to fill, not just landscape's. That is what keeps the bars
 * themselves a fixed size: only the empty space around the strip grows or shrinks when the row's
 * available width does, which includes [LockedBar]'s pause/resume button appearing and
 * disappearing, not only a rotation.
 *
 * No per-bar loop: the mock's own 620–980ms alternating animation is decoration tuned for a
 * static mock, and a bar here already carries a real reading — animating it on top would make it
 * lie about a second one that never arrived. [paused] dims every bar already drawn via
 * [VOICE_WAVEFORM_PAUSED_ALPHA] rather than swapping in new data or reshaping it — [ChatViewModel]'s
 * own poller has already stopped appending by the time this is ever true, so the strip is already
 * exactly what it draws, just dimmed in place.
 */
@Composable
private fun Waveform(samples: List<Float>, paused: Boolean, modifier: Modifier = Modifier) {
    val barColor = LocalJarvisColors.current.iconPrimary
    val density = LocalDensity.current
    val gapPx = with(density) { VOICE_WAVEFORM_BAR_GAP.toPx() }
    val barWidth = with(density) { VOICE_WAVEFORM_MAX_BAR_WIDTH.toPx() }
    val alpha = if (paused) VOICE_WAVEFORM_PAUSED_ALPHA else 1f
    Canvas(modifier = modifier) {
        val stripWidth = barWidth * VOICE_WAVEFORM_BAR_COUNT + gapPx * (VOICE_WAVEFORM_BAR_COUNT - 1)
        // Floored at zero: a row narrower than the fixed strip (an extreme accessibility font
        // scale, a very narrow foldable) would otherwise go negative here and draw the leftmost
        // bars off-canvas — Compose clips silently, so an unfloored offset fails invisibly, with
        // no crash and nothing to catch it, rather than the crowded-but-whole strip this gives it
        // instead.
        val leadingOffset = ((size.width - stripWidth) / 2f).coerceAtLeast(0f)
        val leadingEmptySlots = VOICE_WAVEFORM_BAR_COUNT - samples.size
        samples.forEachIndexed { index, amplitude ->
            val barHeight = size.height * (VOICE_WAVEFORM_MIN_HEIGHT_FRACTION +
                (1f - VOICE_WAVEFORM_MIN_HEIGHT_FRACTION) * amplitude)
            val x = leadingOffset + (leadingEmptySlots + index) * (barWidth + gapPx)
            drawRoundRect(
                color = barColor.copy(alpha = alpha),
                topLeft = Offset(x, (size.height - barHeight) / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f),
            )
        }
    }
}

/** A bin — a lid with two open tabs over a ribbed body, hand-drawn for the same reason
 * [MicGlyph] and [LockGlyph] are: there is no trash icon in `material-icons-core`. */
@Composable
private fun TrashGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.1f, cap = StrokeCap.Round)
        drawLine(
            color = tint,
            start = Offset(w * 0.15f, h * 0.28f),
            end = Offset(w * 0.85f, h * 0.28f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.38f, h * 0.28f),
            end = Offset(w * 0.42f, h * 0.12f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.62f, h * 0.28f),
            end = Offset(w * 0.58f, h * 0.12f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.24f, h * 0.32f),
            size = Size(w * 0.52f, h * 0.56f),
            cornerRadius = CornerRadius(w * 0.06f),
            style = stroke,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.4f, h * 0.42f),
            end = Offset(w * 0.4f, h * 0.78f),
            strokeWidth = stroke.width * 0.7f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.6f, h * 0.42f),
            end = Offset(w * 0.6f, h * 0.78f),
            strokeWidth = stroke.width * 0.7f,
            cap = StrokeCap.Round,
        )
    }
}

/** Two rounded bars while recording, a right-pointing triangle while [paused] — the glyph shows
 * the tap's own effect (pause it / resume it), not the current state, the same convention
 * `AudioPlayerCell`'s own play/pause glyph already follows. Hand-drawn for the same reason
 * [TrashGlyph] is: no icon in `material-icons-core` covers a pause bars glyph, and drawing both
 * shapes the same way keeps them a matched pair rather than one drawn and one borrowed. */
@Composable
private fun PauseResumeGlyph(paused: Boolean, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        if (paused) {
            val path = Path().apply {
                moveTo(size.width * 0.24f, size.height * 0.1f)
                lineTo(size.width * 0.24f, size.height * 0.9f)
                lineTo(size.width * 0.88f, size.height * 0.5f)
                close()
            }
            drawPath(path, color = tint)
        } else {
            val barWidth = size.width * 0.22f
            val barHeight = size.height * 0.8f
            val gap = size.width * 0.2f
            val top = (size.height - barHeight) / 2f
            val radius = CornerRadius(1.dp.toPx())
            drawRoundRect(
                color = tint,
                topLeft = Offset(size.width / 2f - gap / 2f - barWidth, top),
                size = Size(barWidth, barHeight),
                cornerRadius = radius,
            )
            drawRoundRect(
                color = tint,
                topLeft = Offset(size.width / 2f + gap / 2f, top),
                size = Size(barWidth, barHeight),
                cornerRadius = radius,
            )
        }
    }
}

/**
 * A thin scroll thumb on the right edge, shown only when a tall multi-line field has text
 * scrolled out of view. It is sized to the visible fraction of the content and moved by the
 * scroll position, so it says *how much* is hidden and *where you are* — not merely that some
 * text exists off-screen. Keys off the field's own [scrollState]; [viewportPx] is the field's
 * measured height, the visible slice of the content being scrolled. Internal, not private: this
 * takes nothing composer-specific (a generic [ScrollState] plus two primitives), so the media
 * preview's caption field reuses it directly for the same "grow, then scroll" treatment rather
 * than a second copy.
 */
@Composable
internal fun BoxScope.HiddenContentIndicator(
    scrollState: ScrollState,
    viewportPx: Int,
    thumbColor: Color,
) {
    if (scrollState.maxValue <= 0 || viewportPx <= 0) return
    val density = LocalDensity.current
    val trackDp = with(density) { viewportPx.toDp() }
    val contentPx = viewportPx + scrollState.maxValue
    val thumbDp = trackDp * (viewportPx.toFloat() / contentPx)
    val offsetDp = (trackDp - thumbDp) * (scrollState.value.toFloat() / scrollState.maxValue)
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .offset(y = offsetDp)
            .width(3.dp)
            .height(thumbDp)
            .clip(RoundedCornerShape(2.dp))
            .background(thumbColor.copy(alpha = 0.5f)),
    )
}
