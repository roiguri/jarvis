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
 * without Compose or a device. Width and other visual policy are not: there is no
 * `compose-ui-test` dependency, and the plan verifies those on glass instead.
 */
class RichTextTest {

    @Test
    fun `a multi-paragraph message splits into one block per paragraph`() {
        val blocks = parseMessageBlocks("First paragraph.\n\nSecond paragraph.\n\nThird.")
        assertEquals(3, blocks.size)
        assertEquals("First paragraph.", blocks[0].text.text)
        assertEquals("Second paragraph.", blocks[1].text.text)
        assertEquals("Third.", blocks[2].text.text)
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
        assertEquals("Bold stays normal weight", blocks[0].text.text)
    }

    @Test
    fun `an unsupported block type falls back to flattened plain text, never blank`() {
        // Neither heading nor list rendering exists yet; both must still surface text.
        val blocks = parseMessageBlocks("# Heading\n\n- one\n- two")
        assertTrue(blocks.all { it.text.isNotBlank() })
        assertTrue(blocks.any { it.text.contains("Heading") })
        assertTrue(blocks.any { it.text.contains("one") && it.text.contains("two") })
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
        assertEquals(1, blocks.size)
        // Parsed: the "- " list markers are consumed. The raw-string guard fallback would
        // keep them, so their absence proves the parser ran rather than degrading.
        assertTrue(blocks[0].text.contains("item 1"))
        assertTrue(blocks[0].text.contains("item 300"))
        assertTrue(!blocks[0].text.contains("- item"))
    }

    @Test
    fun `an over-cap input degrades to a single plain-text block instead of parsing`() {
        val huge = "*".repeat(30_000)
        val blocks = parseMessageBlocks(huge)
        assertEquals(1, blocks.size)
        // Degraded, not parsed: the raw asterisks come back untouched, not consumed as
        // emphasis markers the way the bold test above shows for ordinary input.
        assertEquals(huge, blocks[0].text.text)
    }

    @Test
    fun `pathologically deep nesting within the length cap also degrades`() {
        // Short in characters, deep in structure — each blockquote level costs one
        // character, so this stays under the length cap while blowing the depth cap.
        val deep = ">".repeat(500) + " x"
        val blocks = parseMessageBlocks(deep)
        assertEquals(1, blocks.size)
        assertEquals(deep, blocks[0].text.text)
    }
}
