package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.ui.chat.SlashMenuState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The `+` sheet's own open/close lifecycle. */
class AttachSheetStateTest {

    @Test
    fun `starts closed`() {
        assertFalse(AttachSheetState().isOpen)
    }

    @Test
    fun `open flips isOpen`() {
        val state = AttachSheetState()
        state.open()
        assertTrue(state.isOpen)
    }

    @Test
    fun `dismiss flips isOpen back`() {
        val state = AttachSheetState()
        state.open()
        state.dismiss()
        assertFalse(state.isOpen)
    }

    @Test
    fun `toggle opens when closed and closes when open`() {
        val state = AttachSheetState()

        state.toggle()
        assertTrue(state.isOpen)

        state.toggle()
        assertFalse(state.isOpen)
    }

    /**
     * The tray is non-modal: opening it must never reach into `SlashMenuState`. A real
     * `SlashMenuState` here, left untouched by every call below, is what proves that — not
     * merely that `AttachSheetState` has no such parameter to call.
     */
    @Test
    fun `opening the attach sheet never touches an open slash menu`() {
        val slashMenuState = SlashMenuState(listOf(CommandDto("card", "Show a card")))
        slashMenuState.onDraftChanged("/ca")
        assertTrue(slashMenuState.current.isOpen)

        val attachSheetState = AttachSheetState()
        attachSheetState.toggle()

        assertTrue(attachSheetState.isOpen)
        assertTrue(slashMenuState.current.isOpen)
    }
}
