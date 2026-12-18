package com.jarvis.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The dark set is complete, and its text tokens meet AA where AA is intended.
 *
 * [deEmphasis] is the exception: textTertiary and textQuaternary are deliberately below 4.5:1 in
 * both themes (timestamps and hints that sit back from the words), so they are pinned out of the
 * AA assertions by name rather than silently skipped.
 *
 * Fields are read by reflection so a token added to [JarvisColors] with no thought given to dark
 * fails here rather than silently reusing its light value.
 */
class DarkPaletteTest {

    /** Tokens deliberately identical in both themes, each with the reason. */
    private val shared = mapOf(
        "imageViewerPhotoChromeFill" to
            "chrome over a photo: the ground is the picture, so it is the same black wash in both themes",
        "avatarArmorHighlight" to "physical avatar warm cream armor highlight in both themes",
        "avatarArmorBase" to "physical avatar warm cream armor base material in both themes",
        "avatarArmorShadow" to "physical avatar warm cel-shading shadow in both themes",
        "avatarArmorDeepShadow" to "physical avatar deep armor crease shadow in both themes",
        "avatarSlateHighlight" to "physical avatar slate-blue headband/knee highlight in both themes",
        "avatarSlateBase" to "physical avatar slate-blue headband/collar/knee/sole material in both themes",
        "avatarSlateShadow" to "physical avatar slate-blue shaded underside in both themes",
        "avatarTerracotta" to "physical avatar terracotta earcup/chest-badge accent in both themes",
        "avatarTerracottaHighlight" to "physical avatar terracotta specular highlight in both themes",
        "avatarVisorBase" to "physical avatar dark glass visor base in both themes",
        "avatarVisorTop" to "physical avatar dark glass visor upper gradient in both themes",
        "avatarInk" to "physical avatar warm dark ink outline in both themes",
        "avatarAmber" to "physical avatar LED material drawn on Jarvis's dark visor in both themes",
        "avatarAmberBright" to "physical avatar LED highlight drawn on Jarvis's dark visor in both themes",
        "avatarAmberGlow" to "physical avatar LED bloom drawn on Jarvis's dark visor in both themes",
        "avatarEarGlow" to "physical avatar terracotta ear-disk LED drawn over Jarvis's chassis in both themes",
        "avatarChestPulse" to "physical avatar chest atom pulse drawn over Jarvis's torso in both themes",
        "avatarChestCore" to "physical avatar chest atom core drawn over Jarvis's torso in both themes",
        "avatarVisorSheen" to "physical avatar matte-glass visor reflection in both themes",
        "avatarJointOuter" to "physical avatar metallic joint outer socket in both themes",
        "avatarJointInner" to "physical avatar metallic joint inner ball in both themes",
        "avatarJointHighlight" to "physical avatar metallic joint specular highlight in both themes",
    )

    /** Sub-AA by design in both themes; asserted nowhere as AA. */
    private val deEmphasis = setOf("textTertiary", "textQuaternary")

    private fun JarvisColors.byName(): Map<String, Long> =
        JarvisColors::class.java.declaredFields
            .filter { !it.isSynthetic && it.type == java.lang.Long.TYPE && !it.name.startsWith("\$") }
            .associate { f ->
                f.isAccessible = true
                // Color is a value class: its backing field is the packed ULong, read as a long.
                f.name to f.getLong(this)
            }

    @Test
    fun everyJarvisColorsFieldHasADarkValueOrIsListedAsShared() {
        val light = LightJarvisColors.byName()
        val dark = DarkJarvisColors.byName()
        assertEquals(light.keys, dark.keys)
        assertTrue("expected the full token set, found ${light.size}", light.size > 60)
        val unchanged = light.keys.filter { light[it] == dark[it] }.toSet()
        assertEquals(
            "tokens equal in both themes must be in the shared list, with a reason",
            shared.keys,
            unchanged,
        )
        shared.keys.forEach { assertTrue("$it is not a JarvisColors field", it in light) }
    }

    private fun contrast(fg: Color, bg: Color): Double {
        val top = fg.compositeOver(bg)
        val l1 = top.luminance().toDouble()
        val l2 = bg.luminance().toDouble()
        val hi = maxOf(l1, l2)
        val lo = minOf(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun assertAa(name: String, fg: Color, bg: Color) {
        val ratio = contrast(fg, bg)
        assertTrue("$name is %.2f:1, below WCAG AA 4.5:1".format(ratio), ratio >= 4.5)
    }

    @Test
    fun coreTextOnSurfacePairsMeetAaInDark() {
        val s = DarkColors
        val j = DarkJarvisColors
        assertAa("onBackground/background", s.onBackground, s.background)
        assertAa("onSurface/surface", s.onSurface, s.surface)
        assertAa("onSurface/raised", s.onSurface, DarkRaised)
        assertAa("onPrimary/primary", s.onPrimary, s.primary)
        assertAa("onError/error", s.onError, s.error)
        assertAa("primary/background (links, actions)", s.primary, s.background)
        assertAa("primary/surface", s.primary, s.surface)
        assertAa("error/background", s.error, s.background)
        assertAa("inverseOnSurface/inverseSurface", s.inverseOnSurface, s.inverseSurface)
        assertAa("inversePrimary/inverseSurface", s.inversePrimary, s.inverseSurface)
        assertAa("textSecondary/background", j.textSecondary, s.background)
        assertAa("textSecondary/surface", j.textSecondary, s.surface)
        assertAa("textSecondary/userBubble", j.textSecondary, j.userBubble)
        assertAa("iconPrimary/background", j.iconPrimary, s.background)
        assertAa("onSuccessSurface/successSurface", j.onSuccessSurface, j.successSurface)
        assertAa("onWarningSurface/warningSurface", j.onWarningSurface, j.warningSurface)
        assertAa("onDestructiveSurface/destructiveSurface", j.onDestructiveSurface, j.destructiveSurface)
        assertAa("travelNoteInk/travelNoteSurface", j.travelNoteInk, j.travelNoteSurface)
        assertAa("travelTagInk/travelTagSurface", j.travelTagInk, j.travelTagSurface)
        assertAa("onAccentSurface/travelBeforeSurface", j.onAccentSurface, j.travelBeforeSurface.compositeOver(s.background))
        assertAa("selected chip date/ink fill", j.travelChipSelectedDateText, s.onBackground)
    }

    @Test
    fun deEmphasisTokensAreExemptFromAaByName() {
        val dark = DarkJarvisColors.byName()
        deEmphasis.forEach { assertTrue("$it is not a JarvisColors field", it in dark) }
        assertEquals(setOf("textTertiary", "textQuaternary"), deEmphasis)
    }

    @Test
    fun lightAndDarkBackgroundsAreNotTheSame() {
        assertNotEquals(LightColors.background, DarkColors.background)
        assertTrue(DarkColors.background.luminance() < 0.05f)
    }
}
