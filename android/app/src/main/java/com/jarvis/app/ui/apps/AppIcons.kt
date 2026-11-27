package com.jarvis.app.ui.apps

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The glyph vocabulary for app content — the things *inside* an app, as opposed to the
 * photographic artwork that stands for an app itself on the home grid.
 *
 * Drawn rather than imported. `material-icons-core` has no glyph for most of these, and
 * mixing what it does have with hand-drawn shapes gives a row of icons at two different
 * stroke weights — which reads as a mistake even when nobody can say why.
 *
 * Every glyph is drawn against a nominal 24-unit square and scaled to the size asked for,
 * so they share a weight and an optical size no matter where they are used.
 */
enum class AppGlyph {
    /** A memory store: stacked layers, the shape of something accumulated. */
    KNOWLEDGE,

    /** Character and voice: a four-point spark. */
    SOUL,

    /** A recurring job that keeps something alive. */
    HEARTBEAT,

    /** The live state of that job: a trace, not an organ. */
    PULSE,

    /** The owner: whose preferences these are. */
    PERSON,

    /** Any other file. */
    FILE,

    /** A directory. */
    FOLDER,
}

private const val VIEWPORT = 24f

/** The stroke weight every glyph shares, in viewport units. */
private const val STROKE = 1.9f

@Composable
fun AppGlyphIcon(
    glyph: AppGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
) {
    Canvas(modifier = modifier.size(size)) {
        val unit = this.size.width / VIEWPORT
        val stroke = Stroke(
            width = STROKE * unit,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        when (glyph) {
            AppGlyph.KNOWLEDGE -> drawKnowledge(tint, unit, stroke)
            AppGlyph.SOUL -> drawSoul(tint, unit, stroke)
            AppGlyph.HEARTBEAT -> drawHeartbeat(tint, unit, stroke)
            AppGlyph.PULSE -> drawPulse(tint, unit, stroke)
            AppGlyph.PERSON -> drawPerson(tint, unit, stroke)
            AppGlyph.FILE -> drawFile(tint, unit, stroke)
            AppGlyph.FOLDER -> drawFolder(tint, unit, stroke)
        }
    }
}

/** Three stacked layers — a store that has been added to over time. */
private fun DrawScope.drawKnowledge(tint: Color, unit: Float, stroke: Stroke) {
    listOf(5f, 11f, 17f).forEach { y ->
        drawRoundRect(
            color = tint,
            topLeft = Offset(4f * unit, y * unit - 1.6f * unit),
            size = Size(16f * unit, 3.2f * unit),
            cornerRadius = CornerRadius(1.4f * unit, 1.4f * unit),
            style = stroke,
        )
    }
}

/** A four-point spark: the same shape the design uses for character. */
private fun DrawScope.drawSoul(tint: Color, unit: Float, stroke: Stroke) {
    val path = Path().apply {
        moveTo(12f * unit, 3f * unit)
        cubicTo(13f * unit, 9f * unit, 15f * unit, 11f * unit, 21f * unit, 12f * unit)
        cubicTo(15f * unit, 13f * unit, 13f * unit, 15f * unit, 12f * unit, 21f * unit)
        cubicTo(11f * unit, 15f * unit, 9f * unit, 13f * unit, 3f * unit, 12f * unit)
        cubicTo(9f * unit, 11f * unit, 11f * unit, 9f * unit, 12f * unit, 3f * unit)
        close()
    }
    drawPath(path, tint, style = stroke)
}

/** A heart, drawn as two arcs meeting at a point. */
private fun DrawScope.drawHeartbeat(tint: Color, unit: Float, stroke: Stroke) {
    val path = Path().apply {
        moveTo(12f * unit, 20f * unit)
        cubicTo(4f * unit, 14.5f * unit, 3f * unit, 10f * unit, 5.5f * unit, 7f * unit)
        cubicTo(8f * unit, 4.2f * unit, 11f * unit, 5.4f * unit, 12f * unit, 8f * unit)
        cubicTo(13f * unit, 5.4f * unit, 16f * unit, 4.2f * unit, 18.5f * unit, 7f * unit)
        cubicTo(21f * unit, 10f * unit, 20f * unit, 14.5f * unit, 12f * unit, 20f * unit)
        close()
    }
    drawPath(path, tint, style = stroke)
}

/** An ECG trace — the heartbeat's *state*, which is a reading rather than an organ. */
private fun DrawScope.drawPulse(tint: Color, unit: Float, stroke: Stroke) {
    val path = Path().apply {
        moveTo(2.5f * unit, 12f * unit)
        lineTo(8f * unit, 12f * unit)
        lineTo(10f * unit, 6.5f * unit)
        lineTo(13.5f * unit, 17.5f * unit)
        lineTo(16f * unit, 12f * unit)
        lineTo(21.5f * unit, 12f * unit)
    }
    drawPath(path, tint, style = stroke)
}

/** A head and shoulders. */
private fun DrawScope.drawPerson(tint: Color, unit: Float, stroke: Stroke) {
    drawCircle(
        color = tint,
        radius = 3.5f * unit,
        center = Offset(12f * unit, 8.5f * unit),
        style = stroke,
    )
    val path = Path().apply {
        moveTo(4.5f * unit, 20f * unit)
        cubicTo(5.5f * unit, 15.5f * unit, 18.5f * unit, 15.5f * unit, 19.5f * unit, 20f * unit)
    }
    drawPath(path, tint, style = stroke)
}

/** A page with its corner turned. */
private fun DrawScope.drawFile(tint: Color, unit: Float, stroke: Stroke) {
    val path = Path().apply {
        moveTo(14f * unit, 3f * unit)
        lineTo(6.5f * unit, 3f * unit)
        lineTo(6.5f * unit, 21f * unit)
        lineTo(17.5f * unit, 21f * unit)
        lineTo(17.5f * unit, 6.5f * unit)
        close()
    }
    drawPath(path, tint, style = stroke)
    // The fold, drawn separately: as part of the outline it reads as a notch cut out of
    // the page rather than a corner folded over it.
    val fold = Path().apply {
        moveTo(14f * unit, 3f * unit)
        lineTo(14f * unit, 6.5f * unit)
        lineTo(17.5f * unit, 6.5f * unit)
    }
    drawPath(fold, tint, style = stroke)
}

/** A folder with its tab. */
private fun DrawScope.drawFolder(tint: Color, unit: Float, stroke: Stroke) {
    val path = Path().apply {
        moveTo(3f * unit, 7f * unit)
        lineTo(9.5f * unit, 7f * unit)
        lineTo(11.5f * unit, 9.5f * unit)
        lineTo(21f * unit, 9.5f * unit)
        lineTo(21f * unit, 19f * unit)
        lineTo(3f * unit, 19f * unit)
        close()
    }
    drawPath(path, tint, style = stroke)
}
