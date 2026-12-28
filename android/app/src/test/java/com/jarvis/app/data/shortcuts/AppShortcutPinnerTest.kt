package com.jarvis.app.data.shortcuts

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.R
import com.jarvis.app.data.navigation.DeepLinkRoute
import com.jarvis.app.ui.shortcuts.CollectionShortcutPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppShortcutPinnerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun buildShortcutIntentPinsExplicitPackageForDebugAndRelease() {
        val debugIntent = AppShortcutPinner.buildShortcutIntent(
            packageName = "com.jarvis.app.debug",
            route = DeepLinkRoute.MiniApp("memory"),
        )
        assertEquals(Intent.ACTION_VIEW, debugIntent.action)
        assertEquals("jarvis://app/memory", debugIntent.dataString)
        assertEquals("com.jarvis.app.debug", debugIntent.`package`)

        val releaseIntent = AppShortcutPinner.buildShortcutIntent(
            packageName = "com.jarvis.app",
            route = DeepLinkRoute.Collection(7),
        )
        assertEquals(Intent.ACTION_VIEW, releaseIntent.action)
        assertEquals("jarvis://app/collections/7", releaseIntent.dataString)
        assertEquals("com.jarvis.app", releaseIntent.`package`)
    }

    @Test
    fun buildMiniAppShortcutCarriesExpectedMetadataAndIntent() {
        val info = AppShortcutPinner.buildMiniAppShortcut(
            context = context,
            ns = "travel",
            label = "Travel",
            iconRes = R.drawable.ic_app_travel,
        )
        assertEquals("jarvis_app_travel", info.id)
        assertEquals("Travel", info.shortLabel.toString())
        assertEquals("Travel", info.longLabel.toString())
        assertEquals("jarvis://app/travel", info.intent.dataString)
        assertEquals(context.packageName, info.intent.`package`)
    }

    @Test
    fun buildCollectionShortcutCarriesCollectionDeepLinkAndTruncatesLongShortLabel() {
        val longName = "Very Long Grocery And Household Shopping List"
        val info = AppShortcutPinner.buildCollectionShortcut(
            context = context,
            collectionId = 19,
            label = longName,
            backgroundArgb = Color.rgb(91, 120, 147),
            glyphArgb = Color.rgb(251, 247, 239),
            glyphRes = R.drawable.ic_shortcut_cart,
        )
        assertEquals("jarvis_collection_19", info.id)
        assertTrue(info.shortLabel.length <= 25)
        assertEquals(longName, info.longLabel.toString())
        assertEquals("jarvis://app/collections/19", info.intent.dataString)
        assertEquals(context.packageName, info.intent.`package`)
    }

    @Test
    fun renderMiniAppAdaptiveBitmapFillsBleedWithOpaquePaperTone() {
        val drawables = listOf(
            R.drawable.ic_app_memories,
            R.drawable.ic_app_travel,
            R.drawable.ic_app_fitness,
            R.drawable.ic_app_lists,
        )
        for (resId in drawables) {
            val bitmap = AppShortcutPinner.renderMiniAppAdaptiveBitmap(context, resId)
            assertEquals(AppShortcutPinner.ADAPTIVE_BITMAP_SIZE_PX, bitmap.width)
            assertEquals(AppShortcutPinner.ADAPTIVE_BITMAP_SIZE_PX, bitmap.height)
            // Outer corners must be fully opaque (no transparent cutout that launchers box in white).
            assertEquals(255, Color.alpha(bitmap.getPixel(0, 0)))
            assertEquals(255, Color.alpha(bitmap.getPixel(bitmap.width - 1, bitmap.height - 1)))
        }
    }

    @Test
    fun renderCollectionAdaptiveBitmapFillsBackgroundAndDrawsCenteredGlyph() {
        val bg = Color.rgb(91, 120, 147)
        val fg = Color.rgb(251, 247, 239)
        val bitmap = AppShortcutPinner.renderCollectionAdaptiveBitmap(
            context = context,
            backgroundArgb = bg,
            glyphArgb = fg,
            glyphRes = R.drawable.ic_shortcut_star,
        )
        assertEquals(AppShortcutPinner.ADAPTIVE_BITMAP_SIZE_PX, bitmap.width)
        assertEquals(AppShortcutPinner.ADAPTIVE_BITMAP_SIZE_PX, bitmap.height)
        assertEquals(bg, bitmap.getPixel(0, 0))
        // Center pixel of the star glyph must differ from the background swatch.
        assertNotEquals(bg, bitmap.getPixel(bitmap.width / 2, bitmap.height / 2))
    }

    @Test
    fun sampleCornerPaperColorFallsBackToWarmCreamOnTransparentBitmap() {
        val blank = createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val sampled = AppShortcutPinner.sampleCornerPaperColor(blank)
        assertEquals(255, Color.alpha(sampled))
        assertEquals(0xFFF8F4ED.toInt(), sampled)
    }

    @Test
    fun renderAll24CuratedGlyphsIntoNonEmptyCenteredAdaptiveBitmaps() {
        val glyphs = CollectionShortcutPalette.glyphs
        assertEquals(24, glyphs.size)

        val bg = Color.rgb(91, 120, 147)
        val fg = Color.rgb(251, 247, 239)
        val sizePx = 108 // 108px adaptive canvas for fast, exact safe-zone verification
        val safeStart = (sizePx * 0.25f).toInt()
        val safeEnd = (sizePx * 0.75f).toInt()

        for (glyph in glyphs) {
            val bitmap = AppShortcutPinner.renderCollectionAdaptiveBitmap(
                context = context,
                backgroundArgb = bg,
                glyphArgb = fg,
                glyphRes = glyph.iconRes,
                sizePx = sizePx,
            )
            assertEquals("Width mismatch for ${glyph.id}", sizePx, bitmap.width)
            assertEquals("Height mismatch for ${glyph.id}", sizePx, bitmap.height)
            // Full-bleed corners must match the opaque swatch background.
            assertEquals("Top-left corner for ${glyph.id}", bg, bitmap.getPixel(0, 0))
            assertEquals("Bottom-right corner for ${glyph.id}", bg, bitmap.getPixel(sizePx - 1, sizePx - 1))

            var drawnPixels = 0
            for (y in safeStart until safeEnd) {
                for (x in safeStart until safeEnd) {
                    if (bitmap.getPixel(x, y) != bg) drawnPixels++
                }
            }
            assertTrue(
                "Expected non-empty centered glyph pixels for ${glyph.id}, found $drawnPixels",
                drawnPixels > 50,
            )
        }
    }

    @Test
    fun curatedPaletteHasUniqueSwatchesAndGlyphs() {
        val swatches = CollectionShortcutPalette.swatches
        val glyphs = CollectionShortcutPalette.glyphs
        assertTrue(swatches.size >= 6)
        assertEquals(24, glyphs.size)
        assertEquals(swatches.size, swatches.map { it.id }.toSet().size)
        assertEquals(glyphs.size, glyphs.map { it.id }.toSet().size)
    }
}
