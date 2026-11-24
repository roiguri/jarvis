package com.jarvis.app.ui.apps

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.components.TopBar
import com.jarvis.app.ui.components.UnreadBadge
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.components.unreadCountPulsed
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.delay

private val HEADER_ICON = 46.dp

/** Delay before showing the revalidation line so quick refreshes stay invisible. */
private const val REVALIDATION_DELAY_MS = 250L
private val REVALIDATION_LINE_HEIGHT = 2.dp
private const val REVALIDATION_ACTIVE_ALPHA = 0.72f
private const val REVALIDATION_REDUCED_ALPHA = 0.45f

/** The badge's entrance: a quiet fade with a small scale-up, no overshoot — `Motion.kt`'s design. */
private const val BADGE_ENTRANCE_MILLIS = 220

/** The pulse's grow-then-settle, matching the FAB badge's own arrival cue in `ChatScreen`. */
private const val BADGE_PULSE_GROW_MILLIS = 130
private const val BADGE_PULSE_GROW_SCALE = 1.18f

/**
 * The bar every app screen wears: back, the app's icon and name, and one line beneath.
 *
 * **The icon and name do not change as you move around inside an app**, so the screen
 * always says which app you are in; the [subtitle] is what moves — the app's tagline at
 * its root, and where you are once you are deeper in. One slot doing two jobs, rather
 * than a second row that is empty most of the time.
 *
 * **Built on [TopBar], the same housing the chat's own bar and the selection bar use** — so its
 * height, its window insets, its horizontal padding and its boundary are not merely *similar* to
 * the chat's, they are the same numbers. Laid out independently it came to 59dp against the chat
 * bar's 72dp, and every push into an app jumped the page 13dp and slid the leading control 6dp
 * sideways; nothing looked wrong about either bar until you moved between them.
 *
 * It belongs in a `Scaffold`'s `topBar` slot, which is where [TopBar]'s own inset handling
 * assumes it sits: the slot is drawn after the content, so the shadow lands *on* the page, and
 * owning the top inset is what runs the fill up under the status bar rather than starting below
 * it and casting a shadow upward onto the strip above.
 *
 * [unreadCount] is the only piece of chat data this bar ever wears — a plain live number handed
 * in rather than read here, so no app screen gains its own reach into chat's cache (`apps.md`).
 *
 * The badge's entrance and pulse are wrapped here, not inside [UnreadBadge] itself: the FAB's own
 * badge (`ChatComponents.kt`'s `JumpToNewestButton`) already gets its pop-in from the button-level
 * `AnimatedVisibility` in `ChatScreen`'s `JumpToNewestOverlay`, so an entrance built into the
 * shared component would double-animate that caller the moment its count first goes above zero.
 */
@Composable
fun AppHeader(
    @DrawableRes icon: Int,
    name: String,
    subtitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    unreadCount: Int = 0,
    refreshing: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    val colors = LocalJarvisColors.current
    val reducedMotion = rememberReducedMotion()
    var showProgress by remember { mutableStateOf(false) }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            delay(REVALIDATION_DELAY_MS)
            showProgress = true
        } else {
            showProgress = false
        }
    }

    Box(modifier = modifier) {
        TopBar(modifier = Modifier) {
            BackAffordance(onBack = onBack, unreadCount = unreadCount)
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier
                    .padding(end = 10.dp)
                    .size(HEADER_ICON)
                    .clip(RoundedCornerShape(HEADER_ICON * 0.142f)),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // Always drawn, even with nothing to say. A subtitle that appears only
                // once its content arrives moves the title above it on every load — and
                // this line is filled in by a network answer, so that shift is the norm
                // rather than the exception.
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.heightIn(min = 16.dp),
                )
            }
            trailing()
        }

        if (showProgress) {
            if (reducedMotion) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(REVALIDATION_LINE_HEIGHT)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = REVALIDATION_REDUCED_ALPHA)),
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(REVALIDATION_LINE_HEIGHT),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = REVALIDATION_ACTIVE_ALPHA),
                    trackColor = Color.Transparent,
                )
            }
        }
    }
}

/**
 * The back arrow and its unread badge, pulled into its own composable — as a plain `Row` child
 * called with no receiver, rather than inline inside [TopBar]'s content — because [TopBar]'s
 * `RowScope` stays an implicit receiver even inside the nested `Box` below, and shadows the
 * plain top-level `AnimatedVisibility` with the `RowScope`-scoped overload the same way
 * `ChatScreen`'s own `JumpToNewestOverlay` comment already documents for `Column`/`Box`.
 */
@Composable
private fun BackAffordance(onBack: () -> Unit, unreadCount: Int, modifier: Modifier = Modifier) {
    // The badge sits outside the IconButton's own bounds, as a sibling in this unclipped
    // box, rather than inside its content slot — the IconButton clips its own content to a
    // circle for its ripple, which would cut off a corner-aligned badge before it ever drew.
    Box(modifier = modifier.size(48.dp)) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = MaterialTheme.colorScheme.onBackground,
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
            pulseScale.animateTo(BADGE_PULSE_GROW_SCALE, tween(BADGE_PULSE_GROW_MILLIS, easing = FastOutSlowInEasing))
            pulseScale.animateTo(
                1f,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
            )
        }

        val entranceMillis = if (reducedMotion) 0 else BADGE_ENTRANCE_MILLIS
        // TopStart, not the FAB's own TopEnd: this badge sits beside the screen's left
        // edge, and the arrow's stem leaves the top-LEFT corner as the open one — on the
        // right the badge collides with where the title's leading edge crowds in.
        //
        // `exit = ExitTransition.None`: the badge disappearing (unread cleared) is
        // unchanged from before this slice — only the arrival got a cue.
        AnimatedVisibility(
            visible = unreadCount > 0,
            enter = fadeIn(tween(entranceMillis)) + scaleIn(initialScale = 0.9f, animationSpec = tween(entranceMillis)),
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
