package com.jarvis.app.ui.chat.attachments

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val FILE_CHIP_SHAPE = RoundedCornerShape(16.dp)
private val FILE_CHIP_MAX_WIDTH = 290.dp
private val FILE_ICON_SHAPE = RoundedCornerShape(10.dp)
private val FILE_ICON_SIZE = 42.dp
private val FILE_CHIP_BORDER_WIDTH = 1.dp

/**
 * The reserved trailing slot every state lays out identically — this, not the button's own
 * visual size, is what keeps the chip from resizing across states. Sized to the app's ≥48dp
 * touch-target floor: [DownloadButton] and [DownloadingRing] each put their own `.clickable` on
 * this full size (forwarded in as their `modifier`), not on the 24dp drawn circle/ring nested
 * inside it — a `.clickable` on the smaller visual alone would hit-test only the 24dp region
 * regardless of how big this container is.
 */
private val DOWNLOAD_AFFORDANCE_TOUCH_SIZE = 48.dp
private val DOWNLOAD_AFFORDANCE_VISUAL_SIZE = 24.dp
private val DOWNLOAD_RING_STROKE_WIDTH = 2.dp
private val DOWNLOAD_STOP_SQUARE_SIZE = 8.dp

/**
 * A non-image attachment — video, PDF, everything `kind == "file"` covers (design
 * "G · document") — as a named, tappable chip: these kinds have no inline preview
 * [ImageAttachmentCell] could reuse, only a whole file to go open.
 *
 * A **WhatsApp-style download state machine** ([FileChipDownload]) drives the trailing
 * affordance — a download must be visible while it runs and cancellable while it runs, and a
 * failure must be retryable without a separate error state to draw or keep in sync:
 * - **Undownloaded** — a filled download-button circle; tapping it (or the rest of the chip)
 *   starts the fetch.
 * - **Downloading** — a progress ring (real fraction when [downloader] can compute one from a
 *   `Content-Length`, indeterminate otherwise — never a faked percentage, §7b) with a stop
 *   square at its centre; tapping the ring cancels the coroutine, reverting to Undownloaded.
 * - **Downloaded** — no button at all; a *separate* tap on the chip opens the cached file via
 *   `FileProvider` + `ACTION_VIEW`.
 *
 * **Download and open are two distinct taps, never chained.** The tap that starts a fetch only
 * ever settles the chip into Downloaded once the bytes are on disk — it does not also open the
 * file. Opening is what a tap on an already-Downloaded chip does, regardless of whether that
 * state was just reached or was already true at first composition.
 *
 * A failed fetch also reverts to Undownloaded — the download button doubles as its own retry,
 * so there is no separate error affordance to draw or to keep in sync with it.
 *
 * **The chip's own footprint never changes across states.** The trailing slot
 * ([DOWNLOAD_AFFORDANCE_TOUCH_SIZE]) is reserved identically whether it holds a button, a ring,
 * or nothing; the name/meta column is `weight(1f)` (fill = true) rather than content-hugging,
 * which is what pins that slot to the chip's own trailing edge rather than immediately after a
 * short filename, and gives the filename a stable width to ellipsize against regardless of how
 * long it is or which state the chip is in.
 */
@Composable
fun FileAttachmentCell(
    attachment: Attachment,
    fileUrl: String,
    downloader: AttachmentFileDownloader,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val fileState = remember(attachment.id) { FileChipDownload(cachedAtStart = false) }
    var uiState by remember(attachment.id) { mutableStateOf(fileState.current) }
    fun sync() {
        uiState = fileState.current
    }

    var downloadJob by remember(attachment.id) { mutableStateOf<Job?>(null) }

    val typeInfo = remember(attachment) { fileTypeInfo(attachment) }
    val displayName = remember(attachment, typeInfo) { displayFileName(attachment, typeInfo.label) }
    val sizeLabel = remember(attachment.size) { formatAttachmentSize(attachment.size) }

    val (iconSurface, iconOn) = when (typeInfo.tint) {
        FileTypeTint.PDF -> colors.fileTintPdfSurface to colors.fileTintPdfOn
        FileTypeTint.VIDEO -> colors.fileTintVideoSurface to colors.fileTintVideoOn
        FileTypeTint.GENERIC -> colors.chipBackground to colors.textSecondary
    }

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
    // a rule this function has to remember to follow.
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

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    // No affordance where the tap would do nothing (§7b) — chipBodyTapAction is the pinned,
    // Compose-free mapping this switches on; NONE (Downloading) gets no chip-wide tap target at
    // all, since its only affordance is the ring's own cancel, below.
    val chipClickModifier = when (chipBodyTapAction(uiState)) {
        ChipBodyTapAction.START_DOWNLOAD ->
            Modifier.clickable(role = Role.Button, onClickLabel = "Download", onClick = ::startDownload)
        ChipBodyTapAction.OPEN ->
            Modifier.clickable(role = Role.Button, onClickLabel = "Open", onClick = ::openDownloaded)
        ChipBodyTapAction.NONE -> Modifier
    }

    Row(
        modifier = modifier
            .widthIn(max = FILE_CHIP_MAX_WIDTH)
            .clip(FILE_CHIP_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(FILE_CHIP_BORDER_WIDTH, colors.borderCard, FILE_CHIP_SHAPE)
            .then(chipClickModifier)
            .padding(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(FILE_ICON_SIZE)
                .clip(FILE_ICON_SHAPE)
                .background(iconSurface),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = typeInfo.label,
                color = iconOn,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // weight(1f) — fill = true, the default: this is what makes the Row (and so the whole
        // chip) claim the full width up to FILE_CHIP_MAX_WIDTH regardless of filename length,
        // which is what pins the trailing slot below to the chip's actual trailing edge and
        // gives the filename a stable box to ellipsize against instead of the chip resizing to
        // fit it.
        Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
            Text(
                text = displayName,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$sizeLabel · ${typeInfo.label}",
                fontSize = 12.sp,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // The one slot every state lays out identically (see the class doc) — Downloaded
        // leaves it empty rather than removing it, which is what keeps the chip's width and
        // the trailing edge's position constant across every transition.
        Box(
            modifier = Modifier.padding(start = 8.dp).size(DOWNLOAD_AFFORDANCE_TOUCH_SIZE),
            contentAlignment = Alignment.Center,
        ) {
            when (val state = uiState) {
                FileDownloadState.Undownloaded ->
                    DownloadButton(onClick = ::startDownload, modifier = Modifier.fillMaxSize())
                is FileDownloadState.Downloading ->
                    DownloadingRing(
                        fraction = state.fraction,
                        onCancel = ::cancelDownload,
                        modifier = Modifier.fillMaxSize(),
                    )
                FileDownloadState.Downloaded -> Unit
            }
        }
    }
}

/**
 * The undownloaded state's circle (design: solid accent fill, a download-arrow-into-tray glyph)
 * — [MaterialTheme.colorScheme.primary]/`onPrimary` rather than the design's raw `#5B7893`: the
 * accent is reserved for actions app-wide (`ui/theme/Color.kt`), and starting a download is
 * squarely one.
 *
 * [modifier] carries the ≥48dp touch target (the caller's [DOWNLOAD_AFFORDANCE_TOUCH_SIZE] box)
 * and is where `.clickable` lives — the drawn circle nested inside stays
 * [DOWNLOAD_AFFORDANCE_VISUAL_SIZE] regardless, so the visual matches the design without also
 * shrinking the tappable area to match it.
 */
@Composable
private fun DownloadButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.clickable(role = Role.Button, onClickLabel = "Download", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(DOWNLOAD_AFFORDANCE_VISUAL_SIZE)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            DownloadGlyph(tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

/**
 * The downloading state's ring: [CircularProgressIndicator]'s determinate overload when
 * [fraction] is known, its indeterminate one otherwise (never a faked percentage, §7b) — both
 * already ship with Material3, so there is no hand-rolled arc to draw or keep animating. The
 * stop square is drawn, not a second icon font glyph, matching [DownloadGlyph]'s own craft.
 *
 * [modifier] carries the ≥48dp touch target and is where `.clickable` (cancel) lives — same
 * reasoning as [DownloadButton]'s own doc: the drawn ring stays
 * [DOWNLOAD_AFFORDANCE_VISUAL_SIZE], the tappable area does not shrink to match it.
 */
@Composable
private fun DownloadingRing(fraction: Float?, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier.clickable(role = Role.Button, onClickLabel = "Cancel download", onClick = onCancel),
        contentAlignment = Alignment.Center,
    ) {
        if (fraction != null) {
            CircularProgressIndicator(
                progress = { fraction },
                modifier = Modifier.size(DOWNLOAD_AFFORDANCE_VISUAL_SIZE),
                color = MaterialTheme.colorScheme.primary,
                trackColor = colors.borderCard,
                strokeWidth = DOWNLOAD_RING_STROKE_WIDTH,
            )
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(DOWNLOAD_AFFORDANCE_VISUAL_SIZE),
                color = MaterialTheme.colorScheme.primary,
                trackColor = colors.borderCard,
                strokeWidth = DOWNLOAD_RING_STROKE_WIDTH,
            )
        }
        Box(
            modifier = Modifier
                .size(DOWNLOAD_STOP_SQUARE_SIZE)
                .clip(RoundedCornerShape(1.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

/**
 * A downward arrow over a short horizontal tray line — drawn, not an icon-font glyph, the same
 * craft [com.jarvis.app.ui.components.RetryGlyph] already uses for exactly this reason: it
 * sits dead centre in its circle regardless of what fonts are installed.
 */
@Composable
private fun DownloadGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(13.dp)) {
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
