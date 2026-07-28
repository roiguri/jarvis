package com.jarvis.app.ui.chat

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * [messageBubbleShape] — which bottom corner flattens to the ~6dp tail. `toPx` needs a [Size]
 * and [Density]; density 1 makes a dp value read back as the identical pixel value, so the probe
 * size is otherwise arbitrary.
 */
class MessageBubbleShapeTest {

    private val density = Density(density = 1f)
    private val probeSize = Size(100f, 100f)

    private fun RoundedCornerShape.bottomStartPx() = bottomStart.toPx(probeSize, density)
    private fun RoundedCornerShape.bottomEndPx() = bottomEnd.toPx(probeSize, density)
    private fun RoundedCornerShape.topStartPx() = topStart.toPx(probeSize, density)
    private fun RoundedCornerShape.topEndPx() = topEnd.toPx(probeSize, density)

    @Test
    fun `inbound flattens the bottom-start corner`() {
        val shape = messageBubbleShape(isOutbound = false)
        assertEquals(6f, shape.bottomStartPx())
        assertEquals(18f, shape.bottomEndPx())
    }

    @Test
    fun `outbound flattens the bottom-end corner`() {
        val shape = messageBubbleShape(isOutbound = true)
        assertEquals(18f, shape.bottomStartPx())
        assertEquals(6f, shape.bottomEndPx())
    }

    @Test
    fun `the top corners never flatten, either way`() {
        assertEquals(18f, messageBubbleShape(isOutbound = false).topStartPx())
        assertEquals(18f, messageBubbleShape(isOutbound = false).topEndPx())
        assertEquals(18f, messageBubbleShape(isOutbound = true).topStartPx())
        assertEquals(18f, messageBubbleShape(isOutbound = true).topEndPx())
    }

    /**
     * Inbound and outbound must flatten opposite bottom corners, and each must actually have one
     * flattened corner to begin with (not both round, not both flat) — pinned independently of
     * what the tail radius is tuned to, so a collapsed `isOutbound` branch, or a copy-paste that
     * puts both roles on the same side, fails this even if someone later retunes 18dp/6dp to
     * different numbers.
     */
    @Test
    fun `inbound and outbound flatten opposite corners`() {
        val inbound = messageBubbleShape(isOutbound = false)
        val outbound = messageBubbleShape(isOutbound = true)

        assertNotEquals(inbound.bottomStartPx(), inbound.bottomEndPx())
        assertNotEquals(outbound.bottomStartPx(), outbound.bottomEndPx())
        assertEquals(inbound.bottomStartPx(), outbound.bottomEndPx())
        assertEquals(inbound.bottomEndPx(), outbound.bottomStartPx())
    }
}
