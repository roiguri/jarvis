package com.jarvis.app.ui.chat

import com.jarvis.app.data.linkpreview.LinkPreview
import com.jarvis.app.data.linkpreview.LinkPreviewSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [ComposerLinkPreview]: which link the inset shows, when it is fetched, and when it goes. */
@OptIn(ExperimentalCoroutinesApi::class)
class ComposerLinkPreviewTest {

    private val a = "https://a.example.com/x"
    private val b = "https://b.example.com/y"

    private fun page(url: String) = LinkPreview(url, "title of $url", "site", null, 0)

    private class Harness(test: TestScope, source: LinkPreviewSource) {
        val text = MutableStateFlow("")
        val scope = CoroutineScope(StandardTestDispatcher(test.testScheduler))
        val preview = ComposerLinkPreview(
            scope = scope,
            draftText = text,
            source = source,
            debounceMs = 700,
            graceMs = 300,
            parseDispatcher = StandardTestDispatcher(test.testScheduler),
        )
    }

    private fun TestScope.harness(source: LinkPreviewSource = LinkPreviewSource { page(it) }) =
        Harness(this, source)

    @Test
    fun `nothing is fetched until typing pauses`() = runTest {
        val fetched = mutableListOf<String>()
        val h = harness { fetched += it; page(it) }
        h.text.value = "see $a"
        advanceTimeBy(600); runCurrent()
        assertEquals(ComposerPreview.Hidden, h.preview.state.value)
        assertEquals(emptyList<String>(), fetched)
        advanceTimeBy(200); runCurrent()
        assertEquals(ComposerPreview.Ready(a, page(a)), h.preview.state.value)
        assertEquals(listOf(a), fetched)
        h.scope.cancel()
    }

    @Test
    fun `a slow page shows loading, with its domain, once the grace has passed`() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val h = harness { gate.await(); page(it) }
        h.text.value = a
        advanceTimeBy(800); runCurrent()
        assertEquals(ComposerPreview.Hidden, h.preview.state.value)
        advanceTimeBy(300); runCurrent()
        assertEquals(ComposerPreview.Loading(a, "a.example.com"), h.preview.state.value)
        gate.complete(Unit); runCurrent()
        assertEquals(ComposerPreview.Ready(a, page(a)), h.preview.state.value)
        h.scope.cancel()
    }

    @Test
    fun `a fast answer, good or bad, never shows loading`() = runTest {
        for (answer in listOf<LinkPreview?>(page(a), null)) {
            val seen = mutableListOf<ComposerPreview>()
            val h = harness { kotlinx.coroutines.delay(100); answer }
            val watcher = h.scope.launch { h.preview.state.collect { seen += it } }
            h.text.value = a
            advanceTimeBy(2_000); runCurrent()
            assertTrue(seen.none { it is ComposerPreview.Loading })
            assertEquals(if (answer == null) ComposerPreview.Hidden else ComposerPreview.Ready(a, answer), h.preview.state.value)
            watcher.cancel()
            h.scope.cancel()
        }
    }

    @Test
    fun `only the first link is previewed, and only https`() = runTest {
        val h = harness()
        h.text.value = "mail me@x.com, http://plain.com, then $a and $b"
        advanceTimeBy(800); runCurrent()
        assertEquals(a, (h.preview.state.value as ComposerPreview.Ready).url)
        h.scope.cancel()
    }

    @Test
    fun `dismissing is per link — the next one gets its own preview`() = runTest {
        val h = harness()
        h.text.value = "$a and $b"
        advanceTimeBy(800); runCurrent()
        h.preview.dismiss(a)
        advanceTimeBy(800); runCurrent()
        assertEquals(b, (h.preview.state.value as ComposerPreview.Ready).url)
        h.preview.dismiss(b)
        advanceTimeBy(800); runCurrent()
        assertEquals(ComposerPreview.Hidden, h.preview.state.value)
        h.scope.cancel()
    }

    @Test
    fun `a dismissal lasts while the link is in the draft, and is forgotten once it leaves`() = runTest {
        val h = harness()
        h.text.value = a
        advanceTimeBy(1_100); runCurrent()
        h.preview.dismiss(a)
        h.text.value = "still here $a"
        advanceTimeBy(1_100); runCurrent()
        assertEquals(ComposerPreview.Hidden, h.preview.state.value)
        h.text.value = "gone"
        advanceTimeBy(1_100); runCurrent()
        h.text.value = "back $a"
        advanceTimeBy(1_100); runCurrent()
        assertEquals(a, (h.preview.state.value as ComposerPreview.Ready).url)
        h.scope.cancel()
    }

    @Test
    fun `removing the link hides the inset at once`() = runTest {
        val h = harness()
        h.text.value = a
        advanceTimeBy(800); runCurrent()
        h.text.value = "no link now"
        runCurrent()
        assertEquals(ComposerPreview.Hidden, h.preview.state.value)
        h.scope.cancel()
    }

    @Test
    fun `editing the link hides the old card at once, then previews the new one after the pause`() = runTest {
        val h = harness()
        h.text.value = a
        advanceTimeBy(800); runCurrent()
        h.text.value = b
        runCurrent()
        assertEquals(ComposerPreview.Hidden, h.preview.state.value)
        advanceTimeBy(800); runCurrent()
        assertEquals(b, (h.preview.state.value as ComposerPreview.Ready).url)
        h.scope.cancel()
    }

    @Test
    fun `a failed fetch hides the inset rather than drawing a stand-in`() = runTest {
        val h = harness { null }
        h.text.value = a
        advanceTimeBy(800); runCurrent()
        assertEquals(ComposerPreview.Hidden, h.preview.state.value)
        h.scope.cancel()
    }
}
