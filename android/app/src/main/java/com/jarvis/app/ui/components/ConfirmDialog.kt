package com.jarvis.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.jarvis.app.ui.theme.LocalJarvisColors

private const val CONFIRM_SCRIM_ALPHA = 0.55f
private const val CONFIRM_ENTER_MILLIS = 240
private val CONFIRM_CARD_SHAPE = RoundedCornerShape(22.dp)
private val CONFIRM_ICON_SHAPE = RoundedCornerShape(12.dp)

/**
 * The confirm before something is thrown away (design "Jarvis Chat - Attachments", the discard
 * confirms): a card anchored to the bottom of the screen with an optional icon tile, a title, a
 * body line, and two pills — [confirmLabel] in the destructive tint and [dismissLabel] as the
 * accent, so the safe choice is the one that reads as the default.
 *
 * Drawn in its own platform [Dialog] window, which is what puts it above every other surface and
 * keeps the screen behind it from taking touches; the window's own dim is switched off and the
 * scrim is drawn here instead, because the card has to sit at the bottom edge, not where the
 * platform centres a dialog.
 *
 * [onDismiss] fires for every way out that isn't the confirm button — the dismiss pill, a tap on
 * the scrim, or system Back — the safe default for a question asked before doing something hard
 * to undo.
 *
 * [icon] draws into the tile in the given tint; a caller with no fitting glyph passes none rather
 * than borrowing one that would misdescribe the action.
 */
@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    icon: (@Composable (tint: Color) -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        val colors = LocalJarvisColors.current
        val reducedMotion = rememberReducedMotion()
        val shown = remember { Animatable(0f) }
        LaunchedEffect(Unit) { shown.animateTo(1f, tween(if (reducedMotion) 0 else CONFIRM_ENTER_MILLIS)) }
        val rise = with(LocalDensity.current) { 14.dp.toPx() }

        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = shown.value }
                    .background(colors.imageViewerScrim.copy(alpha = CONFIRM_SCRIM_ALPHA))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = dismissLabel,
                        onClick = onDismiss,
                    ),
            )
            Column(
                modifier = modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(12.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = shown.value
                        translationY = (1f - shown.value) * rise
                    }
                    .semantics { paneTitle = title }
                    .clip(CONFIRM_CARD_SHAPE)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, colors.borderCard, CONFIRM_CARD_SHAPE)
                    .padding(start = 14.dp, end = 14.dp, top = 18.dp, bottom = 14.dp),
            ) {
                // The text scrolls rather than pushing the pills off the card: at a large font
                // scale, or on a phone on its side, the window is only as tall as the screen.
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 4.dp, end = 4.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (icon != null) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CONFIRM_ICON_SHAPE)
                                .background(colors.destructiveSurface),
                            contentAlignment = Alignment.Center,
                        ) {
                            icon(MaterialTheme.colorScheme.error)
                        }
                    }
                    Column(modifier = Modifier.weight(1f).padding(top = 1.dp)) {
                        Text(
                            text = title,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 17.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = body,
                            color = colors.textSecondary,
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DialogPill(
                        label = confirmLabel,
                        background = colors.destructiveSurface,
                        content = MaterialTheme.colorScheme.error,
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f),
                    )
                    DialogPill(
                        label = dismissLabel,
                        background = MaterialTheme.colorScheme.primary,
                        content = MaterialTheme.colorScheme.onPrimary,
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** One of the card's two pills: the drawn pill is the whole 48 dp target, so the press is too. */
@Composable
private fun DialogPill(
    label: String,
    background: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = content, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2)
    }
}

/**
 * A bin, for a confirm that throws something away. Hand-drawn: `material-icons-core`, the icon
 * set this app limits itself to, has no delete glyph.
 */
@Composable
fun TrashGlyph(tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier = modifier) {
        val unit = size.width / 24f
        val stroke = Stroke(width = 2f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawLine(tint, Offset(4f * unit, 7f * unit), Offset(20f * unit, 7f * unit), stroke.width, StrokeCap.Round)
        val lid = Path().apply {
            moveTo(9.5f * unit, 7f * unit)
            lineTo(9.5f * unit, 4.5f * unit)
            lineTo(14.5f * unit, 4.5f * unit)
            lineTo(14.5f * unit, 7f * unit)
        }
        drawPath(lid, color = tint, style = stroke)
        val can = Path().apply {
            moveTo(6.5f * unit, 7f * unit)
            lineTo(7.5f * unit, 19.5f * unit)
            lineTo(16.5f * unit, 19.5f * unit)
            lineTo(17.5f * unit, 7f * unit)
        }
        drawPath(can, color = tint, style = stroke)
    }
}
