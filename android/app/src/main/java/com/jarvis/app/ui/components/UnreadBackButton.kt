package com.jarvis.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** The badge's entrance: a quiet fade with a small scale-up, no overshoot — `Motion.kt`'s design. */
private const val BADGE_ENTRANCE_MILLIS = 220

/** The pulse's grow-then-settle, matching the FAB badge's own arrival cue in `ChatScreen`. */
private const val BADGE_PULSE_GROW_MILLIS = 130
private const val BADGE_PULSE_GROW_SCALE = 1.18f

/**
 * Shared top-bar back button carrying the chat's live [unreadCount] badge, used by every
 * signed-in destination that covers the chat thread (mini-apps, Search, Settings).
 *
 * Lives as a standalone composable with no `RowScope` receiver so [AnimatedVisibility] resolves
 * to the plain top-level overload inside the nested [Box] rather than being shadowed by
 * [TopBar]'s `RowScope` receiver.
 *
 * The badge's entrance and pulse live here rather than inside [UnreadBadge] itself because the
 * chat jump-FAB already gets its pop-in from its button-level `AnimatedVisibility` and would
 * double-animate if the badge animated itself.
 */
@Composable
fun UnreadBackButton(
    onBack: () -> Unit,
    unreadCount: Int,
    modifier: Modifier = Modifier,
    iconTint: Color = MaterialTheme.colorScheme.onBackground,
) {
    // The badge sits outside the IconButton's own bounds, as a sibling in this unclipped
    // box, rather than inside its content slot — the IconButton clips its own content to a
    // circle for its ripple, which would cut off a corner-aligned badge before it ever drew.
    Box(modifier = modifier.size(TOP_BAR_CONTENT_HEIGHT)) {
        IconButton(onClick = onBack, modifier = Modifier.size(TOP_BAR_CONTENT_HEIGHT)) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = iconTint,
            )
        }

        val reducedMotion = rememberReducedMotion()

        // The pulse's trigger. `previousUnreadCount` starts pinned to the live count rather
        // than 0, so a screen composing with unread already present never reads as growth —
        // an entrance is for arrival, not for existing. `pulseTrigger` only ever moves on
        // real growth, so `LaunchedEffect(pulseTrigger)` below can treat its initial value
        // as "no pulse yet" without a separate first-run flag.
        var previousUnreadCount by remember { mutableStateOf(unreadCount) }
        var pulseTrigger by remember { mutableStateOf(0) }
        LaunchedEffect(unreadCount) {
            if (unreadCountPulsed(unreadCount, previousUnreadCount, previousUnreadCount > 0)) {
                pulseTrigger++
            }
            previousUnreadCount = unreadCount
        }

        // ONE Animatable, so a burst of arrivals collapses to a single pulse rather than
        // queueing N — the same reasoning as the FAB's `fabPulseScale` in `ChatScreen`.
        val pulseScale = remember { Animatable(1f) }
        LaunchedEffect(pulseTrigger) {
            if (pulseTrigger == 0 || reducedMotion) return@LaunchedEffect
            pulseScale.animateTo(
                BADGE_PULSE_GROW_SCALE,
                tween(BADGE_PULSE_GROW_MILLIS, easing = FastOutSlowInEasing),
            )
            pulseScale.animateTo(
                1f,
                spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium,
                ),
            )
        }

        val entranceMillis = if (reducedMotion) 0 else BADGE_ENTRANCE_MILLIS
        // TopStart, not the FAB's own TopEnd: this badge sits beside the screen's left
        // edge, and the arrow's stem leaves the top-LEFT corner as the open one — on the
        // right the badge collides with where the title's leading edge crowds in.
        //
        // `exit = ExitTransition.None`: the badge disappearing (unread cleared) stays
        // instant — only the arrival gets a cue.
        AnimatedVisibility(
            visible = unreadCount > 0,
            enter = fadeIn(tween(entranceMillis)) + scaleIn(
                initialScale = 0.9f,
                animationSpec = tween(entranceMillis),
            ),
            exit = ExitTransition.None,
            modifier = Modifier.align(Alignment.TopStart),
        ) {
            UnreadBadge(
                count = unreadCount,
                modifier = Modifier.graphicsLayer {
                    scaleX = pulseScale.value
                    scaleY = pulseScale.value
                },
            )
        }
    }
}
