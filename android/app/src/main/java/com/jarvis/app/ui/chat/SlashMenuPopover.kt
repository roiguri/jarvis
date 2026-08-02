package com.jarvis.app.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.theme.LocalJarvisColors

/** Gap between the popover's bottom edge and the composer it floats above. */
private val ANCHOR_GAP = 8.dp

/** How far the card rises during its entrance, and how long that takes. */
private val RISE_DISTANCE = 8.dp
private const val RISE_MILLIS = 150

/**
 * The card grows to fit its rows, then caps here and scrolls — roughly five rows tall. The
 * cap is what keeps a long agent command list from outrunning the space above the composer
 * (worst case: landscape with the keyboard up); every command stays reachable by scroll, so
 * nothing is hidden (§7b). Kept modest for that landscape case rather than portrait's roomier
 * gap.
 */
private val MAX_HEIGHT = 240.dp

/** How much of the edge row dissolves into the card when there is more to scroll to. */
private val FADE_HEIGHT = 36.dp

/**
 * The slash-command menu: a card floating above the composer, one row per entry in [matches].
 * Tapping a row calls [onSelect] with that command; the caller is expected to insert `/name `
 * into the draft and let the state machine's own space-triggered close react to it — this
 * composable does not close itself.
 *
 * Positioned by [AboveAnchorPositionProvider] against [anchorWidthPx], the composer's own
 * measured width (from [ChatInputBar]'s wrapping `Box`) — a popup's content is otherwise laid
 * out independent of what it visually floats above, so this is what makes the card span and
 * centre on the composer rather than the full window.
 *
 * Dismiss reaches [onDismissRequest] by two paths, neither of them [Popup]'s own
 * `dismissOnClickOutside` (turned off below). That default treats the composer beneath this
 * popup as "outside" like everything else, so a touch meant for the composer — typing, placing
 * the caret, or the ghost-text accept swipe — would dismiss the menu before the composer's own
 * gesture ever resolved it. The caller instead dismisses on a tap over the chat/message area
 * (never the composer) and passes that in through [onDismissRequest] the same as before; back
 * is handled here directly, since it needs no anchor-area reasoning. This popup stays
 * `focusable = false` on purpose, so that tapping a row never steals the composer's keyboard
 * focus — and Android only ever routes the BACK key to the focused window, so a non-focusable
 * popup would otherwise never see it. [BackHandler] is what closes that gap, intercepting back
 * through the Activity's own dispatcher instead of the window's key events. Touch has neither a
 * hover state nor an Esc key to drive a selection highlight or a key-hint footer, so neither
 * exists (see `SlashMenuState`).
 *
 * [hasEnteredOnce] is read once, at first composition, to decide whether the rise-in plays at
 * all: true skips it outright (the card starts already risen), so narrowing the filter while the
 * menu stays open never replays the entrance — only the actual closed→open edge does. [onEntered]
 * reports back once the card is showing (immediately, if [hasEnteredOnce] was already true), so
 * the caller can hold that fact for as long as the menu stays open and hand back `true` here the
 * next time a filter keystroke recomposes this popover.
 */
@Composable
fun SlashMenuPopover(
    matches: List<CommandDto>,
    anchorWidthPx: Int,
    onSelect: (CommandDto) -> Unit,
    onDismissRequest: () -> Unit,
    hasEnteredOnce: Boolean,
    onEntered: () -> Unit,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { ANCHOR_GAP.roundToPx() }
    val positionProvider = remember(gapPx) { AboveAnchorPositionProvider(gapPx) }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false),
    ) {
        // The non-focusable window this Popup opens never receives the BACK key (see the KDoc
        // above), so back is caught here instead, through the Activity's OnBackPressedDispatcher
        // rather than window-level key routing — that dispatcher is what this reaches regardless
        // of which window Android considers focused.
        BackHandler(onBack = onDismissRequest)

        val colors = LocalJarvisColors.current
        val reducedMotion = rememberReducedMotion()
        val riseIn = remember { Animatable(if (reducedMotion || hasEnteredOnce) 1f else 0f) }
        LaunchedEffect(Unit) {
            if (!reducedMotion && !hasEnteredOnce) {
                riseIn.animateTo(1f, tween(RISE_MILLIS, easing = LinearOutSlowInEasing))
            }
            onEntered()
        }
        val risePx = with(density) { RISE_DISTANCE.toPx() }
        val scrollState = rememberScrollState()
        val cardShape = RoundedCornerShape(16.dp)
        // The rows dissolve into this same colour at a scrollable edge, so the fade reads as the
        // card floor rather than a grey band.
        val cardColor = MaterialTheme.colorScheme.surface

        Box(
            modifier = Modifier
                .width(with(density) { anchorWidthPx.toDp() } - COMPOSER_HORIZONTAL_INSET * 2)
                .heightIn(max = MAX_HEIGHT)
                .graphicsLayer {
                    alpha = riseIn.value
                    translationY = (1f - riseIn.value) * risePx
                }
                .clip(cardShape)
                .background(cardColor),
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(scrollState)
                    .padding(6.dp),
            ) {
                matches.forEach { command ->
                    SlashMenuRow(command = command, onSelect = { onSelect(command) })
                }
            }

            // A soft dissolve at whichever edge still hides rows — the only cue touch has that the
            // list scrolls, since there is no hover state and no scrollbar. Each shows only when
            // that direction can actually scroll, so a list that fits shows neither.
            if (scrollState.canScrollBackward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(FADE_HEIGHT)
                        .background(Brush.verticalGradient(listOf(cardColor, Color.Transparent))),
                )
            }
            if (scrollState.canScrollForward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(FADE_HEIGHT)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, cardColor))),
                )
            }

            // Painted last, over the fades: a border is a draw-behind modifier, so on the card
            // itself the bottom fade would paint over its stroke. As a top overlay sized to the
            // card, the outline always stays crisp.
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(1.dp, colors.borderCard, cardShape),
            )
        }
    }
}

/**
 * One command: `/name` in mono/accent/bold, then the description, muted and ellipsized to one
 * line. No args-hint column — the contract carries no field for one — and no selection tint:
 * a `clickable` row's ordinary ripple is the only feedback touch has to offer.
 */
@Composable
private fun SlashMenuRow(command: CommandDto, onSelect: () -> Unit) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onSelect)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "/${command.name}",
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = command.description,
            fontSize = 13.5.sp,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Centres the popover on the anchor, its bottom edge [gapPx] above the anchor's top — then
 * clamps both axes inside the window. The clamp is what keeps the card on-screen in landscape,
 * where the keyboard leaves little height above the composer to rise into.
 */
private class AboveAnchorPositionProvider(private val gapPx: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2)
            .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val y = (anchorBounds.top - popupContentSize.height - gapPx).coerceAtLeast(0)
        return IntOffset(x, y)
    }
}
