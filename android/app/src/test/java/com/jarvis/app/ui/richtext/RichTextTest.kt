package com.jarvis.app.ui.richtext

import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure logic behind [RichText] — parse, cache, direction, guard — is tested here
 * without Compose or a device. [style]'s output belongs to [RichTextInlineTest]; this
 * file stays at the theme-independent block model ([RenderableBlock]/[Run]) [style]
 * consumes. Width and other visual policy are not tested here either: there is no
 * `compose-ui-test` dependency, and the plan verifies those on glass instead.
 */
class RichTextTest {

    @Test
    fun `a multi-paragraph message splits into one block per paragraph`() {
        val blocks = parseMessageBlocks("First paragraph.\n\nSecond paragraph.\n\nThird.")
        assertEquals(3, blocks.size)
        assertEquals("First paragraph.", blocks[0].plainText)
        assertEquals("Second paragraph.", blocks[1].plainText)
        assertEquals("Third.", blocks[2].plainText)
    }

    @Test
    fun `each paragraph resolves its own direction`() {
        val blocks = parseMessageBlocks("hello\n\nשלום")
        assertEquals(LayoutDirection.Ltr, blocks[0].direction)
        assertEquals(LayoutDirection.Rtl, blocks[1].direction)
    }

    @Test
    fun `english then hebrew - neither paragraph inherits the other's direction`() {
        val blocks = parseMessageBlocks("This is English.\n\nזה עברית.")
        assertEquals(2, blocks.size)
        assertEquals(LayoutDirection.Ltr, blocks[0].direction)
        assertEquals(LayoutDirection.Rtl, blocks[1].direction)
    }

    @Test
    fun `hebrew then english - the reverse order, same independence`() {
        // The exact "whole bubble latches to one direction" bug the per-block design
        // exists to avoid: reversing the order must not flip which paragraph is which.
        val blocks = parseMessageBlocks("זה עברית.\n\nThis is English.")
        assertEquals(2, blocks.size)
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
        assertEquals(LayoutDirection.Ltr, blocks[1].direction)
    }

    @Test
    fun `inline markers are consumed from the plain text regardless of styling`() {
        // Styling itself (the bold span) is RichTextInlineTest's job; this pins that the
        // block's plain text — what direction resolution and any future plain-text
        // consumer sees — never carries the ** delimiters.
        val blocks = parseMessageBlocks("**Bold** stays normal weight")
        assertEquals(1, blocks.size)
        assertEquals("Bold stays normal weight", blocks[0].plainText)
    }

    @Test
    fun `a bold word yields a run carrying exactly the Bold style`() {
        val blocks = parseMessageBlocks("**bold**")
        val run = blocks[0].runs.single()
        assertEquals("bold", run.text)
        assertEquals(setOf(InlineStyle.Bold), run.styles)
    }

    @Test
    fun `nesting yields a run carrying both active styles, and only that run`() {
        val blocks = parseMessageBlocks("*outer **inner** outer*")
        assertEquals("outer inner outer", blocks[0].plainText)

        val innerRun = blocks[0].runs.single { it.text == "inner" }
        assertEquals(setOf(InlineStyle.Italic, InlineStyle.Bold), innerRun.styles)

        val outerOnlyRuns = blocks[0].runs.filter { it.text != "inner" }
        assertTrue(outerOnlyRuns.isNotEmpty())
        assertTrue(outerOnlyRuns.all { it.styles == setOf(InlineStyle.Italic) })
    }

    @Test
    fun `an inline code run carries the Code style over the clean literal`() {
        val blocks = parseMessageBlocks("`git status`")
        val run = blocks[0].runs.single()
        assertEquals("git status", run.text)
        assertEquals(setOf(InlineStyle.Code), run.styles)
    }

    @Test
    fun `an unsupported block type falls back to flattened plain text, never blank`() {
        // An indented code block doesn't have dedicated rendering yet (heading, blockquote,
        // list, and now fenced code do - see RichTextBlockTest / RichTextListTest /
        // RichTextCodeTest); a still-unsupported kind must still surface its text rather
        // than going blank.
        val blocks = parseMessageBlocks("    one\n    two")
        assertTrue(blocks.all { it.plainText.isNotBlank() })
        assertTrue(blocks.any { it.plainText.contains("one") && it.plainText.contains("two") })
        assertEquals(BlockKind.Paragraph, blocks.single().kind)
    }

    @Test
    fun `same localId and text returns the cached parse by identity`() {
        val cache = ParsedBlocksCache(capacity = 8)
        val first = parseAndCache(localId = 1L, text = "hello", cache = cache)
        val second = parseAndCache(localId = 1L, text = "hello", cache = cache)
        assertSame(first, second)
    }

    @Test
    fun `different text re-parses rather than reusing the cached entry`() {
        val cache = ParsedBlocksCache(capacity = 8)
        val first = parseAndCache(localId = 1L, text = "hello", cache = cache)
        val second = parseAndCache(localId = 1L, text = "goodbye", cache = cache)
        assertNotSame(first, second)
    }

    @Test
    fun `different localId re-parses even for identical text`() {
        // localId, never serverId — serverId is null before a send is acked, so keying
        // on it would collide every unsent message onto one cache entry.
        val cache = ParsedBlocksCache(capacity = 8)
        val first = parseAndCache(localId = 1L, text = "hello", cache = cache)
        val second = parseAndCache(localId = 2L, text = "hello", cache = cache)
        assertNotSame(first, second)
    }

    @Test
    fun `the bounded cache evicts its oldest entry once past capacity`() {
        val cache = ParsedBlocksCache(capacity = 2)
        cache.put(parsedBlocksCacheKey(1L, "a"), parseMessageBlocks("a"))
        cache.put(parsedBlocksCacheKey(2L, "b"), parseMessageBlocks("b"))
        cache.put(parsedBlocksCacheKey(3L, "c"), parseMessageBlocks("c"))

        assertNull(cache.get(parsedBlocksCacheKey(1L, "a")))
        assertTrue(cache.get(parsedBlocksCacheKey(2L, "b")) != null)
        assertTrue(cache.get(parsedBlocksCacheKey(3L, "c")) != null)
    }

    @Test
    fun `a read promotes recency - the touched entry survives eviction, not the oldest`() {
        // accessOrder LRU: reading an entry must make it most-recent, so a later insert
        // evicts the least-recently-USED one, not merely the oldest-inserted.
        val cache = ParsedBlocksCache(capacity = 2)
        cache.put(parsedBlocksCacheKey(1L, "a"), parseMessageBlocks("a"))
        cache.put(parsedBlocksCacheKey(2L, "b"), parseMessageBlocks("b"))
        // Touch "a", making "b" the least recently used.
        assertTrue(cache.get(parsedBlocksCacheKey(1L, "a")) != null)
        cache.put(parsedBlocksCacheKey(3L, "c"), parseMessageBlocks("c"))

        assertTrue(cache.get(parsedBlocksCacheKey(1L, "a")) != null) // survived: recently read
        assertNull(cache.get(parsedBlocksCacheKey(2L, "b")))         // evicted: least recently used
        assertTrue(cache.get(parsedBlocksCacheKey(3L, "c")) != null)
    }

    @Test
    fun `a wide flat list under the length cap is parsed, not guarded`() {
        // The guards bound gross length and nesting depth, not parse time: a wide but
        // shallow, under-cap input parses normally rather than degrading to the raw
        // fallback. Accepted because the source is our own agent — see the guard KDoc in
        // RichText.kt. This test pins that accepted behaviour so a future reader knows the
        // gap is deliberate, not an oversight.
        val wideList = (1..300).joinToString("\n") { "- item $it" }
        val blocks = parseMessageBlocks(wideList)
        // Parsed: one ListItem block per line (see RichTextListTest), not the raw-string
        // guard fallback, which would return a single block with the "- " markers intact.
        assertEquals(300, blocks.size)
        assertEquals("item 1", blocks.first().plainText)
        assertEquals("item 300", blocks.last().plainText)
        assertTrue(blocks.all { it.kind is BlockKind.ListItem })
        assertTrue(blocks.none { it.plainText.contains("- item") })
    }

    @Test
    fun `an over-cap input degrades to a single plain-text block instead of parsing`() {
        val huge = "*".repeat(30_000)
        val blocks = parseMessageBlocks(huge)
        assertEquals(1, blocks.size)
        // Degraded, not parsed: the raw asterisks come back untouched, not consumed as
        // emphasis markers the way the bold test above shows for ordinary input.
        assertEquals(huge, blocks[0].plainText)
        assertEquals(emptySet<InlineStyle>(), blocks[0].runs.single().styles)
    }

    @Test
    fun `pathologically deep nesting within the length cap also degrades`() {
        // Short in characters, deep in structure — each blockquote level costs one
        // character, so this stays under the length cap while blowing the depth cap.
        val deep = ">".repeat(500) + " x"
        val blocks = parseMessageBlocks(deep)
        assertEquals(1, blocks.size)
        assertEquals(deep, blocks[0].plainText)
    }
}
