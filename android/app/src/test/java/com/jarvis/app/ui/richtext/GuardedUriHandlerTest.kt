package com.jarvis.app.ui.richtext

import android.content.ActivityNotFoundException
import androidx.compose.ui.platform.UriHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The half of the link boundary that runs *after* the tap. The allowlist ([LinkAllowlistTest])
 * decides what may become a tap at all; this decides that a tap on a target nothing can open
 * is survivable. Robolectric only for [ActivityNotFoundException] — the logic itself is a plain
 * function of its delegate.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GuardedUriHandlerTest {

    private class RecordingUriHandler(private val failWith: RuntimeException? = null) : UriHandler {
        val opened = mutableListOf<String>()

        override fun openUri(uri: String) {
            opened += uri
            failWith?.let { throw it }
        }
    }

    @Test
    fun `an openable target reaches the platform handler untouched`() {
        val platform = RecordingUriHandler()
        guardedUriHandler(platform).openUri("https://example.com")
        assertEquals(listOf("https://example.com"), platform.opened)
    }

    @Test
    fun `a target no installed app can open does not propagate out of the tap`() {
        val platform = RecordingUriHandler(ActivityNotFoundException("no mail app"))
        // The assertion is that this line returns rather than throwing — a mailto tap on a
        // device with no mail client must not take the app down (architecture §5).
        guardedUriHandler(platform).openUri("mailto:me@example.com")
        assertEquals(listOf("mailto:me@example.com"), platform.opened)
    }

    @Test
    fun `a failure that is not a missing handler is left alone`() {
        // The guard exists for one specific, expected condition. Swallowing everything would
        // turn a real bug in the open path into silence.
        val platform = RecordingUriHandler(IllegalStateException("something else broke"))
        val thrown = runCatching { guardedUriHandler(platform).openUri("https://example.com") }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException)
    }
}
