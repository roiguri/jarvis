package com.jarvis.app.messaging

import com.jarvis.app.data.model.Message
import com.jarvis.app.ui.richtext.markdownToPlainText

/**
 * What a message reduces to on one plain line — the notification card's line and the pinned
 * surfaces' preview are the same sentence, so the shade and a pin name a message the same way.
 * The precedence and the synthesised labels live in [NotificationBody]; this adds only the
 * reduction to a single plain-text line.
 */
internal object MessageLine {
    /**
     * One line for [message] — `null` on the same nothing-to-say messages
     * [NotificationBody.forMessage] already skips. `Notification.MessagingStyle` ignores
     * `setContentTitle` outright, so a block's own title has nowhere left to render as a title;
     * folded into the line itself instead (`"$title: $body"`), plain text like the rest of the
     * synthesised labels. Text and attachment lines carry no title to fold, so they degrade to the
     * plain body, markdown-reduced.
     */
    fun of(message: Message): CharSequence? {
        val content = NotificationBody.forMessage(message) ?: return null
        val body = if (content.markdown) markdownToPlainText(content.body) else content.body
        val line = content.title?.let { "$it: $body" } ?: body
        return attachmentMarker(message)?.let { "$it $line" } ?: line
    }

    /**
     * The mark a line needs so it does not silently under-report what arrived — `null` unless
     * [message] carries **both** words and attachments.
     *
     * Text wins the line ([NotificationBody.forMessage]'s precedence), which is right — the
     * agent's own words beat a synthesised label. But it left a captioned attachment invisible: a
     * message with a photo and a sentence read exactly like a message with only the sentence. An
     * attachment-derived line needs no mark, since it already *is* the attachment's own label;
     * only a line the text won does.
     *
     * Same kind precedence and same symbols [NotificationBody]'s attachment label uses,
     * deliberately — one taxonomy, so `"📷"` means the same thing whether it leads a caption or a
     * label.
     */
    private fun attachmentMarker(message: Message): String? {
        if (message.text.isBlank()) return null
        val attachments = message.attachments
        if (attachments.isEmpty()) return null
        if (NotificationBody.imageAttachments(attachments).isNotEmpty()) return "📷"
        if (attachments.any { it.kind == "audio" }) return "🎤"
        return "📎"
    }
}
