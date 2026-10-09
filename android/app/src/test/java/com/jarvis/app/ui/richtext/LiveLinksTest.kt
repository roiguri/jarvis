package com.jarvis.app.ui.richtext

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [liveLinks]: the ranges the composer accents. The first test is the promise the accent makes —
 * it marks exactly the links the renderer turns live — so it is asserted against
 * [parseMessageBlocks] over a spread of inputs rather than assumed from shared code.
 */
class LiveLinksTest {

    private fun renderedTargets(text: String): List<String> {
        val runs = parseMessageBlocks(text).flatMap { block ->
            val kind = block.kind
            if (kind is BlockKind.Table) kind.rows.flatMap { row -> row.cells.flatMap { it.runs } } else block.runs
        }
        // A link's display text can be split over several runs (emphasis inside a label); one
        // target per contiguous stretch of runs is one link.
        val targets = mutableListOf<String>()
        var previous: String? = null
        for (run in runs) {
            val url = run.linkUrl
            if (url != null && url != previous) targets += url
            previous = url
        }
        return targets
    }

    private fun sourceOf(text: String) = liveLinks(text).map { text.substring(it.start, it.end) }

    @Test
    fun `accents exactly the links the renderer makes live`() {
        val samples = listOf(
            "plain words, no link",
            "see https://example.com/a?b=1 now",
            "www.example.com and me@example.com",
            "[the guide](https://example.com/guide) is good",
            "[**bold** label](https://example.com)",
            "<https://example.com/angle>",
            "`https://in.code.com` is not a link, https://out.side.com is",
            "```\nhttps://fenced.com\n```\nafter https://after.com",
            "[bad](javascript:alert(1)) and [file](file:///etc/passwd)",
            "http://plain.example.com typed with its scheme",
            "- https://one.com\n- https://two.com",
            "> quoted https://quote.com",
            "| a | b |\n|---|---|\n| https://cell.com | x |",
            "נעשה את זה בשבת? trailguide.co/x https://trailguide.co/hikes",
            "two on a line https://a.com https://b.com",
        )
        for (text in samples) {
            assertEquals(text, renderedTargets(text), liveLinks(text).map { it.destination })
        }
    }

    @Test
    fun `ranges cover the link as typed`() {
        assertEquals(listOf("https://example.com/a?b=1"), sourceOf("see https://example.com/a?b=1 now"))
        assertEquals(listOf("www.example.com", "me@example.com"), sourceOf("www.example.com and me@example.com"))
        assertEquals(listOf("[the guide](https://example.com/guide)"), sourceOf("[the guide](https://example.com/guide) is good"))
        assertEquals(listOf("<https://example.com/angle>"), sourceOf("<https://example.com/angle>"))
    }

    @Test
    fun `ranges stay right past earlier lines and markers`() {
        val text = "first line\n- item https://one.com\n> quote https://two.com"
        assertEquals(listOf("https://one.com", "https://two.com"), sourceOf(text))
    }

    @Test
    fun `a label that wraps lines is one range, first character to last`() {
        val text = "before [a label\nthat wraps](https://example.com) after"
        assertEquals(listOf("[a label\nthat wraps](https://example.com)"), sourceOf(text))
    }

    @Test
    fun `a bare www host targets https, as the renderer does`() {
        assertEquals(listOf("https://www.example.com"), liveLinks("www.example.com").map { it.destination })
    }

    @Test
    fun `rejected schemes and code are not accented`() {
        assertEquals(emptyList<String>(), sourceOf("[bad](javascript:alert(1))"))
        assertEquals(emptyList<String>(), sourceOf("`https://in.code.com`"))
    }

    @Test
    fun `over the renderer's length guard nothing is accented`() {
        assertEquals(emptyList<SourceLink>(), liveLinks("https://a.com " + "x".repeat(20_001)))
    }
}
