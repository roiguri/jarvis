package com.jarvis.app.ui.chat.blocks

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The two kinds of *pre-resolution* action failure — a tap that never became a decision, either
 * because it never left the device ([OFFLINE]) or because it left and came back wrong ([FAILED]).
 * Not confirmation-specific: any block kind's own tap can produce either (design: "Confirmation
 * lifecycle" H6/H7), which is why this lives beside [ConfirmationBlockCard] rather than inside it.
 */
enum class ActionErrorKind { OFFLINE, FAILED }

/**
 * The message-only strip a refused or failed action tap draws — always **below** the block's own
 * card, never inside it, so it "knows nothing" about what produced it and attaches unchanged to
 * any future block kind's own tap. [kind] picks the glyph; [message] is the caller's own words —
 * this file never hardcodes confirmation-specific copy.
 *
 * Both colours are exact theme tokens, not near-misses: the design's `#B0563F` (icon) and
 * `#8E4433` (text) are already `MaterialTheme.colorScheme.error` (`Destructive`) and
 * `LocalJarvisColors.onDestructiveSurface` respectively — both already used elsewhere in this
 * package for the same pairing.
 *
 * **Carries no retry action, on purpose, and this is a reversal worth recording rather than
 * silently re-deriving.** The design mocks a retry control on the failed-send strip ("H7"). It
 * does not survive contact with the live buttons that already sit above it: both [FAILED] and
 * `OfflineRefused` leave the block's own Confirm/Cancel pills tappable (architecture §4 — nothing
 * was ever accepted, so re-tapping them is correct), and a retry replaying a saved `action_id`
 * beside buttons that can pick a *different* one is two affordances that can disagree about which
 * decision is being made. Device-found: tapping Cancel while an errant retry control's own
 * touch region overlapped the pill row sent the stale Confirm instead. The strip stays message-only
 * for both kinds — the live buttons are the only retry this block ever needs.
 */
@Composable
fun ActionErrorStrip(kind: ActionErrorKind, message: String, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val tint = MaterialTheme.colorScheme.error
    val textColor = colors.onDestructiveSurface

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (kind) {
            ActionErrorKind.OFFLINE -> OfflineGlyph(tint = tint)
            ActionErrorKind.FAILED -> WarningGlyph(tint = tint)
        }
        Text(
            text = message,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
            modifier = Modifier.weight(1f),
        )
    }
}

/** The design's own size for both glyphs below — `Jarvis Chat - Content Types.dc.html`,
 * "Confirmation lifecycle" H6/H7. */
private val STRIP_ICON_SIZE = 15.dp

/**
 * [ActionErrorKind.OFFLINE]'s own glyph — the design's exact geometry, not a redrawn
 * approximation (device-found: the previous drawing read badly off-centre). `viewBox 0 0 24 24`:
 * two wifi arcs (`M3 8.5c5-4 13-4 18 0`, `M6.5 13c3.2-2.6 8-2.6 11 0`), a filled dot
 * (`cx=12 cy=18.5 r=1.2`), and a diagonal strike (`4,20` to `20,4`). [scale] maps that 24×24
 * space onto whatever this canvas measures. A drawn mark, not a font glyph: no character in
 * Nunito Sans draws this.
 */
@Composable
private fun OfflineGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(STRIP_ICON_SIZE)) {
        val scale = size.width / 24f
        val stroke = 2.4.dp.toPx()
        fun at(x: Float, y: Float) = Offset(x * scale, y * scale)

        val outerArc = Path().apply {
            moveTo(3f * scale, 8.5f * scale)
            cubicTo(8f * scale, 4.5f * scale, 16f * scale, 4.5f * scale, 21f * scale, 8.5f * scale)
        }
        drawPath(outerArc, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round))

        val innerArc = Path().apply {
            moveTo(6.5f * scale, 13f * scale)
            cubicTo(9.7f * scale, 10.4f * scale, 14.5f * scale, 10.4f * scale, 17.5f * scale, 13f * scale)
        }
        drawPath(innerArc, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round))

        drawCircle(color = tint, radius = 1.2f * scale, center = at(12f, 18.5f))
        drawLine(tint, at(4f, 20f), at(20f, 4f), stroke, cap = StrokeCap.Round)
    }
}

/**
 * [ActionErrorKind.FAILED]'s own glyph — the design's exact geometry, same reasoning as
 * [OfflineGlyph]. `viewBox 0 0 24 24`: a hollow ring (`cx=12 cy=12 r=9`), a stem
 * (`x1=12 y1=7.5` to `x2=12 y2=13`), and a filled dot (`cx=12 cy=16.6 r=1.1`) — the stem and dot
 * are what were off-centre before: the stem's own midpoint (`(7.5+13)/2 = 10.25`) plus the dot
 * sitting lower still (`16.6`) put the group's visual weight at ≈12.05, dead centre of a circle
 * centred at 12 — a relationship that only holds if both numbers are carried over exactly.
 */
@Composable
private fun WarningGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(STRIP_ICON_SIZE)) {
        val scale = size.width / 24f
        val stroke = 2.2.dp.toPx()
        fun at(x: Float, y: Float) = Offset(x * scale, y * scale)

        drawCircle(color = tint, radius = 9f * scale, center = at(12f, 12f), style = Stroke(width = stroke))
        drawLine(tint, at(12f, 7.5f), at(12f, 13f), stroke, cap = StrokeCap.Round)
        drawCircle(color = tint, radius = 1.1f * scale, center = at(12f, 16.6f))
    }
}
