package com.jarvis.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.DebugAmber
import com.jarvis.app.ui.theme.Ink

/** The corner square the band is clipped to. */
private val RIBBON_BOX = 72.dp

/**
 * How far the band's centre line sits from the corner, along the diagonal. Far enough in that a
 * phone's rounded display corner does not clip the label, near enough that the band stays inside
 * the status-bar strip and the top bar's edge rather than over content.
 */
private val RIBBON_INSET = 34.dp

private val RIBBON_THICKNESS = 16.dp

/**
 * A diagonal "DEBUG" sash across the top-end corner, painted over everything this modifier's node
 * draws.
 *
 * A draw modifier on purpose, not a composable in the tree: it takes no space in any layout and has
 * no pointer input, so a debug build lays out exactly as release does and a tap on what it covers
 * still lands. That is the point of it over a bar or a pill — debug must stay a faithful preview of
 * release. The caller applies it to the root surface and gates it on `BuildConfig.DEBUG`.
 */
@Composable
fun Modifier.debugRibbon(): Modifier {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = Ink, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    return drawWithContent {
        drawContent()
        val rtl = layoutDirection == LayoutDirection.Rtl
        val box = RIBBON_BOX.toPx()
        val inset = RIBBON_INSET.toPx()
        val thickness = RIBBON_THICKNESS.toPx()
        val corner = if (rtl) Offset.Zero else Offset(size.width, 0f)
        // Long enough to cross the whole corner square at any inset; the clip trims it.
        val length = box * 3
        val label = measurer.measure("DEBUG", style)
        clipRect(
            left = if (rtl) 0f else size.width - box,
            top = 0f,
            right = if (rtl) box else size.width,
            bottom = box,
        ) {
            translate(corner.x, corner.y) {
                // Rotating about the corner turns the local y-axis into the inward diagonal, so the
                // band is just a horizontal strip [inset] down that axis.
                rotate(if (rtl) -45f else 45f, pivot = Offset.Zero) {
                    drawRect(
                        color = DebugAmber,
                        topLeft = Offset(-length / 2, inset - thickness / 2),
                        size = Size(length, thickness),
                    )
                    drawText(
                        textLayoutResult = label,
                        topLeft = Offset(-label.size.width / 2f, inset - label.size.height / 2f),
                    )
                }
            }
        }
    }
}
