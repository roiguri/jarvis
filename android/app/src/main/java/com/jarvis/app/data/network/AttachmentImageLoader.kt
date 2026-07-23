package com.jarvis.app.data.network

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * How large the on-disk attachment image cache is allowed to grow — a config knob, sized the
 * same way the 50 MB per-upload cap is (architecture §4's contract-hygiene defaults): a named
 * value this file owns, not a literal buried in the builder call below, so the directory it
 * names is one thing a later cache-clearing feature can find and evict as a whole.
 */
const val ATTACHMENT_IMAGE_CACHE_MAX_BYTES: Long = 256L * 1024 * 1024

/**
 * Attaches the device token to every attachment fetch Coil makes — but only when the request
 * is actually going to the signed-in hub. Coil's OkHttp fetcher runs requests on its own
 * background dispatcher — never the caller's thread — so bridging the suspend
 * [SessionRepository.currentSession] with [runBlocking] here never touches Main; it is the
 * same reasoning [okhttp3.Interceptor] implementations always accept ([intercept] is
 * inherently a blocking call, synchronous by OkHttp's own design).
 */
private class AttachmentAuthInterceptor(private val sessionRepository: SessionRepository) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val session = runBlocking { sessionRepository.currentSession() }
        val expectedHost = session?.connection?.baseUrl?.toHttpUrlOrNull()?.host
        return chain.proceed(withAttachmentAuth(chain.request(), session?.token, expectedHost))
    }
}

/**
 * Builds the Coil [ImageLoader] attachment images fetch through: the URL is formed
 * client-side by the caller (`ui/chat/attachments/attachmentUrl`, architecture §6 — the wire
 * never carries one), and every request picks up the device token via
 * [AttachmentAuthInterceptor], reusing the app's existing token source rather than a second
 * one Coil owns.
 */
object AttachmentImageLoaderFactory {
    fun create(
        context: Context,
        httpClient: OkHttpClient,
        sessionRepository: SessionRepository,
    ): ImageLoader {
        // A new client sharing the original's connection pool/dispatcher (OkHttp's own
        // guidance for adding a request-scoped interceptor) rather than a second client with
        // its own pool.
        val authedClient = httpClient.newBuilder()
            .addInterceptor(AttachmentAuthInterceptor(sessionRepository))
            .build()

        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { authedClient })) }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("attachment_images"))
                    .maxSizeBytes(ATTACHMENT_IMAGE_CACHE_MAX_BYTES)
                    .build()
            }
            .crossfade(true)
            .build()
    }
}
