package com.jarvis.app.data.composer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ComposerRequestsTest {

    private val requests = ComposerRequests()

    @Test
    fun `nothing is pending until something is submitted`() {
        assertNull(requests.pending.value)
        assertNull(requests.consume())
    }

    @Test
    fun `a submitted request is claimed exactly once`() {
        requests.submit(ComposerRequest("a note"))
        assertNotNull(requests.pending.value)

        assertEquals("a note", requests.consume()?.text)
        // The second claim is the rotation that recomposes the screen, or a second collector
        // racing the first — neither may apply a request that has already landed.
        assertNull(requests.consume())
        assertNull(requests.pending.value)
    }

    @Test
    fun `a second request arriving before the first is claimed is merged, not dropped`() {
        requests.submit(ComposerRequest("first"))
        requests.submit(ComposerRequest("second"))

        assertEquals("first second", requests.consume()?.text)
        assertNull(requests.consume())
    }

    @Test
    fun `a request submitted after a claim stands on its own`() {
        requests.submit(ComposerRequest("first"))
        requests.consume()

        requests.submit(ComposerRequest("second"))
        assertEquals("second", requests.consume()?.text)
    }
}
