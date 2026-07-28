package com.jarvis.app.ui.chat.attachments

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.audio.AudioPlaybackController
import com.jarvis.app.data.audio.AudioPlayerState
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.messageBubbleShape
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// A fixed cap, not a fraction of the row: unlike a text bubble, this Row is never told to
// `fillMaxWidth()` by its parent (see AttachmentSlot's own Column) — a proportional width here
// would resolve against the *screen*, not against a bubble, ballooning on tablets and in
// landscape. FileAttachmentCell's own cap (290dp) is fixed for the same reason.
private val AUDIO_CELL_MAX_WIDTH = 240.dp
private val AUDIO_BUTTON_VISUAL_SIZE = 34.dp
private val AUDIO_BUTTON_TOUCH_SIZE = 48.dp
private val AUDIO_BUTTON_BORDER_WIDTH = 1.dp
private val AUDIO_BAR_HEIGHT = 26.dp
private val AUDIO_BAR_GAP = 11.dp

/**
 * A voice-note attachment (design "D · voice message") — a single row: a circular play/pause
 * button, a plain seekable [Slider] (no waveform — the amplitude field was deliberately never
 * added to the contract) taking the rest of the width, and one duration label at the trailing
 * edge. Role-aware in two respects: [isOutbound] picks the container's fill
 * ([attachmentSurfaceFor]) — the same white-vs-beige signal every other attachment surface in
 * the app carries, and the same one [ChatComponents.MessageRow] already gives a sent text
 * message — and, via [messageBubbleShape], which corner carries the bubble's tail. Everything
 * else — button, bar, duration label, border — is identical either way, so this is two
 * properties, not a second look to keep in sync.
 *
 * All playback state lives in [playback] ([AudioPlaybackController]), never here — this
 * composable only ever reads [AudioPlaybackController.stateFor] and calls
 * [AudioPlaybackController.toggle]/[AudioPlaybackController.seekTo]. That split is what lets a
 * clip keep playing after this exact composable instance is discarded by scrolling: nothing
 * about "still playing" is state this function owns.
 *
 * The label shows one value, not two: the total while idle — seeded by [Attachment.durationMs]
 * before anything has downloaded or decoded — and the elapsed position once [playback] reports
 * [AudioPlayerState.Playing] or [AudioPlayerState.Paused], so it reads as a countdown-in-progress
 * rather than a static fact once a clip is actually running (see [AudioPlaybackController]'s own
 * doc for the wire-vs-decoded precedence behind the numbers themselves).
 *
 * A failed or offline fetch ([AudioPlayerState.Error]) raises the same [AttachmentRetryOverlay]
 * the file chip uses — retrying is just calling [onTogglePlayback] again, since the controller's
 * own state is still whatever a fresh attempt starts from.
 *
 * A received note whose bytes were never local gets a fourth thing to show before any of the
 * above ever applies: [FileAttachmentCell]'s own [FileChipDownload] state machine — download
 * glyph → progress ring → nothing (the button then falls through to [PlayPauseButton] as normal).
 * Reused directly, not reinvented, down to the [DownloadButton]/[DownloadingRing] composables
 * themselves — only their drawn disc is resized to [AUDIO_BUTTON_VISUAL_SIZE], matching
 * [PlayPauseButton]'s own, so the button does not visibly change size the moment a download
 * finishes and this slot swaps over to it. The fetch behind it is
 * [AudioPlaybackController.downloadOnly], which — unlike [onTogglePlayback]'s default — never
 * starts playback once the bytes land, so a first listen costs a deliberate second tap rather
 * than an implicit autoplay. Only ever applies when [isOutbound] is false: a sent note is
 * promoted into the cache at upload time and a queued one plays from its own temp file, so both
 * are local from the moment this composable ever sees them and never show this gate at all.
 *
 * [onTogglePlayback] is the play/pause button's (and the retry overlay's) own action — defaults
 * to [AudioPlaybackController.toggle] against [attachment]/[audioUrl], the ordinary download-first
 * path every confirmed or received cell uses. The one override is a queued note with no hub id
 * yet: it has nothing to toggle against and plays its own temp file instead
 * ([AudioPlaybackController.playLocal]) — everything else about this composable, [attachment]
 * included, stays exactly as it is for that cell too.
 */
@Composable
fun AudioPlayerCell(
    attachment: Attachment,
    audioUrl: String,
    playback: AudioPlaybackController,
    modifier: Modifier = Modifier,
    isOutbound: Boolean = false,
    onTogglePlayback: () -> Unit = { playback.toggle(attachment, audioUrl) },
) {
    val colors = LocalJarvisColors.current
    val containerColor = attachmentSurfaceFor(isOutbound)
    val shape = messageBubbleShape(isOutbound)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Only a received note can have bytes that were never local (see this composable's own doc)
    // — `downloadGate` stays null for a sent or queued cell, and the button below then always
    // falls through to the ordinary Play/Pause/Error mapping, unchanged from before this gate
    // existed. The gate itself is `FileAttachmentCell`'s own state machine, not a second one.
    val downloadGate = if (isOutbound) null else remember(attachment.id) { FileChipDownload(cachedAtStart = false) }
    var downloadUiState by remember(attachment.id) { mutableStateOf(downloadGate?.current) }
    fun syncDownloadGate() {
        downloadUiState = downloadGate?.current
    }
    var downloadJob by remember(attachment.id) { mutableStateOf<Job?>(null) }

    // The cache path and whether it already exists — same shape as `FileAttachmentCell`'s own
    // `resolveDestination`, reused below by both the first-composition check and `startDownload`
    // rather than resolved twice.
    suspend fun resolveDestination(): Pair<File, Boolean> = withContext(Dispatchers.IO) {
        val file = attachmentCacheFile(context.cacheDir, attachment)
        file to file.exists()
    }

    if (downloadGate != null) {
        // First composition must reflect real cache state — the same reasoning
        // `FileAttachmentCell`'s own first-composition check follows: never assume Undownloaded
        // when an earlier session already left the bytes on disk.
        LaunchedEffect(attachment.id) {
            val (_, cached) = resolveDestination()
            if (cached) {
                downloadGate.markCached()
                syncDownloadGate()
            }
        }
    }

    fun startDownload() {
        val gate = downloadGate ?: return
        if (gate.current != FileDownloadState.Undownloaded) return
        gate.start()
        syncDownloadGate()
        downloadJob = scope.launch {
            runFileDownload(
                fileState = gate,
                resolveDestination = ::resolveDestination,
                download = { _, onProgress -> playback.downloadOnly(attachment, audioUrl, onProgress) },
                onStateChanged = ::syncDownloadGate,
            )
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    // `stateFor()` builds a fresh `combine(...)` Flow each call, and `collectAsState` keys its
    // collecting coroutine on the flow instance — without `remember` a new instance every
    // recomposition (the position ticker recomposes ~5x/sec while playing) tears down and
    // rebuilds that coroutine just as often. Keyed on `attachment.id`, not `Unit`, so a row
    // recycled onto a different attachment still re-subscribes to the right one.
    val state by remember(attachment.id) { playback.stateFor(attachment.id) }
        .collectAsState(initial = AudioPlayerState.Idle)

    // Only Playing/Paused carry a real position — every other state has nothing to have played
    // yet, so the slider sits at zero and the total falls back to the wire's own duration (a
    // still-unknown one shows "0:00" rather than a guess).
    val (elapsedMs, totalMs, seekable) = when (val current = state) {
        is AudioPlayerState.Playing -> Triple(current.positionMs, current.durationMs, true)
        is AudioPlayerState.Paused -> Triple(current.positionMs, current.durationMs, true)
        else -> Triple(0, attachment.durationMs ?: 0, false)
    }

    // The one label the row shows: elapsed while a clip is actually running, total otherwise —
    // `elapsedMs`/`totalMs` above already carry that split, so this just picks between them.
    val displayMs = if (seekable) elapsedMs else totalMs

    // Tracks a drag in progress so the thumb follows the finger rather than snapping back to
    // the controller's own (slower-ticking) position on every recomposition mid-gesture; cleared
    // once the drag ends and the actual seek has been issued.
    var dragPositionMs by remember(attachment.id) { mutableStateOf<Float?>(null) }
    val sliderValue = dragPositionMs ?: elapsedMs.toFloat()

    Box(modifier = modifier.widthIn(max = AUDIO_CELL_MAX_WIDTH)) {
        Row(
            modifier = Modifier
                .clip(shape)
                .background(containerColor)
                .border(AUDIO_BUTTON_BORDER_WIDTH, colors.borderCard, shape)
                .padding(start = 11.dp, top = 10.dp, end = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (downloadUiState) {
                FileDownloadState.Undownloaded ->
                    DownloadButton(
                        onClick = ::startDownload,
                        modifier = Modifier.size(AUDIO_BUTTON_TOUCH_SIZE),
                        visualSize = AUDIO_BUTTON_VISUAL_SIZE,
                    )
                is FileDownloadState.Downloading ->
                    DownloadingRing(
                        fraction = (downloadUiState as FileDownloadState.Downloading).fraction,
                        onCancel = ::cancelDownload,
                        modifier = Modifier.size(AUDIO_BUTTON_TOUCH_SIZE),
                        visualSize = AUDIO_BUTTON_VISUAL_SIZE,
                    )
                FileDownloadState.Downloaded, null ->
                    PlayPauseButton(
                        state = state,
                        onClick = onTogglePlayback,
                        modifier = Modifier.size(AUDIO_BUTTON_TOUCH_SIZE),
                    )
            }

            Slider(
                value = sliderValue,
                onValueChange = { dragPositionMs = it },
                onValueChangeFinished = {
                    dragPositionMs?.let { playback.seekTo(attachment.id, it.toInt()) }
                    dragPositionMs = null
                },
                valueRange = 0f..totalMs.coerceAtLeast(1).toFloat(),
                enabled = seekable,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = colors.borderCard,
                    disabledThumbColor = colors.borderCard,
                    disabledActiveTrackColor = colors.borderCard,
                    disabledInactiveTrackColor = colors.borderCard,
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = AUDIO_BAR_GAP)
                    .height(AUDIO_BAR_HEIGHT),
            )

            // `fontFeatureSettings = "tnum"` fixes each digit to the same width, so a ticking
            // elapsed count doesn't shift the label (and everything left of it) every second.
            Text(
                text = formatAudioDuration(displayMs),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textSecondary,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }

        if (state == AudioPlayerState.Error) {
            AttachmentRetryOverlay(
                spinning = false,
                modifier = Modifier
                    .matchParentSize()
                    .clip(shape)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "Retry",
                        onClick = onTogglePlayback,
                    ),
            )
        }
    }
}

/** Which glyph [PlayPauseButton] is showing — coarser than [AudioPlayerState] on purpose: a
 * [AudioPlayerState.Downloading] fraction ticks every frame, and keying the crossfade below on
 * this instead of on the state itself means those ticks redraw the progress ring in place
 * instead of re-running the fade on every update. */
private enum class GlyphKind { Play, Pause, Downloading }

/** How long the glyph crossfade runs — brief because this button gets tapped repeatedly and a
 * slower fade would read as lag, but long enough that play↔pause is a visible change rather
 * than the instant cut a raw `when` swap produces. */
private const val GLYPH_CROSSFADE_MS = 120

/**
 * The accent-filled circular button (design: 34dp visual) — [modifier] carries the ≥48dp touch
 * target, same split as [FileAttachmentCell]'s own `DownloadButton`. [AudioPlayerState.Downloading]
 * swaps the glyph for a progress indicator (real fraction when known, indeterminate otherwise —
 * never a faked percentage); every other non-playing state ([AudioPlayerState.Idle],
 * [AudioPlayerState.Paused], [AudioPlayerState.Error]) shows the play triangle, since a tap from
 * any of them starts or resumes playback.
 *
 * [CircularAttachmentAffordance] supplies the 48dp touch target, clipped to a circle before
 * `.clickable` attaches so the ripple paints inside the circle rather than over the whole square
 * — [modifier]'s full square stays tappable regardless. That box's size comes from [modifier]
 * alone, never from its content, so the ripple is concentric with the button from the very first
 * press — nothing about it depends on which glyph happens to be showing.
 *
 * The glyph itself crossfades on [GlyphKind] change rather than swapping instantly, so play↔pause
 * and the entry/exit of the downloading spinner read as a transition instead of a flicker. The
 * three glyphs are different sizes (play triangle, pause bars, 20dp progress ring), and
 * `Crossfade` sizes its own box to whichever child is currently animating and places it top-start
 * — left alone, that reads as the glyph jumping on the first swap to a different size. Filling the
 * (already fixed-size) parent and centring each glyph inside that fixed footprint keeps the glyph
 * still no matter which pair is cross-fading.
 */
@Composable
private fun PlayPauseButton(state: AudioPlayerState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = when (state) {
        is AudioPlayerState.Playing -> "Pause"
        is AudioPlayerState.Downloading -> "Downloading"
        else -> "Play"
    }
    val glyphKind = when (state) {
        is AudioPlayerState.Playing -> GlyphKind.Pause
        is AudioPlayerState.Downloading -> GlyphKind.Downloading
        else -> GlyphKind.Play
    }
    // Held so the downloading glyph's exit fade keeps showing the last real fraction instead of
    // dropping to indeterminate for the brief moment it's fading out after playback starts.
    var lastDownloadingFraction by remember { mutableStateOf<Float?>(null) }
    var lastDownloadingWasDeterminate by remember { mutableStateOf(false) }
    if (state is AudioPlayerState.Downloading) {
        lastDownloadingFraction = state.fraction
        lastDownloadingWasDeterminate = state.fraction != null
    }
    CircularAttachmentAffordance(onClick = onClick, onClickLabel = label, modifier = modifier) {
        Box(
            modifier = Modifier
                .size(AUDIO_BUTTON_VISUAL_SIZE)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(
                targetState = glyphKind,
                modifier = Modifier.fillMaxSize(),
                animationSpec = tween(GLYPH_CROSSFADE_MS),
                label = "playPauseGlyph",
            ) { kind ->
                // `Crossfade` places this content top-start inside its own box; re-centring here,
                // inside a box that fills that (already fixed-size) slot, is what keeps a glyph
                // still across a swap instead of snapping to a new position the first time the
                // incoming and outgoing glyphs differ in size.
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when (kind) {
                        GlyphKind.Downloading ->
                            if (lastDownloadingWasDeterminate) {
                                CircularProgressIndicator(
                                    progress = { lastDownloadingFraction ?: 0f },
                                    modifier = Modifier.size(20.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp,
                                )
                            }
                        GlyphKind.Pause -> PauseGlyph(tint = MaterialTheme.colorScheme.onPrimary)
                        GlyphKind.Play -> PlayGlyph(tint = MaterialTheme.colorScheme.onPrimary)
                    }
                }
            }
        }
    }
}

/** A right-pointing triangle — drawn, not an icon-font glyph, the same craft
 * [FileAttachmentCell]'s own `DownloadGlyph` uses so it sits dead centre regardless of what
 * fonts are installed. */
@Composable
private fun PlayGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(14.dp)) {
        val path = Path().apply {
            moveTo(size.width * 0.24f, size.height * 0.1f)
            lineTo(size.width * 0.24f, size.height * 0.9f)
            lineTo(size.width * 0.88f, size.height * 0.5f)
            close()
        }
        drawPath(path, color = tint)
    }
}

/** Two rounded bars — the pause state's own glyph, same drawn convention as [PlayGlyph]. */
@Composable
private fun PauseGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(14.dp)) {
        val barWidth = size.width * 0.22f
        val barHeight = size.height * 0.8f
        val gap = size.width * 0.2f
        val top = (size.height - barHeight) / 2f
        val radius = CornerRadius(1.dp.toPx())
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width / 2f - gap / 2f - barWidth, top),
            size = Size(barWidth, barHeight),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width / 2f + gap / 2f, top),
            size = Size(barWidth, barHeight),
            cornerRadius = radius,
        )
    }
}

/** `m:ss`, with no hours field — this assumes clips stay under an hour (recordings made in this
 * app will be capped well under that; nothing yet enforces a cap on an inbound one). A clip that
 * broke the assumption would format oddly, e.g. "75:03", rather than incorrectly. A negative or
 * nonsensical value floors to "0:00" rather than a malformed label. */
internal fun formatAudioDuration(ms: Int): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
