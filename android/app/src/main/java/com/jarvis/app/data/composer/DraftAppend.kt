package com.jarvis.app.data.composer

/**
 * Folds [addition] onto the end of [current] — the one rule for text reaching the draft from
 * outside the composer, which may never destroy what the user has already typed. The result is
 * what the draft becomes, and the caret belongs at its end, which is also the end of what was
 * just added.
 *
 * [addition] is trimmed: shared text routinely carries trailing newlines, and left in place they
 * would put the caret on a blank line below the words. The separating space is added only when
 * [current] does not already end in whitespace, so a draft deliberately left open — "remind me
 * about " — is not given a second one.
 */
fun appendedDraft(current: String, addition: String): String {
    val trimmed = addition.trim()
    if (trimmed.isEmpty()) return current
    if (current.isBlank()) return trimmed
    val separator = if (current.last().isWhitespace()) "" else " "
    return current + separator + trimmed
}
