package com.jarvis.app.ui.chat.attachments

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val DOWNLOAD_AFFORDANCE_VISUAL_SIZE = 24.dp
private val DOWNLOAD_RING_STROKE_WIDTH = 2.dp
private val DOWNLOAD_STOP_SQUARE_SIZE = 8.dp

/**
 * A non-image attachment — video, PDF, everything `kind == "file"` covers (design
 * "G · document") — rendered as [FileChipCard], the chrome this cell shares with every other
 * file/document chip in the app; what this cell owns on top of that shared card is the download
 * state machine and the tap behaviour.
 *
 * A **WhatsApp-style download state machine** ([FileChipDownload]) drives the trailing
 * affordance for a **received** chip (`isOutbound == false`) — a download must be visible while
 * it runs and cancellable while it runs, and a failure must be retryable without a separate error
 * state to draw or keep in sync:
 * - **Undownloaded** — a filled download-button circle; tapping it (or the rest of the chip)
 *   starts the fetch.
 * - **Downloading** — a progress ring (real fraction when [downloader] can compute one from a
 *   `Content-Length`, indeterminate otherwise — never a faked percentage, §7b) with a stop
 *   square at its centre; tapping the ring cancels the coroutine, reverting to Undownloaded.
 * - **Downloaded** — no button at all; a *separate* tap on the chip opens the cached file via
 *   `FileProvider` + `ACTION_VIEW`.
 *
 * **Download and open are two distinct taps, never chained — for a received chip.** The tap
 * that starts a fetch only ever settles the chip into Downloaded once the bytes are on disk — it
 * does not also open the file. Opening is what a tap on an already-Downloaded chip does,
 * regardless of whether that state was just reached or was already true at first composition.
 *
 * A failed fetch also reverts to Undownloaded — the download button doubles as its own retry,
 * so there is no separate error affordance to draw or to keep in sync with it.
 *
 * **A sent chip ([isOutbound]) never shows a download step at all — every attachment surface
 * here was built when attachments only ever arrived, and this is the one seam where "yours" has
 * to read differently.** The bytes are never copied into this device's own cache on send (they
 * live on the hub and at the original pick's own SAF location), so a sent chip can genuinely have
 * nothing local the first time it is tapped — which is exactly why [FileChipDownload] still runs
 * underneath it, unchanged: the SAME [runFileDownload]/[downloader] this cell already has, driven
 * from a different tap. The visible difference is only in what a tap DOES and what the trailing
 * slot shows, never a second fetch path:
 * - **Undownloaded** — nothing in the trailing slot (no button); a tap fetches the bytes
 *   (showing the same [DownloadingRing] a received chip's Downloading state does) and opens the
 *   instant they land, in one tap — asking to "download" a file you already sent would be
 *   backwards.
 * - **Downloading** — identical to the received chip: the same ring, the same cancel.
 * - **Downloaded** — identical to the received chip: a separate tap opens.
 * - **A failed transparent fetch** (never a cancel — see [startAndOpen]'s own doc) raises
 *   [AttachmentRetryOverlay] over the whole chip (§7b: the tap must not have silently done
 *   nothing) rather than a new error affordance; tapping it retries through the exact same path,
 *   since the state is still plain Undownloaded underneath.
 */
@Composable
fun FileAttachmentCell(
    attachment: Attachment,
    fileUrl: String,
    downloader: AttachmentFileDownloader,
    modifier: Modifier = Modifier,
    isOutbound: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val fileState = remember(attachment.id) { FileChipDownload(cachedAtStart = false) }
    var uiState by remember(attachment.id) { mutableStateOf(fileState.current) }
    fun sync() {
        uiState = fileState.current
    }

    var downloadJob by remember(attachment.id) { mutableStateOf<Job?>(null) }

    // Only ever meaningful for [isOutbound] — see the overlay passed to [FileChipCard] below.
    // Reset the instant a fresh attempt starts, so a retry never leaves a stale scrim showing.
    var outboundFetchFailed by remember(attachment.id) { mutableStateOf(false) }

    val typeInfo = remember(attachment) { fileTypeInfo(attachment) }
    val displayName = remember(attachment, typeInfo) { displayFileName(attachment, typeInfo.label) }
    val sizeLabel = remember(attachment.size) { formatAttachmentSize(attachment.size) }

    // The cache path and whether it already exists — resolved together, off the main thread
    // (Context.cacheDir can create the directory on first touch, and File.exists() is a disk
    // stat; both are exactly what StrictMode's disk policy exists to catch on Main).
    suspend fun resolveDestination(): Pair<File, Boolean> = withContext(Dispatchers.IO) {
        val file = attachmentCacheFile(context.cacheDir, attachment)
        file to file.exists()
    }

    // First composition must reflect real cache state (never assume Undownloaded when the
    // bytes are already on disk from an earlier session) — but that answer only exists after
    // an async check, so this starts Undownloaded and promotes to Downloaded the moment the
    // check resolves, rather than blocking the first frame on disk I/O.
    LaunchedEffect(attachment.id) {
        val (_, cached) = resolveDestination()
        if (cached) {
            fileState.markCached()
            sync()
        }
    }

    fun open(uri: Uri) {
        context.startActivity(viewFileIntent(uri, attachment.mimeType))
    }

    fun openDownloaded() {
        scope.launch {
            val (destination, _) = resolveDestination()
            // getUriForFile canonicalises the path to resolve the provider root, which is a
            // disk read — it must stay off Main the same as resolveDestination above; only the
            // startActivity call below needs to run on Main.
            val uri = withContext(Dispatchers.IO) { attachmentFileProviderUri(context, destination) }
            open(uri)
        }
    }

    // runFileDownload has no way to open the resulting file — see its own doc — which is what
    // makes "download and open are two separate taps" a structural guarantee here rather than
    // a rule this function has to remember to follow. Received-chip-only: [startAndOpen] below
    // is the outbound equivalent, which chains the two on purpose.
    fun startDownload() {
        if (fileState.current != FileDownloadState.Undownloaded) return
        fileState.start()
        sync()
        downloadJob = scope.launch {
            runFileDownload(
                fileState = fileState,
                resolveDestination = ::resolveDestination,
                download = { destination, onProgress -> downloader.download(fileUrl, destination, onProgress) },
                onStateChanged = ::sync,
            )
        }
    }

    // The outbound tap: the same [runFileDownload] a received chip's [startDownload] runs, just
    // chained straight into [openDownloaded] the instant it lands — there is no separate "now
    // download it" step to ask for on a file the user already sent. If [runFileDownload] returns
    // with [fileState] still [FileDownloadState.Undownloaded], that is unambiguously a genuine
    // fetch failure, never a cancel: a cancel rethrows [kotlinx.coroutines.CancellationException]
    // out of [runFileDownload], which would have torn down this very coroutine before ever
    // reaching the line below it.
    fun startAndOpen() {
        if (fileState.current != FileDownloadState.Undownloaded) return
        outboundFetchFailed = false
        fileState.start()
        sync()
        downloadJob = scope.launch {
            runFileDownload(
                fileState = fileState,
                resolveDestination = ::resolveDestination,
                download = { destination, onProgress -> downloader.download(fileUrl, destination, onProgress) },
                onStateChanged = ::sync,
            )
            if (fileState.current == FileDownloadState.Downloaded) {
                openDownloaded()
            } else {
                outboundFetchFailed = true
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    // No affordance where the tap would do nothing (§7b) — chipBodyTapAction is the pinned,
    // Compose-free mapping this switches on; NONE (Downloading) gets no chip-wide tap target at
    // all, since its only affordance is the ring's own cancel, below. START_DOWNLOAD reads as
    // "Open" for an outbound chip, since that is the one action a tap ever performs on it —
    // fetching first, when there is nothing local yet, is invisible plumbing, not a second verb.
    val chipClickModifier = when (chipBodyTapAction(uiState)) {
        ChipBodyTapAction.START_DOWNLOAD ->
            Modifier.clickable(
                role = Role.Button,
                onClickLabel = if (isOutbound) "Open" else "Download",
                onClick = if (isOutbound) ::startAndOpen else ::startDownload,
            )
        ChipBodyTapAction.OPEN ->
            Modifier.clickable(role = Role.Button, onClickLabel = "Open", onClick = ::openDownloaded)
        ChipBodyTapAction.NONE -> Modifier
    }

    FileChipCard(
        typeLabel = typeInfo.label,
        typeTint = typeInfo.tint,
        displayName = displayName,
        metaText = "$sizeLabel · ${typeInfo.label}",
        modifier = modifier,
        isOutbound = isOutbound,
        rowModifier = chipClickModifier,
        trailingContent = {
            // An outbound chip never shows the button — see this cell's own class doc — but
            // still shows the SAME ring below once a tap has actually started a fetch.
            when (val state = uiState) {
                FileDownloadState.Undownloaded ->
                    if (!isOutbound) DownloadButton(onClick = ::startDownload, modifier = Modifier.fillMaxSize())
                is FileDownloadState.Downloading ->
                    DownloadingRing(
                        fraction = state.fraction,
                        onCancel = ::cancelDownload,
                        modifier = Modifier.fillMaxSize(),
                    )
                FileDownloadState.Downloaded -> Unit
            }
        },
        overlayContent = {
            // Outbound-only, and only once a transparent fetch has actually failed (never for
            // the ordinary "nothing local yet" Undownloaded look, which is silent by design) —
            // the honest signal §7b requires: a tap that quietly did nothing would be
            // indistinguishable from one that worked. Reuses [AttachmentRetryOverlay] rather
            // than a new error affordance; retrying is just tapping the chip again, since
            // [uiState] is still plain Undownloaded underneath and [chipClickModifier] already
            // routes that tap into [startAndOpen].
            if (isOutbound && outboundFetchFailed && uiState == FileDownloadState.Undownloaded) {
                AttachmentRetryOverlay(spinning = false, modifier = Modifier.matchParentSize())
            }
        },
    )
}

/**
 * The undownloaded state's circle (design: solid accent fill, a download-arrow-into-tray glyph)
 * — [MaterialTheme.colorScheme.primary]/`onPrimary` rather than the design's raw `#5B7893`: the
 * accent is reserved for actions app-wide (`ui/theme/Color.kt`), and starting a download is
 * squarely one.
 *
 * [modifier] carries the ≥48dp touch target — [FileAttachmentCell]'s own
 * [FILE_CHIP_TRAILING_SLOT_SIZE] box, or [com.jarvis.app.ui.chat.attachments.AudioPlayerCell]'s
 * own touch-sized box when this same state is reused there for a not-yet-downloaded voice note;
 * [CircularAttachmentAffordance] is where `.clickable` and its clip live, so the tappable area
 * never shrinks to match the drawn circle. [visualSize] defaults to this chip's own
 * [DOWNLOAD_AFFORDANCE_VISUAL_SIZE] — [AudioPlayerCell] passes its own play button's disc size
 * instead, so the button does not visibly change size the moment a download finishes and this
 * same slot swaps to `PlayPauseButton`.
 */
@Composable
internal fun DownloadButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    visualSize: Dp = DOWNLOAD_AFFORDANCE_VISUAL_SIZE,
) {
    CircularAttachmentAffordance(onClick = onClick, onClickLabel = "Download", modifier = modifier) {
        Box(
            modifier = Modifier
                .size(visualSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            DownloadGlyph(tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

/**
 * The ring [DownloadingRing] draws inside its cancellable affordance, factored out so
 * [UploadingRing] — which has no cancel to offer, since a queued send cannot be cancelled here —
 * can draw the identical visual without also inheriting [CircularAttachmentAffordance]'s
 * `.clickable` or [DownloadingRing]'s own stop square. [CircularProgressIndicator]'s determinate
 * overload when [fraction] is known, its indeterminate one otherwise (never a faked percentage,
 * §7b) — both already ship with Material3, so there is no hand-rolled arc to draw or keep
 * animating.
 */
@Composable
private fun ProgressRingVisual(fraction: Float?, visualSize: Dp) {
    val colors = LocalJarvisColors.current
    if (fraction != null) {
        CircularProgressIndicator(
            progress = { fraction },
            modifier = Modifier.size(visualSize),
            color = MaterialTheme.colorScheme.primary,
            trackColor = colors.borderCard,
            strokeWidth = DOWNLOAD_RING_STROKE_WIDTH,
        )
    } else {
        CircularProgressIndicator(
            modifier = Modifier.size(visualSize),
            color = MaterialTheme.colorScheme.primary,
            trackColor = colors.borderCard,
            strokeWidth = DOWNLOAD_RING_STROKE_WIDTH,
        )
    }
}

/**
 * The downloading state's ring — [ProgressRingVisual] plus a stop square, drawn rather than a
 * second icon font glyph, matching [DownloadGlyph]'s own craft.
 *
 * [modifier] carries the ≥48dp touch target; [CircularAttachmentAffordance] is where
 * `.clickable` (cancel) and its clip live, so the tappable area does not shrink to match the
 * drawn ring. [visualSize] is [DownloadButton]'s own parameter, same default and same reason:
 * shared with [com.jarvis.app.ui.chat.attachments.AudioPlayerCell]'s own download gate, sized to
 * match whatever button this ring is standing in for there.
 */
@Composable
internal fun DownloadingRing(
    fraction: Float?,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    visualSize: Dp = DOWNLOAD_AFFORDANCE_VISUAL_SIZE,
) {
    CircularAttachmentAffordance(onClick = onCancel, onClickLabel = "Cancel download", modifier = modifier) {
        ProgressRingVisual(fraction, visualSize)
        Box(
            modifier = Modifier
                .size(DOWNLOAD_STOP_SQUARE_SIZE)
                .clip(RoundedCornerShape(1.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

/**
 * A staged file's trailing-slot indicator, for the interval its own bytes are in flight to the
 * hub — [ProgressRingVisual]'s bare ring, uncancellable and undecorated: the same visual
 * [DownloadingRing] draws, minus the stop square that reads as "tap to cancel" and the
 * `.clickable` underneath it. Not wrapped in [CircularAttachmentAffordance] on purpose — nothing
 * here is tappable, so there is no touch target to reserve beyond [modifier]'s own.
 */
@Composable
internal fun UploadingRing(
    fraction: Float?,
    modifier: Modifier = Modifier,
    visualSize: Dp = DOWNLOAD_AFFORDANCE_VISUAL_SIZE,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        ProgressRingVisual(fraction, visualSize)
    }
}

/**
 * A downward arrow over a short horizontal tray line — drawn, not an icon-font glyph, the same
 * craft [com.jarvis.app.ui.components.RetryGlyph] already uses for exactly this reason: it
 * sits dead centre in its circle regardless of what fonts are installed. Internal, not private:
 * `FullscreenImageViewer`'s own save button reuses this exact glyph rather than a second
 * arrow-into-tray drawing, the same reasoning `GalleryArrowButton`'s own KDoc gives for staying
 * shared across files.
 */
@Composable
internal fun DownloadGlyph(tint: Color, modifier: Modifier = Modifier, visualSize: Dp = 13.dp) {
    Canvas(modifier = modifier.size(visualSize)) {
        val stroke = 1.6.dp.toPx()
        val w = size.width
        val h = size.height
        val shaftTop = h * 0.05f
        val shaftBottom = h * 0.55f
        val headSpread = w * 0.24f
        val headRise = h * 0.2f
        val trayY = h * 0.88f

        drawLine(
            color = tint,
            start = Offset(w / 2f, shaftTop),
            end = Offset(w / 2f, shaftBottom),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w / 2f - headSpread, shaftBottom - headRise),
            end = Offset(w / 2f, shaftBottom),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w / 2f + headSpread, shaftBottom - headRise),
            end = Offset(w / 2f, shaftBottom),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.18f, trayY),
            end = Offset(w * 0.82f, trayY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
