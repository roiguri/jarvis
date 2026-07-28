package com.jarvis.app.data.outbox

/**
 * Computes an outbound image's `blur_preview` — the encode side of
 * [com.jarvis.app.ui.chat.attachments.decodeBlurPreview]'s decode. An interface (rather than
 * [MessageSender] reaching for `android.graphics.BitmapFactory` itself) so a test can supply a
 * cheap fake instead of decoding a real bitmap — the concrete implementation
 * ([com.jarvis.app.ui.chat.attachments.AttachmentBlurEncoder]) lives with the decoder it
 * mirrors, not here.
 *
 * Called only at upload time, in the outbox worker — never at pick time, so adding a picture
 * to the composer never pays this cost before the user has even decided to send. Returns null
 * for a pick whose bytes fail to decode; an upload never fails just because its blur preview
 * could not be made.
 */
fun interface BlurPreviewEncoder {
    suspend fun encode(uri: String): String?
}
