package com.jarvis.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.ui.chat.attachments.DocumentChipRow
import com.jarvis.app.ui.chat.attachments.PickedFile
import com.jarvis.app.ui.chat.attachments.formatAudioDuration
import com.jarvis.app.ui.components.rememberReducedMotion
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
 * **While [recording], the leading half of the pill is replaced** by a pulsing dot and the
 * elapsed count, and the trailing mic **stays mounted** — not for looks, but because it owns the
 * press-and-hold gesture: unmounting the node holding a still-down pointer makes Compose cancel
 * that gesture, which would end the take on the frame it began. Anything that reworks this row
 * must keep the mic composed for the whole press.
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
@Composable
internal fun ChatInputBar(
    state: TextFieldState,
    onSend: () -> Unit,
    slashMenu: SlashMenu,
    onSlashCommandSelected: (CommandDto) -> Unit,
    onSlashMenuDismissed: () -> Unit,
    onAddAttachmentsClick: () -> Unit,
    attachSheetOpen: Boolean,
    documents: List<PickedFile>,
    onRemoveDocument: (localId: String) -> Unit,
    recording: Boolean,
    recordingElapsedMs: Long,
    onRecordPress: () -> Unit,
    onRecordRelease: () -> Unit,
    onRecordCancel: () -> Unit,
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
    // Starts invisible: at first composition no take has run, and an alpha of 1 here would paint
    // a puck sitting over an idle mic.
    val micPuckAlpha = remember { Animatable(0f) }
    val micDragScope = rememberCoroutineScope()
    val micOffsetX = micDrag.value
    LaunchedEffect(recording) {
        if (recording) {
            micDrag.snapTo(0f)
            micPuckAlpha.snapTo(1f)
        }
    }
    val cancelSlidePx = with(LocalDensity.current) { VOICE_NOTE_CANCEL_SLIDE.toPx() }
    val cancelProgress = (-micOffsetX / cancelSlidePx).coerceIn(0f, 1f)
    // The puck outlives `recording` by exactly the length of its journey home: a cancel ends the
    // take on the frame it fires, and unmounting the puck there would mean the return animation
    // never has anything to draw.
    val puckVisible = micPuckAlpha.value > 0.01f
    val scrollState = rememberScrollState()
    var anchorWidthPx by remember { mutableStateOf(0) }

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
        Box(modifier = Modifier.onGloballyPositioned { anchorWidthPx = it.size.width }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = COMPOSER_HORIZONTAL_INSET, vertical = 6.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, colors.borderInput, RoundedCornerShape(24.dp))
                    // Symmetric now that both ends carry a control (`+` leading, send trailing) —
                    // each brings its own optical margin, so the pill no longer needs the text to
                    // start flush against its edge the way it did with only a trailing button.
                    .padding(start = 6.dp, end = 6.dp, top = 5.dp, bottom = 5.dp)
                    // Innermost, so it constrains the CONTENT row, not the padded pill: the content is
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
                // The recording bar replaces the leading half of the pill: the `+` and the
                // field have nothing to offer mid-capture, and the design draws the elapsed
                // count in their place. The trailing slot below is deliberately OUTSIDE this
                // branch — see this composable's own KDoc on why the mic must stay composed.
                if (recording) {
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

                        BasicTextField(
                            state = state,
                            textStyle = fieldTextStyle.copy(color = MaterialTheme.colorScheme.onBackground),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            // Grow with the text up to five lines, then scroll inside — the relayout is instant,
                            // which is what every native chat composer does (WhatsApp, Jetchat). Unbounded, a
                            // long paste would swallow the whole screen.
                            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
                            scrollState = scrollState,
                            modifier = Modifier
                                .fillMaxWidth()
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
                    recording = recording,
                    micOffsetX = micOffsetX,
                    cancelProgress = cancelProgress,
                    puckVisible = puckVisible,
                    puckAlpha = micPuckAlpha.value,
                    onSend = onSend,
                    onRecordPress = onRecordPress,
                    onRecordRelease = onRecordRelease,
                    onRecordCancel = onRecordCancel,
                    onMicDrag = { x -> micDragScope.launch { micDrag.snapTo(x) } },
                    onMicDragSettle = {
                        val homeward = tween<Float>(PUCK_RETURN_MS, easing = LinearOutSlowInEasing)
                        micDragScope.launch { micDrag.animateTo(0f, homeward) }
                        micDragScope.launch { micPuckAlpha.animateTo(0f, homeward) }
                    },
                )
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
    recording: Boolean,
    micOffsetX: Float,
    cancelProgress: Float,
    puckVisible: Boolean,
    puckAlpha: Float,
    onSend: () -> Unit,
    onRecordPress: () -> Unit,
    onRecordRelease: () -> Unit,
    onRecordCancel: () -> Unit,
    onMicDrag: (Float) -> Unit,
    onMicDragSettle: () -> Unit,
) {
    Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        // Appears only once there is something to send — the design's own behaviour. The mic is
        // its mirror, so the two never show together and the slot is never empty.
        AnimatedVisibility(
            visible = hasContent,
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 0.8f),
        ) {
            // A 48dp touch target around a 40dp visual — the tap area meets the quality bar
            // without inflating the button the design drew.
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onSend),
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

        // One call site, never inside the composer's `recording` branch, so the node holding a
        // still-down pointer is never torn down mid-press.
        AnimatedVisibility(
            visible = !hasContent,
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 0.8f),
        ) {
            MicButton(
                puckVisible = puckVisible,
                puckAlpha = puckAlpha,
                offsetX = micOffsetX,
                cancelProgress = cancelProgress,
                onPress = onRecordPress,
                onRelease = onRecordRelease,
                onCancel = onRecordCancel,
                onDrag = onMicDrag,
                onDragSettle = onMicDragSettle,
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
    Row(
        modifier = modifier.padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RECORDING_DOT_GAP),
    ) {
        Box(
            modifier = Modifier
                .size(RECORDING_DOT_SIZE)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.error.copy(alpha = dotAlpha)),
        )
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

/** How far left a hold must slide before the take is thrown away. Deliberately a long reach:
 * crossing it destroys the take outright, with no release to reconsider on. The design mock's
 * own figure is a much shorter -92dp; tried on glass, a reach that short fired off an ordinary
 * recording gesture, not just a deliberate cancel. A shorter intermediate value was tried next
 * and still triggered too easily. 170dp is where a real hold stopped crossing it by accident —
 * a deliberate departure from the mock, not a number to reconcile back to it. */
private val VOICE_NOTE_CANCEL_SLIDE = 170.dp

/**
 * How far *up* a hold must rise to leave the region a cancel can fire in.
 *
 * Nothing happens above this line today — the hands-free gesture that will one day claim it is
 * not built, and nothing on screen hints that it should be. It is read all the same, as a guard
 * on cancel: a thumb that has risen this far is not cancelling, however far left it also went.
 * That is what lets that gesture arrive later taking only territory cancel never had, instead of
 * carving a behaviour out of one people have already learned.
 */
private val VOICE_NOTE_LOCK_RISE = 74.dp

/** How far the puck may travel from home, so a long sweep never drags it off the input bar. */
private val VOICE_NOTE_PUCK_MAX_TRAVEL_X = 200.dp


/** The puck's own diameter, and the glyph inside it. */
private val VOICE_NOTE_PUCK_SIZE = 44.dp
private val VOICE_NOTE_PUCK_GLYPH_SIZE = 21.dp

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
 * **While [recording] the glyph becomes a filled puck that follows the thumb** — it is the thing
 * being dragged, so it has to be visible under a finger, and its travel is clamped so a long
 * sweep never carries it off the input bar. It reddens on the way out (see [cancelProgress]):
 * crossing the line is irreversible, so the approach is the only warning there is. Letting go —
 * or crossing — springs it home.
 *
 * **The same loop measures the drag on both axes**, clamped to the leftward/upward quadrant.
 * [onCancel] fires **once, the instant the thumb crosses [VOICE_NOTE_CANCEL_SLIDE]** while still
 * below [VOICE_NOTE_LOCK_RISE] — there is no waiting for the release, so nothing can be taken
 * back and no preview of a pending decision is drawn. [onRelease] still fires on the eventual up;
 * the caller is what makes that a no-op once a cancel has already gone through.
 */
@Composable
private fun MicButton(
    puckVisible: Boolean,
    puckAlpha: Float,
    offsetX: Float,
    cancelProgress: Float,
    onPress: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragSettle: () -> Unit,
) {
    val colors = LocalJarvisColors.current
    val latestPress by rememberUpdatedState(onPress)
    val latestRelease by rememberUpdatedState(onRelease)
    val latestCancel by rememberUpdatedState(onCancel)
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
                    var cancelled = false
                    while (pointer.pressed) {
                        pointer = awaitPointerEvent().changes
                            .firstOrNull { it.id == down.id } ?: break
                        pointer.consume()
                        if (cancelled) continue
                        // Leftward travel is what the puck follows; the rise is measured but
                        // never drawn (see the puck's own offset). Pulling right or down past the
                        // start reads as coming back, not as going somewhere else.
                        val dx = (pointer.position.x - down.position.x).coerceIn(-maxTravelX, 0f)
                        val dy = (pointer.position.y - down.position.y).coerceAtMost(0f)
                        latestDrag(dx)
                        if (dx <= -cancelSlide && dy > -lockRise) {
                            cancelled = true
                            latestSettle()
                            latestCancel()
                        }
                    }
                    // A cancel has already sent the puck home; only an uncancelled gesture still
                    // owes it a return.
                    if (!cancelled) latestSettle()
                    latestRelease()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (puckVisible) {
            // Horizontal travel only. The pill clips its children to its own rounded shape and the
            // puck has a few dp of headroom inside it, so a rise worth seeing would be sliced off
            // at the bar's top edge — and nothing sits above the bar to move towards anyway. The
            // vertical distance is still measured; it guards the cancel, it does not animate.
            MicPuck(
                cancelProgress = cancelProgress,
                modifier = Modifier
                    .offset { IntOffset(x = offsetX.roundToInt(), y = 0) }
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
 * away is legible without reading anything.
 *
 * The ring is drawn as a wider translucent circle behind the disc rather than a shadow or a
 * border, so it can grow without moving the disc or changing what the row measures.
 */
@Composable
private fun MicPuck(cancelProgress: Float, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val fill = lerp(accent, MaterialTheme.colorScheme.error, cancelProgress)
    Box(modifier = modifier.size(VOICE_NOTE_PUCK_SIZE), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(CircleShape)
                .background(fill.copy(alpha = 0.18f)),
        )
        Box(
            modifier = Modifier
                .size(VOICE_NOTE_PUCK_SIZE - 8.dp)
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
