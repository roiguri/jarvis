package com.jarvis.app.ui.chat.blocks

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The two outcomes a resolved confirmation actually names, plus the one state that names
 * neither. [EXPIRED] is never drawn as a dimmed variant of [CANCELLED] — nobody chose, so it
 * gets its own hollow glyph and dashed rule rather than a muted copy of a decision that never
 * happened (see [ConfirmationOutcomeGlyph]).
 */
enum class ConfirmationOutcome { CONFIRMED, CANCELLED, EXPIRED }

/** What a confirmation block draws, decided from its own `state` alone. */
sealed interface ConfirmationRenderState {
    /** Nothing has been decided yet — both buttons draw live. */
    data object Live : ConfirmationRenderState

    /** A decision exists, or the chance to make one is gone; [outcome] says which. */
    data class Locked(val outcome: ConfirmationOutcome) : ConfirmationRenderState
}

/**
 * The pure state→render decision this card's layout branches on. `null` is the only value that
 * ever means live; today's hub only ever sends `confirmed | cancelled | expired` for the other
 * case, since the contract's own typing narrows it there. The `else` branch is what keeps this
 * total against the wider `String?` the client actually decodes into ([ConfirmationBlock.state])
 * — unreached by *this* hub, but not unreachable in general: this app's leniency exists
 * specifically because a phone can be a release behind the hub, so a future hub adding a fourth
 * terminal value is exactly the case this branch is for, not a hypothetical.
 *
 * **That makes the current choice — folding an unrecognised value into
 * [ConfirmationOutcome.EXPIRED] — a real, pinned trade-off, not a harmless default.** `EXPIRED`
 * reads as "nobody decided", which is true for an actual expiry but false for a resolved-but-
 * unrecognised state: something *was* decided, this build just cannot name it. That is a known
 * gap against a version-skewed hub, not a hidden one — recorded here rather than silently
 * "fixed" by picking a different single outcome to fold into, which would just move the same
 * false claim onto a different label.
 */
fun confirmationRenderState(state: String?): ConfirmationRenderState = when (state) {
    null -> ConfirmationRenderState.Live
    "confirmed" -> ConfirmationRenderState.Locked(ConfirmationOutcome.CONFIRMED)
    "cancelled" -> ConfirmationRenderState.Locked(ConfirmationOutcome.CANCELLED)
    "expired" -> ConfirmationRenderState.Locked(ConfirmationOutcome.EXPIRED)
    else -> ConfirmationRenderState.Locked(ConfirmationOutcome.EXPIRED)
}

private val CARD_SHAPE = RoundedCornerShape(18.dp)
private val CARD_MAX_WIDTH = 330.dp
private val CARD_BORDER_WIDTH = 1.dp
private val CARD_PADDING_HORIZONTAL = 18.dp
private val CARD_PADDING_VERTICAL = 16.dp
private val FOOTER_ICON_SIZE = 18.dp
private val FOOTER_TOP_PADDING = 12.dp
private val BUTTON_GAP = 8.dp
private val BUTTON_PADDING_HORIZONTAL = 16.dp
private val BUTTON_PADDING_VERTICAL = 9.dp
private val LABEL_CHIP_CORNER_RADIUS = 8.dp
private val LABEL_CHIP_PADDING_HORIZONTAL = 8.dp
private val LABEL_CHIP_PADDING_VERTICAL = 3.dp

/** The app's own touch-target floor, applied on both axes to a pill's tap box even though
 * nothing is wired to it yet — see [ConfirmationPill]'s own doc for why the box is sized now
 * regardless. Both dimensions matter: a short agent-supplied label (`confirm_label`/
 * `cancel_label` are theirs to set) would otherwise clear the height floor on padding alone while
 * staying narrower than the width floor. */
private val BUTTON_MIN_TOUCH_HEIGHT = 48.dp
private val BUTTON_MIN_TOUCH_WIDTH = 48.dp

/** The words a `null` label falls back to. The block always carries a real question in its own
 * `payload.body`; only the two button labels are ever missing, and this is the one place that
 * gap is filled in. */
private const val DEFAULT_CONFIRM_LABEL = "Confirm"
private const val DEFAULT_CANCEL_LABEL = "Cancel"

/**
 * A confirmation, drawn as its own card — never bound to the message's `text` (architecture §5:
 * the question lives in the block's own `payload` now, not there, so there is nothing left in
 * `text` to bind to). [block]'s own `state` decides everything past the question: `null` draws
 * the two buttons below, live; anything else draws one locked outcome line instead, and neither
 * button draws again — a resolution is terminal, so there is nothing left to re-tap.
 *
 * `payload.title` draws no row at all when absent, rather than an empty one. The two button
 * labels fall back to [DEFAULT_CONFIRM_LABEL]/[DEFAULT_CANCEL_LABEL] when the agent sends
 * neither.
 *
 * **One styling per slot, not per meaning.** `cancel_label` always draws as the neutral pill,
 * `confirm_label` always as the tinted one — the contract carries no signal for "this one is
 * dangerous" (`destructive` was dropped), so nothing here branches on what the words actually
 * ask; a benign confirm gets the same tinted button a destructive one does.
 *
 * **Five colours below have no exact theme token yet and reuse the nearest existing one instead
 * of a fresh hex** — deliberate, while the mock is still moving, not an oversight (`Color.kt`).
 * Listed so whoever settles the palette later has the gap rather than having to rediscover it,
 * mock value first, then what actually renders:
 * - the body/title text, and the live card's own labels — mock `#6E655A` → `textSecondary`
 *   (`#8A8072`)
 * - the neutral ("cancel") pill's fill — mock `#F5F0E6` → `menuFooter` (`#F5F1E9`)
 * - the `confirmed` footer label — mock `#8E4433` → `onDestructiveSurface` (`#8F4432`); the two
 *   are a rounding-distance apart, not a real substitution
 * - the `cancelled` footer label — mock `#4A443C` → `textSecondary` (`#8A8072`); this one is
 *   materially different from its mock target, not the same near-miss as the body text above
 *   even though it lands on the same token
 * - the `expired` rule — mock `rgba(28,24,21,.18)` → `borderCard` (`rgba(28,24,21,.08)`); this is
 *   the one that isn't a hue mismatch but a **weight** one — it renders at under half the
 *   intended alpha, on the exact state whose visual distinctness from `cancelled` matters most
 *
 * Buttons are drawn with no click handling: nothing exists yet for a tap here to reach.
 */
@Composable
fun ConfirmationBlockCard(block: ConfirmationBlock, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val renderState = confirmationRenderState(block.state)
    val expired = (renderState as? ConfirmationRenderState.Locked)?.outcome == ConfirmationOutcome.EXPIRED
    val titleColor = if (expired) colors.textSecondary else MaterialTheme.colorScheme.onSurface
    // Computed once, not per branch: the locked footer's own echo of the tapped label reads the
    // same defaulted words the live buttons show, never a second, independently-defaulted copy.
    val confirmLabel = block.payload.confirmLabel ?: DEFAULT_CONFIRM_LABEL
    val cancelLabel = block.payload.cancelLabel ?: DEFAULT_CANCEL_LABEL

    Column(
        modifier = modifier
            .widthIn(max = CARD_MAX_WIDTH)
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(CARD_BORDER_WIDTH, colors.borderCard, CARD_SHAPE)
            .padding(horizontal = CARD_PADDING_HORIZONTAL, vertical = CARD_PADDING_VERTICAL),
    ) {
        block.payload.title?.let { title ->
            Text(text = title, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = titleColor)
        }
        Text(
            text = block.payload.body,
            fontSize = 14.5.sp,
            lineHeight = 21.75.sp,
            color = colors.textSecondary,
            modifier = Modifier.padding(top = if (block.payload.title != null) 5.dp else 0.dp, bottom = 14.dp),
        )
        when (renderState) {
            is ConfirmationRenderState.Live -> ConfirmationLiveButtons(
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
            )
            is ConfirmationRenderState.Locked -> ConfirmationLockedFooter(
                outcome = renderState.outcome,
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
            )
        }
    }
}

/** The live card's own two pills, right-aligned, cancel on the left of confirm — same order the
 * mock draws them in, "the safe option" nearest the reading direction's start. */
@Composable
private fun ConfirmationLiveButtons(confirmLabel: String, cancelLabel: String, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP, Alignment.End),
    ) {
        ConfirmationPill(
            text = cancelLabel,
            background = colors.menuFooter,
            contentColor = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
        ConfirmationPill(
            text = confirmLabel,
            background = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * One pill button. **Inert** — no click handling exists yet, since nothing exists for a tap to
 * reach. Its tap box is still sized to the app's ≥48dp touch floor on both axes around the
 * smaller visual pill, the same "small visual, larger box" shape this app's own retry badge and
 * jump button already use elsewhere in this package — a layout decision a later slice wires a
 * tap into, not one that slice should have to redo the footprint for.
 */
@Composable
private fun ConfirmationPill(
    text: String,
    background: Color,
    contentColor: Color,
    fontWeight: FontWeight,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.defaultMinSize(minWidth = BUTTON_MIN_TOUCH_WIDTH, minHeight = BUTTON_MIN_TOUCH_HEIGHT),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(percent = 50))
                .background(background)
                .padding(horizontal = BUTTON_PADDING_HORIZONTAL, vertical = BUTTON_PADDING_VERTICAL),
        ) {
            Text(text = text, fontSize = 14.5.sp, fontWeight = fontWeight, color = contentColor)
        }
    }
}

/**
 * The resolved footer: one icon, an optional echo of the tapped label, then the outcome word —
 * above a rule that separates it from the question. [ConfirmationOutcome.EXPIRED] draws the rule
 * dashed rather than solid — the one visual difference that keeps it from reading as a dimmed
 * [ConfirmationOutcome.CANCELLED]. All three share this same row shape deliberately: the parallel
 * structure between `confirmed` and `cancelled` is what makes expiry legible as the odd one out,
 * rather than a fourth unrelated layout.
 *
 * [confirmLabel]/[cancelLabel] are echoed verbatim in a muted chip — "`Delete list` confirmed"
 * names what was decided, not only that something was. [ConfirmationOutcome.EXPIRED] draws no
 * chip: nobody chose, so there is no label to echo — the same distinction the dashed rule and the
 * hollow glyph already carry, on a third axis.
 */
@Composable
private fun ConfirmationLockedFooter(
    outcome: ConfirmationOutcome,
    confirmLabel: String,
    cancelLabel: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val tappedLabel = when (outcome) {
        ConfirmationOutcome.CONFIRMED -> confirmLabel
        ConfirmationOutcome.CANCELLED -> cancelLabel
        ConfirmationOutcome.EXPIRED -> null
    }
    val outcomeWord = when (outcome) {
        ConfirmationOutcome.CONFIRMED -> "confirmed"
        ConfirmationOutcome.CANCELLED -> "cancelled"
        ConfirmationOutcome.EXPIRED -> "Expired - no answer"
    }
    val labelColor = when (outcome) {
        ConfirmationOutcome.CONFIRMED -> colors.onDestructiveSurface
        ConfirmationOutcome.CANCELLED, ConfirmationOutcome.EXPIRED -> colors.textSecondary
    }
    val ruleColor = colors.borderCard

    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                val thickness = 1.dp.toPx()
                drawLine(
                    color = ruleColor,
                    start = Offset(0f, 0f),
                    end = Offset(size.width, 0f),
                    strokeWidth = thickness,
                    pathEffect = if (outcome == ConfirmationOutcome.EXPIRED) {
                        PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
                    } else {
                        null
                    },
                )
            }
            .padding(top = FOOTER_TOP_PADDING),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ConfirmationOutcomeGlyph(outcome = outcome)
        // The glyph above and the outcome word below are fixed content and never give up space;
        // only the chip may shrink — `fill = false` so it still hugs a short label instead of
        // stretching to fill the row when there is room to spare.
        tappedLabel?.let { ConfirmationLabelChip(text = it, modifier = Modifier.weight(1f, fill = false)) }
        Text(text = outcomeWord, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold, color = labelColor)
    }
}

/**
 * The tapped label, echoed verbatim beside the outcome word it precedes. Muted, never the tinted
 * colour a live button draws in — an inert echo painted in that tone would read as still
 * tappable, the same honesty concern the buttons' own inertness already has to answer. Carries no
 * touch floor: [ConfirmationPill]'s ≥48dp box exists for a control a later slice wires a tap into,
 * and this is not, and will not become, one.
 */
@Composable
private fun ConfirmationLabelChip(text: String, modifier: Modifier = Modifier) {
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
 * The footer's own icon — a filled circle with a check (confirmed), a filled circle with an X
 * (cancelled), or a hollow ring with a flat dash (expired). Expiry is never the same filled shape
 * in a muted tint: it is structurally a different glyph, which is what the mock's own caption
 * calls out as the thing that keeps it from reading as a dimmed cancellation.
 */
@Composable
private fun ConfirmationOutcomeGlyph(outcome: ConfirmationOutcome, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val destructive = MaterialTheme.colorScheme.error
    val onDestructive = MaterialTheme.colorScheme.onError
    val onAccent = MaterialTheme.colorScheme.onPrimary

    Canvas(modifier = modifier.size(FOOTER_ICON_SIZE)) {
        val r = size.minDimension / 2f
        when (outcome) {
            ConfirmationOutcome.CONFIRMED -> {
                drawCircle(color = destructive, radius = r, center = center)
                val stroke = 1.6.dp.toPx()
                drawLine(
                    onDestructive,
                    Offset(center.x - r * 0.45f, center.y + r * 0.05f),
                    Offset(center.x - r * 0.1f, center.y + r * 0.4f),
                    stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    onDestructive,
                    Offset(center.x - r * 0.1f, center.y + r * 0.4f),
                    Offset(center.x + r * 0.5f, center.y - r * 0.4f),
                    stroke,
                    cap = StrokeCap.Round,
                )
            }
            ConfirmationOutcome.CANCELLED -> {
                drawCircle(color = colors.textSecondary, radius = r, center = center)
                val stroke = 1.8.dp.toPx()
                val d = r * 0.45f
                drawLine(onAccent, Offset(center.x - d, center.y - d), Offset(center.x + d, center.y + d), stroke, cap = StrokeCap.Round)
                drawLine(onAccent, Offset(center.x + d, center.y - d), Offset(center.x - d, center.y + d), stroke, cap = StrokeCap.Round)
            }
            ConfirmationOutcome.EXPIRED -> {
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
    }
}
