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
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlin.math.atan2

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
 * The retry mark, drawn rather than typed: an almost-closed ring with an open (stroked, not
 * filled) chevron for its arrowhead. Geometry is the design system's own — `Jarvis Chat - Content
 * Types.dc.html`, "Confirmation lifecycle" H7's retry control, `viewBox 0 0 24 24`:
 * `M20 12a8 8 0 1 1-2.4-5.7` for the ring, `polyline points="20,4 20,7 17,7"` for the arrowhead —
 * carried over verbatim rather than re-approximated, and reviewed on-glass against the previous
 * hand-drawn version. The scale factor inside maps that 24×24 space onto this `Canvas`'s own
 * fixed 13dp, so the same geometry is what every caller draws — none of them override the size.
 *
 * The confirmation strip's own failure state prompted this redraw, but does not call this
 * function — that strip draws its own `OfflineGlyph`/`WarningGlyph` (`ActionErrorStrip.kt`) and
 * never carried a retry action to begin with. The four **actual** callers, all sharing this one
 * geometry: `SignInScreen.kt`'s sign-in error banner, `ChatScreen.kt`'s hub-reachability banner
 * (both through `InlineBanner`'s own `icon` slot), `ChatComponents.kt`'s message-send retry badge
 * (26dp circle), and `AttachmentRetryOverlay.kt`'s attachment retry overlay — checked, none crowds
 * the mark at 13dp. Whoever touches this next changes all four, not just the one they're looking at.
 */
@Composable
fun RetryGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(13.dp)) {
        val scale = size.width / 24f
        val stroke = 2.6.dp.toPx()
        val center = Offset(12f * scale, 12f * scale)
        val radius = 8f * scale

        // The arc's own endpoint, relative to its start (20,12): SVG's `a8 8 0 1 1-2.4-5.7`.
        // large-arc-flag=1 and sweep-flag=1 both hold, which is exactly a clockwise sweep from
        // this canvas's own angle 0 (3 o'clock, matching the arc's start point) out past 180°
        // to wherever that endpoint actually falls — computed, not hand-rounded, so the gap the
        // arrowhead sits in is exactly where the path says it is.
        val endAngleDeg = Math.toDegrees(atan2(-5.7, 5.6)).toFloat()
        val sweep = if (endAngleDeg <= 0f) 360f + endAngleDeg else endAngleDeg
        drawArc(
            color = tint,
            startAngle = 0f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = center - Offset(radius, radius),
            size = Size(radius * 2, radius * 2),
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        val arrow = Path().apply {
            moveTo(20f * scale, 4f * scale)
            lineTo(20f * scale, 7f * scale)
            lineTo(17f * scale, 7f * scale)
        }
        drawPath(arrow, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
