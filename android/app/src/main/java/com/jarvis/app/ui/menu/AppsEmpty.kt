package com.jarvis.app.ui.menu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * What the drawer says when the agent is offering no app this build can open.
 *
 * This is NOT the dead row the "no dead affordances" rule forbids. A Settings row that goes
 * nowhere is a lie; an empty state is an *explanation*. It says what the drawer is for and why
 * there is nothing in it, which is exactly why the designer drew it — and without it the drawer
 * is a header, a void, and a sign-out row, which reads as unfinished rather than as deliberate.
 *
 * It is preferred over a list of switched-off rows for the same reason: with nothing available,
 * a panel of things you cannot press reads as broken, and this reads as idle.
 *
 * **No fixed maximum width.** It used to be capped at 280dp inside a full-screen panel that was
 * much wider than the text wanted to be. The drawer is narrower than that cap and sizes itself to
 * its content, so a cap here would be the thing deciding how wide the drawer is — the app names
 * are supposed to decide that.
 */
@Composable
fun AppsEmptyContent(modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val colors = LocalJarvisColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 26.dp),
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
            modifier = Modifier.padding(top = 6.dp),
        )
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
                topLeft = Offset(x * unit, y * unit),
                size = Size(side, side),
                cornerRadius = radius,
                style = stroke,
            )
        }
    }
}
