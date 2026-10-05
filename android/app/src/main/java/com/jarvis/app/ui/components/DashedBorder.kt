package com.jarvis.app.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A dashed hairline, since `Modifier.border` draws only solid strokes. Inset by half the
 * stroke width so the dash sits fully inside the bounds instead of being clipped.
 *
 * It draws behind the content and does not clip to its corners, so a caller that also fills
 * a background clips to the same radius first.
 */
fun Modifier.dashedBorder(
    color: Color,
    width: Dp,
    radius: Dp,
    dashLength: Dp = 3.dp,
    dashGap: Dp = 2.dp,
): Modifier = drawBehind {
    val strokeWidthPx = width.toPx()
    val inset = strokeWidthPx / 2f
    val r = radius.toPx()
    drawRoundRect(
        color = color,
        topLeft = Offset(inset, inset),
        size = Size(size.width - strokeWidthPx, size.height - strokeWidthPx),
        cornerRadius = CornerRadius(r, r),
        style = Stroke(
            width = strokeWidthPx,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashLength.toPx(), dashGap.toPx())),
        ),
    )
}
