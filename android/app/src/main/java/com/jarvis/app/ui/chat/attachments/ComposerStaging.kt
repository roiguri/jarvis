package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.MAX_ATTACHMENTS_PER_MESSAGE
import com.jarvis.app.data.model.PendingAttachment

/**
 * What one staging attempt accepted, and everything it turned away — the whole of what a producer
 * has to say out loud (§7b). Every producer gets the same shape back, so the refusal wording is
 * written once rather than per picker.
 *
 * [droppedByCap] is filled in after staging, since only the staged list knows how much room was
 * left; the other two are decided before anything is staged at all.
 */
internal data class StagingOutcome(
    val accepted: List<PendingAttachment>,
    val unsupported: List<PendingAttachment> = emptyList(),
    val oversized: List<PendingAttachment> = emptyList(),
    val droppedByCap: Int = 0,
    /**
     * Whether the request's own text was taken as a media preview's caption. **The caller cannot
     * work this out from the landing**, which is what it used to do: a preview-landing share opens
     * a fresh preview *or* adds to one already open, and only the first always claims the text. A
     * `false` here means those words still belong to the caller — dropping them because a preview
     * was involved is how a share silently loses its message (§7b).
     */
    val textLandedAsCaption: Boolean = false,
) {
    val hasRefusals: Boolean
        get() = unsupported.isNotEmpty() || oversized.isNotEmpty() || droppedByCap > 0
}

/**
 * Splits [picks] into what may be staged and what is refused before it ever stages — the mime
 * check first, then the byte cap over whatever survived it, so a pick that fails both is named
 * for its type rather than its size.
 *
 * Both rules are asked of [unsupportedMimePick] and [oversizedPick] one pick at a time rather
 * than re-expressed here: they are the same two predicates the send FAB and the pick paths
 * already answer to, and a second phrasing of a rule is a second thing to drift.
 *
 * **This runs for a chip-row staging and not for a media one**, which is inherited rather than
 * chosen: a media pick is refused later, at the preview's own send FAB, while a Files pick is
 * refused here at pick time. SAF opens with an arbitrary mime filter — a pick can be a `.zip` or
 * an `.apk` — where the Photo Picker and the camera only ever hand back a type the allowlist
 * already accepts.
 */
internal fun partitionSendable(
    picks: List<PendingAttachment>,
    allowlist: Set<String>,
    maxBytes: Long,
): StagingOutcome {
    val (supported, unsupported) = picks.partition { unsupportedMimePick(listOf(it), allowlist) == null }
    val (accepted, oversized) = supported.partition { oversizedPick(listOf(it), maxBytes) == null }
    return StagingOutcome(accepted = accepted, unsupported = unsupported, oversized = oversized)
}

/**
 * Everything an outcome has to say out loud (§7b), in the order the refusals themselves happen:
 * what the hub would not accept, then what is too large for it, then what there was no room for.
 *
 * One wording however the picks arrived — a picker speaks these as toasts on the spot, a share
 * queues them for whichever surface is on screen by the time it is judged. A second copy of this
 * list is a second copy to drift.
 */
internal fun refusalMessages(outcome: StagingOutcome, maxBytes: Long): List<String> = buildList {
    if (outcome.unsupported.isNotEmpty()) add(unsupportedMimeMessage(outcome.unsupported))
    if (outcome.oversized.isNotEmpty()) add(oversizedMessage(outcome.oversized, maxBytes))
    if (outcome.droppedByCap > 0) {
        add("Only up to $MAX_ATTACHMENTS_PER_MESSAGE files can be attached to one message")
    }
}

/**
 * The toast text for picks refused by the byte cap — the size mirror of [unsupportedMimeMessage],
 * naming the file rather than reporting that "some files were too large" (§7b). Never called with
 * an empty list; a caller only reaches for this once [partitionSendable] has put something in it.
 */
internal fun oversizedMessage(oversized: List<PendingAttachment>, maxBytes: Long): String {
    val first = oversized.first().displayName ?: "A file"
    val extra = if (oversized.size > 1) " (+${oversized.size - 1} more)" else ""
    val verb = if (oversized.size > 1) "are" else "is"
    return "$first$extra $verb over the ${formatAttachmentSize(maxBytes.toInt())} limit"
}
