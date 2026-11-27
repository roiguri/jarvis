package com.jarvis.app.ui.chat.attachments

import coil3.PlatformContext
import coil3.request.ImageRequest

/**
 * The [ImageRequest] every inline image surface — the single cell, the mosaic tile, the
 * fullscreen pager, the thumbnail strip — builds [imageUrl] into, instead of handing Coil the
 * bare URL string directly. [ImageRequest.Builder.diskCacheKey] is what makes
 * [attachmentDiskCacheKey] the key an entry actually lands under; without pinning it here,
 * [materializeAttachmentImage] would be reading back a key Coil never wrote under, and Share
 * would read every inline image as permanently uncached.
 */
internal fun attachmentImageRequest(context: PlatformContext, imageUrl: String): ImageRequest =
    ImageRequest.Builder(context)
        .data(imageUrl)
        .diskCacheKey(attachmentDiskCacheKey(imageUrl))
        .build()
