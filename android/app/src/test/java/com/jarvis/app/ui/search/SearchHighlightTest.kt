package com.jarvis.app.ui.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchHighlightTest {

    @Test
    fun `a whole word is one span`() {
        assertEquals(listOf(9..14), matchedSpans("book the lisbon flights", "lisbon"))
    }

    @Test
    fun `the word still being typed tints the part that matched`() {
        // The hub matched this as a prefix, so the tint has to agree — anything else
        // returns a row with no visible reason for being there.
        assertEquals(listOf(9..12), matchedSpans("book the lisbon flights", "lisb"))
    }

    @Test
    fun `case does not matter, and the tint follows the text's own casing`() {
        assertEquals(listOf(9..14), matchedSpans("book the Lisbon flights", "LISBON"))
    }

    @Test
    fun `each word of a multi-word term is tinted`() {
        assertEquals(listOf(0..3, 9..15), matchedSpans("book the flights", "book flights"))
    }

    @Test
    fun `every occurrence is tinted, not only the first`() {
        assertEquals(listOf(0..5, 14..19), matchedSpans("lisbon or not lisbon", "lisbon"))
    }

    @Test
    fun `overlapping tokens merge into one run rather than drawing twice`() {
        assertEquals(listOf(0..5), matchedSpans("lisbon", "lis lisbon"))
    }

    @Test
    fun `adjacent runs merge, so a matched word has no seam down the middle`() {
        assertEquals(listOf(0..5), matchedSpans("abcdef", "abc def"))
    }

    @Test
    fun `repeated characters find their overlapping occurrences`() {
        assertEquals(listOf(0..2), matchedSpans("aaa", "aa"))
    }

    @Test
    fun `a term that is not in the text tints nothing`() {
        // The row is here because a block summary matched — there is nothing in the
        // message's own text to point at, and inventing a span would be a lie about why.
        assertEquals(emptyList<IntRange>(), matchedSpans("book the flights", "deadlift"))
    }

    @Test
    fun `an empty term or empty text tints nothing`() {
        assertEquals(emptyList<IntRange>(), matchedSpans("book the flights", ""))
        assertEquals(emptyList<IntRange>(), matchedSpans("book the flights", "   "))
        assertEquals(emptyList<IntRange>(), matchedSpans("", "lisbon"))
    }

    @Test
    fun `a term longer than the text tints nothing rather than running off the end`() {
        assertEquals(emptyList<IntRange>(), matchedSpans("hi", "hilarious"))
    }

    @Test
    fun `spans come back ascending, whatever order the tokens were typed in`() {
        val spans = matchedSpans("book the flights", "flights book")
        assertEquals(listOf(0..3, 9..15), spans)
    }
}
