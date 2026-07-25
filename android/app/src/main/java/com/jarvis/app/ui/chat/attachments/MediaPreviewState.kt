package com.jarvis.app.ui.chat.attachments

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
)

/**
 * Opens fresh, at the first pick with a blank caption — or not at all: a picker the user backed
 * out of without choosing anything returns an empty list, and that must never open an empty
 * carousel.
 */
internal fun mediaPreviewFor(picks: List<PendingAttachment>): MediaPreviewState? =
    if (picks.isEmpty()) null else MediaPreviewState(picks = picks, currentIndex = 0, caption = "")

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
