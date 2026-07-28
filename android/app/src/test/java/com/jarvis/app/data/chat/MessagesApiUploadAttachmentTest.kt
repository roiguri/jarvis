package com.jarvis.app.data.chat

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.Connectivity
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

/**
 * `POST /v1/attachments`'s multipart body: the file part's own filename carries the uploader's
 * `filename` (mirrors `routes/attachments.py` — there is no separate form field for it, unlike
 * `width`/`height`/`blur_preview`, which ride as form fields only when the pick actually has
 * them), and the byte-level progress callback fires as the body is written.
 *
 * A fake `OkHttpClient` interceptor answering every call itself, not MockWebServer (not a
 * dependency this app already carries) — the same approach `AttachmentFileDownloaderTest` uses
 * for the download side.
 */
class MessagesApiUploadAttachmentTest {

    private fun formFieldValue(request: Request, name: String): String? {
        val body = request.body as MultipartBody
        for (part in body.parts) {
            val disposition = part.headers?.get("Content-Disposition") ?: continue
            if (disposition.contains("name=\"$name\"") && !disposition.contains("filename=")) {
                val buffer = Buffer()
                part.body.writeTo(buffer)
                return buffer.readUtf8()
            }
        }
        return null
    }

    private fun filePartFilename(request: Request): String? {
        val body = request.body as MultipartBody
        for (part in body.parts) {
            val disposition = part.headers?.get("Content-Disposition") ?: continue
            if (disposition.contains("name=\"file\"")) {
                return Regex("filename=\"([^\"]*)\"").find(disposition)?.groupValues?.get(1)
            }
        }
        return null
    }

    /** Writing the part's body is what drives the progress callback — capturing the request
     * alone (as [formFieldValue]/[filePartFilename] do) never triggers a write. */
    private fun filePartBody(request: Request) =
        (request.body as MultipartBody).parts.first { part ->
            part.headers?.get("Content-Disposition")?.contains("name=\"file\"") == true
        }.body

    private fun clientCapturing(
        onRequest: (Request) -> Unit,
        responseJson: String,
        code: Int = 201,
    ): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                onRequest(chain.request())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "Created" else "error")
                    .body(responseJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    private val attachmentJson =
        """{"id":"att_01HZQK1234567890ABCDEFGH","kind":"image","mime_type":"image/jpeg","size":10}"""

    @Test
    fun `width, height, and blur_preview ride as form fields when present`() = runTest {
        var captured: Request? = null
        val api = MessagesApiImpl(JsonHttp(clientCapturing({ captured = it }, attachmentJson), Connectivity { true }))

        val outcome = api.uploadAttachment(
            baseUrl = "https://hub.example",
            token = "tok",
            mimeType = "image/jpeg",
            filename = "photo.jpg",
            sizeBytes = 3L,
            width = 100,
            height = 200,
            blurPreview = "dGlueQ==",
            durationMs = null,
            openBytes = { ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
        )

        assertTrue(outcome is NetworkOutcome.Success)
        assertEquals("100", formFieldValue(captured!!, "width"))
        assertEquals("200", formFieldValue(captured!!, "height"))
        assertEquals("dGlueQ==", formFieldValue(captured!!, "blur_preview"))
        assertEquals("photo.jpg", filePartFilename(captured!!))
    }

    @Test
    fun `duration_ms rides as a form field for a voice note`() = runTest {
        var captured: Request? = null
        val api = MessagesApiImpl(JsonHttp(clientCapturing({ captured = it }, attachmentJson), Connectivity { true }))

        api.uploadAttachment(
            baseUrl = "https://hub.example",
            token = "tok",
            mimeType = "audio/ogg",
            filename = null,
            sizeBytes = 3L,
            width = null,
            height = null,
            blurPreview = null,
            durationMs = 12_345,
            openBytes = { ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
        )

        assertEquals("12345", formFieldValue(captured!!, "duration_ms"))
    }

    /** Mirrors `ChatScreen.voiceNotePendingAttachment`'s own naming — a recorded take, unlike
     * every other pick, has no provider-supplied filename to draw one from, so it must arrive
     * here with a real one already attached rather than falling back to the bare "attachment"
     * `uploadAttachment` uses when [filename] is null. */
    @Test
    fun `a recorded voice note's filename carries its own extension all the way to the cache file`() = runTest {
        var captured: Request? = null
        val api = MessagesApiImpl(JsonHttp(clientCapturing({ captured = it }, attachmentJson), Connectivity { true }))
        val voiceNoteFilename = "Voice message 2026-07-28 14-30-05.ogg"

        api.uploadAttachment(
            baseUrl = "https://hub.example",
            token = "tok",
            mimeType = "audio/ogg",
            filename = voiceNoteFilename,
            sizeBytes = 3L,
            width = null,
            height = null,
            blurPreview = null,
            durationMs = 12_345,
            openBytes = { ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
        )

        assertEquals(voiceNoteFilename, filePartFilename(captured!!))

        val cacheDir = File("/tmp/cache")
        val attachment = Attachment(
            id = "att_01HVOICE0000000000000000",
            kind = "audio",
            mimeType = "audio/ogg",
            size = 3,
            filename = voiceNoteFilename,
        )
        assertEquals(
            File(cacheDir, "attachment_files/att_01HVOICE0000000000000000/$voiceNoteFilename"),
            attachmentCacheFile(cacheDir, attachment),
        )
    }

    @Test
    fun `a file pick with no image metadata omits those fields entirely`() = runTest {
        var captured: Request? = null
        val api = MessagesApiImpl(JsonHttp(clientCapturing({ captured = it }, attachmentJson), Connectivity { true }))

        api.uploadAttachment(
            baseUrl = "https://hub.example",
            token = "tok",
            mimeType = "application/pdf",
            filename = "doc.pdf",
            sizeBytes = null,
            width = null,
            height = null,
            blurPreview = null,
            durationMs = null,
            openBytes = { ByteArrayInputStream(byteArrayOf(1)) },
        )

        assertNull(formFieldValue(captured!!, "width"))
        assertNull(formFieldValue(captured!!, "height"))
        assertNull(formFieldValue(captured!!, "blur_preview"))
    }

    @Test
    fun `a hub rejection decodes as an HttpFailure, same as any other endpoint`() = runTest {
        val errorJson = """{"error":{"code":"payload_too_large","message":"too big"}}"""
        val api = MessagesApiImpl(JsonHttp(clientCapturing({}, errorJson, code = 413), Connectivity { true }))

        val outcome = api.uploadAttachment(
            baseUrl = "https://hub.example",
            token = "tok",
            mimeType = "image/jpeg",
            filename = null,
            sizeBytes = null,
            width = null,
            height = null,
            blurPreview = null,
            durationMs = null,
            openBytes = { ByteArrayInputStream(byteArrayOf()) },
        )

        assertTrue(outcome is NetworkOutcome.HttpFailure)
        assertEquals(413, (outcome as NetworkOutcome.HttpFailure).status)
    }

    @Test
    fun `a known size reports a real, monotonically-complete progress fraction`() = runTest {
        var captured: Request? = null
        val api = MessagesApiImpl(JsonHttp(clientCapturing({ captured = it }, attachmentJson), Connectivity { true }))
        val reported = mutableListOf<Float>()

        api.uploadAttachment(
            baseUrl = "https://hub.example",
            token = "tok",
            mimeType = "image/jpeg",
            filename = "photo.jpg",
            sizeBytes = 4L,
            width = null,
            height = null,
            blurPreview = null,
            durationMs = null,
            openBytes = { ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)) },
            onProgress = { reported += it },
        )

        // The interceptor above already consumed the request once to answer the call; writing it
        // again here is what actually exercises the progress-counting sink in isolation.
        val sink = Buffer()
        filePartBody(captured!!).writeTo(sink)

        assertTrue("at least one progress callback must fire for a known-size upload", reported.isNotEmpty())
        assertEquals(1f, reported.last())
    }

    @Test
    fun `an unknown size never calls the progress callback`() = runTest {
        var captured: Request? = null
        val api = MessagesApiImpl(JsonHttp(clientCapturing({ captured = it }, attachmentJson), Connectivity { true }))
        var calls = 0

        api.uploadAttachment(
            baseUrl = "https://hub.example",
            token = "tok",
            mimeType = "image/jpeg",
            filename = "photo.jpg",
            sizeBytes = null,
            width = null,
            height = null,
            blurPreview = null,
            durationMs = null,
            openBytes = { ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)) },
            onProgress = { calls++ },
        )

        val sink = Buffer()
        filePartBody(captured!!).writeTo(sink)

        assertEquals("no declared length means no fraction to honestly report (§7b)", 0, calls)
    }
}
