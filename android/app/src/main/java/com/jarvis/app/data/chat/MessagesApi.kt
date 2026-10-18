package com.jarvis.app.data.chat

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer
import okio.source
import java.io.InputStream

@Serializable
private data class SendMessageBody(
    @SerialName("client_msg_id") val clientMsgId: String,
    @SerialName("client_ts") val clientTs: String,
    val text: String,
    @SerialName("attachment_ids") val attachmentIds: List<String> = emptyList(),
    @SerialName("reply_to") val replyTo: Int? = null,
)

/** How the client *speaks* — one plain POST, as opposed to [HistoryApi], which catches up. */
interface MessagesApi {
    /**
     * Send a user message. **Idempotent on [clientMsgId]:** a replay returns the row the
     * hub already produced rather than a second one (architecture §5), which is what makes
     * an outbox retry safe — re-sending the same id finishes the send, never repeats it.
     *
     * [attachmentIds] are hub ids already minted by [uploadAttachment] — the send itself
     * never carries bytes (architecture §5: attachments ride as ids on send, in the order
     * given here).
     *
     * [replyTo] is the hub id of the message being answered; the hub builds the quote itself and
     * refuses an id it does not hold.
     */
    suspend fun send(
        baseUrl: String,
        token: String,
        clientMsgId: String,
        clientTs: String,
        text: String,
        attachmentIds: List<String> = emptyList(),
        replyTo: Int? = null,
    ): NetworkOutcome<Message>

    /**
     * Upload one attachment's bytes ahead of the send that will reference it
     * (`POST /v1/attachments`). [openBytes] must yield a fresh, unread stream on every call —
     * a retried upload calls it again rather than replaying a stream a failed attempt already
     * consumed.
     *
     * [width]/[height]/[blurPreview]/[durationMs] ride as multipart form fields, uploader-computed
     * passthrough the hub only stores (architecture §4) — the same fields an inbound
     * attachment carries, computed here instead of by the agent. `filename` is not a separate
     * field: it rides as the multipart part's own filename, which is where the hub reads it
     * from (mirrors `routes/attachments.py`). [sizeBytes], when known, becomes the file part's
     * own `Content-Length` — what lets [onProgress] report a real fraction rather than an
     * indeterminate one (§7b: never a faked percentage).
     */
    suspend fun uploadAttachment(
        baseUrl: String,
        token: String,
        mimeType: String,
        filename: String?,
        sizeBytes: Long?,
        width: Int?,
        height: Int?,
        blurPreview: String?,
        durationMs: Int?,
        openBytes: () -> InputStream,
        onProgress: (Float) -> Unit = {},
    ): NetworkOutcome<Attachment>
}

class MessagesApiImpl(private val http: JsonHttp) : MessagesApi {

    override suspend fun send(
        baseUrl: String,
        token: String,
        clientMsgId: String,
        clientTs: String,
        text: String,
        attachmentIds: List<String>,
        replyTo: Int?,
    ): NetworkOutcome<Message> {
        val body = protocolJson.encodeToString(
            SendMessageBody.serializer(),
            SendMessageBody(clientMsgId = clientMsgId, clientTs = clientTs, text = text, attachmentIds = attachmentIds, replyTo = replyTo),
        )
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/messages")
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        return when (val outcome = http.send(request, MessageDto.serializer())) {
            is NetworkOutcome.Success -> NetworkOutcome.Success(outcome.body.toMessage())
            is NetworkOutcome.HttpFailure -> outcome
            NetworkOutcome.Offline -> NetworkOutcome.Offline
            NetworkOutcome.Timeout -> NetworkOutcome.Timeout
            NetworkOutcome.Unreachable -> NetworkOutcome.Unreachable
            NetworkOutcome.UnexpectedBody -> NetworkOutcome.UnexpectedBody
        }
    }

    override suspend fun uploadAttachment(
        baseUrl: String,
        token: String,
        mimeType: String,
        filename: String?,
        sizeBytes: Long?,
        width: Int?,
        height: Int?,
        blurPreview: String?,
        durationMs: Int?,
        openBytes: () -> InputStream,
        onProgress: (Float) -> Unit,
    ): NetworkOutcome<Attachment> {
        // Streams straight from the picked URI into the request body — writeTo runs on OkHttp's
        // own dispatcher (JsonHttp.send is already off Main), so a large file never sits whole
        // in this process's memory just to be uploaded. `sizeBytes`, when known, is this part's
        // own declared length — what lets the progress wrapper below report a real fraction.
        val filePart = object : RequestBody() {
            override fun contentType() = mimeType.toMediaTypeOrNull()
            override fun contentLength() = sizeBytes ?: -1L
            override fun writeTo(sink: BufferedSink) {
                openBytes().source().use { sink.writeAll(it) }
            }
        }
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", filename ?: "attachment", ProgressRequestBody(filePart, onProgress))
            .apply {
                width?.let { addFormDataPart("width", it.toString()) }
                height?.let { addFormDataPart("height", it.toString()) }
                blurPreview?.let { addFormDataPart("blur_preview", it) }
                durationMs?.let { addFormDataPart("duration_ms", it.toString()) }
            }
            .build()
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/attachments")
            .header("Authorization", "Bearer $token")
            .post(multipart)
            .build()

        return http.send(request, Attachment.serializer())
    }
}

/**
 * Wraps [delegate]'s write with a byte counter — the outbound mirror of
 * [com.jarvis.app.data.network.AttachmentFileDownloader]'s own download-progress reporting.
 * [onProgress] fires with a real fraction only when [delegate]'s own `contentLength` is known
 * (the pick's `sizeBytes`), throttled to at most one call per whole percentage point — same
 * reasoning as the download side: a large file must not recompose the caller's UI on every
 * OkHttp write. A response with no declared length never calls back at all, the same honest
 * "we don't know how far along this is" (§7b) the download side already applies.
 */
private class ProgressRequestBody(
    private val delegate: RequestBody,
    private val onProgress: (Float) -> Unit,
) : RequestBody() {
    override fun contentType(): MediaType? = delegate.contentType()
    override fun contentLength(): Long = delegate.contentLength()

    override fun writeTo(sink: BufferedSink) {
        val total = contentLength()
        var written = 0L
        var lastReportedPercent = -1
        val countingSink = object : ForwardingSink(sink) {
            override fun write(source: Buffer, byteCount: Long) {
                super.write(source, byteCount)
                written += byteCount
                if (total > 0) {
                    val percent = ((written * 100) / total).toInt()
                    if (percent != lastReportedPercent) {
                        lastReportedPercent = percent
                        onProgress(percent / 100f)
                    }
                }
            }
        }
        val bufferedCountingSink = countingSink.buffer()
        delegate.writeTo(bufferedCountingSink)
        bufferedCountingSink.flush()
    }
}
