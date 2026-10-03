package com.jarvis.app.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.theme.LocalJarvisColors

private val BAR_HEIGHT = 52.dp
private val SHIFT = 6.dp
private const val MOTION_MILLIS = 200

/**
 * The pinned message held under the top bar: its glyph, its one line, and — when more than one
 * message is pinned — where this one sits among them. Absent, not empty, when nothing is pinned;
 * the caller simply does not compose it.
 *
 * [position] of [total] is 1-based. [dimmed] draws the bar at 45% while the thread is being
 * selected from, and then takes no input. A tap jumps to the pinned message ([onTap]). A long
 * press selects it without moving the thread; it is the same gesture a message row answers, and
 * it is how a pin outside the loaded window is selected.
 *
 * Fades and settles 6dp down when it first appears, and the line fades up when [text] changes;
 * both are instant under reduced motion.
 */
@Composable
internal fun PinnedBar(
    text: String,
    position: Int,
    total: Int,
    dimmed: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val scheme = MaterialTheme.colorScheme
    val reduced = rememberReducedMotion()
    val millis = if (reduced) 0 else MOTION_MILLIS
    val currentOnLongPress = rememberUpdatedState(onLongPress)
    val currentOnTap = rememberUpdatedState(onTap)
    val shiftPx = with(LocalDensity.current) { SHIFT.roundToPx() }

    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val entranceAlpha by animateFloatAsState(if (appeared) 1f else 0f, tween(millis), label = "pinBarAlpha")
    val entranceDrop by animateDpAsState(if (appeared) 0.dp else -SHIFT, tween(millis), label = "pinBarDrop")

    // A hair above the thread's own colour, between the page and a card.
    val fill = lerp(scheme.background, scheme.surface, 0.6f)
    val hairline = colors.borderHairline

    Row(
        modifier = modifier
            .fillMaxWidth()
            .offset(y = entranceDrop)
            .alpha(entranceAlpha * if (dimmed) 0.45f else 1f)
            .shadow(2.dp, ambientColor = scheme.onBackground.copy(alpha = 0.08f), spotColor = scheme.onBackground.copy(alpha = 0.08f))
            .background(fill)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRect(hairline, size = androidx.compose.ui.geometry.Size(size.width, stroke))
                drawRect(
                    hairline,
                    topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - stroke),
                    size = androidx.compose.ui.geometry.Size(size.width, stroke),
                )
            }
            .height(BAR_HEIGHT)
            .then(
                if (dimmed) {
                    Modifier
                } else {
                    Modifier
                        .clip(RectangleShape)
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(),
                            onClick = { currentOnTap.value() },
                            onLongClick = { currentOnLongPress.value() },
                        )
                },
            )
            .padding(horizontal = 16.dp)
            .clearAndSetSemantics {
                contentDescription = pinBarDescription(position, total, text)
                if (!dimmed) {
                    onClick(label = "Jump to pinned message") { currentOnTap.value(); true }
                    onLongClick(label = "Select pinned message") { currentOnLongPress.value(); true }
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_pin),
            contentDescription = null,
            tint = scheme.primary,
            modifier = Modifier.size(17.dp),
        )
        Spacer(Modifier.width(10.dp))
        AnimatedContent(
            targetState = text,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                if (reduced) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    (fadeIn(tween(MOTION_MILLIS)) + slideInVertically(tween(MOTION_MILLIS)) { shiftPx }) togetherWith
                        fadeOut(tween(MOTION_MILLIS))
                }
            },
            label = "pinBarText",
        ) { line ->
            Text(
                text = line,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        pinDepthLabel(position, total)?.let { label ->
            Spacer(Modifier.width(10.dp))
            Text(
                text = label,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(scheme.onBackground.copy(alpha = 0.06f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                color = colors.textSecondary,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}
