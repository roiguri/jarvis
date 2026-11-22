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
 * It follows the hub's rules so the two read alike: when attachments are present their summary
 * prefixes any words (`Photo · caption`, `3 photos · caption`, `lab.pdf · caption`, `3 files`),
 * otherwise the plain text on one line, else the block's summary, else `Message` — never blank —
 * and the first photo or video as the thumbnail.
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
    if (message.attachments.isNotEmpty()) {
        val label = attachmentsLabel(message.attachments)
        return capped(if (words.isNotEmpty()) "$label · $words" else label)
    }
    if (words.isNotEmpty()) return words
    val summary = message.blocks.firstOrNull()?.summary?.let(::oneLine).orEmpty()
    if (summary.isNotEmpty()) return summary
    return "Message"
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

private fun attachmentsLabel(attachments: List<Attachment>): String {
    if (attachments.size == 1) return singleAttachmentLabel(attachments[0])
    var photos = 0
    var videos = 0
    var audios = 0
    var files = 0
    for (attachment in attachments) {
        when {
            attachment.kind == "image" -> photos++
            isVideo(attachment) -> videos++
            attachment.kind == "audio" -> audios++
            else -> files++
        }
    }
    return buildList {
        if (photos > 0) add(if (photos == 1) "1 photo" else "$photos photos")
        if (videos > 0) add(if (videos == 1) "1 video" else "$videos videos")
        if (audios > 0) add(if (audios == 1) "1 voice note" else "$audios voice notes")
        if (files > 0) add(if (files == 1) "1 file" else "$files files")
    }.joinToString(", ")
}

private fun singleAttachmentLabel(attachment: Attachment): String = when {
    attachment.kind == "image" -> "Photo"
    isVideo(attachment) -> "Video"
    attachment.kind == "audio" -> "Voice note"
    else -> attachment.filename?.takeIf { it.isNotBlank() } ?: "File"
}

/** Who the quote's header names. */
internal fun quoteAuthor(quote: ReplyQuote): String = if (quote.role == "user") "You" else "Jarvis"
