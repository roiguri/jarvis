package com.jarvis.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One inline attachment on a message — bytes, not interaction (architecture §5). Decoded
 * straight off the wire (`MessageDto.attachments`) and carried unchanged into [Message] and
 * the cache: unlike `role`, nothing here needs a domain-side transform, so one shape serves
 * the wire, the domain type, and Room's stored copy alike.
 *
 * [kind] mirrors the wire string (`"image"|"audio"|"file"`) rather than a typed enum — the
 * kind→cell mapping switches on it directly, and an unrecognised value (a future kind an old
 * APK doesn't know yet) still round-trips and degrades to the same placeholder a known
 * non-image kind gets, never a decode failure.
 *
 * [width]/[height]/[blurPreview] are optional, uploader-computed passthrough the hub never
 * inspects (architecture §4) — an uploader that omits them leaves the client to degrade to
 * placeholder-then-measure for that one image, never a hard error. [blurPreview] is base64
 * bytes of a tiny downscaled thumbnail (architecture §5), not a perceptual hash.
 *
 * [size] is the hub's own byte count, always present. [filename] is captured from the
 * uploading multipart part and may be absent (an uploader that omits it, or a bare byte
 * stream with none to give) — the file chip then falls back to a type-based name (§7b),
 * never a blank one.
 *
 * [durationMs] is optional, uploader-computed passthrough for the audio kind, the same
 * contract as [width]/[height] — it seeds the voice player's total-duration label before the
 * clip is even downloaded, and the player falls back to the decoded duration `MediaPlayer`
 * itself reports only when this is absent.
 */
@Serializable
data class Attachment(
    val id: String,
    val kind: String,
    @SerialName("mime_type") val mimeType: String,
    val size: Int,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("blur_preview") val blurPreview: String? = null,
    val filename: String? = null,
    @SerialName("duration_ms") val durationMs: Int? = null,
)
