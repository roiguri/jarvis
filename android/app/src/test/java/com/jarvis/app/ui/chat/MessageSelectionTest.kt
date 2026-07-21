package com.jarvis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [MessageSelection]'s `enter`/`clear` lifecycle. */
class MessageSelectionTest {

    @Test
    fun `enter selects exactly that one message`() {
        val selection = MessageSelection()
        selection.enter(42L)
        assertTrue(selection.isActive)
        assertEquals(1, selection.count)
        assertEquals(setOf(42L), selection.selectedIds)
    }

    @Test
    fun `clear exits selection entirely`() {
        val selection = MessageSelection()
        selection.enter(42L)

        selection.clear()

        assertFalse(selection.isActive)
        assertEquals(0, selection.count)
        assertEquals(emptySet<Long>(), selection.selectedIds)
    }
}
