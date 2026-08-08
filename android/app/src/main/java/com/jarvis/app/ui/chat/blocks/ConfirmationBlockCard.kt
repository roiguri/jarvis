package com.jarvis.app.ui.chat.blocks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * What a tap has done to a block *this device does not yet see resolved* — never persisted (a
 * restart's only truthful render is the hub's own `state`; a resolution missed while this device
 * was not listening is corrected by a later reconciliation on reconnect, not by anything held
 * here). Held only for the life of the tap: once the block's own `state` turns non-null,
 * [confirmationRenderState] prefers it unconditionally, and this stops being consulted.
 */
sealed interface ConfirmationTapState {
    /** The `POST` landed (`202`) — the buttons commit right away, but the grace window a
     * below-LLM resolve routinely beats has not yet elapsed, so this is not yet drawn as
     * [Awaiting]. Promotes to [Awaiting] only if the grace passes with nothing back
     * ([com.jarvis.app.ui.chat.ChatViewModel]'s own delayed-promotion job). */
    data class Committed(val tappedActionId: String) : ConfirmationTapState

    /** The grace window passed with no answer — waiting for `message_updated` to say what the
     * agent decided. */
    data class Awaiting(val tappedActionId: String) : ConfirmationTapState

    /** [Awaiting] sat unanswered past the timeout. Distinct from [Failed]: the tap already
     * reached the hub and sits durably in `bot_updates`, so a re-tap here would send a *second*
     * action once the agent returns — the render must say Jarvis has not answered, never invite
     * another tap. */
    data object TimedOut : ConfirmationTapState

    /** The `POST` itself left the device and came back wrong — a non-2xx, a timeout on the
     * request, an unreachable host, or a malformed response. Nothing was ever accepted, so
     * unlike [TimedOut] a retry here is exactly correct (architecture §4) — a fresh tap on either
     * live button, which is why this carries no `action_id` of its own: nothing replays a stored
     * choice (the control that once did was removed — a strip that could replay a stale action
     * beside live buttons that might pick a different one was a §7b trap, found on-glass). */
    data object Failed : ConfirmationTapState

    /** The offline pre-flight refused before the `POST` ever left the device — architecture §4's
     * asymmetry with a queued message send. Distinct from [Failed]: nothing was even attempted,
     * so the design gives this its own copy rather than reusing "couldn't send". Carries no
     * `action_id` for the same reason [Failed] does not. */
    data object OfflineRefused : ConfirmationTapState

    /** The tap named a block already resolved elsewhere — the `422 already_resolved` refusal
     * named the real [state] in its own `detail` (architecture §5, Conventions). Locks to it
     * without a refetch, the same outcome the hub's own `message_updated` would eventually drive
     * this render to once the cache catches up. */
    data class ResolvedElsewhere(val state: String) : ConfirmationTapState
}

/** What a confirmation block draws, decided from its own `state` plus any not-yet-settled
 * [ConfirmationTapState] this device is holding locally for it. */
sealed interface ConfirmationRenderState {
    /** Nothing has been decided yet — both buttons draw live. */
    data object Live : ConfirmationRenderState

    /** The tap just committed — the buttons draw one last time, inert, [tappedActionId]
     * emphasized, at the same height as [Live]'s row. Never a tappable target: this exists so a
     * fast, below-LLM resolve goes straight to [Locked] without ever passing through [Awaiting]'s
     * dots. */
    data class Committed(val tappedActionId: String) : ConfirmationRenderState

    /** A tap is in flight, awaiting the agent's answer; [tappedActionId] is which button. */
    data class Awaiting(val tappedActionId: String) : ConfirmationRenderState

    /** [Awaiting] timed out with no answer. Draws no tappable buttons — see
     * [ConfirmationTapState.TimedOut] for why a retry here would be wrong. */
    data object TimedOut : ConfirmationRenderState

    /** The tap left the device and came back wrong. Draws the live buttons again — a fresh tap on
     * either one is the retry (architecture §4). */
    data object Failed : ConfirmationRenderState

    /** The tap never left the device — the offline pre-flight refused it. Same shape as [Failed]:
     * the live buttons stay the only way to try again. */
    data object OfflineRefused : ConfirmationRenderState

    /** A decision exists, or the chance to make one is gone; [outcome] says which. */
    data class Locked(val outcome: ConfirmationOutcome) : ConfirmationRenderState
}

/**
 * The pure state→render decision this card's layout branches on. The block's own `state` is
 * server truth and wins unconditionally the moment it is non-null — a resolution is terminal
 * (architecture §5), so [localTap] is never consulted once it exists. While `state` is still
 * null, [localTap] is what tells `live` apart from a tap this device is mid-flight on, timed out
 * on, or failed/refused to send.
 *
 * [localTap] defaults to `null` so every call site that never taps (today, every one but
 * [com.jarvis.app.ui.chat.ChatViewModel]'s own) reads exactly as it did before this parameter
 * existed.
 */
fun confirmationRenderState(state: String?, localTap: ConfirmationTapState? = null): ConfirmationRenderState {
    if (state != null) return ConfirmationRenderState.Locked(confirmationOutcomeFor(state))
    return when (localTap) {
        null -> ConfirmationRenderState.Live
        is ConfirmationTapState.Committed -> ConfirmationRenderState.Committed(localTap.tappedActionId)
        is ConfirmationTapState.Awaiting -> ConfirmationRenderState.Awaiting(localTap.tappedActionId)
        ConfirmationTapState.TimedOut -> ConfirmationRenderState.TimedOut
        ConfirmationTapState.Failed -> ConfirmationRenderState.Failed
        ConfirmationTapState.OfflineRefused -> ConfirmationRenderState.OfflineRefused
        is ConfirmationTapState.ResolvedElsewhere -> ConfirmationRenderState.Locked(confirmationOutcomeFor(localTap.state))
    }
}

/**
 * `null` is handled by [confirmationRenderState] itself (the only value that ever means live);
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
private fun confirmationOutcomeFor(state: String): ConfirmationOutcome = when (state) {
    "confirmed" -> ConfirmationOutcome.CONFIRMED
    "cancelled" -> ConfirmationOutcome.CANCELLED
    "expired" -> ConfirmationOutcome.EXPIRED
    else -> ConfirmationOutcome.EXPIRED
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

/** [committedAlpha]'s own dim — the untapped pill in [ConfirmationRenderState.Committed], never
 * low enough to read as disabled-and-forgotten (the tapped pill beside it is still full opacity,
 * the actual signal), just enough to say neither is live any more. */
private const val COMMITTED_UNCHOSEN_ALPHA = 0.45f

/** Shared by the card's own height smoothing and the error strip's fade/expand, so a state change
 * that touches both moves at one visible speed rather than two. Short and subtle on purpose — this
 * plays on every render change a confirmation makes, not a one-off transition worth calling
 * attention to. */
private const val STATE_TRANSITION_DURATION_MS = 180

/** [ConfirmationAwaitingRow]/[ConfirmationTimedOutRow]'s own row gap between the glyph (dots or
 * clock) and the words beside it — narrower than [BUTTON_GAP], matching the design's own
 * `gap:9px` on both H1 and H2, distinct from the locked footer's `gap:8px`. */
private val PROGRESS_ROW_GAP = 9.dp

/** [ConfirmationAwaitingRow]'s own three dots. */
private val AWAITING_DOT_SIZE = 5.dp
private val AWAITING_DOT_GAP = 3.5.dp

/** [ConfirmationTimedOutRow]'s own clock glyph — smaller than [FOOTER_ICON_SIZE], matching the
 * design's own 15px against the locked footer's 18px. */
private val TIMED_OUT_ICON_SIZE = 15.dp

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

/** [ConfirmationAwaitingRow]'s own echo of which button was tapped — the same "confirm"/"cancel"
 * mapping [ConfirmationLockedFooter] already makes off [ConfirmationOutcome], read here straight
 * off the raw `action_id` instead, since awaiting has no [ConfirmationOutcome] yet to key from. */
private fun labelForActionId(actionId: String, confirmLabel: String, cancelLabel: String): String =
    if (actionId == "confirm") confirmLabel else cancelLabel

/**
 * A confirmation, drawn as its own card — never bound to the message's `text` (architecture §5:
 * the question lives in the block's own `payload` now, not there, so there is nothing left in
 * `text` to bind to). [block]'s own `state`, combined with [tapState], decides everything past
 * the question via [confirmationRenderState] — see that function's own doc.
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
 * [ConfirmationRenderState.Live], `confirmed`/`cancelled`/`expired` to [ConfirmationRenderState.Locked]
 * (H3–H5), plus four more: [ConfirmationRenderState.Awaiting]
 * (H1 — both buttons *removed*, replaced by the tapped choice as inert text beside three pulsing
 * dots), [ConfirmationRenderState.TimedOut] (H2 — a clock glyph and "Jarvis hasn't answered", no
 * button at all), and [ConfirmationRenderState.Failed]/[ConfirmationRenderState.OfflineRefused]
 * (H7/H6 — both keep the live buttons, since nothing was ever accepted, and draw a message-only
 * [ActionErrorStrip] below the card rather than inside it — see that composable's own doc for why
 * neither carries a retry of its own, reversing what the mock draws for H7). One render past the
 * mock's own seven: [ConfirmationRenderState.Committed] — the same button row as `live`, inert,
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
    tapState: ConfirmationTapState? = null,
    onTap: ((actionId: String) -> Unit)? = null,
) {
    val colors = LocalJarvisColors.current
    val renderState = confirmationRenderState(block.state, tapState)
    val expired = (renderState as? ConfirmationRenderState.Locked)?.outcome == ConfirmationOutcome.EXPIRED
    val titleColor = if (expired) colors.textSecondary else MaterialTheme.colorScheme.onSurface
    // Computed once, not per branch: the locked footer's own echo of the tapped label, and H1's
    // own echo below, both read the same defaulted words the live buttons show, never a second,
    // independently-defaulted copy.
    val confirmLabel = block.payload.confirmLabel ?: DEFAULT_CONFIRM_LABEL
    val cancelLabel = block.payload.cancelLabel ?: DEFAULT_CANCEL_LABEL

    // The outer column carries the caller's own spacing modifier; the strip below (H6/H7 only)
    // draws OUTSIDE the card's own box on purpose — design: "the failure is a generic strip below
    // the block... it knows nothing about confirmations". Nesting it inside the bordered/padded
    // card box the way the live buttons are would make it look like the card's own content.
    Column(modifier = modifier) {
        Column(
            modifier = Modifier
                .widthIn(max = CARD_MAX_WIDTH)
                .clip(CARD_SHAPE)
                .background(MaterialTheme.colorScheme.surface)
                .border(CARD_BORDER_WIDTH, colors.borderCard, CARD_SHAPE)
                // The only motion this card gets: one container-level height interpolation between
                // whatever two consecutive `when(renderState)` branches below measure to. The
                // `when` swap itself stays atomic (a plain branch return, not per-child
                // AnimatedVisibility) so there is never a frame with neither the old content nor
                // the new — animating each state row in and out independently would let a
                // live→locked jump pass through an empty in-between frame, shrinking the card to
                // the bare question before the footer mounts, instead of moving once.
                .animateContentSize(animationSpec = tween(STATE_TRANSITION_DURATION_MS))
                .padding(horizontal = CARD_PADDING_HORIZONTAL, vertical = CARD_PADDING_VERTICAL),
        ) {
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
                is ConfirmationRenderState.Live -> ConfirmationActionButtons(
                    confirmLabel = confirmLabel,
                    cancelLabel = cancelLabel,
                    onTap = onTap,
                )
                is ConfirmationRenderState.Committed -> ConfirmationActionButtons(
                    confirmLabel = confirmLabel,
                    cancelLabel = cancelLabel,
                    onTap = null,
                    committedActionId = renderState.tappedActionId,
                )
                is ConfirmationRenderState.Awaiting -> ConfirmationAwaitingRow(
                    tappedLabel = labelForActionId(renderState.tappedActionId, confirmLabel, cancelLabel),
                )
                is ConfirmationRenderState.TimedOut -> ConfirmationTimedOutRow()
                // H6/H7: the two buttons stay exactly as `live` draws them — nothing was ever
                // accepted, so a re-tap is correct (architecture §4). Only the strip below differs.
                is ConfirmationRenderState.Failed -> ConfirmationActionButtons(
                    confirmLabel = confirmLabel,
                    cancelLabel = cancelLabel,
                    onTap = onTap,
                )
                is ConfirmationRenderState.OfflineRefused -> ConfirmationActionButtons(
                    confirmLabel = confirmLabel,
                    cancelLabel = cancelLabel,
                    onTap = onTap,
                )
                is ConfirmationRenderState.Locked -> ConfirmationLockedFooter(
                    outcome = renderState.outcome,
                    confirmLabel = confirmLabel,
                    cancelLabel = cancelLabel,
                )
            }
        }
        val errorStrip = when (renderState) {
            is ConfirmationRenderState.Failed ->
                ActionErrorKind.FAILED to "Couldn't send - try again later"
            is ConfirmationRenderState.OfflineRefused ->
                ActionErrorKind.OFFLINE to "Can't send while offline - nothing was queued"
            else -> null
        }
        // Held past the render that produced it so the exit animation below still has a kind and
        // message to draw while it fades/collapses out — `errorStrip` itself goes null the instant
        // renderState moves on, before that animation finishes.
        var lastErrorStrip by remember { mutableStateOf(errorStrip) }
        if (errorStrip != null) lastErrorStrip = errorStrip
        AnimatedVisibility(
            visible = errorStrip != null,
            enter = fadeIn(tween(STATE_TRANSITION_DURATION_MS)) + expandVertically(tween(STATE_TRANSITION_DURATION_MS)),
            exit = fadeOut(tween(STATE_TRANSITION_DURATION_MS)) + shrinkVertically(tween(STATE_TRANSITION_DURATION_MS)),
        ) {
            lastErrorStrip?.let { (kind, message) ->
                ActionErrorStrip(
                    kind = kind,
                    message = message,
                    modifier = Modifier.widthIn(max = CARD_MAX_WIDTH).padding(top = 8.dp),
                )
            }
        }
    }
}

/** The card's own two pills, right-aligned, cancel on the left of confirm — same order the mock
 * draws them in, "the safe option" nearest the reading direction's start. Shared by [live][ConfirmationRenderState.Live]
 * and the two pre-resolution failures, [failed][ConfirmationRenderState.Failed] and
 * [offlineRefused][ConfirmationRenderState.OfflineRefused] — all three keep the buttons live and
 * tappable, since in none of them has anything been accepted yet (architecture §4). Also draws
 * [committed][ConfirmationRenderState.Committed]'s own inert echo of this same row — [onTap] null
 * and [committedActionId] set dims the pill that was not chosen, at the identical size, so commit
 * never moves the card's height. Only [awaiting][ConfirmationRenderState.Awaiting] and
 * [timedOut][ConfirmationRenderState.TimedOut] draw something else entirely in this row's place —
 * see [ConfirmationAwaitingRow]/[ConfirmationTimedOutRow].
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
        ConfirmationPill(
            text = cancelLabel,
            background = colors.menuFooter,
            contentColor = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            onClick = onTap?.let { tap -> { tap("cancel") } },
            modifier = Modifier.alpha(committedAlpha(committedActionId, "cancel")),
        )
        ConfirmationPill(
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
 * is null (every render but [ConfirmationRenderState.Committed]), so this is a no-op everywhere
 * else. Alpha only, never a size change — [Live]'s and [Committed]'s rows must measure identical,
 * or the card's own single height animation would have two states to move between instead of one. */
private fun committedAlpha(committedActionId: String?, thisActionId: String): Float =
    if (committedActionId != null && committedActionId != thisActionId) COMMITTED_UNCHOSEN_ALPHA else 1f

/**
 * One pill button. Its tap box is still sized to the app's ≥48dp touch floor on both axes around
 * the smaller visual pill, the same "small visual, larger box" shape this app's own retry badge
 * and jump button already use elsewhere in this package. The two boxes also split the ripple from
 * the hit-testing: the outer box owns [onClick] and the touch floor but draws no indication of its
 * own, while the inner box — clipped to the pill's own stadium — carries the ripple via a shared
 * [MutableInteractionSource], so the press feedback stops at the visible pill's edge instead of
 * filling the taller touch box around it.
 */
@Composable
private fun ConfirmationPill(
    text: String,
    background: Color,
    contentColor: Color,
    fontWeight: FontWeight,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val indication = LocalIndication.current
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = BUTTON_MIN_TOUCH_WIDTH, minHeight = BUTTON_MIN_TOUCH_HEIGHT)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(percent = 50))
                .indication(interactionSource, indication)
                .background(background)
                .padding(horizontal = BUTTON_PADDING_HORIZONTAL, vertical = BUTTON_PADDING_VERTICAL),
        ) {
            Text(text = text, fontSize = 14.5.sp, fontWeight = fontWeight, color = contentColor)
        }
    }
}

/**
 * H1 — both buttons are gone, replaced by the tapped choice as inert text beside three pulsing
 * dots (design: "Confirmation lifecycle"). There is deliberately no target for a second tap here:
 * the choice already reached the hub, so the row can only report it, never re-offer it.
 */
@Composable
private fun ConfirmationAwaitingRow(tappedLabel: String, modifier: Modifier = Modifier) {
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

/** [ConfirmationAwaitingRow]'s own three dots — a staggered alpha pulse, one accent-coloured
 * circle each. `MaterialTheme.colorScheme.primary`, not a raw hex: this app already lets Material
 * You's wallpaper accent replace the dusty-blue default (`JarvisTheme`), and every other
 * accent-tinted decoration in this app (the jump-to-newest FAB, the selection bar) already reads
 * the same token for the same reason. */
@Composable
private fun PulsingDots(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "confirmationAwaitingDots")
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
                label = "confirmationAwaitingDot$index",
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
 * H2 — the wait ran past its budget. No button of any kind: [ConfirmationTapState.TimedOut]'s own
 * doc is why a tap here would send a second action once the agent returns. Distinct from
 * [ConfirmationLockedFooter] on purpose — this is not a decision, so it must not borrow that
 * footer's confirmed/cancelled/expired vocabulary or iconography.
 */
@Composable
private fun ConfirmationTimedOutRow(modifier: Modifier = Modifier) {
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
        ConfirmationClockGlyph(modifier = Modifier.padding(top = 2.dp))
        Text(
            text = "Jarvis hasn't answered",
            fontSize = 13.5.sp,
            lineHeight = 18.9.sp,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** [ConfirmationTimedOutRow]'s own glyph — a hollow clock face, never the same hollow ring
 * [ConfirmationOutcomeGlyph] draws for [ConfirmationOutcome.EXPIRED]: that one marks an outcome
 * that will never come; this one marks a wait that might still resolve. `textTertiary` is an
 * exact match for the design's `#A79D8F`, not a near-miss. */
@Composable
private fun ConfirmationClockGlyph(modifier: Modifier = Modifier) {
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
