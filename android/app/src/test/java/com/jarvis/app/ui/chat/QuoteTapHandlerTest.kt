package com.jarvis.app.ui.chat

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class QuoteTapHandlerTest {
    private val open: () -> Unit = {}

    @Test
    fun `with nothing selected the tap opens the original`() {
        assertSame(open, quoteTapHandler(selectionActive = false, open = open))
    }

    @Test
    fun `while selecting the quote has no click so the bubble toggles`() {
        assertNull(quoteTapHandler(selectionActive = true, open = open))
    }

    @Test
    fun `with no handler the card stays inert`() {
        assertNull(quoteTapHandler(selectionActive = false, open = null))
    }
}
