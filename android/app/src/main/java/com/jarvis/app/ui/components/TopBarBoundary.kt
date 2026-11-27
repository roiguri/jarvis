package com.jarvis.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.theme.LocalJarvisColors

/** How far a docked bar floats above the page it covers. */
private val TOP_BAR_ELEVATION = 4.dp

/**
 * The surface every bar docked at the top of a screen sits on: its fill, a hairline along its
 * bottom edge, and the soft shadow under it.
 *
 * **The shadow is the part that does the work, and the hairline alone is why it was needed.** A
 * bar and the page beneath it are the same colour, so a 1dp line was the only thing separating a
 * message from the bar it was scrolling under — and a line that thin reads as a border drawn *on*
 * the page rather than as an edge the page passes behind.
 *
 * Applied where a bar's own background used to be — BEFORE any inset or padding modifier, at the
 * bar's full un-padded bounds, so the fill and the hairline span the screen edge to edge however
 * far the content inside is inset.
 *
 * **Two things the caller has to guarantee, both silent when missed.**
 *
 * [color] must be **opaque**. A shadow is cast by the shape's outline on the assumption that the
 * shape fills it; a translucent bar lets its own shadow show through from underneath, which reads
 * as a dirty smear across the bar rather than an edge below it.
 *
 * The bar must be **drawn after whatever it shadows**. Inside a `Scaffold`'s `topBar` slot that is
 * already true. As a sibling in a `Column` it is not — later children paint over it — so those
 * callers lift it with `Modifier.zIndex`.
 *
 * [hairline] is for a bar that is **already a different colour from the page**: it separates
 * itself, and a dark line along a solid accent field reads as a smudge rather than an edge. The
 * shadow stays either way, so two bars that swap for each other cannot flicker between elevations.
 */
@Composable
fun Modifier.topBarSurface(
    color: Color = MaterialTheme.colorScheme.background,
    hairline: Boolean = true,
): Modifier {
    val hairlineColor = LocalJarvisColors.current.borderHairline
    // Warm, not the platform's black — the same pair every other lifted surface in the app names
    // (the dragged app icon's ghost among them), so one elevation reads the same everywhere.
    val shadowColor = MaterialTheme.colorScheme.onBackground

    return this
        .shadow(
            elevation = TOP_BAR_ELEVATION,
            // No clip. The bar has nothing to trim to its own bounds, and the clip layer would
            // cost a saveLayer on every frame of a scroll for it.
            clip = false,
            ambientColor = shadowColor,
            spotColor = shadowColor,
        )
        .background(color)
        .drawBehind {
            if (!hairline) return@drawBehind
            val thickness = 1.dp.toPx()
            drawRect(
                color = hairlineColor,
                topLeft = Offset(0f, size.height - thickness),
                size = Size(size.width, thickness),
            )
        }
}
