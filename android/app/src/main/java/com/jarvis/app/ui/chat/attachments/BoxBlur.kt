package com.jarvis.app.ui.chat.attachments

/**
 * A 3x3 box blur over a raw ARGB pixel buffer, edge-clamped, repeated [passes] times.
 *
 * Pure and Android-free on purpose: [decodeBlurPreview] feeds this real bitmap pixels, but
 * the blur math itself is plain `IntArray` arithmetic, so it is unit-tested directly rather
 * than through a Robolectric-shadowed `Bitmap`. Cheap by construction — `blur_preview`'s
 * source thumbnail is only a few hundred pixels (~8-32px), never the full image.
 */
internal fun boxBlur(pixels: IntArray, width: Int, height: Int, passes: Int): IntArray {
    if (width < 2 || height < 2 || passes <= 0) return pixels
    var current = pixels
    repeat(passes) { current = boxBlurPass(current, width, height) }
    return current
}

private fun boxBlurPass(pixels: IntArray, width: Int, height: Int): IntArray {
    val out = IntArray(pixels.size)
    for (y in 0 until height) {
        for (x in 0 until width) {
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            for (dy in -1..1) {
                val ny = (y + dy).coerceIn(0, height - 1)
                for (dx in -1..1) {
                    val nx = (x + dx).coerceIn(0, width - 1)
                    val p = pixels[ny * width + nx]
                    a += (p ushr 24) and 0xFF
                    r += (p ushr 16) and 0xFF
                    g += (p ushr 8) and 0xFF
                    b += p and 0xFF
                }
            }
            out[y * width + x] = ((a / 9) shl 24) or ((r / 9) shl 16) or ((g / 9) shl 8) or (b / 9)
        }
    }
    return out
}
