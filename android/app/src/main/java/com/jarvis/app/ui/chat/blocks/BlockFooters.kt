package com.jarvis.app.ui.chat.blocks

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/** The footer's own icon slot. Read by each kind's glyph, which draws into it. */
internal val FOOTER_ICON_SIZE = 18.dp

private val FOOTER_TOP_PADDING = 12.dp
private val FOOTER_ROW_GAP = 8.dp

/** [BlockAwaitingRow]/[BlockTimedOutRow]'s own gap between the glyph (dots or clock) and the words
 * beside it — narrower than the resolved footer's, matching the design's own `gap:9px` on both
 * against the footer's `gap:8px`. */
private val PROGRESS_ROW_GAP = 9.dp

private val AWAITING_DOT_SIZE = 5.dp
private val AWAITING_DOT_GAP = 3.5.dp

/** [BlockTimedOutRow]'s own clock glyph — smaller than [FOOTER_ICON_SIZE], matching the design's
 * own 15px against the resolved footer's 18px. */
private val TIMED_OUT_ICON_SIZE = 15.dp

private val LABEL_CHIP_CORNER_RADIUS = 8.dp
private val LABEL_CHIP_PADDING_HORIZONTAL = 8.dp
private val LABEL_CHIP_PADDING_VERTICAL = 3.dp

/**
 * The row a resolved block ends on: one glyph, an optional chip echoing what the block settled on,
 * then the word for it — above a rule that separates the whole thing from the block's own content.
 *
 * **Four parameters, and they are exactly what differs between one kind's outcome and another's.**
 * [dashed] draws the rule broken rather than solid, which is what stops an outcome nobody chose
 * from reading as a dimmed version of one somebody did. [glyph] is the kind's own icon, drawn into
 * a [FOOTER_ICON_SIZE] slot. [chipText] is null when there is nothing to echo — nobody chose, so
 * there is no label — and that absence is the same distinction the dashed rule carries, on a second
 * axis. [verb] and [verbColor] are the kind's own vocabulary, which this row never interprets.
 *
 * Every state sharing one row shape is deliberate: the parallel structure between two outcomes is
 * what makes a third legible as the odd one out, rather than as a fourth unrelated layout.
 */
@Composable
fun BlockResolvedFooter(
    verb: String,
    verbColor: Color,
    dashed: Boolean,
    modifier: Modifier = Modifier,
    chipText: String? = null,
    glyph: @Composable () -> Unit,
) {
    val ruleColor = LocalJarvisColors.current.borderCard
    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                drawLine(
                    color = ruleColor,
                    start = Offset(0f, 0f),
                    end = Offset(size.width, 0f),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = if (dashed) {
                        PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                    } else {
                        null
                    },
                )
            }
            .padding(top = FOOTER_TOP_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FOOTER_ROW_GAP),
    ) {
        glyph()
        // The glyph above and the word below are fixed content and never give up space; only the
        // chip may shrink — `fill = false` so it still hugs a short label instead of stretching to
        // fill the row when there is room to spare.
        chipText?.let { BlockLabelChip(text = it, modifier = Modifier.weight(1f, fill = false)) }
        Text(text = verb, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold, color = verbColor)
    }
}

/**
 * What a block settled on, echoed verbatim beside the word for it. Muted, never the tinted colour a
 * live control draws in — an inert echo painted in that tone would read as still tappable, the same
 * honesty concern a committed control's own inertness has to answer. Carries no touch floor:
 * [BlockPill]'s ≥48 dp box exists for something a tap is wired into, and this is not, and will not
 * become, one.
 */
@Composable
fun BlockLabelChip(text: String, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(LABEL_CHIP_CORNER_RADIUS))
            .background(colors.chipBackground)
            .padding(horizontal = LABEL_CHIP_PADDING_HORIZONTAL, vertical = LABEL_CHIP_PADDING_VERTICAL),
    ) {
        Text(
            text = text,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = colors.textSecondary,
            // An agent's label is unbounded in length. Hard-clipping it at the card's own edge
            // would shorten the word without saying so — "Delete everything" cut to "Delete
            // every" reads as a different, complete label, not a truncated one. The ellipsis is
            // what keeps a shortened echo legible as shortened rather than misrepresenting what
            // was actually decided.
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A filled disc with a check — what a kind draws when its block settled *affirmatively*, whatever
 * that kind calls the outcome. **The two colours are the whole of what varies**, and they are the
 * caller's because the tint is what says which kind of affirmative this was: a confirmation's
 * carries its destructive pair, since the thing confirmed was the dangerous option; a form's
 * carries the accent, since logging a workout is benign. The shape is shared because a check in a
 * disc means the same thing in both, and two hand-rolled copies would drift.
 */
@Composable
fun BlockCheckGlyph(fill: Color, check: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(FOOTER_ICON_SIZE)) {
        val r = size.minDimension / 2f
        drawCircle(color = fill, radius = r, center = center)
        val stroke = 1.6.dp.toPx()
        drawLine(
            check,
            Offset(center.x - r * 0.45f, center.y + r * 0.05f),
            Offset(center.x - r * 0.1f, center.y + r * 0.4f),
            stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            check,
            Offset(center.x - r * 0.1f, center.y + r * 0.4f),
            Offset(center.x + r * 0.5f, center.y - r * 0.4f),
            stroke,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * A hollow ring with a flat dash — nobody decided, and the chance is gone.
 *
 * **This one takes no colours at all, and that is the point.** Expiry is the block system's own
 * state rather than any kind's: it is the *absence* of whatever that kind decides, so there is no
 * per-kind vocabulary to tint it with. It is never a filled glyph in a muted tone either — the
 * structural difference from [BlockCheckGlyph] is what stops an outcome nobody chose from reading
 * as a dimmed version of one somebody did, the same job the dashed rule does on a second axis.
 */
@Composable
fun BlockExpiredGlyph(modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Canvas(modifier = modifier.size(FOOTER_ICON_SIZE)) {
        val r = size.minDimension / 2f
        val stroke = 1.6.dp.toPx()
        drawCircle(color = colors.textTertiary, radius = r - stroke / 2f, center = center, style = Stroke(stroke))
        drawLine(
            colors.textTertiary,
            Offset(center.x - r * 0.4f, center.y),
            Offset(center.x + r * 0.4f, center.y),
            stroke * 1.1f,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * The tap reached the hub and the answer has not arrived. The block's controls are gone, replaced
 * by [tappedLabel] as inert text beside three pulsing dots: there is deliberately no target for a
 * second tap, since the choice already reached the hub and this row can only report it, never
 * re-offer it.
 */
@Composable
fun BlockAwaitingRow(tappedLabel: String, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                drawLine(colors.borderCard, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
            }
            .padding(top = FOOTER_TOP_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PROGRESS_ROW_GAP),
    ) {
        PulsingDots()
        Text(
            text = buildAnnotatedString {
                append("Sent ")
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.ExtraBold)) {
                    append(tappedLabel)
                }
                append(" - waiting for Jarvis")
            },
            fontSize = 13.5.sp,
            lineHeight = 18.9.sp,
            color = colors.textSecondary,
        )
    }
}

/** [BlockAwaitingRow]'s own three dots — a staggered alpha pulse, one accent-coloured circle each.
 * `MaterialTheme.colorScheme.primary`, not a raw hex: this app already lets Material You's wallpaper
 * accent replace the dusty-blue default (`JarvisTheme`), and every other accent-tinted decoration in
 * this app (the jump-to-newest FAB, the selection bar) already reads the same token for the same
 * reason. */
@Composable
private fun PulsingDots(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "blockAwaitingDots")
    val dotColor = MaterialTheme.colorScheme.primary
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(AWAITING_DOT_GAP)) {
        repeat(3) { index ->
            val dotAlpha = transition.animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 650),
                    repeatMode = RepeatMode.Reverse,
                    initialStartOffset = StartOffset(index * 180),
                ),
                label = "blockAwaitingDot$index",
            )
            Box(
                modifier = Modifier
                    .size(AWAITING_DOT_SIZE)
                    .alpha(dotAlpha.value)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
    }
}

/**
 * The wait ran past its budget. No control of any kind: [BlockTapState.TimedOut]'s own doc is why a
 * tap here would send a second action once the agent returns. Distinct from [BlockResolvedFooter] on
 * purpose — this is not a resolution, so it must not borrow a kind's settled vocabulary or its
 * iconography.
 */
@Composable
fun BlockTimedOutRow(modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                drawLine(colors.borderCard, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
            }
            .padding(top = FOOTER_TOP_PADDING),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(PROGRESS_ROW_GAP),
    ) {
        BlockClockGlyph(modifier = Modifier.padding(top = 2.dp))
        Text(
            text = "Jarvis hasn't answered",
            fontSize = 13.5.sp,
            lineHeight = 18.9.sp,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** [BlockTimedOutRow]'s own glyph — a hollow clock face. Never the same hollow ring a kind may draw
 * for an outcome nobody chose: that one marks a resolution that will never come, this one marks a
 * wait that might still resolve. `textTertiary` is an exact match for the design's `#A79D8F`, not a
 * near-miss. */
@Composable
private fun BlockClockGlyph(modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Canvas(modifier = modifier.size(TIMED_OUT_ICON_SIZE)) {
        val stroke = 1.6.dp.toPx()
        val handStroke = 1.4.dp.toPx()
        drawCircle(color = colors.textTertiary, radius = size.minDimension / 2f - stroke / 2f, center = center, style = Stroke(stroke))
        drawLine(
            colors.textTertiary,
            Offset(center.x, center.y - size.minDimension * 0.28f),
            center,
            handStroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            colors.textTertiary,
            center,
            Offset(center.x + size.minDimension * 0.28f, center.y),
            handStroke,
            cap = StrokeCap.Round,
        )
    }
}
