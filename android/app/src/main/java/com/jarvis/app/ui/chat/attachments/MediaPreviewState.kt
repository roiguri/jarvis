package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.MAX_ATTACHMENTS_PER_MESSAGE
import com.jarvis.app.data.model.PendingAttachment

/**
 * The fullscreen media preview's own state — every pick staged for one outbound message, which
 * one the carousel is settled on, and the caption typed alongside them. Hoisted in
 * `ChatViewModel` (`null` when the preview is closed) rather than remembered in the composable: a
 * rotation recreates the whole screen, and only a value the ViewModel already outlives that
 * recreation reopens on the exact same picks, page and caption instead of discarding them.
 */
internal data class MediaPreviewState(
    val picks: List<PendingAttachment>,
    val currentIndex: Int,
    val caption: String,
    /** Set while the leave-this-preview confirm is up. Lives on this ViewModel-held state rather
     * than being remembered in the composable, for the same reason [picks]/[caption] do — a
     * rotation must reopen on the dialog still showing, not silently drop it. */
    val discardPending: Boolean = false,
    /**
     * Set once, at open, when this preview arrived already holding words — and cleared the moment
     * the caption field takes focus ([captionFocusConsumed]).
     *
     * **It records where the preview came from, which is not the same question as whether the
     * caption is currently empty**, and reading the latter instead is a bug this has already had:
     * a rotation rebuilds the whole screen, so "focus while there is text" re-fires every time —
     * forcing the keyboard back onto a user who had just dismissed it, and stealing focus in a
     * picker-opened preview the moment they typed a caption by hand, which is the one case that
     * must never happen.
     */
    val captionFocusPending: Boolean = false,
)

/**
 * Opens fresh at the first pick — or not at all: a picker the user backed out of without choosing
 * anything returns an empty list, and that must never open an empty carousel.
 *
 * [caption] is blank for a picker, which has no words to bring. A share does: prose that arrived
 * alongside the images belongs *in* the caption rather than in the composer's draft behind the
 * preview, where it would be out of sight of the photos it describes.
 */
internal fun mediaPreviewFor(picks: List<PendingAttachment>, caption: String = ""): MediaPreviewState? =
    if (picks.isEmpty()) {
        null
    } else {
        MediaPreviewState(
            picks = picks,
            currentIndex = 0,
            caption = caption,
            captionFocusPending = caption.isNotBlank(),
        )
    }

/** The caption field has taken the focus this preview opened owing it; it is not owed again. */
internal fun captionFocusConsumed(state: MediaPreviewState): MediaPreviewState =
    if (state.captionFocusPending) state.copy(captionFocusPending = false) else state

/**
 * The result of adding to an open preview: the grown state, and how many additions the
 * per-message cap left out — what lets the caller say so out loud (§7b) instead of silently
 * dropping the tail, the same shape [addPickedFiles] already returns for the composer's chip row.
 */
internal data class PreviewAddition(
    val state: MediaPreviewState,
    val droppedByCap: Int,
    /** Whether [addPicksToPreview] took the incoming text as the caption. `false` means the caller
     * still owns those words and must put them somewhere, or they are lost (§7b). */
    val captionTaken: Boolean,
)

/**
 * Appends [additions] to an already-open preview, capped at [MAX_ATTACHMENTS_PER_MESSAGE].
 * Already-staged picks are never evicted to make room; the batch is trimmed from its tail.
 *
 * **The carousel moves to the first newly-added pick** rather than holding position: the add was
 * a deliberate act and its result is what the user is looking for. It holds only when the cap let
 * nothing in, since there is nothing new to move to.
 *
 * **[caption] is taken only into a preview that has none**, and [PreviewAddition.captionTaken]
 * says which happened, because the caller cannot infer it. Words arriving with a share belong in
 * an empty caption; they must never overwrite one the user has typed, and when they cannot be
 * taken the caller has to put them somewhere rather than let them evaporate (§7b). A picker or the
 * camera passes nothing here and the question never arises.
 *
 * [MediaPreviewState.captionFocusPending] is carried through untouched even when a caption *is*
 * taken. Adding is not arriving: the reader is already on this screen looking at the photos, and
 * raising the keyboard over them uninvited is the behaviour that flag exists to prevent.
 */
internal fun addPicksToPreview(
    state: MediaPreviewState,
    additions: List<PendingAttachment>,
    caption: String = "",
): PreviewAddition {
    val room = (MAX_ATTACHMENTS_PER_MESSAGE - state.picks.size).coerceAtLeast(0)
    val accepted = additions.take(room)
    val takesCaption = caption.isNotBlank() && state.caption.isBlank()
    return PreviewAddition(
        state = state.copy(
            picks = state.picks + accepted,
            currentIndex = if (accepted.isEmpty()) state.currentIndex else state.picks.size,
            caption = if (takesCaption) caption else state.caption,
        ),
        droppedByCap = additions.size - accepted.size,
        captionTaken = takesCaption,
    )
}

/** [index] clamped into the CURRENT pick list — what keeps a settled pager page from ever
 * pointing past a list a removal just shrank out from under it. */
internal fun withCurrentIndex(state: MediaPreviewState, index: Int): MediaPreviewState =
    state.copy(currentIndex = index.coerceIn(0, state.picks.lastIndex))

/**
 * Removing the CURRENT pick — the only one the preview's own remove badge ever targets (it sits
 * on the current thumbnail-strip tile alone, never a neighbour's). Returns null once the last
 * pick is gone: there is nothing left for the carousel to show, so the preview closes rather than
 * rendering an empty one. The surviving [MediaPreviewState.currentIndex] is clamped into the
 * shrunken list rather than left pointing past its new end.
 */
internal fun removeCurrentPick(state: MediaPreviewState): MediaPreviewState? {
    val remaining = state.picks.filterIndexed { index, _ -> index != state.currentIndex }
    if (remaining.isEmpty()) return null
    return state.copy(picks = remaining, currentIndex = state.currentIndex.coerceIn(0, remaining.lastIndex))
}

/**
 * Leaving the preview (the top-bar arrow or system Back) never closes it outright — it raises the
 * confirm instead, since every pick still staged here is real work (a re-pick, not an undo) with
 * nowhere else it survives. Unconditional: this runs whenever the preview is open at all, and
 * [MediaPreviewState.picks] is never empty while it is (see [mediaPreviewFor], [removeCurrentPick]).
 */
internal fun requestDiscard(state: MediaPreviewState): MediaPreviewState =
    state.copy(discardPending = true)

/** Keep editing — drops the pending confirm, leaving picks, caption and page exactly as found. */
internal fun cancelDiscard(state: MediaPreviewState): MediaPreviewState =
    state.copy(discardPending = false)

/** The caption field's own trailing scope hint ("all N") — shown only once there is more than one
 * pick to scope the caption across; a single pick needs no such hint. */
internal fun mediaPreviewScopeHint(pickCount: Int): String? =
    if (pickCount > 1) "all $pickCount" else null

/** The top bar's meta line ("{name} · photo", plus a page count once it's a bundle) — a missing
 * provider filename (not every provider populates one) falls back to a plain type label rather
 * than a blank string. */
internal fun previewMetaLabel(displayName: String?, currentIndex: Int, pickCount: Int): String {
    val base = "${displayName ?: "Photo"} · photo"
    return if (pickCount > 1) "$base  ${currentIndex + 1}/$pickCount" else base
}

/**
 * The send FAB's own pre-check: the first pick over [maxBytes], or null once every pick fits —
 * refusing before any upload starts is the whole point (§7b: spending minutes of uplink to earn
 * a 4xx the size already predicted). A pick with no known [PendingAttachment.sizeBytes] (a
 * provider that never populated it) is let through rather than guessed at; the hub's own cap
 * still catches it if the guess would have been wrong.
 */
internal fun oversizedPick(picks: List<PendingAttachment>, maxBytes: Long): PendingAttachment? =
    picks.firstOrNull { it.sizeBytes != null && it.sizeBytes > maxBytes }

/**
 * The first pick whose mime type [allowlist] would refuse, or null once every pick is accepted —
 * the same "refuse before spending an upload proving what the hub would reject anyway" shape as
 * [oversizedPick], checked against a mime allowlist instead of a byte cap. Only the Files (SAF)
 * pick path has a use for this today: SAF opens with an arbitrary MIME filter, while the Photo
 * Picker and the camera both only ever hand back a mime type the hub's own allowlist already
 * accepts (see [com.jarvis.app.data.model.ATTACHMENT_MIME_ALLOWLIST]).
 */
internal fun unsupportedMimePick(picks: List<PendingAttachment>, allowlist: Set<String>): PendingAttachment? =
    picks.firstOrNull { it.mimeType !in allowlist }

/**
 * The toast text for a Files pick [unsupported] a mime check turned away — names both the file
 * and, via [fileTypeInfo]'s own label, the type the hub's allowlist actually refused, rather than
 * a bare "some files were rejected" (§7b). Never called with an empty list; the one caller only
 * reaches for this once [unsupportedMimePick] has already found something in it.
 */
internal fun unsupportedMimeMessage(unsupported: List<PendingAttachment>): String {
    val first = unsupported.first()
    val firstLabel = fileTypeInfo(first.mimeType, first.displayName).label
    val firstName = first.displayName ?: "A file"
    val extra = if (unsupported.size > 1) " (+${unsupported.size - 1} more)" else ""
    val verb = if (unsupported.size > 1) "aren't" else "isn't"
    return "$firstName$extra $verb a supported file type ($firstLabel)"
}
