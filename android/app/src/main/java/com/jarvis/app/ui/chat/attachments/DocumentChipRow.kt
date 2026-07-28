package com.jarvis.app.ui.chat.attachments

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.chat.COMPOSER_HORIZONTAL_INSET
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.theme.LocalJarvisColors

// Deliberately smaller than FILE_CHIP_* (FileChipCard.kt): staging is a transient "this will go
// with your next message" state, never a message itself, and it must read that way even sitting
// a few inches above a thread full of the real thing.
private val DOCUMENT_CHIP_SHAPE = RoundedCornerShape(17.dp)
private val DOCUMENT_CHIP_HEIGHT = 34.dp
private val DOCUMENT_CHIP_MAX_WIDTH = 200.dp
private val DOCUMENT_CHIP_ELEVATION = 3.dp
private val DOCUMENT_CHIP_START_PADDING = 10.dp

// Matches (DOCUMENT_CHIP_HEIGHT - DOCUMENT_REMOVE_VISUAL_SIZE) / 2 — the same 6dp the ✕'s visible
// circle already gets top and bottom, so its corner reads as evenly framed on all three sides
// rather than sitting tighter to the trailing edge than it does vertically.
private val DOCUMENT_CHIP_END_PADDING = 6.dp
private val DOCUMENT_CHIP_CONTENT_GAP = 6.dp
private val DOCUMENT_CHIP_SPACING = 7.dp
private val DOCUMENT_GLYPH_FONT_SIZE = 9.sp
private val DOCUMENT_NAME_FONT_SIZE = 13.sp
private val DOCUMENT_REMOVE_VISUAL_SIZE = 22.dp
private val DOCUMENT_REMOVE_ICON_SIZE = 10.dp

// This project's ≥48dp floor, same constant other touch targets in this package size against
// (e.g. `AudioPlayerCell`'s own play/pause). Bigger than [DOCUMENT_CHIP_HEIGHT] itself, which is
// exactly why the ✕ can't just be a same-size Row child — see [DocumentChip]'s own KDoc.
private val DOCUMENT_REMOVE_TOUCH_SIZE = 48.dp

// Where the touch region's own (0,0)-reporting node places its real content, relative to the
// point [Alignment.CenterEnd] anchors it at (the chip's own trailing edge, vertically centred).
// Derived, not tuned: shift left by the end padding plus half of touch-size-plus-visual-size —
// the algebra that puts a [DOCUMENT_REMOVE_VISUAL_SIZE] circle, centred inside a
// [DOCUMENT_REMOVE_TOUCH_SIZE] box, exactly [DOCUMENT_CHIP_END_PADDING] from that edge. Any of
// the three inputs changing moves this offset with it, rather than leaving a stale number behind.
private val DOCUMENT_REMOVE_TOUCH_OFFSET_X =
    -(DOCUMENT_CHIP_END_PADDING + (DOCUMENT_REMOVE_TOUCH_SIZE + DOCUMENT_REMOVE_VISUAL_SIZE) / 2)

// Half the touch box's own height, shifted up from the same anchor — centring it on the chip's
// vertical midpoint regardless of [DOCUMENT_CHIP_HEIGHT], since [Alignment.CenterEnd] already
// found that midpoint for us.
private val DOCUMENT_REMOVE_TOUCH_OFFSET_Y = -(DOCUMENT_REMOVE_TOUCH_SIZE / 2)
// Wider than the mock's own 26dp on both edges (the mock drew a fade with nothing on it) — a
// gentler ramp reads as a scroll cue; a short one reads as a truncated chip. Widened to match on
// both sides rather than only the trailing edge, so one side isn't visibly more abrupt than the
// other.
private val EDGE_FADE_WIDTH = 56.dp

// Below full opacity on both edges — see [EdgeFade]'s KDoc for why neither ever reaches it.
private const val EDGE_FADE_MAX_ALPHA = 0.8f
private val CHIP_ENTRANCE_RISE = 8.dp
private const val CHIP_ENTRANCE_MILLIS = 180

/**
 * The composer's own staged-document line (design "Jarvis Chat - Staged Files", 2a) — a
 * horizontally scrolling row of floating chips docked above
 * [com.jarvis.app.ui.chat.ChatInputBar]'s pill, never inside it: the elevation ([DocumentChip]'s
 * own shadow) is what reads as "about to go", as distinct from the pill it sits over.
 *
 * Auto-scrolls to the newest chip on every append (a pick landing off-screen would look like it
 * never staged), but never on a removal — only [previousCount] going up triggers it, so clearing
 * one chip doesn't yank the scroll position out from under whichever chip the user was looking
 * at. The edge fades ride [rememberLazyListState]'s own scroll position — see [EdgeFade]. There
 * is no trailing count: a chip clipped by the fade at either end is itself the "there is more"
 * affordance (design "Jarvis Chat - Staged Files", 2c), so nothing else has to say it in numbers.
 */
@Composable
internal fun DocumentChipRow(
    documents: List<PickedFile>,
    onRemove: (localId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    val listState = rememberLazyListState()

    var previousCount by remember { mutableStateOf(documents.size) }
    LaunchedEffect(documents.size) {
        if (documents.size > previousCount && documents.isNotEmpty()) {
            listState.animateScrollToItem(documents.lastIndex)
        }
        previousCount = documents.size
    }

    // `null` turns a spec off outright rather than merely speeding it up — reduced motion means
    // chips reflow and vanish instantly, not quickly.
    val placementSpec: FiniteAnimationSpec<IntOffset>? = if (reducedMotion) null else spring()
    val removalFadeSpec: FiniteAnimationSpec<Float>? = if (reducedMotion) null else spring()

    Box(modifier = modifier.fillMaxWidth()) {
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DOCUMENT_CHIP_SPACING),
            contentPadding = PaddingValues(horizontal = COMPOSER_HORIZONTAL_INSET),
        ) {
            items(documents, key = { it.attachment.localId }) { picked ->
                ChipEntrance(
                    // The row's own built-in fade-in is switched off (`fadeInSpec = null`) —
                    // [ChipEntrance] already draws the fade, plus the rise and scale the
                    // design calls for, which this API has no slot for.
                    modifier = Modifier.animateItem(
                        fadeInSpec = null,
                        placementSpec = placementSpec,
                        fadeOutSpec = removalFadeSpec,
                    ),
                ) {
                    DocumentChip(picked = picked, onRemove = { onRemove(picked.attachment.localId) })
                }
            }
        }

        // Only on the side that actually has more to show — a fade over a scroll edge that
        // can't move any further would claim depth the row doesn't have.
        if (listState.canScrollBackward) {
            EdgeFade(leading = true, modifier = Modifier.align(Alignment.CenterStart))
        }
        if (listState.canScrollForward) {
            EdgeFade(leading = false, modifier = Modifier.align(Alignment.CenterEnd))
        }
    }
}

/**
 * Fades one edge of the chip line to the chat's own background — [MaterialTheme.colorScheme]'s
 * `background`, not the chip's own surface, because the chips are meant to look like they pass
 * *under the chat itself*, not under the composer pill they float above.
 *
 * A scroll cue, not a mask: a chip passing beneath stays visible across the fade's whole width,
 * softened, never hidden — solidifying either edge to full opacity ([EDGE_FADE_MAX_ALPHA] is
 * what stops that) reads as the chip being truncated, not scrolled. Both edges share the one
 * ceiling, not one each — leading and trailing draw the same cue, just mirrored.
 */
@Composable
private fun EdgeFade(leading: Boolean, modifier: Modifier = Modifier) {
    val background = MaterialTheme.colorScheme.background.copy(alpha = EDGE_FADE_MAX_ALPHA)
    val brush = remember(background, leading) {
        val transparent = background.copy(alpha = 0f)
        if (leading) Brush.horizontalGradient(listOf(background, transparent))
        else Brush.horizontalGradient(listOf(transparent, background))
    }
    Box(
        modifier = modifier
            .width(EDGE_FADE_WIDTH)
            .height(DOCUMENT_CHIP_HEIGHT)
            .background(brush),
    )
}

/**
 * Plays a new chip's own arrival: a fade with a slight rise and scale, never repeated once
 * [appeared] latches — a chip that merely slides to a new position when a neighbour is removed
 * (`animateItem`'s own placement spec, applied by the caller) must not replay this.
 */
@Composable
private fun ChipEntrance(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val reducedMotion = rememberReducedMotion()
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }

    val duration = if (reducedMotion) 0 else CHIP_ENTRANCE_MILLIS
    val progress by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(duration, easing = LinearOutSlowInEasing),
        label = "chipEntrance",
    )
    val risePx = with(LocalDensity.current) { CHIP_ENTRANCE_RISE.toPx() }

    Box(
        modifier = modifier.graphicsLayer {
            alpha = progress
            scaleX = 0.97f + 0.03f * progress
            scaleY = scaleX
            translationY = (1f - progress) * risePx
        },
    ) {
        content()
    }
}

/**
 * One staged document (or, for a staged voice note, its own recorded length) — a type-tinted
 * label, the name (or duration), and a ✕.
 *
 * There is no drawn per-type icon glyph: this app carries `material-icons-core`, not the
 * extended icon set a document/pdf/waveform glyph would need, so the type still reads through
 * colour and the same short label [FileTypeInfo] already derives, just without [FileChipCard]'s
 * own tinted square behind it — a background square this small would read as a swatch, not a
 * glyph.
 *
 * The ✕'s own visible circle is only [DOCUMENT_REMOVE_VISUAL_SIZE] — under this project's ≥48dp
 * floor even before the design's own 44dp one — so its touch region has to grow past its own
 * visible bounds. It does not use `minimumInteractiveComponentSize()` for that: the ✕ sits in a
 * chip smaller than 48dp on every axis, and that modifier grows by reporting a size larger than
 * it was asked for — a `Row` has no way to accept an oversized child without that size joining
 * its own total, which widens the whole pill and leaves the circle drifting in the extra space
 * rather than sitting in its corner. The ✕ is placed explicitly instead — see the comment above
 * this composable's own `Box` for how.
 */
@Composable
private fun DocumentChip(picked: PickedFile, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val attachment = picked.attachment

    val typeInfo = remember(attachment.mimeType, attachment.displayName) {
        fileTypeInfo(attachment.mimeType, attachment.displayName)
    }
    val isAudioStage = remember(attachment.mimeType) {
        attachment.mimeType.startsWith("audio/", ignoreCase = true)
    }
    // A recorded length only ever stands in for the name when one was actually captured (§7b) —
    // never a fabricated "0:00" — so a duration-less audio pick falls back to the same
    // filename/type-label reading a document gets.
    val primaryText = remember(isAudioStage, attachment.durationMs, attachment.displayName, typeInfo) {
        if (isAudioStage) {
            attachment.durationMs?.let(::formatAudioDuration) ?: displayFileName(attachment.displayName, typeInfo.label)
        } else {
            displayFileName(attachment.displayName, typeInfo.label)
        }
    }
    val glyphColor = when (typeInfo.tint) {
        FileTypeTint.PDF -> colors.fileTintPdfOn
        FileTypeTint.VIDEO -> colors.fileTintVideoOn
        FileTypeTint.GENERIC -> colors.textSecondary
    }

    // The pill's own paint sits on a layer with no children of its own ([matchParentSize] sizes
    // it off the content Row below, so the two can never drift apart). A `clip` on an ANCESTOR of
    // the ✕ would gate its hit-testing to the clipped bounds — `NodeCoordinator.hitTest` checks
    // `withinLayerBounds` on every ancestor layer — so the pill's shape never sits on anything
    // that is also an ancestor of the ✕'s own touch region.
    //
    // The ✕ itself is NOT `minimumInteractiveComponentSize()` on a Row child, deliberately: that
    // modifier expands to [DOCUMENT_REMOVE_TOUCH_SIZE] by reporting a size larger than what it
    // was asked for, and a `Row` has no way to receive an oversized child without that size
    // entering its own total width — on a 34dp chip that widened the whole pill and left the
    // circle drifting in the middle of the extra space instead of sitting in its corner. The ✕
    // is a sibling of the content `Row` instead, on a node whose own `Modifier.layout{}` reports
    // `(0, 0)` to this `Box` — so it can never affect anything else's size — while still placing
    // (and hit-testing) its real [DOCUMENT_REMOVE_TOUCH_SIZE] content at a computed offset. The
    // `Row` reserves the circle's own footprint with a plain `Spacer`, so the touch region and
    // the filename can never overlap.
    Box(modifier = modifier.widthIn(max = DOCUMENT_CHIP_MAX_WIDTH)) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .shadow(
                    elevation = DOCUMENT_CHIP_ELEVATION,
                    shape = DOCUMENT_CHIP_SHAPE,
                    clip = true,
                    ambientColor = colors.borderCard,
                    spotColor = colors.borderCard,
                )
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, colors.borderInput, DOCUMENT_CHIP_SHAPE),
        )

        Row(
            modifier = Modifier
                .height(DOCUMENT_CHIP_HEIGHT)
                .padding(start = DOCUMENT_CHIP_START_PADDING, end = DOCUMENT_CHIP_END_PADDING),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DOCUMENT_CHIP_CONTENT_GAP),
        ) {
            Text(
                text = typeInfo.label,
                color = glyphColor,
                fontSize = DOCUMENT_GLYPH_FONT_SIZE,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                text = primaryText,
                fontSize = DOCUMENT_NAME_FONT_SIZE,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(modifier = Modifier.width(DOCUMENT_REMOVE_VISUAL_SIZE))
        }

        // `Alignment.CenterEnd` anchors this node's own (reported-zero) origin to the chip's
        // trailing edge, vertically centred — the one point [DOCUMENT_REMOVE_TOUCH_OFFSET_X] and
        // [DOCUMENT_REMOVE_TOUCH_OFFSET_Y] are both measured from. See the KDoc above for why
        // this isn't `minimumInteractiveComponentSize()`.
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .layout { measurable, _ ->
                    val touchSizePx = DOCUMENT_REMOVE_TOUCH_SIZE.roundToPx()
                    val offsetXPx = DOCUMENT_REMOVE_TOUCH_OFFSET_X.roundToPx()
                    val offsetYPx = DOCUMENT_REMOVE_TOUCH_OFFSET_Y.roundToPx()
                    val placeable = measurable.measure(Constraints.fixed(touchSizePx, touchSizePx))
                    layout(0, 0) {
                        placeable.place(offsetXPx, offsetYPx)
                    }
                }
                .clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Remove $primaryText", onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(DOCUMENT_REMOVE_VISUAL_SIZE)
                    .clip(CircleShape)
                    .background(colors.chipBackground),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(DOCUMENT_REMOVE_ICON_SIZE),
                )
            }
        }
    }
}

