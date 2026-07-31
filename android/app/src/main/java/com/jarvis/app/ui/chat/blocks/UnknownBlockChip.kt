package com.jarvis.app.ui.chat.blocks

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

private const val CHIP_LABEL = "Can't show this yet"

private val CHIP_SHAPE = RoundedCornerShape(12.dp)
private val CHIP_ICON_SIZE = 15.dp
private val CHIP_PADDING_HORIZONTAL = 14.dp
private val CHIP_PADDING_VERTICAL = 11.dp
private val CHIP_ROW_GAP = 8.dp
private val DASH_ON = 6.dp
private val DASH_OFF = 5.dp

/**
 * The quiet chip a block with no renderer degrades to (architecture §5) — the block's own
 * `summary` is not drawn here; the caller places that above, as the message's own plain-text
 * element, before this chip (see [com.jarvis.app.ui.chat.MessageRow]'s own doc). Deliberately
 * styled like the dashed "nothing here yet" placeholder
 * ([com.jarvis.app.ui.menu.AppsEmptyState]) rather than any of this app's ordinary surfaces, so
 * it reads as a gap in this build rather than a feature.
 *
 * **One line, not a label plus a second line explaining it** — a second line was built and cut
 * on glass for restating what the label already says, with nothing left to add: no version of
 * `UnknownBlock` reaching a phone today is version skew (the hub rejects an unrecognised `kind`
 * at the door, so every `kind` a phone ever sees is one the hub already knows), and a line that
 * cannot offer an update has nothing to say beyond "can't show this."
 *
 * **The fill matches [ConfirmationBlockCard]'s own `MaterialTheme.colorScheme.surface`** — an
 * unrenderable block sits in the thread on the same surface as the block it stands in for,
 * rather than a surface of its own. What still marks it as a gap rather than a real card is the
 * dashed border, on `borderGhost` from [com.jarvis.app.ui.theme.LocalJarvisColors] — the same
 * near-miss token [com.jarvis.app.ui.menu.AppsEmptyState] already uses for its own dashed
 * placeholder — together with the muted label. The label text (`#6E655A`) reuses `textSecondary`
 * (`#8A8072`) — the same substitution [ConfirmationBlockCard] already makes for the same mock hex.
 */
@Composable
fun UnknownBlockChip(modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current

    Row(
        modifier = modifier
            .clip(CHIP_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .dashedChipBorder(colors.borderGhost, CHIP_SHAPE),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CHIP_ROW_GAP),
    ) {
        UnknownBlockGlyph(tint = colors.textSecondary)
        Text(text = CHIP_LABEL, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colors.textSecondary)
    }
}

/** Compose has no `border(style = dashed)` — the same gap [com.jarvis.app.ui.menu.AppsEmptyState]'s
 * own identical extension already works around, duplicated here rather than shared across two
 * unrelated packages for one four-line primitive. */
private fun Modifier.dashedChipBorder(color: Color, shape: RoundedCornerShape): Modifier =
    this
        .drawBehind {
            val radius = shape.topStart.toPx(size, this)
            drawRoundRect(
                color = color,
                cornerRadius = CornerRadius(radius, radius),
                style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH_ON.toPx(), DASH_OFF.toPx()))),
            )
        }
        .padding(horizontal = CHIP_PADDING_HORIZONTAL, vertical = CHIP_PADDING_VERTICAL)

/**
 * The chip's own glyph — a rounded square with a horizontal dash through its centre, the design's
 * exact geometry (`viewBox 0 0 24 24`: a rounded rect at `3.5,3.5` sized `17x17` with `rx=4`, plus
 * a line from `9,12` to `15,12`), the same drawn-not-font-glyph approach every other block glyph
 * in this package already uses.
 */
@Composable
private fun UnknownBlockGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(CHIP_ICON_SIZE)) {
        val scale = size.width / 24f
        val stroke = 2.2.dp.toPx()
        drawRoundRect(
            color = tint,
            topLeft = Offset(3.5f * scale, 3.5f * scale),
            size = Size(17f * scale, 17f * scale),
            cornerRadius = CornerRadius(4f * scale, 4f * scale),
            style = Stroke(width = stroke),
        )
        drawLine(
            tint,
            Offset(9f * scale, 12f * scale),
            Offset(15f * scale, 12f * scale),
            stroke,
            cap = StrokeCap.Round,
        )
    }
}
