package com.jarvis.app.ui.apps

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The arithmetic behind dragging a row, which is the whole reason the apps list is one axis
 * rather than the grid it replaced: a column's reorder can be decided without a device.
 *
 * `STRIDE` is a row plus the gap under it, in pixels — whatever those work out to on a given
 * density is irrelevant to the rule being asserted.
 */
class AppsListTest {

    private val stride = 100f
    private val count = 5

    @Test
    fun `no travel keeps the row where it is`() {
        assertEquals(2, reorderTarget(from = 2, offsetY = 0f, stride = stride, count = count))
    }

    @Test
    fun `half a row of travel is what swaps`() {
        // The row under the finger should be the one nearest the finger. Just short of half a
        // row it is still the original slot; at half a row it is the next one.
        assertEquals(2, reorderTarget(from = 2, offsetY = 49f, stride = stride, count = count))
        assertEquals(3, reorderTarget(from = 2, offsetY = 50f, stride = stride, count = count))
    }

    @Test
    fun `half a row upward swaps the same way`() {
        assertEquals(2, reorderTarget(from = 2, offsetY = -49f, stride = stride, count = count))
        assertEquals(1, reorderTarget(from = 2, offsetY = -50f, stride = stride, count = count))
    }

    @Test
    fun `dragging past the top parks against the first row`() {
        assertEquals(0, reorderTarget(from = 1, offsetY = -10_000f, stride = stride, count = count))
    }

    @Test
    fun `dragging past the bottom parks against the last row`() {
        assertEquals(4, reorderTarget(from = 3, offsetY = 10_000f, stride = stride, count = count))
    }

    @Test
    fun `a drag before the first layout cannot divide by a zero row height`() {
        assertEquals(2, reorderTarget(from = 2, offsetY = 250f, stride = 0f, count = count))
    }

    @Test
    fun `an empty list has no slot to reach`() {
        assertEquals(0, reorderTarget(from = 0, offsetY = 250f, stride = stride, count = 0))
    }

    @Test
    fun `a press lands on the row it is over`() {
        assertEquals(0, rowAt(y = 0f, stride = stride, count = count))
        assertEquals(0, rowAt(y = 99f, stride = stride, count = count))
        assertEquals(1, rowAt(y = 100f, stride = stride, count = count))
        assertEquals(4, rowAt(y = 450f, stride = stride, count = count))
    }

    @Test
    fun `the gap under a row belongs to that row`() {
        // A press in the gap between two rows must start the hold on the row above rather than
        // falling into a dead strip. The ratio here is the rule; the dp values are the row's.
        assertEquals(0, rowAt(y = 58f, stride = stride, count = count))
    }

    @Test
    fun `a press past the last row starts nothing`() {
        assertEquals(-1, rowAt(y = 500f, stride = stride, count = count))
        assertEquals(-1, rowAt(y = -1f, stride = stride, count = count))
        assertEquals(-1, rowAt(y = 10f, stride = stride, count = 0))
    }
}
