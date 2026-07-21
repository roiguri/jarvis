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

    @Test
    fun `toggle adds a second id onto the existing selection`() {
        val selection = MessageSelection()
        selection.enter(1L)

        selection.toggle(2L)

        assertTrue(selection.isActive)
        assertEquals(2, selection.count)
        assertEquals(setOf(1L, 2L), selection.selectedIds)
    }

    @Test
    fun `toggling an already-selected id removes just that one`() {
        val selection = MessageSelection()
        selection.enter(1L)
        selection.toggle(2L)

        selection.toggle(2L)

        assertEquals(1, selection.count)
        assertEquals(setOf(1L), selection.selectedIds)
    }

    @Test
    fun `toggling the last remaining id off collapses the selection`() {
        val selection = MessageSelection()
        selection.enter(1L)

        selection.toggle(1L)

        assertFalse(selection.isActive)
        assertEquals(emptySet<Long>(), selection.selectedIds)
    }

    @Test
    fun `selection holds non-contiguous ids, skipping the one between them`() {
        val selection = MessageSelection()
        selection.enter(1L)

        selection.toggle(3L)

        assertEquals(2, selection.count)
        assertEquals(setOf(1L, 3L), selection.selectedIds)
    }
}
