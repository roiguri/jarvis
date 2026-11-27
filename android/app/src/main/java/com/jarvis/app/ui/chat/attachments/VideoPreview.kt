package com.jarvis.app.ui.chat.attachments

import android.os.SystemClock
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.model.ATTACHMENT_MAX_BYTES
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.ui.theme.LocalJarvisColors
import java.util.Locale
import kotlin.math.roundToInt

/** The longer side of a strip thumbnail's frame — small, since the tile is 52 dp. */
internal const val THUMBNAIL_FRAME_EDGE = 160

/** A video's shape when its own could not be read. */
private const val FALLBACK_VIDEO_ASPECT = 16f / 9f

/** The top bar's meta line for a video: its name, length and size, and the page count in a bundle. */
internal fun previewVideoMetaLabel(displayName: String?, durationMs: Int?, sizeBytes: Long?, currentIndex: Int, pickCount: Int): String {
    val parts = buildList {
        add(displayName ?: "Video")
        add(durationMs?.let { "video " + formatClock(it.toLong()) } ?: "video")
        sizeBytes?.let { add(formatMegabytes(it)) }
    }
    val base = parts.joinToString(" · ")
    return if (pickCount > 1) "$base  ${currentIndex + 1}/$pickCount" else base
}

/** "1:05", or "1:02:05" past an hour — the editor's and the bubble's time format. */
internal fun formatClock(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0) + 500) / 1000
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
}

/** "47.0 MB", the unit the cap is stated in. */
internal fun formatMegabytes(bytes: Long): String = String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))

/** Whether a trim can be planned for [pick]: it needs the length and size read off the file. */
internal fun canTrim(pick: PendingAttachment): Boolean = pick.durationMs != null && pick.sizeBytes != null

/** A video's aspect from its picked size, upright. */
internal fun videoAspect(width: Int?, height: Int?): Float =
    if (width != null && height != null && width > 0 && height > 0) width.toFloat() / height else FALLBACK_VIDEO_ASPECT

/** Where a playing preview slide is — what the preview's bottom stack draws its seek line from. */
internal data class SlidePlayback(val localId: String, val positionMs: Long, val totalMs: Long)

/**
 * A video's slide in the send preview: its poster until it is played, then the player in place.
 * Its seek line is not drawn here but in the preview's bottom stack ([onPlayback] says where it
 * is, [seekToMs] moves it): drawn on the video, a tall video's bottom edge sits under the strip
 * and the caption. Leaving the slide stops it, and so does an editor opening over it
 * ([isSettledPage] false either way); the player is only built once the slide is first played,
 * so a bundle of videos does not open a player for each.
 */
@Composable
internal fun VideoPreviewSlide(
    pick: PendingAttachment,
    isSettledPage: Boolean,
    seekToMs: Long?,
    onPlayback: (SlidePlayback?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    var playing by remember(pick.uri) { mutableStateOf(false) }
    var started by remember(pick.uri) { mutableStateOf(false) }
    var failed by remember(pick.uri) { mutableStateOf(false) }
    val currentOnPlayback by rememberUpdatedState(onPlayback)
    LaunchedEffect(isSettledPage) { if (!isSettledPage) playing = false }
    val aspect = videoAspect(pick.width, pick.height)
    val total = pick.durationMs?.toLong() ?: 0L
    fun report(position: Long) {
        if (started && !failed && total > 0) currentOnPlayback(SlidePlayback(pick.localId, position, total))
    }

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                // No fillMaxWidth: it pins the width, and a wide video in a short space (landscape)
                // would then be stretched to fill it instead of shrinking to fit.
                .aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f)
                .clip(RoundedCornerShape(6.dp))
                .background(colors.imageViewerScrim),
            contentAlignment = Alignment.Center,
        ) {
            VideoFrameImage(uri = pick.uri, modifier = Modifier.fillMaxSize())
            if (started && !failed) {
                VideoSurface(
                    uri = pick.uri,
                    playing = playing,
                    modifier = Modifier.fillMaxSize(),
                    seekToMs = seekToMs,
                    onPosition = { report(it) },
                    onEnded = {
                        playing = false
                        report(0)
                    },
                    onError = {
                        failed = true
                        playing = false
                        currentOnPlayback(null)
                    },
                    onInterrupted = { playing = false },
                )
            }
            if (failed) {
                Text(
                    text = "Can't play this video here — it will still send.",
                    color = colors.imageViewerCloseStroke,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.imageViewerPhotoChromeFill)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            } else {
                PlayPauseButton(
                    playing = playing,
                    onClick = {
                        if (!started) {
                            started = true
                            report(0)
                        }
                        playing = !playing
                    },
                )
            }
        }
    }
}

/** The round play/pause button laid over a video — 62 dp, its press drawn on the circle it is. */
@Composable
internal fun PlayPauseButton(playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .size(62.dp)
            .clip(CircleShape)
            .background(colors.imageViewerPhotoChromeFill)
            .clickable(role = Role.Button, onClickLabel = if (playing) "Pause" else "Play", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        PlayPauseGlyph(playing = playing, tint = colors.imageViewerCloseStroke, modifier = Modifier.size(24.dp))
    }
}

/** A play triangle or two pause bars, hand-drawn: `material-icons-core` has neither in outline. */
@Composable
internal fun PlayPauseGlyph(playing: Boolean, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val u = size.width / 24f
        if (playing) {
            drawRoundRect(tint, topLeft = Offset(6f * u, 4f * u), size = Size(4.5f * u, 16f * u), cornerRadius = CornerRadius(1.5f * u))
            drawRoundRect(tint, topLeft = Offset(13.5f * u, 4f * u), size = Size(4.5f * u, 16f * u), cornerRadius = CornerRadius(1.5f * u))
        } else {
            val path = Path().apply {
                moveTo(8f * u, 4f * u)
                lineTo(20f * u, 12f * u)
                lineTo(8f * u, 20f * u)
                close()
            }
            drawPath(path, tint)
        }
    }
}

/** How often a drag along the line moves the video — often enough to follow the finger, rarely
 * enough that the player is not asked to seek on every frame. */
private const val SCRUB_SEEK_MILLIS = 80L

/**
 * Elapsed · a seek line · total, shared by the preview and the full-screen player. A tap jumps
 * there; a press grabs the playhead — the thumb grows, a light tick confirms the grab, and the
 * time under the finger floats above it — and sliding moves the video with it, settling exactly
 * where the finger lifts. While held, the line shows the finger's time, not the player's, so it
 * never jitters back between seeks.
 *
 * The whole 48 dp row is the target; there is no ripple to misplace, the thumb is the feedback.
 */
@Composable
internal fun SeekLine(positionMs: Long, totalMs: Long, enabled: Boolean, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val light = colors.imageViewerCloseStroke
    val haptics = LocalHapticFeedback.current
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentTotal by rememberUpdatedState(totalMs)
    val shown = scrubMs ?: positionMs
    val fraction = if (totalMs > 0) (shown.toFloat() / totalMs).coerceIn(0f, 1f) else 0f
    val thumb by animateDpAsState(if (scrubMs != null) 22.dp else 12.dp, label = "seekThumb")

    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = formatClock(shown),
            color = light,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
        )
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .then(
                    if (!enabled) {
                        Modifier
                    } else {
                        Modifier.pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                fun at(x: Float): Long = ((x / size.width).coerceIn(0f, 1f) * currentTotal).toLong()
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                var target = at(down.position.x)
                                scrubMs = target
                                var lastSeek = 0L
                                fun seekThrottled() {
                                    val now = SystemClock.uptimeMillis()
                                    if (now - lastSeek >= SCRUB_SEEK_MILLIS) {
                                        lastSeek = now
                                        currentOnSeek(target)
                                    }
                                }
                                seekThrottled()
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) break
                                        target = at(change.position.x)
                                        scrubMs = target
                                        change.consume()
                                        seekThrottled()
                                    }
                                    currentOnSeek(target)
                                } finally {
                                    scrubMs = null
                                }
                            }
                        }
                    },
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            val widthPx = constraints.maxWidth.toFloat()
            Canvas(modifier = Modifier.fillMaxSize()) {
                val y = size.height / 2
                drawLine(light.copy(alpha = 0.28f), Offset(0f, y), Offset(size.width, y), 3.dp.toPx(), StrokeCap.Round)
                drawLine(light, Offset(0f, y), Offset(size.width * fraction, y), 3.dp.toPx(), StrokeCap.Round)
                drawCircle(light, radius = thumb.toPx() / 2, center = Offset(size.width * fraction, y))
            }
            // The time under the finger, floated above the thumb while it is held.
            if (scrubMs != null) {
                Text(
                    text = formatClock(shown),
                    color = colors.imageViewerScrim,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints.copy(minWidth = 0))
                            layout(placeable.width, placeable.height) {
                                val x = (widthPx * fraction - placeable.width / 2f)
                                    .coerceIn(0f, (widthPx - placeable.width).coerceAtLeast(0f))
                                placeable.place(x.roundToInt(), -placeable.height - 2.dp.roundToPx())
                            }
                        }
                        .clip(RoundedCornerShape(8.dp))
                        .background(light)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Text(
            text = formatClock(totalMs),
            color = light.copy(alpha = 0.7f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
        )
    }
}

/**
 * Why Send will refuse this video, and the one way forward: its length and size against the cap,
 * and a Trim button. Tinted with the destructive surface over the dark preview. [onTrim] is null
 * when the video's length or size could not be read — a trim cannot be planned without them — and
 * the notice then says so instead of offering a button that would do nothing (§7b).
 */
@Composable
internal fun OverCapNotice(durationMs: Int?, sizeBytes: Long?, onTrim: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val light = colors.imageViewerCloseStroke
    val detail = buildString {
        durationMs?.let { append(formatClock(it.toLong())).append(" · ") }
        sizeBytes?.let { append(formatMegabytes(it)).append(" — ") }
        append("the limit is ").append(ATTACHMENT_MAX_BYTES / (1024 * 1024)).append(" MB. ")
        append(if (onTrim != null) "Trim to a shorter part." else "This video can't be trimmed here.")
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.error.copy(alpha = 0.22f))
            .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "Too big to send", color = light, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
            Text(text = detail, color = light.copy(alpha = 0.75f), fontSize = 12.5.sp)
        }
        if (onTrim != null) {
            // The target is the 48 dp box and the pill is drawn inside it, so the press is moved
            // onto the pill through one interaction source.
            val interactionSource = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable(interactionSource = interactionSource, indication = null, role = Role.Button, onClick = onTrim)
                    .padding(4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Trim",
                    color = colors.imageViewerScrim,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .indication(interactionSource, ripple())
                        .background(light)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}

/** A thumbnail's play mark and length, across the bottom inside the tile on a fade to dark —
 * what says a strip tile is a video. */
@Composable
internal fun VideoLengthBar(durationMs: Int?, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val light = colors.imageViewerCloseStroke
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, colors.imageViewerEdgeScrim)))
            .padding(start = 6.dp, end = 4.dp, top = 2.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        PlayPauseGlyph(playing = false, tint = light, modifier = Modifier.size(8.dp))
        if (durationMs != null) {
            Text(
                text = formatClock(durationMs.toLong()),
                color = light,
                fontSize = 9.sp,
                lineHeight = 9.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            )
        }
    }
}
