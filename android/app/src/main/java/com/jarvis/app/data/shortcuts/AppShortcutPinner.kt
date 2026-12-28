package com.jarvis.app.data.shortcuts

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap
import com.jarvis.app.data.navigation.DeepLinkRoute
import kotlin.math.roundToInt

/**
 * Creates and pins frameless 1x1 adaptive home-screen shortcuts for Jarvis mini-apps and
 * specific Collections via [ShortcutManagerCompat.requestPinShortcut].
 *
 * Adaptive icons are rendered onto a 108dp full-bleed canvas (`432x432` at xxxhdpi). Launchers
 * mask the inner `72dp` (`66.7%`) and guarantee the inner `66dp` (`61.1%`) is never clipped by
 * circle, squircle, or folder masks. Filling the full canvas with an opaque ground and insetting
 * artwork/glyphs into the safe zone prevents launchers from boxing shortcuts on a white card.
 */
object AppShortcutPinner {

    /** 108dp at xxxhdpi (4x) — sharp on every high-density display without excessive memory. */
    const val ADAPTIVE_BITMAP_SIZE_PX = 432

    /** Mini-app artwork occupies 68% of the 108dp canvas so its illustration stays inside the
     * 66dp safe zone while its rounded-corner paper blends seamlessly into the full-bleed fill. */
    private const val MINI_APP_ARTWORK_FRACTION = 0.68f

    /** Collection glyph occupies 36% of the 108dp canvas (~39dp inside the 66dp safe zone). */
    private const val COLLECTION_GLYPH_FRACTION = 0.36f

    /** Fallback warm cream (`Background` token) if a drawable has no opaque corner pixels. */
    private const val FALLBACK_PAPER_ARGB = 0xFFF8F4ED.toInt()

    private const val SHORT_LABEL_MAX_CHARS = 25

    fun isPinShortcutSupported(context: Context): Boolean =
        ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /**
     * Builds an explicit-package `ACTION_VIEW` intent for [route]. Pinning the package ensures
     * debug shortcuts always open `com.jarvis.app.debug` and release shortcuts always open
     * `com.jarvis.app` when both builds are installed side-by-side.
     */
    fun buildShortcutIntent(packageName: String, route: DeepLinkRoute): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(route.toUriString())).apply {
            setPackage(packageName)
        }

    fun buildMiniAppShortcut(
        context: Context,
        ns: String,
        label: String,
        @DrawableRes iconRes: Int,
    ): ShortcutInfoCompat {
        val cleanLabel = label.trim().ifEmpty { ns }
        val bitmap = renderMiniAppAdaptiveBitmap(context, iconRes)
        return ShortcutInfoCompat.Builder(context, "jarvis_app_$ns")
            .setShortLabel(cleanLabel.take(SHORT_LABEL_MAX_CHARS))
            .setLongLabel(cleanLabel)
            .setIcon(IconCompat.createWithAdaptiveBitmap(bitmap))
            .setIntent(buildShortcutIntent(context.packageName, DeepLinkRoute.MiniApp(ns)))
            .build()
    }

    fun buildCollectionShortcut(
        context: Context,
        collectionId: Int,
        label: String,
        @ColorInt backgroundArgb: Int,
        @ColorInt glyphArgb: Int,
        @DrawableRes glyphRes: Int,
    ): ShortcutInfoCompat {
        val cleanLabel = label.trim().ifEmpty { "Collection" }
        val bitmap = renderCollectionAdaptiveBitmap(
            context = context,
            backgroundArgb = backgroundArgb,
            glyphArgb = glyphArgb,
            glyphRes = glyphRes,
        )
        return ShortcutInfoCompat.Builder(context, "jarvis_collection_$collectionId")
            .setShortLabel(cleanLabel.take(SHORT_LABEL_MAX_CHARS))
            .setLongLabel(cleanLabel)
            .setIcon(IconCompat.createWithAdaptiveBitmap(bitmap))
            .setIntent(buildShortcutIntent(context.packageName, DeepLinkRoute.Collection(collectionId)))
            .build()
    }

    fun pinMiniApp(
        context: Context,
        ns: String,
        label: String,
        @DrawableRes iconRes: Int,
    ): Boolean {
        if (!isPinShortcutSupported(context)) return false
        val shortcut = buildMiniAppShortcut(context, ns, label, iconRes)
        ShortcutManagerCompat.updateShortcuts(context, listOf(shortcut))
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }

    fun pinCollection(
        context: Context,
        collectionId: Int,
        label: String,
        @ColorInt backgroundArgb: Int,
        @ColorInt glyphArgb: Int,
        @DrawableRes glyphRes: Int,
    ): Boolean {
        if (!isPinShortcutSupported(context)) return false
        val shortcut = buildCollectionShortcut(
            context = context,
            collectionId = collectionId,
            label = label,
            backgroundArgb = backgroundArgb,
            glyphArgb = glyphArgb,
            glyphRes = glyphRes,
        )
        ShortcutManagerCompat.updateShortcuts(context, listOf(shortcut))
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }

    /**
     * Renders a mini-app icon drawable onto a full-bleed adaptive bitmap with matching corner paper
     * fill and safe-zone inset padding.
     */
    fun renderMiniAppAdaptiveBitmap(
        context: Context,
        @DrawableRes iconRes: Int,
        sizePx: Int = ADAPTIVE_BITMAP_SIZE_PX,
    ): Bitmap {
        val output = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val drawable = ContextCompat.getDrawable(context, iconRes)
        if (drawable == null) {
            canvas.drawColor(FALLBACK_PAPER_ARGB)
            return output
        }

        val srcWidth = drawable.intrinsicWidth.takeIf { it > 0 } ?: sizePx
        val srcHeight = drawable.intrinsicHeight.takeIf { it > 0 } ?: sizePx
        val source = drawable.toBitmap(srcWidth, srcHeight, Bitmap.Config.ARGB_8888)
        val paperColor = sampleCornerPaperColor(source)

        canvas.drawColor(paperColor)

        val artSize = (sizePx * MINI_APP_ARTWORK_FRACTION).roundToInt()
        val inset = (sizePx - artSize) / 2
        val destRect = Rect(inset, inset, inset + artSize, inset + artSize)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(source, null, destRect, paint)
        return output
    }

    /**
     * Renders a custom 1x1 Collection adaptive bitmap: full-bleed opaque editorial swatch ground
     * with a tinted vector glyph centered inside the adaptive safe zone.
     */
    fun renderCollectionAdaptiveBitmap(
        context: Context,
        @ColorInt backgroundArgb: Int,
        @ColorInt glyphArgb: Int,
        @DrawableRes glyphRes: Int,
        sizePx: Int = ADAPTIVE_BITMAP_SIZE_PX,
    ): Bitmap {
        val output = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val opaqueBg = backgroundArgb or (0xFF shl 24)
        canvas.drawColor(opaqueBg)

        val rawDrawable = ContextCompat.getDrawable(context, glyphRes) ?: return output
        val tinted = DrawableCompat.wrap(rawDrawable.mutate())
        DrawableCompat.setTint(tinted, glyphArgb)

        val glyphSize = (sizePx * COLLECTION_GLYPH_FRACTION).roundToInt()
        val inset = (sizePx - glyphSize) / 2
        tinted.setBounds(inset, inset, inset + glyphSize, inset + glyphSize)
        tinted.draw(canvas)
        return output
    }

    /**
     * Samples the four inset corners (15% from each edge, past the rounded-corner transparency
     * mask) to recover the artwork's pastel paper tone. Averages opaque samples and falls back to
     * warm cream if none are opaque.
     */
    internal fun sampleCornerPaperColor(bitmap: Bitmap): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return FALLBACK_PAPER_ARGB

        val x0 = (w * 0.15f).roundToInt().coerceIn(0, w - 1)
        val x1 = (w * 0.85f).roundToInt().coerceIn(0, w - 1)
        val y0 = (h * 0.15f).roundToInt().coerceIn(0, h - 1)
        val y1 = (h * 0.85f).roundToInt().coerceIn(0, h - 1)

        val samples = intArrayOf(
            bitmap.getPixel(x0, y0),
            bitmap.getPixel(x1, y0),
            bitmap.getPixel(x0, y1),
            bitmap.getPixel(x1, y1),
        )

        var r = 0
        var g = 0
        var b = 0
        var count = 0
        for (px in samples) {
            if (Color.alpha(px) >= 240) {
                r += Color.red(px)
                g += Color.green(px)
                b += Color.blue(px)
                count++
            }
        }
        return if (count == 0) FALLBACK_PAPER_ARGB else Color.rgb(r / count, g / count, b / count)
    }
}
