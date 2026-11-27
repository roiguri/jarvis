package com.jarvis.app.data.linkpreview

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.buffer
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

internal const val PREVIEW_CALL_TIMEOUT_MS = 5_000L
internal const val PREVIEW_MAX_REDIRECTS = 3
internal const val PREVIEW_PAGE_MAX_BYTES = 256L * 1024
internal const val PREVIEW_IMAGE_MAX_BYTES = 2L * 1024 * 1024

/**
 * The client a link preview fetches a page with. Built from scratch, never from the app's own
 * client: that one is a builder away from the hub's auth interceptor, and a preview talks to
 * third-party hosts, so it must carry no credential of any kind — no interceptor, no cookie jar
 * (OkHttp's default keeps none), no proxy that could route it somewhere unexpected.
 *
 * Redirects are off here: [LinkPreviewFetcher] follows them itself, so it can cap the count and
 * re-check each hop's scheme. [addressAllowed] is the connect-time gate ([isPublicAddress] in
 * production); it is a parameter so a test can let a local server through.
 */
internal fun previewPageClient(addressAllowed: (InetAddress) -> Boolean = ::isPublicAddress): OkHttpClient =
    baseBuilder(addressAllowed)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

/**
 * The client a preview's thumbnail loads through — the page client's rules, with redirects
 * followed (an image URL commonly bounces through a CDN) but no more than [PREVIEW_MAX_REDIRECTS]
 * of them. Each hop is still gated at connect, and [requireHttps] plus the size cap are checked
 * on every hop the network sees.
 */
internal fun previewImageClient(
    addressAllowed: (InetAddress) -> Boolean = ::isPublicAddress,
    requireHttps: Boolean = true,
    maxBytes: Long = PREVIEW_IMAGE_MAX_BYTES,
): OkHttpClient =
    baseBuilder(addressAllowed)
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor(CappedRedirects(PREVIEW_MAX_REDIRECTS))
        .addNetworkInterceptor(HopRules(requireHttps, maxBytes))
        .build()

private fun baseBuilder(addressAllowed: (InetAddress) -> Boolean): OkHttpClient.Builder =
    OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .socketFactory(GatedSocketFactory(addressAllowed))
        .callTimeout(PREVIEW_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)

/**
 * Follows redirects itself, up to [maxRedirects], since OkHttp's own following allows twenty. An
 * application interceptor may proceed more than once, and each proceed is a fresh trip through
 * the network interceptors and the socket gate, so every hop meets the same rules.
 */
private class CappedRedirects(private val maxRedirects: Int) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        var response = chain.proceed(request)
        var hops = 0
        while (response.isRedirect) {
            val next = response.header("Location")?.let { request.url.resolve(it) }
            response.close()
            if (next == null || hops == maxRedirects) throw IOException("link preview image redirected too far")
            hops++
            request = request.newBuilder().url(next).build()
            response = chain.proceed(request)
        }
        return response
    }
}

/** Refuses a cleartext hop, and fails a body that runs past [maxBytes] instead of reading on. */
private class HopRules(private val requireHttps: Boolean, private val maxBytes: Long) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (requireHttps && !chain.request().url.isHttps) throw IOException("link preview refused a cleartext hop")
        val response = chain.proceed(chain.request())
        val body = response.body
        if (body.contentLength() > maxBytes) {
            response.close()
            throw IOException("link preview image over its size cap")
        }
        val capped = CappedSource(body.source(), maxBytes).buffer()
        return response.newBuilder().body(capped.asResponseBody(body.contentType(), body.contentLength())).build()
    }
}

private class CappedSource(delegate: Source, private val maxBytes: Long) : ForwardingSource(delegate) {
    private var read = 0L

    override fun read(sink: Buffer, byteCount: Long): Long {
        val n = super.read(sink, byteCount)
        if (n > 0) {
            read += n
            if (read > maxBytes) throw IOException("link preview body over its size cap")
        }
        return n
    }
}
