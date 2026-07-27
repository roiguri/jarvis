package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.jarvis.app.data.audio.AudioPlaybackController
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.ui.theme.LocalJarvisColors
import java.io.File

/** How much a still-uploading pick's thumbnail dims under its progress ring — WhatsApp's own
 * feel (*Decisions taken → Upload UX*), not a hand-picked design value. */
private const val UPLOADING_DIM_ALPHA = 0.55f

private val PENDING_RING_SIZE = 28.dp
private val PENDING_RING_STROKE_WIDTH = 2.dp

/**
 * The queued bubble's own attachment slot — [AttachmentSlot]'s counterpart for a user message
 * still QUEUED, rendering the local picks a send has not yet reconciled into hub [attachments]
 * (`ChatComponents.MessageRow` only calls this while `attachments` is empty). Iterates every
 * pending part rather than assuming one: the underlying data model carries a list because a
 * send can hold several, so this draws whatever length that list actually is instead of only
 * ever handling its first element.
 *
 * [messageFailed] is the message's own [com.jarvis.app.data.cache.SendState.FAILED] — passed
 * down so a hard-failed part can stop claiming to still be in flight (see
 * [shouldShowPendingUploadRing]) even though nothing here yet marks *which* part caused the
 * failure; that per-part marker is later work.
 */
@Composable
internal fun PendingAttachmentSlot(
    pendingAttachments: List<PendingAttachment>,
    imageLoader: ImageLoader,
    audioPlayback: AudioPlaybackController,
    messageFailed: Boolean,
    modifier: Modifier = Modifier,
) {
    if (pendingAttachments.isEmpty()) return

    // No `fillMaxWidth()` here, on purpose: each cell already has its own fixed width
    // (`imageCellSize`), so a Column that only wraps its content sizes to that width and lets
    // the PARENT `MessageRow` Column's own `horizontalAlignment` (End for a user message, Start
    // otherwise) place the whole slot — the same edge the text bubble above it sits at. A
    // full-width Column would default its own children to `Alignment.Start` regardless of the
    // parent, which is what made a queued image hug the left edge until it adopted and swapped
    // to a slot that never made that mistake.
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (pending in pendingAttachments) {
            when {
                pending.kind == "image" ->
                    PendingImageAttachmentCell(pending = pending, imageLoader = imageLoader, messageFailed = messageFailed)
                // A recording this app made itself, told apart from an audio file picked through
                // Files (which lands in the chip below like any other document — its provider
                // never hands this app a plain local path to play from) by durationMs: only the
                // recorder ever measures and sets it.
                pending.kind == "audio" && pending.durationMs != null ->
                    PendingAudioAttachmentCell(pending = pending, audioPlayback = audioPlayback)
                else ->
                    // A document staged through Files (or, since its own MIME filter is
                    // arbitrary, an audio file picked the same way) — anything a queued row's own
                    // upload cursor has not confirmed yet, and nothing here needs the
                    // open/download interaction a CONFIRMED file chip has: there is nothing to
                    // open until the send lands.
                    PendingFileAttachmentCell(pending = pending, messageFailed = messageFailed)
            }
        }
    }
}

/**
 * A voice note staged for send — [AudioPlayerCell] with `isOutbound = true`, playing from its
 * own temp file rather than a hub id it does not have yet ([AudioPlaybackController.playLocal]),
 * plus the same dim-while-uploading + ring [PendingImageAttachmentCell] already draws. The
 * [Attachment] built here exists only to satisfy [AudioPlayerCell]'s signature — its `audioUrl`
 * is never fetched, since the overridden tap never takes the wire path.
 */
@Composable
private fun PendingAudioAttachmentCell(
    pending: PendingAttachment,
    audioPlayback: AudioPlaybackController,
    modifier: Modifier = Modifier,
) {
    val syntheticAttachment = remember(pending.localId, pending.mimeType, pending.sizeBytes, pending.durationMs) {
        Attachment(
            id = pending.localId,
            kind = "audio",
            mimeType = pending.mimeType,
            size = (pending.sizeBytes ?: 0L).toInt(),
            durationMs = pending.durationMs,
        )
    }
    val file = remember(pending.uri) { File(pending.uri.removePrefix("file://")) }

    // No dim and no progress ring, unlike the image and file cells beside it — and the difference
    // is not cosmetic. Those two have nothing to show until their bytes arrive, so the upload IS
    // the wait. A voice note is the one attachment whose bytes were never remote: it plays from
    // the phone's own recording the moment it exists, so dimming it or covering it with a ring
    // would draw a wait that is not happening. Whether it has reached the hub is what the
    // message's own send status says, and saying it twice is what made this look busy.
    AudioPlayerCell(
        attachment = syntheticAttachment,
        audioUrl = "",
        playback = audioPlayback,
        isOutbound = true,
        onTogglePlayback = { audioPlayback.playLocal(pending.localId, file) },
        modifier = modifier,
    )
}

/**
 * One still-uploading (or already-uploaded-but-not-yet-adopted) image pick: the local
 * `content://` bytes via Coil, dimmed while [PendingAttachment.uploadedId] is null, with a
 * progress ring over it while [shouldShowPendingUploadRing] says the ring is still honest — the
 * outbound mirror of [FileChipDownloadState.Downloading]'s own ring, determinate once
 * [PendingAttachment.progress] reports a fraction and indeterminate before the first byte does
 * (never a faked percentage, §7b). The dimming stays for the whole time this part carries no
 * hub id (uploaded-but-unconfirmed reads the same as still-uploading); only the ring itself
 * drops once [messageFailed] is true — a spinner over a message the footer already calls "Not
 * delivered" would be a second, contradictory claim on screen. Both drop the instant
 * [PendingAttachment.uploadedId] lands, since the part then has nothing left to show progress
 * on — the hub's own [com.jarvis.app.data.model.Attachment] echo (not this cell) is what
 * actually replaces it once the whole message adopts.
 */
@Composable
private fun PendingImageAttachmentCell(
    pending: PendingAttachment,
    imageLoader: ImageLoader,
    messageFailed: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val size = imageCellSize(pending.width, pending.height, measuredAspectRatio = null)
    val unconfirmed = pending.uploadedId == null
    val showRing = shouldShowPendingUploadRing(pending.uploadedId, messageFailed)

    Box(
        modifier = modifier
            .width(size.width)
            .height(size.height)
            .clip(IMAGE_CELL_SHAPE)
            // Always outbound — a queued pick is always the user's own, never received.
            .background(attachmentSurfaceFor(isOutbound = true))
            .border(1.dp, colors.borderCard, IMAGE_CELL_SHAPE),
    ) {
        AsyncImage(
            model = pending.uri,
            contentDescription = "Photo attachment",
            imageLoader = imageLoader,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().then(if (unconfirmed) Modifier.alpha(UPLOADING_DIM_ALPHA) else Modifier),
        )
        if (showRing) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val fraction = pending.progress
                if (fraction != null) {
                    CircularProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.width(PENDING_RING_SIZE).height(PENDING_RING_SIZE),
                        color = colors.imageViewerCloseStroke,
                        strokeWidth = PENDING_RING_STROKE_WIDTH,
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.width(PENDING_RING_SIZE).height(PENDING_RING_SIZE),
                        color = colors.imageViewerCloseStroke,
                        strokeWidth = PENDING_RING_STROKE_WIDTH,
                    )
                }
            }
        }
    }
}

/**
 * Whether a pending image's progress ring may honestly draw. [uploadedId] null means the part
 * has not been confirmed by the hub yet — ordinarily that alone means "still uploading, show
 * the ring" — but once [messageFailed] is true the upload attempt has already stopped, and a
 * spinner would claim work is in flight when it is not (§7b). The per-part marker that would
 * let a *specific* failed slot show an error glyph instead is later work; this only ever turns
 * the ring off, it does not yet say why.
 */
internal fun shouldShowPendingUploadRing(uploadedId: String?, messageFailed: Boolean): Boolean =
    uploadedId == null && !messageFailed

/**
 * A staged, not-yet-image pick — `file` (most Files picks) or `audio` (Files' own MIME filter is
 * arbitrary, so a picked voice memo lands here too) — rendered as [FileChipCard], the same
 * shared chrome [FileAttachmentCell] draws for a hub-confirmed one: this is what makes the
 * bubble's footprint identical before and after the pending chip adopts into the confirmed one,
 * rather than the two hand-copying the same layout into two places that can drift (which is
 * exactly how they drifted to different widths before this card existed). What this cell owns on
 * top of the shared card is the dim-while-uploading treatment and the upload ring —
 * [PendingImageAttachmentCell]'s own outbound mirror — while [PendingAttachment.uploadedId] is
 * null, the same honest "still in flight" signal either way; there is no download/open
 * affordance to draw at all, since nothing here is open-able until the send lands.
 */
@Composable
private fun PendingFileAttachmentCell(
    pending: PendingAttachment,
    messageFailed: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val typeInfo = remember(pending.mimeType, pending.displayName) { fileTypeInfo(pending.mimeType, pending.displayName) }
    val displayName = remember(pending.displayName, typeInfo) { displayFileName(pending.displayName, typeInfo.label) }
    val sizeLabel = remember(pending.sizeBytes) { formatAttachmentSize(pending.sizeBytes) }
    val unconfirmed = pending.uploadedId == null
    val showRing = shouldShowPendingUploadRing(pending.uploadedId, messageFailed)

    FileChipCard(
        typeLabel = typeInfo.label,
        typeTint = typeInfo.tint,
        displayName = displayName,
        metaText = if (sizeLabel != null) "$sizeLabel · ${typeInfo.label}" else typeInfo.label,
        modifier = modifier,
        // Always outbound — a queued pick is always the user's own, never received.
        isOutbound = true,
        rowModifier = if (unconfirmed) Modifier.alpha(UPLOADING_DIM_ALPHA) else Modifier,
        overlayContent = {
            if (showRing) {
                Box(modifier = Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
                    val fraction = pending.progress
                    if (fraction != null) {
                        CircularProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier.width(PENDING_RING_SIZE).height(PENDING_RING_SIZE),
                            color = colors.imageViewerCloseStroke,
                            strokeWidth = PENDING_RING_STROKE_WIDTH,
                        )
                    } else {
                        CircularProgressIndicator(
                            modifier = Modifier.width(PENDING_RING_SIZE).height(PENDING_RING_SIZE),
                            color = colors.imageViewerCloseStroke,
                            strokeWidth = PENDING_RING_STROKE_WIDTH,
                        )
                    }
                }
            }
        },
    )
}
