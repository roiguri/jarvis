package com.jarvis.app.ui.chat.attachments

import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Where one file chip's download currently stands — a WhatsApp-style button/ring, not a silent
 * background fetch: a download must be visible while it runs, cancellable while it runs, and
 * its own retry if it fails, so there is no separate hidden state or error overlay to draw or
 * to keep in sync with it.
 */
internal sealed interface FileDownloadState {
    /** No button tapped yet, or a previous attempt failed — the download button shows. */
    data object Undownloaded : FileDownloadState

    /**
     * A fetch is in flight. [fraction] is the response's own progress when
     * [AttachmentFileDownloader] can compute one from a `Content-Length`; `null` draws an
     * indeterminate ring rather than a faked percentage (§7b).
     */
    data class Downloading(val fraction: Float?) : FileDownloadState

    /** Cached — no button; the whole chip opens the file. */
    data object Downloaded : FileDownloadState
}

/**
 * The file chip's download state machine — plain and Compose-free, on purpose (same reasoning
 * as `SlashMenuState`): easy to test directly, with a `current` snapshot the composable copies
 * into its own `mutableStateOf` by hand on every transition, which is what makes recomposition
 * see it change.
 *
 * [cachedAtStart] seeds [Downloaded] rather than [Undownloaded] — the composable already found
 * the bytes in cache before this was constructed.
 */
internal class FileChipDownload(cachedAtStart: Boolean) {
    var current: FileDownloadState =
        if (cachedAtStart) FileDownloadState.Downloaded else FileDownloadState.Undownloaded
        private set

    /** The download button (or, in [FileDownloadState.Undownloaded], the chip body) was tapped. */
    fun start() {
        if (current == FileDownloadState.Undownloaded) current = FileDownloadState.Downloading(fraction = null)
    }

    /** [AttachmentFileDownloader]'s progress callback, forwarded verbatim. A no-op once the
     * fetch has already left [FileDownloadState.Downloading] (a late callback racing a cancel). */
    fun progress(fraction: Float?) {
        if (current is FileDownloadState.Downloading) current = FileDownloadState.Downloading(fraction)
    }

    /** The fetch wrote the whole file. */
    fun succeeded() {
        current = FileDownloadState.Downloaded
    }

    /** A failed download and a cancelled one land in the same place: the download button
     * itself is the retry, so there is no separate error state to model. */
    fun revertToUndownloaded() {
        current = FileDownloadState.Undownloaded
    }

    /** The composable's own first-composition cache check resolved to "yes, already have it" —
     * guarded so a check that resolves late never clobbers a download the user has since
     * started (or finished) by tapping ahead of it. */
    fun markCached() {
        if (current == FileDownloadState.Undownloaded) current = FileDownloadState.Downloaded
    }
}

/** What a tap on the chip BODY does — never the trailing button/ring's own tap, which always
 * cancels while [FileDownloadState.Downloading] regardless of what the body does. */
internal enum class ChipBodyTapAction { START_DOWNLOAD, OPEN, NONE }

/**
 * The chip body's tap→action mapping, pure and pinned on its own: download and open are two
 * distinct taps that are never chained into each other — [FileDownloadState.Undownloaded] only
 * ever starts a fetch, and opening only ever happens from a *separate* tap made while already
 * [FileDownloadState.Downloaded], regardless of whether that state was just reached by a fetch
 * or found already cached at first composition. [FileDownloadState.Downloading] has no body tap
 * at all — see [ChipBodyTapAction.NONE] — because its only affordance is the ring's own cancel.
 */
internal fun chipBodyTapAction(state: FileDownloadState): ChipBodyTapAction = when (state) {
    FileDownloadState.Undownloaded -> ChipBodyTapAction.START_DOWNLOAD
    FileDownloadState.Downloaded -> ChipBodyTapAction.OPEN
    is FileDownloadState.Downloading -> ChipBodyTapAction.NONE
}

/**
 * One download attempt against [fileState] — [resolveDestination] and [download] are the
 * composable's own suspend functions, passed in rather than called directly so this orchestration
 * is testable without Compose or a real [AttachmentFileDownloader]. [onStateChanged] mirrors
 * [fileState]'s `current` out to the caller (the composable's own `mutableStateOf`, or in a test,
 * a plain counter/list) on every transition.
 *
 * **Deliberately has no parameter that could open the resulting file.** Download and open are
 * two distinct taps ([chipBodyTapAction]) — a completing fetch settles into
 * [FileDownloadState.Downloaded] and stops; opening only ever happens from a later, separate tap
 * on the chip while already in that state. There being nothing here to call to open it is what
 * makes that guarantee structural rather than a rule this function would otherwise have to
 * remember to follow.
 */
internal suspend fun runFileDownload(
    fileState: FileChipDownload,
    resolveDestination: suspend () -> Pair<File, Boolean>,
    download: suspend (destination: File, onProgress: (Float) -> Unit) -> Boolean,
    onStateChanged: () -> Unit,
) {
    val (destination, alreadyCached) = resolveDestination()
    if (alreadyCached) {
        fileState.succeeded()
        onStateChanged()
        return
    }
    try {
        val ok = download(destination) { fraction ->
            fileState.progress(fraction)
            onStateChanged()
        }
        if (ok) fileState.succeeded() else fileState.revertToUndownloaded()
        onStateChanged()
    } catch (e: CancellationException) {
        fileState.revertToUndownloaded()
        onStateChanged()
        throw e
    }
}
