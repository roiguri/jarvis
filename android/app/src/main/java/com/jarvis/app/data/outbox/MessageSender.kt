package com.jarvis.app.data.outbox

import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.chat.MessagesApi
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.runBlocking

/** The result of one send attempt, in the outbox's terms. */
enum class SendOutcome {
    /** The hub accepted it; the cache row is now SENT. */
    Sent,

    /** The hub answered and refused (a non-2xx); the row is FAILED and waits for a manual retry. */
    Rejected,

    /** No clean answer — a timeout, an unreachable host, an unreadable body. Try again later. */
    Deferred,
}

/**
 * One send, reconciled into the cache. [SendWorker] is a thin WorkManager shell over this;
 * the logic lives here so it can be tested against a real cache without WorkManager.
 *
 * The outcome mapping is the whole design:
 * - **2xx** → adopt the returned row. Its `client_msg_id` reconciles it onto the queued
 *   row — never a duplicate — and the row goes SENT.
 * - **a 4xx** → the hub understood and refused → FAILED, waiting on the user. Offline never
 *   lands here: WorkManager's network constraint holds the work until there is a connection,
 *   so a queued send that cannot run stays QUEUED, not FAILED. That reversal is architecture
 *   §4 — a message is a command, and a late one is worse than a re-sent one.
 * - **a 5xx, or no clean answer** (timeout, unreachable, unparseable body) → deferred; the
 *   hub broke or never answered, so the row stays QUEUED and WorkManager retries. A replay
 *   is safe — the send is idempotent on the id.
 *
 * ## Attachments upload before the send does, and a retry never repeats a finished part
 *
 * [clientMsgId]'s staged row (read fresh from [cache], never carried in through [SendWorker]'s
 * own input data) holds the pending picks in send order, however many there are — nothing here
 * assumes the list is any particular length. Each one either already carries the hub id an earlier
 * attempt won it ([PendingAttachment.uploadedId]) or does not; only the ones that don't are
 * uploaded here. [MessageCache.recordAttachmentUploaded] persists a part's id the moment it
 * lands — before the next part's upload even starts — so a process death between two attachments
 * loses nothing: the next attempt (a fresh worker, possibly after the app restarted) reads the
 * row again and skips straight past what already finished. Only once every part carries an id
 * does the send itself go out, in the row's own pick order.
 */
class MessageSender(
    private val cache: MessageCache,
    private val api: MessagesApi,
    private val session: SessionRepository,
    private val attachmentSource: AttachmentUploadSource,
    private val blurEncoder: BlurPreviewEncoder,
) {
    suspend fun send(clientMsgId: String, clientTs: String, text: String): SendOutcome {
        val active = session.currentSession() ?: run {
            cache.markFailed(clientMsgId)
            return SendOutcome.Rejected
        }

        val pending = cache.outgoingRow(clientMsgId)?.pendingAttachments.orEmpty()
        val attachmentIds = mutableListOf<String>()
        for (part in pending) {
            val id = part.uploadedId ?: when (val outcome = uploadPart(clientMsgId, active, part)) {
                is UploadStepOutcome.Ready -> {
                    cache.recordAttachmentUploaded(clientMsgId, part.localId, outcome.id)
                    outcome.id
                }
                UploadStepOutcome.Rejected -> {
                    cache.markFailed(clientMsgId)
                    return SendOutcome.Rejected
                }
                UploadStepOutcome.Deferred -> return SendOutcome.Deferred
            }
            attachmentIds += id
        }

        return when (
            val outcome = api.send(active.connection.baseUrl, active.token, clientMsgId, clientTs, text, attachmentIds)
        ) {
            is NetworkOutcome.Success -> {
                cache.adopt(outcome.body)
                SendOutcome.Sent
            }
            is NetworkOutcome.HttpFailure ->
                if (outcome.status in 500..599) {
                    // The hub broke, not refused — a transient server error retries.
                    SendOutcome.Deferred
                } else {
                    cache.markFailed(clientMsgId)
                    SendOutcome.Rejected
                }
            else -> SendOutcome.Deferred
        }
    }

    /** One part's upload. [blurEncoder] only ever runs for an image pick — a file or (later) a
     * voice note has nothing for it to decode, and calling it anyway would just decode garbage
     * into null. */
    private suspend fun uploadPart(
        clientMsgId: String,
        active: ActiveSession,
        part: PendingAttachment,
    ): UploadStepOutcome {
        val blurPreview = if (part.kind == "image") blurEncoder.encode(part.uri) else null
        return when (
            val outcome = api.uploadAttachment(
                baseUrl = active.connection.baseUrl,
                token = active.token,
                mimeType = part.mimeType,
                filename = part.displayName,
                sizeBytes = part.sizeBytes,
                width = part.width,
                height = part.height,
                blurPreview = blurPreview,
                openBytes = { attachmentSource.open(part.uri) },
                onProgress = { fraction ->
                    // Bridges OkHttp's synchronous write callback — it fires from inside the
                    // blocking upload call this coroutine is already suspended on, never on
                    // Main — into the cache's suspend write. Blocking this thread for one small
                    // Room write costs nothing next to the network write it is reporting on.
                    runBlocking { cache.updateAttachmentProgress(clientMsgId, part.localId, fraction) }
                },
            )
        ) {
            is NetworkOutcome.Success -> UploadStepOutcome.Ready(outcome.body.id)
            is NetworkOutcome.HttpFailure ->
                if (outcome.status in 500..599) UploadStepOutcome.Deferred else UploadStepOutcome.Rejected
            else -> UploadStepOutcome.Deferred
        }
    }

    private sealed interface UploadStepOutcome {
        data class Ready(val id: String) : UploadStepOutcome
        data object Rejected : UploadStepOutcome
        data object Deferred : UploadStepOutcome
    }
}
