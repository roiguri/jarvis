package com.jarvis.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlin.math.roundToInt

/**
 * A compact switch between a small number of named views of one screen.
 *
 * **Every option stays legible.** A one-word control that flips on tap hides half of what it
 * does — you cannot see what you are about to switch *to*. With two or three short labels the
 * whole choice fits, so showing it costs nothing and removes the guess.
 *
 * **The highlight moves rather than reappearing.** Cross-fading a background in place reads as
 * two unrelated things blinking; sliding one object between two seats says the selection
 * travelled, which is what actually happened. The slide is what makes it feel like a switch
 * rather than two buttons that happen to be adjacent.
 *
 * **All segments are measured to the widest.** Otherwise the control's total width changes with
 * which option is selected, and a control that resizes when you use it drags whatever sits
 * beside it around the screen.
 *
 * **Its touch target overhangs rather than inflating the row.** The drawn track is around 29dp,
 * well under the 48dp a finger needs, so the target is larger than the control — but reporting
 * that larger height would make every row this sits in 48dp tall, which is a control dictating
 * the layout around it. Instead it reports the track's own height and lets the target hang over
 * the top and bottom. **The caller must therefore leave roughly 10dp of padding above and below,
 * and must not clip it away** — inside a clipping parent the overhang is cut off and the target
 * silently shrinks back to the drawn size.
 */
@Composable
fun SegmentedSwitch(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val colors = LocalJarvisColors.current
    val interactions = remember { MutableInteractionSource() }
    val track = RoundedCornerShape(PILL_PERCENT)
    val thumbColor = MaterialTheme.colorScheme.surface

    // Animating the index rather than an offset keeps the thumb's travel independent of how
    // wide the segments turn out to be — the layout below turns it into pixels once it knows.
    val thumb by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = tween(durationMillis = SLIDE_MS),
        label = "segmentedSwitchThumb",
    )

    // The drawn track is far shorter than 48dp, so the target goes on an invisible box around
    // it and the press feedback is put back on the track by hand — left on the box it would
    // paint the target's rectangle instead of the control.
    Box(
        modifier = modifier
            // Reports the drawn height while placing the padded — and therefore touchable —
            // box overhanging it. The order below matters: `clickable` sits outside `padding`
            // so the gesture covers the padding, and this measures what that produced.
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val pad = TOUCH_OVERHANG.roundToPx()
                val drawn = (placeable.height - pad * 2).coerceAtLeast(0)
                layout(placeable.width, drawn) { placeable.place(0, -pad) }
            }
            .clickable(
                interactionSource = interactions,
                indication = null,
                onClick = { onSelect((selectedIndex + 1) % options.size) },
            )
            .semantics { role = Role.Tab }
            .padding(vertical = TOUCH_OVERHANG),
        contentAlignment = Alignment.Center,
    ) {
        Layout(
            content = {
                options.forEachIndexed { index, label ->
                    Text(
                        text = label,
                        fontSize = LABEL_SIZE,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = LABEL_TRACKING,
                        maxLines = 1,
                        color = if (index == selectedIndex) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            colors.textTertiary
                        },
                        modifier = Modifier.padding(
                            horizontal = LABEL_PADDING_H,
                            vertical = LABEL_PADDING_V,
                        ),
                    )
                }
            },
            modifier = Modifier
                .clip(track)
                .background(colors.chipBackground)
                .drawBehind {
                    val segment = (size.width - TRACK_INSET.toPx() * 2) / options.size
                    val radius = (size.height - TRACK_INSET.toPx() * 2) / 2f
                    drawRoundRect(
                        color = thumbColor,
                        topLeft = Offset(TRACK_INSET.toPx() + segment * thumb, TRACK_INSET.toPx()),
                        size = Size(segment, size.height - TRACK_INSET.toPx() * 2),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                }
                .indication(interactions, ripple())
                .padding(TRACK_INSET),
        ) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0)
            val placeables = measurables.map { it.measure(loose) }
            val segmentWidth = placeables.maxOf { it.width }
            val height = placeables.maxOf { it.height }
            layout(segmentWidth * placeables.size, height) {
                placeables.forEachIndexed { index, placeable ->
                    placeable.place(
                        x = segmentWidth * index + (segmentWidth - placeable.width) / 2,
                        y = ((height - placeable.height) / 2f).roundToInt(),
                    )
                }
            }
        }
    }
}

/** Enough that the drawn track plus both overhangs clears the 48dp a finger needs. */
private val TOUCH_OVERHANG = 10.dp
private val TRACK_INSET = 2.dp
private val LABEL_PADDING_H = 10.dp
private val LABEL_PADDING_V = 5.dp
private val LABEL_SIZE = 12.sp
private val LABEL_TRACKING = (-0.1).sp
private const val PILL_PERCENT = 50
private const val SLIDE_MS = 180
