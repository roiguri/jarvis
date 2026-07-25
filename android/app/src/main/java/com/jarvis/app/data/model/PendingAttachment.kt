package com.jarvis.app.data.model

/**
 * One image picked for an outbound message, staged in the fullscreen preview before any upload
 * begins. [uri] is the picker's own `content://` string — [android.net.Uri] has no direct
 * equality-friendly storage need here, and a string is all any reader needs; the bytes are
 * opened fresh from it whenever something actually reads them, never held open across a pick.
 *
 * [width]/[height] are decoded off the picked image's header up front
 * ([com.jarvis.app.ui.chat.attachments.PendingAttachmentFactory]), so the preview can lay out its
 * carousel slide without a full bitmap decode; null when decoding failed, the same
 * placeholder-then-measure degrade a wire image missing its own dimensions gets.
 */
data class PendingAttachment(
    val localId: String,
    val uri: String,
    val mimeType: String,
    val kind: String,
    val displayName: String?,
    val width: Int?,
    val height: Int?,
)

/** How many attachments one outbound message may carry — mirrors the hub's own per-message cap. */
const val MAX_ATTACHMENTS_PER_MESSAGE = 10

/** The wire `kind` a mime type maps to — mirrors the hub's own mime→kind mapping, so a pick is
 * labelled the same way the hub would label it back once uploaded. */
fun attachmentKindForMime(mimeType: String): String = when {
    mimeType.startsWith("image/") -> "image"
    mimeType.startsWith("audio/") -> "audio"
    else -> "file"
}

/** Truncates a raw picker result to [MAX_ATTACHMENTS_PER_MESSAGE] before any per-pick work runs —
 * cheaper to drop the tail here than to pay for bounds-decoding and permission-persisting on
 * picks that would only be dropped afterward anyway. */
internal fun <T> capPicks(picks: List<T>): List<T> = picks.take(MAX_ATTACHMENTS_PER_MESSAGE)
