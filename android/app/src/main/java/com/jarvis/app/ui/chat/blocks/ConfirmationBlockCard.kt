package com.jarvis.app.ui.chat.blocks

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.ui.richtext.RichText
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The two outcomes a resolved confirmation actually names, plus the one state that names
 * neither. [EXPIRED] is never drawn as a dimmed variant of [CANCELLED] — nobody chose, so it
 * gets its own hollow glyph and dashed rule rather than a muted copy of a decision that never
 * happened (see [ConfirmationOutcomeGlyph]).
 */
enum class ConfirmationOutcome { CONFIRMED, CANCELLED, EXPIRED }

/**
 * `null` is handled by [blockRenderState] itself (the only value that ever means live);
 * today's hub only ever sends `confirmed | cancelled | expired` here, since the contract's own
 * typing narrows it there. The `else` branch is what keeps this total against the wider
 * `String?` the client actually decodes into ([ConfirmationBlock.state]) — unreached by *this*
 * hub, but not unreachable in general: this app's leniency exists specifically because a phone
 * can be a release behind the hub, so a future hub adding a fourth terminal value is exactly the
 * case this branch is for, not a hypothetical.
 *
 * **That makes the current choice — folding an unrecognised value into
 * [ConfirmationOutcome.EXPIRED] — a real, pinned trade-off, not a harmless default.** `EXPIRED`
 * reads as "nobody decided", which is true for an actual expiry but false for a resolved-but-
 * unrecognised state: something *was* decided, this build just cannot name it. That is a known
 * gap against a version-skewed hub, not a hidden one — recorded here rather than silently
 * "fixed" by picking a different single outcome to fold into, which would just move the same
 * false claim onto a different label.
 */
internal fun confirmationOutcomeFor(state: String): ConfirmationOutcome = when (state) {
    "confirmed" -> ConfirmationOutcome.CONFIRMED
    "cancelled" -> ConfirmationOutcome.CANCELLED
    "expired" -> ConfirmationOutcome.EXPIRED
    else -> ConfirmationOutcome.EXPIRED
}

private val BUTTON_GAP = 8.dp

/** [committedAlpha]'s own dim — the untapped pill in [BlockRenderState.Committed], never
 * low enough to read as disabled-and-forgotten (the tapped pill beside it is still full opacity,
 * the actual signal), just enough to say neither is live any more. */
private const val COMMITTED_UNCHOSEN_ALPHA = 0.45f

/** The words a `null` label falls back to. The block always carries a real question in its own
 * `payload.body`; only the two button labels are ever missing, and this is the one place that
 * gap is filled in. */
private const val DEFAULT_CONFIRM_LABEL = "Confirm"
private const val DEFAULT_CANCEL_LABEL = "Cancel"

/** [BlockAwaitingRow]'s own echo of which button was tapped — the same "confirm"/"cancel"
 * mapping [ConfirmationResolvedFooter] already makes off [ConfirmationOutcome], read here straight
 * off the raw `action_id` instead, since awaiting has no [ConfirmationOutcome] yet to key from. */
private fun labelForActionId(actionId: String, confirmLabel: String, cancelLabel: String): String =
    if (actionId == "confirm") confirmLabel else cancelLabel

/**
 * A confirmation, drawn on the shared [BlockCard] — never bound to the message's `text`
 * (architecture §5: the question lives in the block's own `payload` now, not there, so there is
 * nothing left in `text` to bind to). [block]'s own `state`, combined with [tapState], decides
 * everything past the question via [blockRenderState] — see that function's own doc.
 *
 * **What is this file's and not the shared chrome's:** the three-outcome vocabulary and its glyphs,
 * the two default button labels, and the two-pill row's own arrangement — order, tint and commit
 * dimming. The container, the pill primitive, and the awaiting/timed-out/resolved rows are shared,
 * because they describe where a *tap* got to rather than what this kind decided.
 *
 * `payload.body` is prose an agent wrote, so it renders through [RichText] like every other
 * prose surface in this app — a question that says `**delete** 3 files` must not show its own
 * asterisks. [localId] is the owning message's cache key, threaded in for [RichText]'s parse
 * cache alone; the cache keys on `localId + text`, so sharing the message's id with its own
 * `text` costs nothing. The title stays a plain [Text]: it is a short label above the question,
 * and the card already fixes its weight and colour, which is most of what markdown there could
 * say.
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
 * **Seven renders, from the design's own "Confirmation lifecycle" section** (`Jarvis Chat -
 * Content Types.dc.html`, projectId `9e8f2146-d1f6-48ed-9511-d23fdf626786`) — `live` maps to
 * [BlockRenderState.Live], `confirmed`/`cancelled`/`expired` to [BlockRenderState.Resolved]
 * (H3–H5), plus four more: [BlockRenderState.Awaiting]
 * (H1 — both buttons *removed*, replaced by the tapped choice as inert text beside three pulsing
 * dots), [BlockRenderState.TimedOut] (H2 — a clock glyph and "Jarvis hasn't answered", no
 * button at all), and [BlockRenderState.Failed]/[BlockRenderState.OfflineRefused]
 * (H7/H6 — both keep the live buttons, since nothing was ever accepted, and draw a message-only
 * [ActionErrorStrip] below the card rather than inside it — see that composable's own doc for why
 * neither carries a retry of its own, reversing what the mock draws for H7). One render past the
 * mock's own seven: [BlockRenderState.Committed] — the same button row as `live`, inert,
 * the untapped pill dimmed — found on glass once a below-LLM resolve made [Awaiting]'s dots flash
 * for milliseconds; not in the mock because the mock never had to answer for a resolve this fast.
 *
 * **Five colours have no exact theme token yet and reuse the nearest existing one instead of a
 * fresh hex** — deliberate, while the mock is still moving, not an oversight (`Color.kt`).
 * Listed so whoever settles the palette later has the gap rather than having to rediscover it,
 * mock value first, then what actually renders:
 * - the body/title text, the live card's own labels, and H1's non-bold words — mock `#6E655A` →
 *   `textSecondary` (`#8A8072`)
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
 * Every other colour these four new renders use — H1's dots (`#5B7893`), H2's clock (`#A79D8F`), and both of
 * [ActionErrorStrip]'s (`#B0563F`/`#8E4433`) — is an **exact** existing token
 * (`MaterialTheme.colorScheme.primary`/`textTertiary`/`error`/`onDestructiveSurface`), not a
 * near-miss; none of the five above grew a sibling.
 */
@Composable
fun ConfirmationBlockCard(
    block: ConfirmationBlock,
    localId: Long,
    modifier: Modifier = Modifier,
    tapState: BlockTapState? = null,
    onTap: ((actionId: String) -> Unit)? = null,
) {
    val colors = LocalJarvisColors.current
    val renderState = blockRenderState(block.state, tapState)
    // [BlockRenderState.Resolved] carries the hub's raw string; reading it as one of this kind's
    // three outcomes is this card's own job, since the vocabulary is confirmation's alone.
    val outcome = (renderState as? BlockRenderState.Resolved)?.let { confirmationOutcomeFor(it.serverState) }
    val expired = outcome == ConfirmationOutcome.EXPIRED
    val titleColor = if (expired) colors.textSecondary else MaterialTheme.colorScheme.onSurface
    // Computed once, not per branch: the resolved footer's own echo of the tapped label, and H1's
    // own echo below, both read the same defaulted words the live buttons show, never a second,
    // independently-defaulted copy.
    val confirmLabel = block.payload.confirmLabel ?: DEFAULT_CONFIRM_LABEL
    val cancelLabel = block.payload.cancelLabel ?: DEFAULT_CANCEL_LABEL
    val errorStrip = when (renderState) {
        is BlockRenderState.Failed ->
            ActionErrorKind.FAILED to "Couldn't send - try again later"
        is BlockRenderState.OfflineRefused ->
            ActionErrorKind.OFFLINE to "Can't send while offline - nothing was queued"
        else -> null
    }

    BlockCard(modifier = modifier, errorStrip = errorStrip) {
        block.payload.title?.let { title ->
            Text(text = title, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = titleColor)
        }
        RichText(
            text = block.payload.body,
            localId = localId,
            fontSize = 14.5.sp,
            lineHeight = 21.75.sp,
            color = colors.textSecondary,
            modifier = Modifier.padding(top = if (block.payload.title != null) 5.dp else 0.dp, bottom = 14.dp),
        )
        when (renderState) {
            is BlockRenderState.Live -> ConfirmationActionButtons(
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
                onTap = onTap,
            )
            is BlockRenderState.Committed -> ConfirmationActionButtons(
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
                onTap = null,
                committedActionId = renderState.tappedActionId,
            )
            is BlockRenderState.Awaiting -> BlockAwaitingRow(
                tappedLabel = labelForActionId(renderState.tappedActionId, confirmLabel, cancelLabel),
            )
            is BlockRenderState.TimedOut -> BlockTimedOutRow()
            // H6/H7: the two buttons stay exactly as `live` draws them — nothing was ever
            // accepted, so a re-tap is correct (architecture §4). Only the strip below differs.
            is BlockRenderState.Failed -> ConfirmationActionButtons(
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
                onTap = onTap,
            )
            is BlockRenderState.OfflineRefused -> ConfirmationActionButtons(
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
                onTap = onTap,
            )
            is BlockRenderState.Resolved -> ConfirmationResolvedFooter(
                outcome = confirmationOutcomeFor(renderState.serverState),
                confirmLabel = confirmLabel,
                cancelLabel = cancelLabel,
            )
        }
    }
}

/** The card's own two pills, right-aligned, cancel on the left of confirm — same order the mock
 * draws them in, "the safe option" nearest the reading direction's start. **This arrangement is
 * confirmation's and is deliberately not shared:** two right-aligned pills suit a decision, where a
 * kind collecting input wants one full-width control, and a row built for either would fight the
 * other. Only the pill underneath is shared. Drawn by [live][BlockRenderState.Live] and the two
 * pre-resolution failures, [failed][BlockRenderState.Failed] and
 * [offlineRefused][BlockRenderState.OfflineRefused] — all three keep the buttons live and
 * tappable, since in none of them has anything been accepted yet (architecture §4). Also draws
 * [committed][BlockRenderState.Committed]'s own inert echo of this same row — [onTap] null
 * and [committedActionId] set dims the pill that was not chosen, at the identical size, so commit
 * never moves the card's height. Only [awaiting][BlockRenderState.Awaiting] and
 * [timedOut][BlockRenderState.TimedOut] draw something else entirely in this row's place —
 * see [BlockAwaitingRow]/[BlockTimedOutRow].
 */
@Composable
private fun ConfirmationActionButtons(
    confirmLabel: String,
    cancelLabel: String,
    onTap: ((actionId: String) -> Unit)?,
    committedActionId: String? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP, Alignment.End),
    ) {
        BlockPill(
            text = cancelLabel,
            background = colors.menuFooter,
            contentColor = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            onClick = onTap?.let { tap -> { tap("cancel") } },
            modifier = Modifier.alpha(committedAlpha(committedActionId, "cancel")),
        )
        BlockPill(
            text = confirmLabel,
            background = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
            fontWeight = FontWeight.Bold,
            onClick = onTap?.let { tap -> { tap("confirm") } },
            modifier = Modifier.alpha(committedAlpha(committedActionId, "confirm")),
        )
    }
}

/** [ConfirmationActionButtons]' own commit cue — the pill matching [committedActionId] stays at
 * full opacity, the other dims to [COMMITTED_UNCHOSEN_ALPHA]. `1f` whenever [committedActionId]
 * is null (every render but [BlockRenderState.Committed]), so this is a no-op everywhere
 * else. Alpha only, never a size change — [Live]'s and [Committed]'s rows must measure identical,
 * or the card's own single height animation would have two states to move between instead of one. */
private fun committedAlpha(committedActionId: String?, thisActionId: String): Float =
    if (committedActionId != null && committedActionId != thisActionId) COMMITTED_UNCHOSEN_ALPHA else 1f

/**
 * Confirmation's own reading of the shared resolved footer: which word, which colour, whether the
 * rule breaks, and whether there is a label left to echo. [ConfirmationOutcome.EXPIRED] draws the
 * rule dashed and no chip at all — nobody chose, so there is nothing to echo, and that absence
 * carries the same distinction the dashed rule and the hollow glyph already make, on a third axis.
 *
 * [confirmLabel]/[cancelLabel] are echoed verbatim in the chip — "`Delete list` confirmed" names
 * what was decided, not only that something was.
 */
@Composable
private fun ConfirmationResolvedFooter(
    outcome: ConfirmationOutcome,
    confirmLabel: String,
    cancelLabel: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    BlockResolvedFooter(
        verb = when (outcome) {
            ConfirmationOutcome.CONFIRMED -> "confirmed"
            ConfirmationOutcome.CANCELLED -> "cancelled"
            ConfirmationOutcome.EXPIRED -> "Expired - no answer"
        },
        verbColor = when (outcome) {
            ConfirmationOutcome.CONFIRMED -> colors.onDestructiveSurface
            ConfirmationOutcome.CANCELLED, ConfirmationOutcome.EXPIRED -> colors.textSecondary
        },
        dashed = outcome == ConfirmationOutcome.EXPIRED,
        chipText = when (outcome) {
            ConfirmationOutcome.CONFIRMED -> confirmLabel
            ConfirmationOutcome.CANCELLED -> cancelLabel
            ConfirmationOutcome.EXPIRED -> null
        },
        modifier = modifier,
        glyph = { ConfirmationOutcomeGlyph(outcome = outcome) },
    )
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
