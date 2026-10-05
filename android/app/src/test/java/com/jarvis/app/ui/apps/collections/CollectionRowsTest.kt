package com.jarvis.app.ui.apps.collections

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** The arithmetic that puts a row's checkbox beside its title's first line. */
class CheckboxPlacementTest {

    @Test
    fun `the target is centred on the first line`() {
        // A 48 px target on a 20 px line overhangs 14 px above and below.
        assertEquals(-14, checkTargetTop(targetPx = 48, linePx = 20))
    }

    @Test
    fun `a taller line overhangs less, and a line as tall as the target not at all`() {
        assertEquals(-11, checkTargetTop(targetPx = 48, linePx = 26))
        assertEquals(0, checkTargetTop(targetPx = 48, linePx = 48))
    }

    @Test
    fun `the row pads for the overhang at normal scale, so the target is not cut`() {
        // 48 dp target, 20 dp line: 14 dp above and below.
        assertEquals(14.dp, checkRowPadding(20.dp))
    }

    @Test
    fun `at a larger font the usual padding is enough`() {
        assertEquals(12.dp, checkRowPadding(26.dp))
        assertEquals(12.dp, checkRowPadding(40.dp))
    }

    @Test
    fun `the padding always covers the overhang above the line`() {
        for (line in listOf(16, 20, 24, 26, 30, 40)) {
            val padding = checkRowPadding(line.dp).value
            val overhang = -checkTargetTop(targetPx = 48, linePx = line)
            assertEquals(true, padding >= overhang)
        }
    }
}
