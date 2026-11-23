package com.jarvis.app.data.outbox

import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.ReplyQuote
import java.util.UUID

/**
 * Stage one outbound row and hand it to the outbox — the one path every send funnels through,
 * whatever produced it: a bare text message, a media-preview bundle, or a composer's own staged
 * documents. [MessageSender] only ever needs "one row, however many parts", never a kind-specific
 * fork.
 *
 * Suspends without launching its own coroutine, so the caller's scope decides what a send's
 * lifetime is — cancellable with a screen, or outliving one, whichever the caller needs.
 */
class MessageSubmitter(
    private val cache: MessageCache,
    private val outbox: Outbox,
) {
    suspend fun stageAndEnqueue(
        text: String,
        pendingAttachments: List<PendingAttachment> = emptyList(),
        replyTo: ReplyQuote? = null,
    ) {
        val clientMsgId = UUID.randomUUID().toString()
        // The quote rides the staged row, not the work request: the outbox reads the target id
        // back from the row, the same way it reads the pending attachments.
        val row = cache.stageOutgoing(clientMsgId, text, pendingAttachments, replyTo)
        // The staged row's createdAt is the compose time — the client_ts sent to the hub.
        outbox.enqueue(clientMsgId = clientMsgId, clientTs = row.createdAt, text = text)
    }
}
