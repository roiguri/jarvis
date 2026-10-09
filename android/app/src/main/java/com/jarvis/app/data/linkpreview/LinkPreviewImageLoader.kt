package com.jarvis.app.data.linkpreview

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade

private const val LINK_PREVIEW_IMAGE_CACHE_MAX_BYTES: Long = 32L * 1024 * 1024

/**
 * The image loader a preview's thumbnail goes through — on [previewImageClient], so a thumbnail
 * is held to the same rules as the page it came from, and never on the attachment loader, whose
 * client attaches the hub token. Its own disk cache, so a preview's image can be evicted without
 * touching an attachment's.
 */
internal fun linkPreviewImageLoader(context: Context): ImageLoader {
    val client = previewImageClient()
    return ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("link_preview_images"))
                .maxSizeBytes(LINK_PREVIEW_IMAGE_CACHE_MAX_BYTES)
                .build()
        }
        .crossfade(true)
        .build()
}
