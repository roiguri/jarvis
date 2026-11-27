package com.jarvis.app.ui.chat.attachments

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.ui.components.ConfirmDialog
import com.jarvis.app.ui.components.TrashGlyph
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.theme.LocalJarvisColors

private const val ROTATE_ANIMATION_MILLIS = 250

/** Fixed, so switching between a tool's controls never moves the photo above them. */
private val EDITOR_CONTROLS_HEIGHT = 112.dp

/** A screen shorter than this (a phone on its side) gets the compact chrome below, so the bars do
 * not leave the photo a sliver. */
private val EDITOR_COMPACT_BELOW_HEIGHT = 480.dp
private val EDITOR_CONTROLS_HEIGHT_COMPACT = 56.dp

/** Beside the photo: the tool rail on one side and the current tool's controls on the other. The
 * panel is as wide as three 48 dp pens, the widest thing it has to stack. */
private val EDITOR_RAIL_WIDTH = 72.dp
private val EDITOR_SIDE_PANEL_WIDTH = 176.dp

/** How a tool's controls are laid out: two rows under the photo, one row under it on a short
 * screen, or stacked in the panel beside it. */
private enum class ControlsArrangement { Rows, SingleRow, Stacked }

/**
 * The image editor over the send preview (design "Jarvis Chat - Attachments", the Image editor
 * screen): Cancel and Done, the photo on the scrim, and the tool row. It edits [original] — never
 * a previous edit's output — by drawing [session]'s spec over it; nothing here touches bytes.
 * Done hands back to the ViewModel, which renders off the main thread.
 *
 * Only tools that work are in the row (§7b).
 */
@Composable
internal fun ImageEditorScreen(
    original: PendingAttachment,
    session: PhotoEditSession,
    imageLoader: ImageLoader,
    onSelectTool: (EditorTool) -> Unit,
    onRotate: (clockwise: Boolean) -> Unit,
    onCrop: (CropRect) -> Unit,
    onCropAspect: (aspect: CropAspect, frameAspect: Float) -> Unit,
    onResetCrop: () -> Unit,
    onStroke: (PenStroke) -> Unit,
    onUndoStroke: () -> Unit,
    onRedoStroke: () -> Unit,
    onPenColor: (Int) -> Unit,
    onPenSize: (PenSize) -> Unit,
    onRevert: () -> Unit,
    onCancel: () -> Unit,
    onKeepEditing: () -> Unit,
    onDiscardEdits: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onCancel)
    val colors = LocalJarvisColors.current
    val light = colors.imageViewerCloseStroke
    val painter = rememberAsyncImagePainter(model = original.uri, imageLoader = imageLoader)
    val painterState by painter.state.collectAsState()
    val intrinsic = (painterState as? AsyncImagePainter.State.Success)?.painter?.intrinsicSize
        ?.takeIf { it.width > 0f && it.height > 0f }
    // The turned photo's pixel aspect — what Original means, and what a locked corner keeps.
    // Unknown until the photo has loaded, and the aspect chips wait for it.
    val frameAspect = intrinsic?.let {
        if (session.work.quarterTurns % 2 == 1) it.height / it.width else it.width / it.height
    }

    // Drawn over the preview in the same tree, not in a window of its own: without a pointer
    // handler of its own, a tap on any empty part of this screen would fall through to the
    // preview's send button, strip or caption underneath.
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.imageViewerScrim)
            .pointerInput(Unit) {}
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // Wider than tall — a phone on its side — the tools move beside the photo, so it keeps
        // the height. A tall but short window (split screen) keeps the column with compact chrome.
        val side = maxWidth > maxHeight
        val compact = !side && maxHeight < EDITOR_COMPACT_BELOW_HEIGHT
        val controls: @Composable (ControlsArrangement) -> Unit = { arrangement ->
            ToolControls(
                session = session,
                frameAspect = frameAspect,
                arrangement = arrangement,
                onRotate = onRotate,
                onCropAspect = onCropAspect,
                onResetCrop = onResetCrop,
                onPenColor = onPenColor,
                onPenSize = onPenSize,
                onUndo = onUndoStroke,
                onRedo = onRedoStroke,
            )
        }
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EditorTextButton(label = "Cancel", color = light, enabled = !session.saving, onClick = onCancel)
                Spacer(Modifier.weight(1f))
                // Only when there is something to undo: a Revert that would change nothing is a
                // control that cannot act (§7b).
                if (!session.work.isIdentity) {
                    EditorTextButton(
                        label = "Revert",
                        color = light.copy(alpha = 0.7f),
                        enabled = !session.saving,
                        onClick = onRevert,
                    )
                }
                EditorDoneButton(saving = session.saving, onClick = onDone)
            }
            if (session.saveFailed) {
                Text(
                    text = "Couldn't save this edit. Try Done again.",
                    color = light.copy(alpha = 0.75f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 22.dp),
                )
            }

            if (side) {
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .width(EDITOR_RAIL_WIDTH)
                            .fillMaxHeight()
                            .padding(start = 8.dp, top = 4.dp, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                    ) {
                        ToolTabs(session = session, onSelectTool = onSelectTool) { Modifier.fillMaxWidth() }
                    }
                    // The handles' room: see the portrait stage below.
                    EditorStage(
                        painter = painter,
                        intrinsic = intrinsic,
                        session = session,
                        onCrop = onCrop,
                        onStroke = onStroke,
                        edgeRoom = 24.dp,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    BoxWithConstraints(
                        modifier = Modifier
                            .width(EDITOR_SIDE_PANEL_WIDTH)
                            .fillMaxHeight()
                            .padding(end = 8.dp, top = 4.dp, bottom = 8.dp),
                    ) {
                        // Scrolls if a short window cannot hold the stack, and is centred when it
                        // can: a scroll measures its content with no height limit, so the content
                        // is given the panel's own height as a floor to centre within.
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .heightIn(min = maxHeight),
                            contentAlignment = Alignment.Center,
                        ) {
                            controls(ControlsArrangement.Stacked)
                        }
                    }
                }
            } else {
                // At least 24 dp even when compact: the crop handles' targets reach that far past
                // the photo's edge, and must stay on screen to be grabbed.
                EditorStage(
                    painter = painter,
                    intrinsic = intrinsic,
                    session = session,
                    onCrop = onCrop,
                    onStroke = onStroke,
                    edgeRoom = if (compact) 24.dp else 28.dp,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )

                Box(
                    modifier = Modifier.fillMaxWidth().height(if (compact) EDITOR_CONTROLS_HEIGHT_COMPACT else EDITOR_CONTROLS_HEIGHT),
                    contentAlignment = Alignment.Center,
                ) {
                    controls(if (compact) ControlsArrangement.SingleRow else ControlsArrangement.Rows)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = if (compact) 4.dp else 14.dp),
                ) {
                    ToolTabs(session = session, onSelectTool = onSelectTool) { Modifier.weight(1f) }
                }
            }
        }
    }

    if (session.discardPending) {
        ConfirmDialog(
            title = "Discard edits?",
            body = editDiscardBody(base = session.base, work = session.work),
            confirmLabel = "Discard",
            dismissLabel = "Keep editing",
            onConfirm = onDiscardEdits,
            onDismiss = onKeepEditing,
            icon = { tint -> TrashGlyph(tint) },
        )
    }
}

/**
 * The photo, upright as the spec turns it, fitted into the stage, with the crop frame over it.
 * The turn is animated from the last drawn angle by the shorter way round, so turning left from 0
 * goes to -90 rather than spinning three quarters to 270. The frame is drawn only once the turn
 * has settled: it belongs to the turned photo, and drawn mid-turn it would sit on neither shape.
 */
@Composable
private fun EditorStage(
    painter: Painter,
    intrinsic: Size?,
    session: PhotoEditSession,
    onCrop: (CropRect) -> Unit,
    onStroke: (PenStroke) -> Unit,
    edgeRoom: Dp,
    modifier: Modifier = Modifier,
) {
    val quarterTurns = session.work.quarterTurns
    val reducedMotion = rememberReducedMotion()
    var drawnTurns by remember { mutableIntStateOf(quarterTurns) }
    LaunchedEffect(quarterTurns) {
        val step = Math.floorMod(quarterTurns - Math.floorMod(drawnTurns, 4), 4)
        drawnTurns += when (step) {
            1 -> 1
            3 -> -1
            2 -> 2
            else -> 0
        }
    }
    val degrees = animateFloatAsState(
        targetValue = drawnTurns * 90f,
        animationSpec = tween(if (reducedMotion) 0 else ROTATE_ANIMATION_MILLIS),
        label = "editorRotation",
    )
    // Settled means the drawn turn has caught up with the spec AND the animation has landed on
    // it. The first half matters for the one frame after a turn, before the effect above has
    // moved the target: the spec is already turned while the photo is not. Derived, so the stage
    // recomposes when this flips, not on every frame of the turn.
    val settled by remember(quarterTurns) {
        derivedStateOf { Math.floorMod(drawnTurns, 4) == quarterTurns && degrees.value == drawnTurns * 90f }
    }

    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        if (intrinsic == null) return@BoxWithConstraints
        val density = LocalDensity.current
        // The photo fits inside [edgeRoom] of the stage's edges, but the room stays inside this
        // box: the crop overlay reaches into it, and a child past its parent's bounds is not
        // reliably hit-tested — so padding outside the box would leave the handles' outer halves dead.
        val boxW = with(density) { (maxWidth - edgeRoom * 2).coerceAtLeast(1.dp).toPx() }
        val boxH = with(density) { (maxHeight - edgeRoom * 2).coerceAtLeast(1.dp).toPx() }
        val odd = quarterTurns % 2 == 1
        val shownW = if (odd) intrinsic.height else intrinsic.width
        val shownH = if (odd) intrinsic.width else intrinsic.height
        val fit = minOf(boxW / shownW, boxH / shownH)
        // The upright photo and its strokes turn together as one layer.
        Box(
            modifier = Modifier
                .requiredSize(
                    width = with(density) { (intrinsic.width * fit).toDp() },
                    height = with(density) { (intrinsic.height * fit).toDp() },
                )
                .graphicsLayer { rotationZ = degrees.value },
        ) {
            Image(
                painter = painter,
                contentDescription = "Photo being edited",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
            ImageDrawLayer(
                strokes = session.work.strokes,
                active = session.tool == EditorTool.Draw && !session.saving,
                penColor = session.penColor,
                penSize = session.penSize,
                onStroke = onStroke,
            )
        }
        if (settled) {
            ImageCropOverlay(
                crop = session.work.crop,
                interactive = session.tool == EditorTool.Crop && !session.saving,
                aspect = session.aspect,
                frameAspect = shownW / shownH,
                onCrop = onCrop,
                modifier = Modifier.requiredSize(
                    width = with(density) { (shownW * fit).toDp() } + CROP_OVERLAY_MARGIN * 2,
                    height = with(density) { (shownH * fit).toDp() } + CROP_OVERLAY_MARGIN * 2,
                ),
            )
        }
    }
}

/** Original carries the ratio it keeps — "Original" alone read like "undo the crop". */
private fun CropAspect.label(frameAspect: Float?): String = when (this) {
    CropAspect.Free -> "Free"
    CropAspect.Original -> frameAspect?.let { "Original ${ratioLabel(it)}" } ?: "Original"
    CropAspect.Square -> "Square"
}

private fun CropAspect.description(frameAspect: Float?): String = when (this) {
    CropAspect.Free -> "Free crop"
    CropAspect.Original -> "Keep the photo's own ratio" + (frameAspect?.let { ", ${ratioLabel(it)}" } ?: "")
    CropAspect.Square -> "Square crop"
}

/** An aspect choice: a 36 dp pill inside a 48 dp target, the press drawn on the pill. */
@Composable
private fun AspectChip(label: String, description: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val light = LocalJarvisColors.current.imageViewerCloseStroke
    val scrim = LocalJarvisColors.current.imageViewerScrim
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(36.dp)
                .clip(RoundedCornerShape(18.dp))
                .indication(interactionSource, ripple())
                .background(if (selected) light else Color.Transparent)
                .border(1.dp, if (selected) light else light.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = (if (selected) scrim else light).copy(alpha = if (enabled) 1f else 0.5f),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun EditorTextButton(label: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = color.copy(alpha = if (enabled) 1f else 0.5f), fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Done, as an accent pill inside a 48 dp target. The target is the larger box and the press is
 * drawn on the pill through one shared interaction source — otherwise the ripple paints the
 * target's rectangle around the pill. While the render runs it shows progress and takes no taps:
 * a second Done would start a second render of the same edit.
 */
@Composable
internal fun EditorDoneButton(saving: Boolean, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = !saving,
                role = Role.Button,
                onClickLabel = "Done",
                onClick = onClick,
            )
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .indication(interactionSource, ripple())
                .background(MaterialTheme.colorScheme.primary)
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (saving) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Text(
                    text = "Done",
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }
}

@Composable
private fun RotateButton(clockwise: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalJarvisColors.current
    val light = colors.imageViewerCloseStroke
    val label = if (clockwise) "Rotate right" else "Rotate left"
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(colors.imageViewerPhotoChromeFill)
            .border(1.dp, light, RoundedCornerShape(24.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!clockwise) RotateGlyph(clockwise = false, tint = light, modifier = Modifier.size(20.dp))
        Text(text = label, color = light, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        if (clockwise) RotateGlyph(clockwise = true, tint = light, modifier = Modifier.size(20.dp))
    }
}

/**
 * The Draw tool's controls: the six pens, the three widths, Undo and Redo. Two rows under the
 * photo; one row on a short screen, where there is room across and none down; stacked beside the
 * photo, with the pens in two rows of three. Undo and Redo are dimmed and
 * inert with nothing to act on, rather than hidden, so the row does not shift as strokes come and go.
 */
@Composable
private fun DrawControls(
    session: PhotoEditSession,
    arrangement: ControlsArrangement,
    onPenColor: (Int) -> Unit,
    onPenSize: (PenSize) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    val swatch: @Composable (Int) -> Unit = { index ->
        val color = PEN_COLORS[index]
        PenSwatch(
            color = Color(color),
            label = PEN_NAMES[index],
            selected = session.penColor == color,
            onClick = { onPenColor(color) },
        )
    }
    val swatches: @Composable () -> Unit = {
        if (arrangement == ControlsArrangement.Stacked) {
            // Two rows of three: the panel beside the photo is three pens wide.
            Column(modifier = Modifier.selectableGroup()) {
                PEN_COLORS.indices.chunked(3).forEach { row -> Row { row.forEach { swatch(it) } } }
            }
        } else {
            Row(modifier = Modifier.selectableGroup()) { PEN_COLORS.indices.forEach { swatch(it) } }
        }
    }
    val sizes: @Composable () -> Unit = {
        Row(modifier = Modifier.selectableGroup()) {
            PenSize.entries.forEach { size ->
                PenSizeButton(size = size, color = Color(session.penColor), selected = session.penSize == size, onClick = { onPenSize(size) })
            }
        }
    }
    val history: @Composable () -> Unit = {
        Row {
            HistoryButton(label = "Undo", enabled = session.work.strokes.isNotEmpty() && !session.saving, onClick = onUndo) { tint ->
                UndoGlyph(redo = false, tint = tint, modifier = Modifier.size(20.dp))
            }
            HistoryButton(label = "Redo", enabled = session.redo.isNotEmpty() && !session.saving, onClick = onRedo) { tint ->
                UndoGlyph(redo = true, tint = tint, modifier = Modifier.size(20.dp))
            }
        }
    }
    when (arrangement) {
        ControlsArrangement.SingleRow -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            swatches()
            sizes()
            history()
        }
        ControlsArrangement.Rows -> Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            swatches()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                sizes()
                history()
            }
        }
        ControlsArrangement.Stacked -> Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            swatches()
            sizes()
            history()
        }
    }
}

/** The current tool's controls, laid out for where they sit ([arrangement]). */
@Composable
private fun ToolControls(
    session: PhotoEditSession,
    frameAspect: Float?,
    arrangement: ControlsArrangement,
    onRotate: (clockwise: Boolean) -> Unit,
    onCropAspect: (aspect: CropAspect, frameAspect: Float) -> Unit,
    onResetCrop: () -> Unit,
    onPenColor: (Int) -> Unit,
    onPenSize: (PenSize) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    val light = LocalJarvisColors.current.imageViewerCloseStroke
    val stacked = arrangement == ControlsArrangement.Stacked
    when (session.tool) {
        EditorTool.Rotate -> {
            val buttons: @Composable () -> Unit = {
                RotateButton(clockwise = false, enabled = !session.saving, onClick = { onRotate(false) })
                RotateButton(clockwise = true, enabled = !session.saving, onClick = { onRotate(true) })
            }
            if (stacked) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
            }
        }
        EditorTool.Crop -> {
            val items: @Composable () -> Unit = {
                CropAspect.entries.forEach { aspect ->
                    AspectChip(
                        label = aspect.label(frameAspect),
                        description = aspect.description(frameAspect),
                        selected = session.aspect == aspect,
                        enabled = frameAspect != null && !session.saving,
                        onClick = { frameAspect?.let { onCropAspect(aspect, it) } },
                    )
                }
                // Always shown, so the chips never shift when a crop starts or ends; disabled —
                // visibly, and to taps — while there is nothing to clear.
                EditorTextButton(
                    label = "Reset",
                    color = light.copy(alpha = 0.7f),
                    enabled = !session.saving &&
                        (session.work.crop != CropRect.FULL || session.aspect != CropAspect.Free),
                    onClick = onResetCrop,
                )
            }
            if (stacked) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) { items() }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) { items() }
            }
        }
        EditorTool.Draw -> DrawControls(
            session = session,
            arrangement = arrangement,
            onPenColor = onPenColor,
            onPenSize = onPenSize,
            onUndo = onUndo,
            onRedo = onRedo,
        )
    }
}

/** The three tool tabs, in a row under the photo or a rail beside it; [tabModifier] sizes each. */
@Composable
private fun ToolTabs(
    session: PhotoEditSession,
    onSelectTool: (EditorTool) -> Unit,
    tabModifier: () -> Modifier,
) {
    EditorToolTab(
        label = "Rotate",
        selected = session.tool == EditorTool.Rotate,
        onClick = { onSelectTool(EditorTool.Rotate) },
        modifier = tabModifier(),
    ) { tint ->
        RotateGlyph(clockwise = true, tint = tint, modifier = Modifier.size(22.dp))
    }
    EditorToolTab(
        label = "Crop",
        selected = session.tool == EditorTool.Crop,
        onClick = { onSelectTool(EditorTool.Crop) },
        modifier = tabModifier(),
    ) { tint ->
        CropGlyph(tint = tint, modifier = Modifier.size(22.dp))
    }
    EditorToolTab(
        label = "Draw",
        selected = session.tool == EditorTool.Draw,
        onClick = { onSelectTool(EditorTool.Draw) },
        modifier = tabModifier(),
    ) { tint ->
        PencilGlyph(tint = tint, modifier = Modifier.size(22.dp))
    }
}

private val PEN_NAMES = listOf("Cream", "Ink", "Blue", "Red", "Green", "Ochre")

/** A pen colour: a 28 dp dot in a 48 dp target, ringed when chosen. The ring is drawn on the dot,
 * so the press is moved there too. */
@Composable
private fun PenSwatch(color: Color, label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalJarvisColors.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(48.dp)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics { contentDescription = "$label pen" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(if (selected) 34.dp else 28.dp)
                .clip(CircleShape)
                .indication(interactionSource, ripple())
                .then(if (selected) Modifier.border(2.dp, colors.imageViewerCloseStroke, CircleShape) else Modifier)
                .padding(if (selected) 4.dp else 0.dp)
                .clip(CircleShape)
                .background(color)
                // The ink pen is near the scrim's own colour; a hairline keeps it visible.
                .border(1.dp, colors.imageViewerCloseStroke.copy(alpha = 0.45f), CircleShape),
        )
    }
}

/** A pen width, shown as a dot of that weight in the current colour. */
@Composable
private fun PenSizeButton(size: PenSize, color: Color, selected: Boolean, onClick: () -> Unit) {
    val light = LocalJarvisColors.current.imageViewerCloseStroke
    val dot = when (size) {
        PenSize.Small -> 6.dp
        PenSize.Medium -> 10.dp
        PenSize.Large -> 16.dp
    }
    val label = when (size) {
        PenSize.Small -> "Thin pen"
        PenSize.Medium -> "Medium pen"
        PenSize.Large -> "Thick pen"
    }
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (selected) light.copy(alpha = 0.14f) else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(dot)
                .clip(CircleShape)
                .background(color)
                .border(1.dp, light.copy(alpha = 0.45f), CircleShape),
        )
    }
}

@Composable
private fun HistoryButton(label: String, enabled: Boolean, onClick: () -> Unit, glyph: @Composable (Color) -> Unit) {
    val light = LocalJarvisColors.current.imageViewerCloseStroke
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        glyph(light.copy(alpha = if (enabled) 1f else 0.35f))
    }
}

/** A curved arrow back (Undo) or forward (Redo), hand-drawn for the rotate glyph's reason. */
@Composable
private fun UndoGlyph(redo: Boolean, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val unit = size.width / 24f
        val stroke = Stroke(width = 2f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(scaleX = if (redo) -1f else 1f, scaleY = 1f) {
            val head = Path().apply {
                moveTo(9f * unit, 14f * unit)
                lineTo(4f * unit, 9f * unit)
                lineTo(9f * unit, 4f * unit)
            }
            drawPath(head, color = tint, style = stroke)
            val tail = Path().apply {
                moveTo(4f * unit, 9f * unit)
                lineTo(15f * unit, 9f * unit)
                cubicTo(20f * unit, 9f * unit, 20f * unit, 19f * unit, 15f * unit, 19f * unit)
                lineTo(12f * unit, 19f * unit)
            }
            drawPath(tail, color = tint, style = stroke)
        }
    }
}

/** One tool in the bottom row: its glyph over its label, the selected one on a light wash. The
 * wash is the whole target, so the press is drawn on it. */
@Composable
private fun EditorToolTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glyph: @Composable (tint: Color) -> Unit,
) {
    val light = LocalJarvisColors.current.imageViewerCloseStroke
    val tint = if (selected) light else light.copy(alpha = 0.55f)
    Column(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) light.copy(alpha = 0.12f) else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        glyph(tint)
        Text(text = label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** Crop marks: two interlocking right angles, hand-drawn for the rotate glyph's reason. */
@Composable
private fun CropGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val unit = size.width / 24f
        val stroke = Stroke(width = 1.9f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val a = Path().apply {
            moveTo(6f * unit, 2f * unit)
            lineTo(6f * unit, 18f * unit)
            lineTo(22f * unit, 18f * unit)
        }
        val b = Path().apply {
            moveTo(2f * unit, 6f * unit)
            lineTo(18f * unit, 6f * unit)
            lineTo(18f * unit, 22f * unit)
        }
        drawPath(a, color = tint, style = stroke)
        drawPath(b, color = tint, style = stroke)
    }
}

/**
 * A circular arrow, hand-drawn for the reason the attach sheet's glyphs are: no rotate icon is in
 * `material-icons-core`. Drawn clockwise and mirrored for the other direction, so the two can
 * never disagree about their shape.
 */
@Composable
private fun RotateGlyph(clockwise: Boolean, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val unit = size.width / 24f
        val stroke = Stroke(width = 1.9f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(scaleX = if (clockwise) 1f else -1f, scaleY = 1f) {
            drawArc(
                color = tint,
                startAngle = -40f,
                sweepAngle = -280f,
                useCenter = false,
                topLeft = Offset(4f * unit, 4f * unit),
                size = Size(16f * unit, 16f * unit),
                style = stroke,
            )
            val head = Path().apply {
                moveTo(20f * unit, 4f * unit)
                lineTo(20f * unit, 9f * unit)
                lineTo(15f * unit, 9f * unit)
            }
            drawPath(head, color = tint, style = stroke)
        }
    }
}

/** The preview's pencil, which opens this editor. */
@Composable
internal fun EditPhotoButton(onClick: () -> Unit, modifier: Modifier = Modifier, onClickLabel: String = "Edit photo") {
    val colors = LocalJarvisColors.current
    // The preview's back button's own shape: `minimumInteractiveComponentSize` gives the 42 dp
    // circle its 48 dp target, and the clip before `clickable` keeps the press on the circle.
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(42.dp)
            .clip(CircleShape)
            .background(colors.imageViewerPhotoChromeFill)
            .border(1.dp, colors.imageViewerCloseStroke, CircleShape)
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        PencilGlyph(tint = colors.imageViewerCloseStroke, modifier = Modifier.size(18.dp))
    }
}

/** A pencil, hand-drawn to match the mock's outline glyph rather than `Icons.Filled.Edit`'s solid one. */
@Composable
internal fun PencilGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val unit = size.width / 24f
        val stroke = Stroke(width = 2f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val body = Path().apply {
            moveTo(4f * unit, 20f * unit)
            lineTo(8f * unit, 20f * unit)
            lineTo(19f * unit, 9f * unit)
            lineTo(15f * unit, 5f * unit)
            lineTo(4f * unit, 16f * unit)
            close()
        }
        drawPath(body, color = tint, style = stroke)
        drawLine(tint, Offset(13.5f * unit, 6.5f * unit), Offset(17.5f * unit, 10.5f * unit), stroke.width, StrokeCap.Round)
    }
}
