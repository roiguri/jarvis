package com.jarvis.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private const val PLAIN_MILLIS = 2_000L
private const val ACTION_MILLIS = 4_200L
private const val MOTION_MILLIS = 200
private const val MAX_WIDTH_FRACTION = 0.86f
private val RISE = 6.dp
private val PILL_MIN_HEIGHT = 44.dp
private val ACTION_DRAWN_HEIGHT = 36.dp
private val ACTION_TARGET = 48.dp
private val ERROR_MARK_SIZE = 18.dp

/** The one button a toast may carry: [label] and what tapping it does. */
class ToastAction(val label: String, val onClick: () -> Unit)

/** One toast. [id] is what tells a newer toast from the one a timer was started for. */
class ActionToast internal constructor(
    val id: Long,
    val message: String,
    val action: ToastAction?,
    val isError: Boolean = false,
) {
    /**
     * How long it stays up: longer when there is something to press, and equally long for an
     * error, whose sentence says why and needs the time to be read.
     */
    val displayMillis: Long get() = if (action != null || isError) ACTION_MILLIS else PLAIN_MILLIS
}

/**
 * The toast on screen, if any. One at a time: [show] replaces whatever is up at once, and
 * [dismiss] with a stale id — a timer that belonged to a toast since replaced — does nothing, so
 * an old toast's clock can never take a newer one down. The action is dropped with the toast, so
 * it cannot be run once the toast is gone.
 */
class ActionToastState {
    var current: ActionToast? by mutableStateOf(null)
        private set

    private var lastId = 0L

    /** [isError] draws a leading mark and holds the toast as long as one with an action. */
    fun show(message: String, action: ToastAction? = null, isError: Boolean = false) {
        current = ActionToast(++lastId, message, action, isError)
    }

    fun dismiss(id: Long) {
        if (current?.id == id) current = null
    }

    /** Take the toast down and run its action; does nothing for an id that is no longer showing. */
    fun perform(id: Long) {
        val toast = current?.takeIf { it.id == id } ?: return
        current = null
        toast.action?.onClick?.invoke()
    }
}

@Composable
fun rememberActionToastState(): ActionToastState = remember { ActionToastState() }

/**
 * Draws [state]'s toast as a dark pill, centred horizontally; the caller places it vertically
 * with [modifier] (inside a `Box`, for `Modifier.align`). Nothing is composed while no toast is
 * up, so the host takes no touches the rest of the time.
 *
 * It fades in with a [RISE] drift and fades out in place; both are instant under reduced motion.
 * The pill is a polite live region, so TalkBack reads the message as it appears, and the
 * auto-dismiss time is stretched to the system's recommended timeout when an accessibility
 * service asks for longer.
 */
@Composable
fun ActionToastHost(state: ActionToastState, modifier: Modifier = Modifier) {
    val toast = state.current
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(toast?.id) {
        if (toast == null) return@LaunchedEffect
        val wanted = toast.displayMillis
        val millis = accessibility?.calculateRecommendedTimeoutMillis(
            originalTimeoutMillis = wanted,
            containsIcons = false,
            containsText = true,
            containsControls = toast.action != null,
        ) ?: wanted
        delay(millis)
        state.dismiss(toast.id)
    }

    // The pill keeps its last content for the length of the fade-out, after the state is empty.
    var held by remember { mutableStateOf(toast) }
    if (toast != null && held !== toast) held = toast

    val reduced = rememberReducedMotion()
    val shown by animateFloatAsState(
        targetValue = if (toast != null) 1f else 0f,
        animationSpec = tween(if (reduced) 0 else MOTION_MILLIS),
        label = "actionToastShown",
    )
    val content = held
    if (content == null || (toast == null && shown == 0f)) return

    BoxWithConstraints(modifier = modifier) {
        val scheme = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(PILL_MIN_HEIGHT / 2)
        val live = toast != null
        Row(
            modifier = Modifier
                .offset(y = RISE * (1f - shown))
                .alpha(shown)
                .widthIn(max = maxWidth * MAX_WIDTH_FRACTION)
                .shadow(10.dp, shape)
                .background(scheme.inverseSurface, shape)
                .heightIn(min = PILL_MIN_HEIGHT)
                .padding(start = 18.dp, end = if (content.action != null) 6.dp else 18.dp)
                .semantics { if (live) liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (content.isError) ErrorMark()
            Text(
                text = content.message,
                modifier = Modifier.weight(1f, fill = false).padding(vertical = 10.dp),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = scheme.inverseOnSurface,
            )
            content.action?.let { action ->
                ToastActionButton(label = action.label, onClick = { state.perform(content.id) })
            }
        }
    }
}

/**
 * The error toast's leading mark: a filled circle with an exclamation point. Decorative — the
 * message beside it already says it failed, so it has no description for a screen reader to
 * speak as "exclamation".
 */
@Composable
private fun ErrorMark() {
    val scheme = MaterialTheme.colorScheme
    val markColor = scheme.onError
    Canvas(
        modifier = Modifier
            .size(ERROR_MARK_SIZE)
            .background(scheme.error, CircleShape)
            .clearAndSetSemantics {},
    ) {
        val centerX = size.width / 2f
        drawLine(
            color = markColor,
            start = Offset(centerX, size.height * 0.25f),
            end = Offset(centerX, size.height * 0.56f),
            strokeWidth = size.width * 0.135f,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = markColor,
            radius = size.width * 0.08f,
            center = Offset(centerX, size.height * 0.74f),
        )
    }
}

/**
 * The action, drawn as a [ACTION_DRAWN_HEIGHT] pill inside a [ACTION_TARGET] touch box. The two
 * halves go together: the box takes the click with no indication, and the ripple is drawn on the
 * clipped pill from the same interaction source, so the press reads on the shape that is drawn
 * rather than on the larger invisible rectangle.
 */
@Composable
private fun ToastActionButton(label: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = ACTION_TARGET, minHeight = ACTION_TARGET)
            .clickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(ACTION_DRAWN_HEIGHT)
                .clip(CircleShape)
                .indication(interactions, ripple(color = scheme.inversePrimary))
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                color = scheme.inversePrimary,
            )
        }
    }
}
