package com.jarvis.app.ui.search

/**
 * The spans of [text] that [term] matched, for the screen to tint.
 *
 * **Computed here rather than returned by the hub, and that is a deliberate saving.** The term
 * is already known on this side, so offsets on the wire would be a second copy of something
 * derivable — and FTS5's offsets index the *derived* body (a message's text joined to its
 * block summary), which is not the string being drawn.
 *
 * Every whitespace-separated token is matched case-insensitively, which is what makes the
 * tinting agree with what the index did: the hub AND-joins the same tokens and matches the
 * last one as a prefix, so the literal token appears in any text the hub returned for it. A
 * token the hub matched through a block summary has nothing to tint in the message's own
 * text, and correctly tints nothing rather than guessing at a span.
 *
 * Ranges come back ascending and non-overlapping — overlaps are merged, so a term like
 * `lis lisbon` tints one run rather than drawing a span twice over.
 */
fun matchedSpans(text: String, term: String): List<IntRange> {
    val tokens = term.split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
    if (tokens.isEmpty() || text.isEmpty()) return emptyList()

    val found = mutableListOf<IntRange>()
    for (token in tokens) {
        var from = 0
        while (from <= text.length - token.length) {
            val at = text.indexOf(token, from, ignoreCase = true)
            if (at < 0) break
            found += at until (at + token.length)
            // Advance by one rather than by the token's length, so overlapping
            // occurrences of a repeated token are all found — "aa" within "aaa".
            from = at + 1
        }
    }
    if (found.isEmpty()) return emptyList()

    found.sortBy { it.first }
    val merged = mutableListOf(found.first())
    for (span in found.drop(1)) {
        val last = merged.last()
        // Adjacent as well as overlapping: two runs that touch are one run, or the
        // tint would be drawn with a seam down the middle of a matched word.
        if (span.first <= last.last + 1) {
            merged[merged.lastIndex] = last.first..maxOf(last.last, span.last)
        } else {
            merged += span
        }
    }
    return merged
}
