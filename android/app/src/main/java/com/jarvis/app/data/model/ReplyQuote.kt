package com.jarvis.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The message a reply answers, frozen at send time (`meta.reply_to` on the wire). The hub builds
 * it from the original and the bubble draws from it alone, so a quote needs no copy of the
 * original in the cache: a reply whose original was never loaded here still shows its card.
 *
 * [role] is the wire string (`"user"` / `"assistant"`) and picks the header — `You` or `Jarvis`.
 * [excerpt] is plain text and never blank. A client-side reply is staged with a quote built from
 * the cached original ([replyQuoteOf]) so the composer and the queued bubble have something to
 * draw; the hub's own replaces it when the send is confirmed.
 */
@Serializable
data class ReplyQuote(
    val id: Int,
    val role: String,
    val excerpt: String,
    val thumbnail: ReplyThumbnail? = null,
)

/**
 * The one picture a quote draws. A photo is fetched by [attachmentId] like any inline image; a
 * video has no image to fetch, so it draws from [blurPreview] — the first-frame still the
 * uploader embedded — under a play mark.
 */
@Serializable
data class ReplyThumbnail(
    @SerialName("attachment_id") val attachmentId: String,
    val kind: String,
    @SerialName("blur_preview") val blurPreview: String? = null,
) {
    val isVideo: Boolean get() = kind == KIND_VIDEO

    companion object {
        const val KIND_IMAGE = "image"
        const val KIND_VIDEO = "video"
    }
}
