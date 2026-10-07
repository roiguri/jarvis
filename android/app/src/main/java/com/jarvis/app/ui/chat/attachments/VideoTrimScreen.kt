package com.jarvis.app.ui.chat.attachments

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.model.ATTACHMENT_MAX_BYTES
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlin.math.abs
import kotlin.math.roundToInt

/** How many frames the strip shows across its width. */
private const val STRIP_FRAMES = 10

/** How close to an end a press still grabs that end rather than the window between it — a
 * finger's width, so either end of a short window can still be caught. */
private val HANDLE_GRAB = 28.dp

/** The drawn tab at each end of the window — a grab is measured from its centre. */
private val HANDLE_TAB = 14.dp

/** Below this height the editor drops its hint line — see [VideoTrimScreen]. */
private val TRIM_COMPACT_BELOW_HEIGHT = 480.dp

/** The cap, in megabytes, as the readout states it. */
private val CAP_MB = ATTACHMENT_MAX_BYTES / (1024 * 1024)

/**
 * The trim editor (design "Jarvis Chat - Video", the Trim video screen): the chosen part playing
 * on a loop, its range, length and estimated size against the cap, and a strip of frames with the
 * window over it — drag an end to shorten, the middle to move. Any frame can start the cut
 * ([dragTrim]); the window cannot grow past what fits ([maxTrimLengthMs]). Done hands back to the
 * ViewModel, which cuts off the main thread and reports the cut's progress here; Cancel during a
 * cut stops it.
 *
 * Drawn over the preview in the same tree, like the photo editor, so it takes every touch itself.
 */
@Composable
internal fun VideoTrimScreen(
    original: PendingAttachment,
    session: TrimSession,
    onRange: (TrimRange) -> Unit,
    onReset: () -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onCancel)
    val colors = LocalJarvisColors.current
    val light = colors.imageViewerCloseStroke
    val range = session.work
    val maxLength = maxTrimLengthMs(session.totalMs, session.totalBytes, ATTACHMENT_MAX_BYTES)
    val estimate = estimateTrimBytes(range, session.totalMs, session.totalBytes)
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(range.startMs) }
    var dragging by remember { mutableStateOf(false) }
    val resetDisabled = range == initialTrim(session.totalMs, session.totalBytes, ATTACHMENT_MAX_BYTES)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.imageViewerScrim)
            .pointerInput(Unit) {}
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // A short screen (a phone on its side) drops the hint and the outer padding, so the video
        // keeps what height there is.
        val compact = maxHeight < TRIM_COMPACT_BELOW_HEIGHT
        Column(modifier = Modifier.fillMaxSize()) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TrimTextButton(label = "Cancel", enabled = true, alpha = 1f, onClick = onCancel)
                Spacer(Modifier.weight(1f))
                // Shown from the start, disabled until there is something to reset, so the bar never shifts.
                TrimTextButton(label = "Reset", enabled = !session.saving && !resetDisabled, alpha = 0.7f, onClick = onReset)
                EditorDoneButton(saving = session.saving, onClick = onDone)
            }
            if (session.saveFailed) {
                Text(
                    text = "Couldn't trim this video. Try Done again.",
                    color = light.copy(alpha = 0.75f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 22.dp),
                )
            }

            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp, vertical = if (compact) 4.dp else 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val aspect = videoAspect(original.width, original.height)
                Box(
                    modifier = Modifier
                        // No fillMaxWidth: it pins the width, and a wide video in a short space (landscape)
                        // would then be stretched to fill it instead of shrinking to fit.
                        .aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f)
                        .clip(RoundedCornerShape(6.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    VideoFrameImage(uri = original.uri, atMs = range.startMs, modifier = Modifier.fillMaxSize())
                    VideoSurface(
                        uri = original.uri,
                        playing = playing && !dragging,
                        modifier = Modifier.fillMaxSize(),
                        rangeMs = range.startMs..range.endMs,
                        loop = true,
                        onPosition = { position = it },
                        onError = { playing = false },
                        onInterrupted = { playing = false },
                    )
                    PlayPauseButton(playing = playing, onClick = { playing = !playing })
                }
            }

            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = formatClock(range.startMs) + " – " + formatClock(range.endMs),
                        color = light,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        text = formatClock(range.lengthMs) + " of " + formatClock(session.totalMs),
                        color = light.copy(alpha = 0.6f),
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "≈ " + formatMegabytes(estimate),
                        // Warning hue once the estimate is inside the safety margin: still allowed,
                        // but the part with the least room to spare.
                        color = if (estimate > ATTACHMENT_MAX_BYTES * TRIM_SIZE_MARGIN) colors.warning else light,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(text = "of $CAP_MB MB", color = light.copy(alpha = 0.6f), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                }
            }

            TrimStrip(
                original = original,
                session = session,
                maxLengthMs = maxLength,
                playheadMs = if (playing) position else null,
                onRange = onRange,
                onDragging = { dragging = it },
                // In from the screen's edges, and excluded from the system's back gesture: the
                // handles sit near both edges, and a drag that starts inside the back-swipe zone
                // goes to the system instead of the strip.
                modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp).systemGestureExclusion(),
            )

            // On a short screen the hint goes, unless it is reporting a cut in progress.
            if (!compact || session.saving) Text(
                text = when {
                    session.saving -> "Trimming" + (session.progress?.let { " · ${(it * 100).roundToInt()}%" } ?: "…")
                    else -> "Drag the ends to shorten it, or the middle to move it. Up to ${formatClock(maxLength)} fits under $CAP_MB MB."
                },
                color = light.copy(alpha = 0.6f),
                fontSize = 12.5.sp,
                textAlign = TextAlign.Center,
                // Two lines reserved whichever sentence shows: a hint that changed height mid-drag
                // would resize the video above it.
                minLines = 2,
                maxLines = 2,
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 20.dp),
            )
            if (compact) Spacer(Modifier.height(10.dp))
        }
    }
}

/**
 * The strip of frames with the window over it. One drag gesture over
 * the whole strip decides at its start what it holds — an end within [HANDLE_GRAB] of the press,
 * else the window when the press is inside it — and every move is resolved by [dragTrim] from
 * where the drag began, so rounding never accumulates.
 */
@Composable
private fun TrimStrip(
    original: PendingAttachment,
    session: TrimSession,
    maxLengthMs: Long,
    playheadMs: Long?,
    onRange: (TrimRange) -> Unit,
    onDragging: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val light = colors.imageViewerCloseStroke
    val currentSession by rememberUpdatedState(session)
    val currentOnRange by rememberUpdatedState(onRange)
    val currentOnDragging by rememberUpdatedState(onDragging)
    val total = session.totalMs.coerceAtLeast(1)

    BoxWithConstraints(modifier = modifier) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val grabPx = with(density) { HANDLE_GRAB.toPx() }
        val tabPx = with(density) { HANDLE_TAB.toPx() }
        // Read on every move, not captured when the gesture was set up: the strip can change
        // width (a window resized) under a gesture that outlives the layout it started in.
        val currentWidthPx by rememberUpdatedState(widthPx)
        val currentTotal by rememberUpdatedState(total)
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .semantics { contentDescription = "Trim range, ${formatClock(session.work.startMs)} to ${formatClock(session.work.endMs)}" }
                    .pointerInput(Unit) {
                        // Which part is held is decided where the finger lands, not where the drag
                        // is recognised a few dp later — near the start of the strip that later
                        // point could already read as "inside the window" and move nothing.
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val r = currentSession.work
                            val width = currentWidthPx
                            val tabHalf = tabPx / 2
                            val startTab = r.startMs.toFloat() / currentTotal * width + tabHalf
                            val endTab = r.endMs.toFloat() / currentTotal * width - tabHalf
                            val x = down.position.x
                            val toStart = abs(x - startTab)
                            val toEnd = abs(x - endTab)
                            val held = when {
                                toStart <= grabPx && toStart <= toEnd -> TrimHandle.Start
                                toEnd <= grabPx -> TrimHandle.End
                                x in startTab..endTab -> TrimHandle.Window
                                else -> null
                            } ?: return@awaitEachGesture
                            down.consume()
                            val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                                ?: return@awaitEachGesture
                            currentOnDragging(true)
                            try {
                                var dragPx = slop.position.x - x
                                fun apply() {
                                    val deltaMs = (dragPx / currentWidthPx * currentTotal).toLong()
                                    currentOnRange(dragTrim(r, held, deltaMs, currentTotal, maxLengthMs))
                                }
                                apply()
                                horizontalDrag(slop.id) { change ->
                                    dragPx += change.positionChange().x
                                    change.consume()
                                    apply()
                                }
                            } finally {
                                currentOnDragging(false)
                            }
                        }
                    },
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(vertical = 6.dp).clip(RoundedCornerShape(6.dp)),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    repeat(STRIP_FRAMES) { i ->
                        val at = total * (2 * i + 1) / (2 * STRIP_FRAMES)
                        Box(modifier = Modifier.weight(1f).fillMaxSize().background(colors.imageViewerPhotoChromeFill)) {
                            VideoFrameImage(uri = original.uri, atMs = at, maxEdge = THUMBNAIL_FRAME_EDGE, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
                val shade = colors.imageViewerScrim.copy(alpha = 0.66f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val l = session.work.startMs.toFloat() / total * size.width
                    val r = session.work.endMs.toFloat() / total * size.width
                    val top = 6.dp.toPx()
                    val h = size.height - 2 * top
                    drawRect(shade, Offset(0f, top), Size(l, h))
                    drawRect(shade, Offset(r, top), Size(size.width - r, h))
                    val stroke = 3.dp.toPx()
                    drawRoundRect(light, Offset(l, stroke / 2), Size((r - l).coerceAtLeast(stroke), size.height - stroke), CornerRadius(8.dp.toPx()), style = Stroke(stroke))
                    val tab = HANDLE_TAB.toPx()
                    drawRoundRect(light, Offset(l, 0f), Size(tab, size.height), CornerRadius(6.dp.toPx()))
                    drawRoundRect(light, Offset(r - tab, 0f), Size(tab, size.height), CornerRadius(6.dp.toPx()))
                    val grip = 18.dp.toPx()
                    drawLine(colors.imageViewerScrim, Offset(l + tab / 2, (size.height - grip) / 2), Offset(l + tab / 2, (size.height + grip) / 2), 3.dp.toPx())
                    drawLine(colors.imageViewerScrim, Offset(r - tab / 2, (size.height - grip) / 2), Offset(r - tab / 2, (size.height + grip) / 2), 3.dp.toPx())
                    if (playheadMs != null) {
                        val x = playheadMs.toFloat() / total * size.width
                        drawLine(light, Offset(x, top), Offset(x, size.height - top), 2.dp.toPx())
                    }
                }
            }
        }
    }
}

@Composable
private fun TrimTextButton(label: String, enabled: Boolean, alpha: Float, onClick: () -> Unit) {
    val light = LocalJarvisColors.current.imageViewerCloseStroke
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = light.copy(alpha = if (enabled) alpha else alpha * 0.5f), fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}
