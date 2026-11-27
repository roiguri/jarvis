package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * The stroke weight all three of the attach sheet's glyphs share, scaled off a 24-unit grid —
 * the same convention `AppsEmptyContent`'s `GridGlyph` uses — so Photos/Camera/Files read as one
 * icon family rather than three unrelated drawings.
 */
private const val GLYPH_STROKE_WIDTH_UNITS = 1.8f

/**
 * The `+` sheet's three source glyphs (design "Add sheet"). Hand-drawn: none of "photo",
 * "camera", or "document" is in `material-icons-core`, the curated icon set this app already
 * limits itself to (see `SelectionBar.kt`'s note on `Close`) — pulling in the extended icon
 * pack for three glyphs would be a new dependency for what a dozen lines of `Canvas` draws.
 */
@Composable
internal fun PhotosGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val unit = size.width / 24f
        val stroke = Stroke(width = GLYPH_STROKE_WIDTH_UNITS * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(2.5f * unit, 4f * unit),
            size = Size(19f * unit, 16f * unit),
            cornerRadius = CornerRadius(2.5f * unit, 2.5f * unit),
            style = stroke,
        )
        drawCircle(color = tint, radius = 1.6f * unit, center = Offset(8f * unit, 9f * unit), style = stroke)
        val mountains = Path().apply {
            moveTo(4.5f * unit, 17f * unit)
            lineTo(10f * unit, 11.5f * unit)
            lineTo(13.5f * unit, 14.5f * unit)
            lineTo(17.5f * unit, 10f * unit)
            lineTo(21f * unit, 17f * unit)
        }
        drawPath(mountains, color = tint, style = stroke)
    }
}

@Composable
internal fun CameraGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val unit = size.width / 24f
        val stroke = Stroke(width = GLYPH_STROKE_WIDTH_UNITS * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = tint,
            topLeft = Offset(3f * unit, 7.5f * unit),
            size = Size(18f * unit, 13f * unit),
            cornerRadius = CornerRadius(2.5f * unit, 2.5f * unit),
            style = stroke,
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(9f * unit, 4f * unit),
            size = Size(6f * unit, 3.5f * unit),
            cornerRadius = CornerRadius(1f * unit, 1f * unit),
            style = stroke,
        )
        drawCircle(color = tint, radius = 3.4f * unit, center = Offset(12f * unit, 14f * unit), style = stroke)
    }
}

@Composable
internal fun FilesGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val unit = size.width / 24f
        val stroke = Stroke(width = GLYPH_STROKE_WIDTH_UNITS * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val page = Path().apply {
            moveTo(6f * unit, 3f * unit)
            lineTo(14.5f * unit, 3f * unit)
            lineTo(18.5f * unit, 7f * unit)
            lineTo(18.5f * unit, 21f * unit)
            lineTo(6f * unit, 21f * unit)
            close()
        }
        drawPath(page, color = tint, style = stroke)
        val fold = Path().apply {
            moveTo(14.5f * unit, 3f * unit)
            lineTo(14.5f * unit, 7f * unit)
            lineTo(18.5f * unit, 7f * unit)
        }
        drawPath(fold, color = tint, style = stroke)
        drawLine(
            color = tint,
            start = Offset(9f * unit, 12f * unit),
            end = Offset(15.5f * unit, 12f * unit),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(9f * unit, 16f * unit),
            end = Offset(15.5f * unit, 16f * unit),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
    }
}
