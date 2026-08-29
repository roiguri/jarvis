package com.jarvis.app.messaging

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Block
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.UnknownBlock
import com.jarvis.app.ui.richtext.markdownToPlainText

/**
 * One notification's title/body, before either becomes the [android.app.Notification.Builder]
 * fields or an icon — the whole precedence decision lives here so [Notifier] only has to build
 * what this says. [markdown] tells [Notifier] whether [body] is the message's own prose (runs
 * through [com.jarvis.app.ui.richtext.markdownToPlainText]) or one of this file's own literal
 * labels, which carry no syntax to strip.
 */
internal data class NotificationContent(val title: String?, val body: String, val markdown: Boolean)

private const val CONFIRMATION_TITLE = "Jarvis needs your confirmation"
private const val FORM_TITLE = "Jarvis needs your input"
private const val UNKNOWN_BLOCK_SUMMARY_FALLBACK = "Jarvis sent an update"
private const val ATTACHMENT_FILENAME_FALLBACK = "Attachment"

/**
 * What a message becomes in the shade — precedence **text → attachments → block**, matching
 * how the thread itself stacks the three (architecture §5, *Composing a message*: render order
 * is layout, not contract, but text-then-attachments-then-blocks is the one this app picked).
 * `null` means there is nothing to say: no text, no attachment, no block — the same silent skip
 * [Notifier] already gave a blank-text message before this file existed.
 */
internal object NotificationBody {
    fun forMessage(message: Message): NotificationContent? {
        if (message.text.isNotBlank()) return NotificationContent(title = null, body = message.text, markdown = true)
        attachmentsBody(message.attachments)?.let { return NotificationContent(title = null, body = it, markdown = false) }
        blockBody(message.blocks.firstOrNull())?.let { (title, body) ->
            return NotificationContent(title = title, body = body, markdown = false)
        }
        return null
    }

    /**
     * One conversation-card line for [message] — `null` on the same nothing-to-say messages
     * [forMessage] already skips. `Notification.MessagingStyle` ignores `setContentTitle`
     * outright, so a block's own title has nowhere left to render as a title; folded into the
     * line itself instead (`"$title: $body"`), plain text like the rest of this file's synthesised
     * labels. Text and attachment lines carry no title to fold ([forMessage] already returns
     * `null` for those), so they degrade to the plain body, markdown-reduced the same way
     * [Notifier] used to reduce it per message.
     */
    fun lineFor(message: Message): CharSequence? {
        val content = forMessage(message) ?: return null
        val body = if (content.markdown) markdownToPlainText(content.body) else content.body
        val line = content.title?.let { "$it: $body" } ?: body
        return attachmentMarker(message)?.let { "$it $line" } ?: line
    }

    /**
     * The mark a line needs so it does not silently under-report what arrived — `null` unless
     * [message] carries **both** words and attachments.
     *
     * Text wins the line ([forMessage]'s precedence), which is right — the agent's own words beat
     * a synthesised label. But it left a captioned attachment invisible: a message with a photo
     * and a sentence read exactly like a message with only the sentence, so the shade said less
     * than had actually arrived. An attachment-derived line needs no mark, since it already *is*
     * the attachment's own label; only a line the text won does.
     *
     * Same kind precedence and same symbols [attachmentsBody] uses, deliberately — one taxonomy,
     * so `"📷"` means the same thing whether it leads a caption or a label.
     */
    private fun attachmentMarker(message: Message): String? {
        if (message.text.isBlank()) return null
        val attachments = message.attachments
        if (attachments.isEmpty()) return null
        if (imageAttachments(attachments).isNotEmpty()) return "📷"
        if (attachments.any { it.kind == "audio" }) return "🎤"
        return "📎"
    }

    /**
     * The one attachment worth an inline picture for [message]'s own card line, or `null` when
     * that line isn't a bare "📷 Photo" line — text still wins over attachments ([forMessage]'s
     * own precedence), and two or more images fold into one summary line rather than a picture
     * (`push.md` §15). `internal` so [Notifier] can ask the question without duplicating
     * [attachmentsBody]'s own image-counting.
     */
    fun imageAttachmentFor(message: Message): Attachment? {
        if (message.text.isNotBlank()) return null
        return imageAttachments(message.attachments).singleOrNull()
    }

    private fun imageAttachments(attachments: List<Attachment>) = attachments.filter { it.kind == "image" }

    /**
     * Attachments read **by kind**, not by list position — a bundle a real producer sends today
     * is always one kind at a time (a Photo Picker grab, a single voice note, a single file), so
     * this picks the first kind present in image → audio → file priority rather than the exact
     * mix a future multi-kind send might carry; there is nothing in the design brief that rules
     * on a mixed bundle, and this reads as the least surprising default until one does.
     */
    private fun attachmentsBody(attachments: List<Attachment>): String? {
        if (attachments.isEmpty()) return null
        val images = imageAttachments(attachments).size
        if (images == 1) return "📷 Photo"
        if (images >= 2) return "📷 $images photos"
        if (attachments.any { it.kind == "audio" }) return "🎤 Voice message"
        val file = attachments.first { it.kind != "image" && it.kind != "audio" }
        val filename = file.filename?.takeIf { it.isNotBlank() } ?: ATTACHMENT_FILENAME_FALLBACK
        return "📎 $filename"
    }

    /**
     * [ConfirmationBlock] and [FormBlock] are decoded structurally, so both read their own
     * structured fields: [CONFIRMATION_TITLE] always as the title, naming what kind of decision
     * this is, and [com.jarvis.app.data.model.ConfirmationPayload.body] — the question itself —
     * as the body, the same field the in-app card renders. Reading the question here is no
     * longer a choice this file makes alone: the notification is already `VISIBILITY_PUBLIC`,
     * so every other kind's full body already reaches the lock screen — withholding just this
     * one behind a fixed line was the exception, not the default. Falls back to `summary` only
     * if `body` itself is ever blank, same shape as the unknown-block fallback below.
     *
     * A [FormBlock] gets [FORM_TITLE] — a form asks for something, so the shade has to say which
     * kind of asking this is, the same reason a confirmation names itself — over its own `summary`,
     * which is the one line in the payload written to describe the whole form. `title` is the
     * fallback rather than a generic sentence: it is required by the contract, so there is always a
     * real word to use.
     *
     * Everything else this app has no renderer for — `card`/`buttons`, and any kind a future hub
     * adds — decodes to [UnknownBlock], where only `kind` and `summary` exist to read: neither the
     * card nor the buttons is structurally decoded, so the block's own type is the one readable
     * title available (`kind` capitalised — "Card", "Buttons", or whatever a later kind is named)
     * and its `summary` is the body, falling back to a generic line only when `summary` itself is
     * blank (the contract requires it, but a block that failed to decode at all still degrades here
     * with [UnknownBlock.summary] `null` — [com.jarvis.app.data.model.BlockSerializer]'s own
     * leniency, honoured rather than crashing on).
     */
    private fun blockBody(block: Block?): Pair<String?, String>? = when (block) {
        null -> null
        is ConfirmationBlock -> {
            val body = block.payload.body.takeIf { it.isNotBlank() } ?: block.summary
            CONFIRMATION_TITLE to body
        }
        is FormBlock -> {
            val body = block.summary.takeIf { it.isNotBlank() } ?: block.payload.title
            FORM_TITLE to body
        }
        is UnknownBlock -> {
            val title = block.kind.replaceFirstChar { it.uppercaseChar() }
            val body = block.summary?.takeIf { it.isNotBlank() } ?: UNKNOWN_BLOCK_SUMMARY_FALLBACK
            title to body
        }
    }
}
