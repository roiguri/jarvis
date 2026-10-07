package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.MAX_ATTACHMENTS_PER_MESSAGE
import com.jarvis.app.data.model.PendingAttachment

/**
 * The fullscreen media preview's own state — every pick staged for one outbound message, and which
 * one the carousel is settled on. Hoisted in `ChatViewModel` (`null` when the preview is closed)
 * rather than remembered in the composable: a rotation recreates the whole screen, and only a value
 * the ViewModel already outlives that recreation reopens on the exact same picks and page instead
 * of discarding them.
 *
 * **The caption text is deliberately not here.** It is the caption field's own `TextFieldState`,
 * owned beside this in the ViewModel — one copy, which the screen renders and the send reads
 * (design/chat.md). A `String` here would be a second copy that only ever seeds the field once, so
 * words written into it after the screen is up would never reach the glass; that is exactly how a
 * share landing on an open preview came to be sent unseen. What survives here is
 * [captionFocusPending], which is not the text but a fact about where this preview came from.
 */
internal data class MediaPreviewState(
    val picks: List<PendingAttachment>,
    val currentIndex: Int,
    /** Set while the leave-this-preview confirm is up. Lives on this ViewModel-held state rather
     * than being remembered in the composable, for the same reason [picks] does — a rotation must
     * reopen on the dialog still showing, not silently drop it. */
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
    /**
     * Set at open when the composer's draft was handed to the caption. Like [captionFocusPending],
     * a fact about where this preview came from rather than a copy of any text: the draft itself
     * stays where it is, saved, until the preview ends — which is what lets a discard or a process
     * death leave nothing typed behind. [draftAfterPreview] is what the end does with it.
     */
    val draftLent: Boolean = false,
    /**
     * The original of every pick that has been edited, by [PendingAttachment.localId]. An edited
     * pick keeps its `localId` and swaps only its bytes, so the carousel, the strip and the zoom
     * map never see it move; this is where the bytes it replaced are kept, because every edit is
     * rendered from the original rather than from the last output.
     */
    val originals: Map<String, PendingAttachment> = emptyMap(),
    /** The spec each edited pick was rendered with — what the editor reopens on, and what the
     * strip's edited mark reads. Keyed and cleared together with [originals]. */
    val edits: Map<String, ImageEdit> = emptyMap(),
    /** The editor, while it is open over this preview. */
    val editor: PhotoEditSession? = null,
    /** The part each trimmed video keeps — what the trim editor reopens on, and what the strip's
     * edited mark reads for a video. Keyed and cleared with [originals], like [edits]. */
    val trims: Map<String, TrimRange> = emptyMap(),
    /** The trim editor, while it is open over this preview. */
    val trimEditor: TrimSession? = null,
    /** Videos the trim editor has already opened on by itself for being over the cap — once, so
     * backing out of it leaves the user on the preview rather than in a loop. */
    val trimPrompted: Set<String> = emptySet(),
)

/** How a preview ended, as far as a draft it borrowed is concerned. */
internal enum class PreviewExit { Sent, Discarded }

/**
 * What the composer's draft becomes when a preview ends.
 *
 * A preview that borrowed the draft answers for it. A send spent it, so it clears — left in place it
 * would go again as a second message. A discard hands back the caption as the user left it, which
 * is the draft with their edits on it, so neither box loses words. A preview that borrowed nothing
 * leaves the draft alone.
 */
internal fun draftAfterPreview(draftLent: Boolean, exit: PreviewExit, draft: String, caption: String): String =
    when {
        !draftLent -> draft
        exit == PreviewExit.Sent -> ""
        else -> caption
    }

/**
 * Opens fresh at the first pick — or not at all: a picker the user backed out of without choosing
 * anything returns an empty list, and that must never open an empty carousel.
 *
 * [arrivedWithText] is false for a picker and the camera, which bring no words. A share brings
 * some, and they are written into the caption field itself by the caller's one text-routing path —
 * never passed through here, which would make this a second place the caption comes from. All this
 * needs to know is *that* they arrived, which is what earns the opening keyboard.
 */
internal fun mediaPreviewFor(
    picks: List<PendingAttachment>,
    arrivedWithText: Boolean = false,
): MediaPreviewState? =
    if (picks.isEmpty()) {
        null
    } else {
        MediaPreviewState(
            picks = picks,
            currentIndex = 0,
            captionFocusPending = arrivedWithText,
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
)

/**
 * Appends [additions] to an already-open preview, capped at [MAX_ATTACHMENTS_PER_MESSAGE].
 * Already-staged picks are never evicted to make room; the batch is trimmed from its tail.
 *
 * **The carousel moves to the first newly-added pick** rather than holding position: the add was
 * a deliberate act and its result is what the user is looking for. It holds only when the cap let
 * nothing in, since there is nothing new to move to.
 *
 * **Words are not this function's business.** Whatever text came with the additions is appended
 * into the caption field itself, by the same single path that feeds a fresh preview and the draft —
 * this only grows the pick list. Routing text from here is what produced two owners for one
 * caption, and a `captionTaken` answer the caller had to trust (design/chat.md).
 *
 * [MediaPreviewState.captionFocusPending] is carried through untouched. Adding is not arriving: the
 * reader is already on this screen looking at the photos, and raising the keyboard over them
 * uninvited is the behaviour that flag exists to prevent.
 */
internal fun addPicksToPreview(
    state: MediaPreviewState,
    additions: List<PendingAttachment>,
): PreviewAddition {
    val room = (MAX_ATTACHMENTS_PER_MESSAGE - state.picks.size).coerceAtLeast(0)
    val accepted = additions.take(room)
    return PreviewAddition(
        state = state.copy(
            picks = state.picks + accepted,
            currentIndex = if (accepted.isEmpty()) state.currentIndex else state.picks.size,
        ),
        droppedByCap = additions.size - accepted.size,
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
    val removed = state.picks.getOrNull(state.currentIndex)?.localId
    val remaining = state.picks.filterIndexed { index, _ -> index != state.currentIndex }
    if (remaining.isEmpty()) return null
    return state.copy(
        picks = remaining,
        currentIndex = state.currentIndex.coerceIn(0, remaining.lastIndex),
        originals = state.originals - removed.orEmpty(),
        edits = state.edits - removed.orEmpty(),
        trims = state.trims - removed.orEmpty(),
    )
}

/** The leave-confirm's title, counting what would be thrown away. */
internal fun previewDiscardTitle(pickCount: Int): String =
    if (pickCount == 1) "Discard this photo?" else "Discard $pickCount photos?"

/** The leave-confirm's body: whether the caption goes too, and that nothing has left the phone. */
internal fun previewDiscardBody(hasCaption: Boolean): String =
    (if (hasCaption) "Your caption goes too. " else "") + "Nothing here has been sent yet."

/** Every pick on this preview whose bytes are an edited copy the app wrote — what a discard or a
 * removal has to delete, since nothing else will ever point at them again. */
internal fun editedPicks(state: MediaPreviewState): List<PendingAttachment> =
    state.picks.filter { it.localId in state.edits || it.localId in state.trims }

/** Whether the pick [localId] carries an edit of either kind — what the strip's mark shows. */
internal fun isEdited(state: MediaPreviewState, localId: String): Boolean = localId in state.edits || localId in state.trims

/**
 * Opens the trim editor on the current pick — a video — with what was read off its original:
 * [totalMs] and [totalBytes]. It reopens on the range it was last trimmed to, or
 * else on the longest stretch that fits [capBytes].
 */
internal fun openTrimEditor(
    state: MediaPreviewState,
    localId: String,
    totalMs: Long,
    totalBytes: Long,
    capBytes: Long,
): MediaPreviewState {
    if (state.picks.none { it.localId == localId }) return state
    val base = state.trims[localId] ?: initialTrim(totalMs, totalBytes, capBytes)
    return state.copy(
        trimEditor = TrimSession(localId, totalMs, totalBytes, base = base, work = base),
        trimPrompted = state.trimPrompted + localId,
    )
}

/** The editor opened on its own for this over-cap video; it will not open by itself again. */
internal fun markTrimPrompted(state: MediaPreviewState, localId: String): MediaPreviewState =
    state.copy(trimPrompted = state.trimPrompted + localId)

/** A drag landed: [range] is what [dragTrim] produced. Ignored while Done is cutting. */
internal fun withTrimWork(state: MediaPreviewState, range: TrimRange): MediaPreviewState {
    val session = state.trimEditor ?: return state
    if (session.saving) return state
    return state.copy(trimEditor = session.copy(work = range, saveFailed = false))
}

/** Reset: back to the longest stretch that fits, from the start. */
internal fun resetTrimWork(state: MediaPreviewState, capBytes: Long): MediaPreviewState {
    val session = state.trimEditor ?: return state
    return withTrimWork(state, initialTrim(session.totalMs, session.totalBytes, capBytes))
}

internal fun closeTrimEditor(state: MediaPreviewState): MediaPreviewState = state.copy(trimEditor = null)

internal fun trimSaving(state: MediaPreviewState): MediaPreviewState =
    state.trimEditor?.let { state.copy(trimEditor = it.copy(saving = true, saveFailed = false, progress = null)) } ?: state

/** How far a running cut has got, 0..1; ignored once it is no longer cutting. */
internal fun trimProgress(state: MediaPreviewState, progress: Float): MediaPreviewState =
    state.trimEditor?.takeIf { it.saving }?.let { state.copy(trimEditor = it.copy(progress = progress.coerceIn(0f, 1f))) } ?: state

/** A running cut stopped by Cancel: back to the range as it was, nothing written. */
internal fun trimCutStopped(state: MediaPreviewState): MediaPreviewState =
    state.trimEditor?.let { state.copy(trimEditor = it.copy(saving = false, progress = null)) } ?: state

internal fun trimSaveFailed(state: MediaPreviewState): MediaPreviewState =
    state.trimEditor?.let { state.copy(trimEditor = it.copy(saving = false, saveFailed = true, progress = null)) } ?: state

/**
 * Lands a trim on the pick [localId] and closes the editor — the video counterpart of
 * [applyPhotoEdit]. [trimmed] is the freshly cut copy, or null when [range] keeps the whole video,
 * which restores the original instead of keeping a copy of it. Returns [state] untouched if the
 * pick is no longer on the preview.
 */
internal fun applyTrim(
    state: MediaPreviewState,
    localId: String,
    range: TrimRange,
    trimmed: PendingAttachment?,
): AppliedPhotoEdit {
    val index = state.picks.indexOfFirst { it.localId == localId }
    if (index < 0) return AppliedPhotoEdit(state, superseded = null)
    val current = state.picks[index]
    val original = state.originals[localId] ?: current
    val superseded = if (localId in state.trims) current else null
    val next = if (trimmed == null) {
        state.copy(
            picks = state.picks.toMutableList().also { it[index] = original },
            originals = state.originals - localId,
            trims = state.trims - localId,
            trimEditor = null,
        )
    } else {
        state.copy(
            picks = state.picks.toMutableList().also { it[index] = trimmed.copy(localId = localId) },
            originals = state.originals + (localId to original),
            trims = state.trims + (localId to range),
            trimEditor = null,
        )
    }
    return AppliedPhotoEdit(next, superseded)
}

/** The pick the editor renders from: its original when it has been edited, itself otherwise. */
internal fun originalPick(state: MediaPreviewState, localId: String): PendingAttachment? =
    state.originals[localId] ?: state.picks.firstOrNull { it.localId == localId }

/** Opens the editor on the current pick, starting from the spec it was last rendered with. */
internal fun openPhotoEditor(state: MediaPreviewState): MediaPreviewState {
    val pick = state.picks.getOrNull(state.currentIndex) ?: return state
    val base = state.edits[pick.localId] ?: ImageEdit()
    return state.copy(editor = PhotoEditSession(localId = pick.localId, base = base, work = base))
}

/** Changes the spec being worked on. Ignored while a render is running: what Done is writing is
 * what the user saw when they tapped it, not something changed under it. */
internal fun withEditorWork(state: MediaPreviewState, work: ImageEdit): MediaPreviewState {
    val editor = state.editor ?: return state
    if (editor.saving) return state
    return state.copy(editor = editor.copy(work = work, saveFailed = false))
}

internal fun closePhotoEditor(state: MediaPreviewState): MediaPreviewState = state.copy(editor = null)

/**
 * Cancel and system Back: with nothing changed the editor just closes; with changes it asks
 * first, since those changes exist nowhere else. Ignored while Done's render runs.
 */
internal fun requestEditorCancel(state: MediaPreviewState): MediaPreviewState {
    val editor = state.editor ?: return state
    if (editor.saving) return state
    return if (editor.hasChanges) state.copy(editor = editor.copy(discardPending = true)) else closePhotoEditor(state)
}

/** "Keep editing": drops the question and leaves the editor exactly as it was. */
internal fun keepEditing(state: MediaPreviewState): MediaPreviewState =
    state.editor?.let { state.copy(editor = it.copy(discardPending = false)) } ?: state

/** Revert: the spec back to the identity. Nothing is written until Done, which then restores the
 * original rather than rendering a copy of it. */
internal fun revertEditorWork(state: MediaPreviewState): MediaPreviewState {
    val reverted = withCropAspect(withEditorWork(state, ImageEdit()), CropAspect.Free, frameAspect = 1f)
    return reverted.editor?.let { reverted.copy(editor = it.copy(redo = emptyList())) } ?: reverted
}

/** A finished stroke. Clears Redo: what was undone no longer follows on from what is there. */
internal fun addEditorStroke(state: MediaPreviewState, stroke: PenStroke): MediaPreviewState {
    val editor = state.editor ?: return state
    if (editor.saving) return state
    return state.copy(editor = editor.copy(work = editor.work.copy(strokes = editor.work.strokes + stroke), redo = emptyList(), saveFailed = false))
}

/** Takes the newest stroke off and keeps it for Redo. */
internal fun undoEditorStroke(state: MediaPreviewState): MediaPreviewState {
    val editor = state.editor ?: return state
    val last = editor.work.strokes.lastOrNull() ?: return state
    if (editor.saving) return state
    return state.copy(editor = editor.copy(work = editor.work.copy(strokes = editor.work.strokes.dropLast(1)), redo = editor.redo + last))
}

/** Puts back the stroke Undo took most recently. */
internal fun redoEditorStroke(state: MediaPreviewState): MediaPreviewState {
    val editor = state.editor ?: return state
    val next = editor.redo.lastOrNull() ?: return state
    if (editor.saving) return state
    return state.copy(editor = editor.copy(work = editor.work.copy(strokes = editor.work.strokes + next), redo = editor.redo.dropLast(1)))
}

internal fun withPen(state: MediaPreviewState, color: Int? = null, size: PenSize? = null): MediaPreviewState {
    val editor = state.editor ?: return state
    return state.copy(editor = editor.copy(penColor = color ?: editor.penColor, penSize = size ?: editor.penSize))
}

internal fun withEditorTool(state: MediaPreviewState, tool: EditorTool): MediaPreviewState =
    state.editor?.let { state.copy(editor = it.copy(tool = tool)) } ?: state

/** Moves the crop window — what every handle and the frame drag land on. */
internal fun withEditorCrop(state: MediaPreviewState, crop: CropRect): MediaPreviewState {
    val editor = state.editor ?: return state
    return withEditorWork(state, editor.work.copy(crop = crop))
}

/**
 * Picks the ratio the frame keeps. A locked ratio shrinks the current window to that ratio around
 * its centre ([fitWithin]) on the turned photo (pixel aspect [frameAspect]), so choosing Square
 * visibly squares the crop the user has rather than waiting for the next drag or replacing it.
 * Free changes nothing but the lock.
 */
internal fun withCropAspect(state: MediaPreviewState, aspect: CropAspect, frameAspect: Float): MediaPreviewState {
    val editor = state.editor ?: return state
    if (editor.saving) return state
    val ratio = lockedRatio(aspect, frameAspect)
    val work = if (ratio == null) editor.work else editor.work.copy(crop = fitWithin(editor.work.crop, ratio, frameAspect))
    return state.copy(editor = editor.copy(aspect = aspect, work = work, saveFailed = false))
}

/** Reset: the whole photo, and the lock off. */
internal fun resetEditorCrop(state: MediaPreviewState): MediaPreviewState =
    withCropAspect(withEditorCrop(state, CropRect.FULL), CropAspect.Free, frameAspect = 1f)

/** Done has started its render. */
internal fun editorSaving(state: MediaPreviewState): MediaPreviewState =
    state.editor?.let { state.copy(editor = it.copy(saving = true, saveFailed = false)) } ?: state

/** Done's render threw; the editor stays open on the same spec so the user can try again or leave. */
internal fun editorSaveFailed(state: MediaPreviewState): MediaPreviewState =
    state.editor?.let { state.copy(editor = it.copy(saving = false, saveFailed = true)) } ?: state

/**
 * The result of landing an edit: the new state, and the edited copy it superseded — bytes the app
 * wrote that nothing points at any more, which the caller deletes.
 */
internal data class AppliedPhotoEdit(
    val state: MediaPreviewState,
    val superseded: PendingAttachment?,
)

/**
 * Lands an edit on the pick [localId] and closes the editor. [edited] is the freshly rendered
 * copy, or null for an identity [edit] — which restores the original instead of keeping a copy of
 * it. Returns [state] untouched (and nothing superseded) if the pick is no longer on the preview.
 */
internal fun applyPhotoEdit(
    state: MediaPreviewState,
    localId: String,
    edit: ImageEdit,
    edited: PendingAttachment?,
): AppliedPhotoEdit {
    val index = state.picks.indexOfFirst { it.localId == localId }
    if (index < 0) return AppliedPhotoEdit(state, superseded = null)
    val current = state.picks[index]
    val original = state.originals[localId] ?: current
    val superseded = if (localId in state.edits) current else null
    val next = if (edit.isIdentity || edited == null) {
        state.copy(
            picks = state.picks.toMutableList().also { it[index] = original },
            originals = state.originals - localId,
            edits = state.edits - localId,
            editor = null,
        )
    } else {
        state.copy(
            picks = state.picks.toMutableList().also { it[index] = edited.copy(localId = localId) },
            originals = state.originals + (localId to original),
            edits = state.edits + (localId to edit),
            editor = null,
        )
    }
    return AppliedPhotoEdit(next, superseded)
}

/**
 * Leaving the preview (the top-bar arrow or system Back) never closes it outright — it raises the
 * confirm instead, since every pick still staged here is real work (a re-pick, not an undo) with
 * nowhere else it survives. Unconditional: this runs whenever the preview is open at all, and
 * [MediaPreviewState.picks] is never empty while it is (see [mediaPreviewFor], [removeCurrentPick]).
 */
internal fun requestDiscard(state: MediaPreviewState): MediaPreviewState =
    state.copy(discardPending = true)

/** Keep editing — drops the pending confirm, leaving picks and page exactly as found. */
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
