package com.jarvis.app.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `sp` bar, pinned rather than trusted.
 *
 * Sizes must be in `sp` so they respect the system font-size setting. A size in
 * `dp` looks identical on the reviewer's phone and silently ignores the user's
 * accessibility setting on everyone else's — which is the kind of failure nobody
 * reports; they just stop using the app.
 *
 * Reflection, not an enumeration of the styles we happen to have defined today:
 * a hand-written list would still pass on the day someone adds a `dp` style to
 * the scale, which is the only day this test matters.
 */
class TypographyTest {

    private fun definedStyles(): List<Pair<String, TextStyle>> =
        JarvisTypography.javaClass.methods
            .filter { it.parameterCount == 0 && it.returnType == TextStyle::class.java }
            .map { it.name to (it.invoke(JarvisTypography) as TextStyle) }
            .filter { (_, style) -> style.fontSize != TextUnit.Unspecified }

    @Test
    fun `every defined type style sizes its text in sp`() {
        val styles = definedStyles()
        assertTrue("no type styles found — the reflection walk is broken", styles.isNotEmpty())

        val offenders = styles.filterNot { (_, style) -> style.fontSize.isSp }.map { it.first }
        assertTrue("these styles do not size in sp: $offenders", offenders.isEmpty())
    }

    @Test
    fun `every defined type style sizes its line height in sp, where it sets one`() {
        val offenders = definedStyles()
            .filter { (_, style) -> style.lineHeight != TextUnit.Unspecified }
            .filterNot { (_, style) -> style.lineHeight.isSp }
            .map { it.first }

        assertTrue("these styles do not size line height in sp: $offenders", offenders.isEmpty())
    }
}
