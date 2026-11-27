package com.jarvis.app.data.linkpreview

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import java.nio.charset.Charset

private val HEAD_END = "</head>".encodeUtf8()

/**
 * Fetches a page and reads what a preview shows, or null for anything short of a clean answer.
 *
 * Every failure is the same null — refused, timed out, not HTML, no title — because the
 * composer treats them all the same: no preview, no stand-in. Redirects are followed here,
 * not by OkHttp, so each hop is re-checked for its scheme and the count stops at
 * [PREVIEW_MAX_REDIRECTS]; [client] gates every hop's address at connect.
 *
 * Only the start of the body is read — up to [PREVIEW_PAGE_MAX_BYTES], and less once `</head>`
 * has gone by, since everything a preview needs lives in the head.
 */
internal class LinkPreviewFetcher(
    private val client: OkHttpClient = previewPageClient(),
    private val requireHttps: Boolean = true,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun fetch(url: String): PageMeta? = withContext(ioDispatcher) {
        try {
            fetchFollowing(url.toHttpUrlOrNull() ?: return@withContext null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Not only IOException: a page is someone else's, and whatever odd shape it takes —
            // a TLS quirk, a malformed header OkHttp rejects — must end as "no preview", never
            // as an exception reaching the thread or the composer.
            null
        }
    }

    private fun fetchFollowing(start: HttpUrl): PageMeta? {
        var url = start
        repeat(PREVIEW_MAX_REDIRECTS + 1) {
            if (requireHttps && !url.isHttps) return null
            val request = Request.Builder().url(url).header("Accept", "text/html").build()
            client.newCall(request).execute().use { response ->
                if (response.isRedirect) {
                    url = response.header("Location")?.let { url.resolve(it) } ?: return null
                    return@repeat
                }
                if (!response.isSuccessful) return null
                val type = response.body.contentType()
                if (type == null || type.subtype != "html") return null
                val html = readHead(response.body.source(), type.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
                return parsePageMeta(html, url)
            }
        }
        return null
    }

    private fun readHead(source: BufferedSource, charset: Charset): String {
        val buffer = Buffer()
        while (buffer.size < PREVIEW_PAGE_MAX_BYTES) {
            val n = source.read(buffer, minOf(8_192L, PREVIEW_PAGE_MAX_BYTES - buffer.size))
            if (n == -1L) break
            if (buffer.indexOf(HEAD_END) != -1L) break
        }
        return buffer.readString(charset)
    }
}

