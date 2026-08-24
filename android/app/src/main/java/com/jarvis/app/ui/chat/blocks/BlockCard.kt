package com.jarvis.app.ui.chat.blocks

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.theme.LocalJarvisColors

internal val CARD_MAX_WIDTH = 330.dp
private val CARD_SHAPE = RoundedCornerShape(18.dp)
private val CARD_BORDER_WIDTH = 1.dp
private val CARD_PADDING_HORIZONTAL = 18.dp
private val CARD_PADDING_VERTICAL = 16.dp
private val ERROR_STRIP_TOP_PADDING = 8.dp

/** Times both the card's own height smoothing and the error strip's fade/expand, so a state change
 * that touches both moves at one visible speed rather than two. Short and subtle on purpose — this
 * plays on every render change a block makes, not a one-off transition worth calling attention to.
 * Private because both things it times now live in this file; a second card inherits the timing by
 * using this container rather than by redeclaring the number. */
private const val STATE_TRANSITION_DURATION_MS = 180

/**
 * The bordered surface an interactive block draws itself on, plus the failure strip that belongs
 * below it. Every kind that carries its own content wants both, so both live here rather than in
 * whichever card was written first.
 *
 * **[errorStrip] draws OUTSIDE the card's own box on purpose** — design: *"the failure is a generic
 * strip below the block… it knows nothing about confirmations"*. Nesting it inside the bordered,
 * padded box the way a block's controls sit would make it read as the block's own content rather
 * than as something that happened to the send. It is held one render past the state that produced
 * it so the exit animation still has a kind and a message to draw while it collapses out; the
 * caller's own value goes null the instant the render state moves on, well before that finishes.
 *
 * The height interpolation is the only motion a block gets, and it is **container-level on
 * purpose**: the caller's own content swap stays atomic (a plain branch, not per-child
 * `AnimatedVisibility`) so there is never a frame holding neither the old content nor the new.
 * Animating each state row independently would let a live→resolved change pass through an empty
 * in-between frame, shrinking the card to its bare prose before the footer mounts, instead of
 * moving once.
 */
@Composable
fun BlockCard(
    modifier: Modifier = Modifier,
    errorStrip: Pair<ActionErrorKind, String>? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalJarvisColors.current
    Column(modifier = modifier) {
        Column(
            modifier = Modifier
                .widthIn(max = CARD_MAX_WIDTH)
                .clip(CARD_SHAPE)
                .background(MaterialTheme.colorScheme.surface)
                .border(CARD_BORDER_WIDTH, colors.borderCard, CARD_SHAPE)
                .animateContentSize(animationSpec = tween(STATE_TRANSITION_DURATION_MS))
                .padding(horizontal = CARD_PADDING_HORIZONTAL, vertical = CARD_PADDING_VERTICAL),
            content = content,
        )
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
                    modifier = Modifier.widthIn(max = CARD_MAX_WIDTH).padding(top = ERROR_STRIP_TOP_PADDING),
                )
            }
        }
    }
}
