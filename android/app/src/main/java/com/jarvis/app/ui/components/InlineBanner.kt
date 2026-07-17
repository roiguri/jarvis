package com.jarvis.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlin.math.cos
import kotlin.math.sin

enum class BannerTone { Error, Warning }

/**
 * The inline message below the sign-in fields — invalid credentials (Error) and
 * rate-limited / network drop (Warning). A glyph in a filled circle paired with
 * the message, so the status never rides on color alone.
 */
@Composable
fun InlineBanner(
    message: String,
    tone: BannerTone,
    modifier: Modifier = Modifier,
    glyph: String = "!",
    /**
     * Draws the badge mark instead of rendering [glyph] as text. Use for any mark
     * that isn't in Nunito Sans: a missing character falls back to another font
     * whose metrics differ, so it lands off-centre in the circle no matter how the
     * line box is trimmed. Drawn marks have no font metrics to fight.
     */
    icon: (@Composable (tint: Color) -> Unit)? = null,
) {
    val jarvis = LocalJarvisColors.current
    val surface: Color
    val border: Color
    val badge: Color
    val onBadge: Color
    val text: Color
    when (tone) {
        BannerTone.Error -> {
            surface = jarvis.destructiveSurface
            border = jarvis.onDestructiveSurface.copy(alpha = 0.30f)
            badge = jarvis.onDestructiveSurface
            onBadge = jarvis.destructiveSurface
            text = jarvis.onDestructiveSurface
        }
        BannerTone.Warning -> {
            surface = jarvis.warningSurface
            border = jarvis.warningBorder.copy(alpha = 0.55f)
            badge = jarvis.warning
            onBadge = jarvis.warningSurface
            text = jarvis.onWarningSurface
        }
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(surface)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        // Centre the badge against the message block, not its top edge: top-aligned
        // it rides visibly high in the container. Circle and glyph sizes are correct
        // and stay untouched; only the badge's vertical placement moves.
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(badge),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) {
                icon(onBadge)
            } else {
                // The glyph must sit dead centre in the circle. Default font padding
                // and line-height leading push it off; trim both so the glyph's own
                // box is centred, not the font's ascent/descent metrics.
                Text(
                    text = glyph,
                    color = onBadge,
                    style = TextStyle(
                        fontSize = 12.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        textAlign = TextAlign.Center,
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        lineHeightStyle = LineHeightStyle(
                            alignment = LineHeightStyle.Alignment.Center,
                            trim = LineHeightStyle.Trim.Both,
                        ),
                    ),
                )
            }
        }
        Text(text = message, color = text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * The retry mark, drawn rather than typed: an almost-closed circle with an
 * arrowhead. Geometry is centred on the canvas, so it sits dead centre in the
 * badge regardless of what fonts are installed.
 */
@Composable
fun RetryGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(11.dp)) {
        val stroke = 1.7.dp.toPx()
        val radius = (size.minDimension - stroke) / 2f - 0.5f
        val cx = size.width / 2f
        val cy = size.height / 2f

        // Leave a gap at the top-right for the arrowhead to occupy.
        drawArc(
            color = tint,
            startAngle = -35f,
            sweepAngle = 300f,
            useCenter = false,
            topLeft = Offset(cx - radius, cy - radius),
            size = Size(radius * 2, radius * 2),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )

        // Arrowhead at the arc's start, pointing back along the sweep.
        val angle = Math.toRadians(-35.0)
        val tipX = cx + radius * cos(angle).toFloat()
        val tipY = cy + radius * sin(angle).toFloat()
        val head = 2.6.dp.toPx()
        drawPath(
            path = Path().apply {
                moveTo(tipX + head * 0.75f, tipY - head * 0.15f)
                lineTo(tipX - head * 0.55f, tipY - head * 0.85f)
                lineTo(tipX - head * 0.25f, tipY + head * 0.85f)
                close()
            },
            color = tint,
        )
    }
}
