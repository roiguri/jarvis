package com.jarvis.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [OrbitCore] is otherwise a Canvas of animated floats — there is no `compose-ui-test`
 * dependency in this module (see [com.jarvis.app.ui.richtext.RichTextTest]'s own note), so the
 * five layers reading correctly, the two rings beating against each other, and a frame holding
 * across a real reduce-motion toggle are all glass, not unit, verification. What is pure here is
 * [scaledMillis] — the "one clock" speed multiplier every duration in the glyph goes through —
 * and the exact values [ORBIT_CORE_STATIC_FRAME] freezes on, so a future edit can't silently
 * zero out a layer the reduced-motion glyph depends on to still look like something.
 */
class OrbitCoreTest {

    @Test
    fun `speed 1x leaves a duration unchanged`() {
        assertEquals(2600, scaledMillis(2600, speed = 1f))
    }

    @Test
    fun `speed scales a duration proportionally, the stagger's own base included`() {
        assertEquals(1300, scaledMillis(2600, speed = 0.5f))
        assertEquals(180, scaledMillis(180, speed = 1f))
        assertEquals(90, scaledMillis(180, speed = 0.5f))
    }

    @Test
    fun `a slower speed multiplies rather than only the rings' own durations`() {
        // Decision: every duration in the glyph shares one clock. A caller passing a fraction
        // does not get some layers slower and others untouched.
        val base = 1500
        assertEquals((base * 0.72f).toInt(), scaledMillis(base, speed = 0.72f))
    }

    @Test
    fun `a non-positive speed never yields a zero or negative duration`() {
        // infiniteRepeatable requires durationMillis greater than zero; nothing today passes
        // zero, but a future tier misconfigured to 0x must not crash the composition.
        assertTrue(scaledMillis(1000, speed = 0f) > 0)
    }

    @Test
    fun `the static frame holds every ring at its starting angle`() {
        assertEquals(0f, ORBIT_CORE_STATIC_FRAME.orbitRingAngle)
        assertEquals(0f, ORBIT_CORE_STATIC_FRAME.counterRingAngle)
    }

    @Test
    fun `the static frame holds every orbit dot at full presence, not mid-pulse`() {
        // A frozen mid-pulse value (say, the 0.42 rest value) would read as a glyph that is
        // stuck fading rather than one that has simply stopped moving.
        assertTrue(ORBIT_CORE_STATIC_FRAME.orbitDotScale.all { it == 1f })
        assertTrue(ORBIT_CORE_STATIC_FRAME.orbitDotAlpha.all { it == 1f })
        assertEquals(4, ORBIT_CORE_STATIC_FRAME.orbitDotScale.size)
    }

    @Test
    fun `the static frame holds the heart at its fullest beat`() {
        assertEquals(1f, ORBIT_CORE_STATIC_FRAME.heartScale)
        assertEquals(1f, ORBIT_CORE_STATIC_FRAME.heartAlpha)
    }
}
