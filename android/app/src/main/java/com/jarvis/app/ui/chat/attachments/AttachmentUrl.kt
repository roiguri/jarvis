package com.jarvis.app.ui.chat.attachments

/**
 * The attachment fetch URL, formed client-side from `base_url` + the attachment id
 * (architecture §6) — the wire never carries a `url` field for an attachment to read.
 */
internal fun attachmentUrl(baseUrl: String, attachmentId: String): String =
    "${baseUrl.trimEnd('/')}/v1/attachments/$attachmentId"
