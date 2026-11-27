package com.jarvis.app.data.model

import kotlinx.serialization.Serializable

/**
 * One attachment picked for an outbound message, staged in the fullscreen preview before any
 * upload begins. [uri] is the picker's own `content://` string — [android.net.Uri] has no direct
 * equality-friendly storage need here, and a string is all any reader needs; the bytes are
 * opened fresh from it whenever something actually reads them, never held open across a pick.
 *
 * [width]/[height] are decoded off the picked image's header up front
 * ([com.jarvis.app.ui.chat.attachments.PendingAttachmentFactory]), so the preview can lay out its
 * carousel slide without a full bitmap decode; null when decoding failed, the same
 * placeholder-then-measure degrade a wire image missing its own dimensions gets. [sizeBytes] is
 * the provider's own byte count, when it offers one — what the send FAB's size pre-check and the
 * upload's own `Content-Length` both read; null degrades to skipping the pre-check for that pick
 * (the hub's own cap still catches it).
 *
 * Persisted on the staged [com.jarvis.app.data.cache.CachedMessage] row
 * (`pendingAttachments`, `@Serializable` for its Room JSON converter) — what lets the queued
 * bubble render the local pick immediately and lets a WorkManager retry resume a send that only
 * got partway through uploading. [uploadedId] is null until this one part's upload finishes —
 * the field a retried send checks before re-uploading anything already on the hub. [progress] is
 * the upload's own live fraction, for the queued bubble's ring; it has nothing to resume and is
 * never read once [uploadedId] is set.
 *
 * [durationMs] is a voice note's own elapsed recording time — uploader-computed passthrough like
 * [width]/[height], measured at the moment capture stopped rather than decoded, so it costs
 * nothing to have on hand before any upload begins. A video carries its length here too, read
 * off the file when it is picked.
 *
 * [blurPreview] is set only for a video, from a frame taken when it was picked or trimmed: the
 * poster the queued bubble and the preview already needed, so the upload reuses it rather than
 * opening the video a second time. An image's is still made at upload ([com.jarvis.app.data.outbox.BlurPreviewEncoder]),
 * so picking a photo never pays for it.
 */
@Serializable
data class PendingAttachment(
    val localId: String,
    val uri: String,
    val mimeType: String,
    val kind: String,
    val displayName: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val sizeBytes: Long? = null,
    val uploadedId: String? = null,
    val progress: Float? = null,
    val durationMs: Int? = null,
    val blurPreview: String? = null,
)

/** How many attachments one outbound message may carry — mirrors the hub's own per-message cap. */
const val MAX_ATTACHMENTS_PER_MESSAGE = 10

/**
 * The hub's own per-attachment byte cap (`DEFAULT_ATTACHMENT_MAX_BYTES`, `config.py`) — mirrored
 * here rather than fetched: nothing on the wire exposes hub config for a client to read at
 * runtime, so the send FAB's own pre-check (`oversizedPick`) needs its own copy of the number to
 * refuse a too-large pick before spending a slow uplink proving what the hub would reject anyway.
 * Same "value corroborated, not copied" treatment [MAX_ATTACHMENTS_PER_MESSAGE] already gets.
 */
const val ATTACHMENT_MAX_BYTES = 50L * 1024 * 1024

/**
 * The hub's own mime allowlist (`DEFAULT_ATTACHMENT_MIME_ALLOWLIST`, `config.py`) — mirrored here
 * for the same reason [ATTACHMENT_MAX_BYTES] is: nothing on the wire exposes hub config for a
 * client to read at runtime. **The hub is the one place this is actually enforced** — widening
 * this set changes nothing there; it would only teach the client to stage a pick the hub still
 * refuses. What this buys is [com.jarvis.app.ui.chat.attachments.unsupportedMimePick]'s pick-time
 * refusal: naming an unsupported type before it spends an upload finding out the hard way, the
 * same shape [ATTACHMENT_MAX_BYTES]'s own pre-check already takes with size.
 */
val ATTACHMENT_MIME_ALLOWLIST: Set<String> = setOf(
    "image/jpeg",
    "image/png",
    "image/webp",
    "image/gif",
    "audio/ogg",
    "video/mp4",
    "video/webm",
    "application/pdf",
)

/** A video is a `file` on the wire and media in the app — told apart by its type alone, the same
 * rule the agent's router uses (ARCH §5). */
fun isVideoMime(mimeType: String): Boolean = mimeType.startsWith("video/")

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
