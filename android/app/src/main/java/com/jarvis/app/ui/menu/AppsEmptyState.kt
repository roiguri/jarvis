package com.jarvis.app.ui.menu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The menu's Apps section, empty — which is the only way it can be right now.
 *
 * This is NOT the dead row the "no dead affordances" rule forbids. A Settings row that
 * goes nowhere is a lie; an empty state is an *explanation*. It says what the section is
 * for and why there is nothing in it, which is exactly why the designer drew it — and
 * without it the panel is a header, a void, and a sign-out link, which reads as
 * unfinished rather than as deliberate.
 *
 * It stays empty until an agent declares `exposed_data_apis`.
 */
@Composable
fun AppsEmptyState(modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val accent = MaterialTheme.colorScheme.primary

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "APPS",
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 1.sp,
            color = colors.textTertiary,
            // No horizontal padding: the caller owns the side margin, so every section
            // heading and every row line up on the same edge.
            modifier = Modifier.padding(bottom = 10.dp),
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(colors.emptyStateSurface)
                .dashedBorder(colors.borderGhost, RoundedCornerShape(18.dp))
                .padding(horizontal = 22.dp, vertical = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(accent.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                GridGlyph(tint = accent)
            }

            Text(
                text = "No apps yet",
                fontSize = 16.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 14.dp),
            )
            Text(
                text = "When your agents start publishing data, they'll show up here " +
                    "as apps you can open.",
                fontSize = 14.sp,
                lineHeight = 21.sp,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .widthIn(max = 280.dp),
            )
        }
    }
}

/**
 * The design's four rounded squares. Hand-drawn because `material-icons-core` has no
 * grid/apps glyph.
 */
@Composable
private fun GridGlyph(tint: Color) {
    Canvas(modifier = Modifier.size(25.dp)) {
        val unit = size.width / 24f
        val side = 7f * unit
        val radius = CornerRadius(2f * unit, 2f * unit)
        val stroke = Stroke(width = 1.9f * unit, cap = StrokeCap.Round)
        listOf(3.5f to 3.5f, 13.5f to 3.5f, 3.5f to 13.5f, 13.5f to 13.5f).forEach { (x, y) ->
            drawRoundRect(
                color = tint,
                topLeft = androidx.compose.ui.geometry.Offset(x * unit, y * unit),
                size = Size(side, side),
                cornerRadius = radius,
                style = stroke,
            )
        }
    }
}

/** A dashed hairline. Compose has no `border(style = dashed)`, so it is drawn. */
private fun Modifier.dashedBorder(color: Color, shape: RoundedCornerShape) = drawBehind {
    val radius = shape.topStart.toPx(size, this)
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(radius, radius),
        style = Stroke(
            width = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(
                floatArrayOf(6.dp.toPx(), 5.dp.toPx()),
            ),
        ),
    )
}
