package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.ReplyThumbnail
import com.jarvis.app.ui.richtext.parseAndCache
import com.jarvis.app.ui.richtext.plainTextOfBlocks

/** The longest excerpt a quote carries; the hub caps its own snapshot at the same length. */
internal const val QUOTE_EXCERPT_MAX_CHARS = 300

/**
 * The quote a reply to [message] starts with — what the composer's inset draws, and what the
 * queued bubble draws until the hub's own snapshot replaces it. `null` for a message the hub has
 * not accepted: a reply is addressed by hub id, which an unsent row does not have.
 *
 * It follows the hub's rules so the two read alike: the message's words as plain text on one
 * line (`Photo · caption` when it carries a photo or video), else its block's summary, else a name
 * for what the attachment is — never blank — and the first photo or video as the thumbnail.
 */
internal fun replyQuoteOf(message: CachedMessage): ReplyQuote? {
    val serverId = message.serverId ?: return null
    return ReplyQuote(
        id = serverId,
        role = message.role,
        excerpt = quoteExcerpt(message),
        thumbnail = quoteThumbnail(message.attachments),
    )
}

private fun quoteExcerpt(message: CachedMessage): String {
    val words = oneLine(plainTextOfBlocks(parseAndCache(message.localId, message.text)))
    val media = message.attachments.firstOrNull { it.kind == "image" || isVideo(it) }
    if (media != null) {
        val label = attachmentLabel(media)
        return capped(if (words.isNotEmpty()) "$label · $words" else label)
    }
    if (words.isNotEmpty()) return words
    val summary = message.blocks.firstOrNull()?.summary?.let(::oneLine).orEmpty()
    if (summary.isNotEmpty()) return summary
    return message.attachments.firstOrNull()?.let(::attachmentLabel) ?: "Message"
}

private fun oneLine(text: String): String =
    capped(text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" "))

private fun capped(line: String): String =
    if (line.length > QUOTE_EXCERPT_MAX_CHARS) line.take(QUOTE_EXCERPT_MAX_CHARS - 1).trimEnd() + "…" else line

private fun isVideo(attachment: Attachment) = attachment.mimeType.startsWith("video/", ignoreCase = true)

private fun quoteThumbnail(attachments: List<Attachment>): ReplyThumbnail? {
    val media = attachments.firstOrNull { it.kind == "image" || isVideo(it) } ?: return null
    return ReplyThumbnail(
        attachmentId = media.id,
        kind = if (media.kind == "image") ReplyThumbnail.KIND_IMAGE else ReplyThumbnail.KIND_VIDEO,
        blurPreview = media.blurPreview,
    )
}

private fun attachmentLabel(attachment: Attachment): String = when {
    attachment.kind == "image" -> "Photo"
    isVideo(attachment) -> "Video"
    attachment.kind == "audio" -> "Voice note"
    else -> attachment.filename ?: "File"
}

/** Who the quote's header names. */
internal fun quoteAuthor(quote: ReplyQuote): String = if (quote.role == "user") "You" else "Jarvis"
