package com.jarvis.app.data.outbox

import com.jarvis.app.data.audio.RecordedAudioCache
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.chat.MessagesApi
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.runBlocking
import java.io.FileNotFoundException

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
 *
 * ## A sent attachment's own bytes never make the round trip back
 *
 * The instant an `audio` or `file` part's upload lands, [recordedAudioCache] or [sentFileCache]
 * gets its bytes straight into the same cache a download would have written to — so the
 * confirmed cell finds them already sitting there and never re-fetches what the phone just sent.
 * **Both promoters ask the same question, and it is about ownership rather than kind:** bytes this
 * app wrote — a recorded take, a share it copied in — are *moved*, because there is no second
 * owner to leave a copy for and a copy left behind is one nothing can later reclaim. Bytes behind
 * a SAF grant are read and *copied*, since the app never owned that location. An `image` part needs
 * neither: Coil already cached it to render the bubble. Both are best-effort by construction
 * (neither ever throws): the hub already has the bytes, so a failure costs nothing but that one
 * shortcut. `docs/design/attachments.md` carries why the move is a correctness rule and not thrift.
 */
class MessageSender(
    private val cache: MessageCache,
    private val api: MessagesApi,
    private val session: SessionRepository,
    private val attachmentSource: AttachmentUploadSource,
    private val blurEncoder: BlurPreviewEncoder,
    private val recordedAudioCache: RecordedAudioCache,
    private val sentFileCache: SentFileCache,
) {
    suspend fun send(clientMsgId: String, clientTs: String, text: String): SendOutcome {
        val active = session.currentSession() ?: run {
            cache.markFailed(clientMsgId)
            return SendOutcome.Rejected
        }

        val staged = cache.outgoingRow(clientMsgId)
        val pending = staged?.pendingAttachments.orEmpty()
        val attachmentIds = mutableListOf<String>()
        for (part in pending) {
            val id = part.uploadedId ?: when (val outcome = uploadPart(clientMsgId, active, part)) {
                is UploadStepOutcome.Ready -> {
                    cache.recordAttachmentUploaded(clientMsgId, part.localId, outcome.attachment.id)
                    when (part.kind) {
                        "audio" -> recordedAudioCache.promote(part.uri, outcome.attachment)
                        "file" -> sentFileCache.promote(part.uri, outcome.attachment)
                    }
                    outcome.attachment.id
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
            val outcome = api.send(
                active.connection.baseUrl,
                active.token,
                clientMsgId,
                clientTs,
                text,
                attachmentIds,
                replyTo = staged?.replyTo?.id,
            )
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

    /** One part's upload. [blurEncoder] only ever runs for an image pick — a file or a voice note
     * has nothing for it to decode, and calling it anyway would just decode garbage into null. A
     * video brings its own, made from a frame when it was picked. */
    private suspend fun uploadPart(
        clientMsgId: String,
        active: ActiveSession,
        part: PendingAttachment,
    ): UploadStepOutcome {
        val blurPreview = part.blurPreview ?: if (part.kind == "image") blurEncoder.encode(part.uri) else null
        val outcome = try {
            api.uploadAttachment(
                baseUrl = active.connection.baseUrl,
                token = active.token,
                mimeType = part.mimeType,
                filename = part.displayName,
                sizeBytes = part.sizeBytes,
                width = part.width,
                height = part.height,
                blurPreview = blurPreview,
                durationMs = part.durationMs,
                openBytes = { attachmentSource.open(part.uri) },
                onProgress = { fraction ->
                    // Bridges OkHttp's synchronous write callback — it fires from inside the
                    // blocking upload call this coroutine is already suspended on, never on
                    // Main — into the cache's suspend write. Blocking this thread for one small
                    // Room write costs nothing next to the network write it is reporting on.
                    runBlocking { cache.updateAttachmentProgress(clientMsgId, part.localId, fraction) }
                },
            )
        } catch (_: FileNotFoundException) {
            // The local file is gone — retrying will never make it reappear.
            return UploadStepOutcome.Rejected
        } catch (_: SecurityException) {
            // Storage permission for this URI was revoked — terminal, not a transient network error.
            return UploadStepOutcome.Rejected
        }
        return when (outcome) {
            is NetworkOutcome.Success -> UploadStepOutcome.Ready(outcome.body)
            is NetworkOutcome.HttpFailure ->
                if (outcome.status in 500..599) UploadStepOutcome.Deferred else UploadStepOutcome.Rejected
            else -> UploadStepOutcome.Deferred
        }
    }

    private sealed interface UploadStepOutcome {
        /** Carries the whole [Attachment], not just its id — [send]'s own loop needs the rest
         * (the filename, for [com.jarvis.app.ui.chat.attachments.attachmentCacheFile]'s own
         * extension) to promote an audio part's temp file, or copy a file part's picked bytes,
         * into the cache the moment its id is known. */
        data class Ready(val attachment: Attachment) : UploadStepOutcome
        data object Rejected : UploadStepOutcome
        data object Deferred : UploadStepOutcome
    }
}
