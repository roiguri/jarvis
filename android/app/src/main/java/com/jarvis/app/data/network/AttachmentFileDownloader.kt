package com.jarvis.app.data.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** One read's worth of the response body — small enough that a cancel lands within a chunk. */
private const val COPY_BUFFER_BYTES = 8 * 1024

/**
 * Fetches one attachment's bytes to [destination] (the file chip's download-to-cache, not
 * Coil — that cell has no inline preview to decode, only a whole file to save and hand to a
 * viewer) over [client] — [attachmentAuthedClient], the same authed client the image cell's
 * Coil loader fetches through, never a second token mechanism.
 *
 * Runs entirely off the main thread (`Dispatchers.IO`, mirroring [JsonHttp]'s own reasoning).
 * A non-2xx response or any transport failure — offline chief among them — returns `false`
 * rather than throwing, which is what lets the file chip's download button double as its own
 * retry. Cancelling the calling coroutine cancels the underlying OkHttp [Call] too
 * ([awaitResponse]'s `invokeOnCancellation`) and is checked again between every chunk
 * ([kotlinx.coroutines.ensureActive]) — a cancel is picked up whether it lands while still
 * waiting on headers or partway through a large body — and always deletes a partial write, so
 * a cancelled fetch never leaves behind a file the next cache check would mistake for
 * complete. [CancellationException] is left to propagate rather than caught into `false`: it
 * is structured concurrency's own signal, and swallowing it here would silently stop this
 * coroutine's cancellation from reaching its caller.
 *
 * [onProgress] fires with a real fraction only when the response carries a `Content-Length` —
 * throttled to at most one call per whole percentage point, so a large file doesn't recompose
 * the caller's UI on every 8 KB chunk. A response with no declared length (chunked transfer,
 * or an uploader that simply omitted it) never calls back at all: an indeterminate ring is the
 * honest read of "we don't know how far along this is" (§7b), not a percentage this class
 * would otherwise have to invent.
 */
class AttachmentFileDownloader(private val client: OkHttpClient) {
    suspend fun download(
        url: String,
        destination: File,
        onProgress: (Float) -> Unit = {},
    ): Boolean = withContext(Dispatchers.IO) {
        val call = client.newCall(Request.Builder().url(url).build())
        try {
            call.awaitResponse().use { response ->
                if (!response.isSuccessful) return@withContext false
                destination.parentFile?.mkdirs()
                val total = response.body.contentLength().takeIf { it >= 0 }
                var bytesRead = 0L
                var lastReportedPercent = -1
                response.body.byteStream().use { input ->
                    destination.outputStream().use { output ->
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesRead += read
                            if (total != null && total > 0) {
                                val percent = ((bytesRead * 100) / total).toInt()
                                if (percent != lastReportedPercent) {
                                    lastReportedPercent = percent
                                    onProgress(percent / 100f)
                                }
                            }
                        }
                    }
                }
                true
            }
        } catch (e: CancellationException) {
            destination.delete()
            throw e
        } catch (_: IOException) {
            // Delete a partial write — a half-downloaded file must never look "cached" to the
            // next tap (attachmentCacheFile's exists() check would otherwise open a truncated
            // file instead of retrying the fetch).
            destination.delete()
            false
        }
    }
}

/**
 * Bridges OkHttp's callback-based [Call.enqueue] into a suspend call — [Call.execute] is
 * blocking but does not itself cooperate with coroutine cancellation, where `enqueue` +
 * [suspendCancellableCoroutine]'s `invokeOnCancellation` gives a cancelled download an actual
 * [Call.cancel] rather than one that only takes effect after the whole response has arrived.
 */
private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response)
        }

        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }
    })
    continuation.invokeOnCancellation { cancel() }
}
