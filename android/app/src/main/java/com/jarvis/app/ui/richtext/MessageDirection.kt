package com.jarvis.app.ui.richtext

import androidx.compose.ui.unit.LayoutDirection


/**
 * Which way a message's own text runs.
 *
 * The protocol carries no `dir` field, deliberately. A field would be a second
 * source of truth and wrong the first time an agent forgot to set it. Direction
 * is a property of the content, so it is derived from the content.
 *
 * The realistic message here is not "a Hebrew message" — it is a **Hebrew sentence
 * carrying English identifiers, URLs and numbers**. So the rule is the Unicode
 * first-strong heuristic, the same one the platform itself uses: scan for the first
 * character that has a *strong* direction of its own and take that. Digits,
 * punctuation, whitespace, emoji and symbols are neutral — they have no opinion, and
 * a message opening with `"1. "` or `"("` must not be sentenced to LTR by it.
 *
 * Scope: **content bidi, and that is the whole of it.** The app's chrome stays
 * English permanently — that is a decision, not a deferral. There is no
 * `values-iw`, no mirrored layout, and the global `LayoutDirection` is never touched.
 *
 * And the invariant someone will otherwise "fix": **role position and text direction
 * are independent.** A Hebrew message from the user keeps its right-hand pill,
 * because that pill means *"you"* — not *"Hebrew"*.
 */
fun resolveMessageDirection(text: String): LayoutDirection {
    // Iterate CODE POINTS, not `Char`s. A `Char` is a UTF-16 code unit, so anything
    // outside the Basic Multilingual Plane — every emoji — is two of them, and a lone
    // surrogate reports a directionality of LEFT_TO_RIGHT. Scanning by `Char` therefore
    // made "👍 שלום" resolve to LTR: a Hebrew message that happened to open with an
    // emoji would have rendered left-aligned. Caught by a test, not by reading.
    var i = 0
    while (i < text.length) {
        val codePoint = text.codePointAt(i)
        when (Character.getDirectionality(codePoint)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
            -> return LayoutDirection.Rtl

            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return LayoutDirection.Ltr

            // Everything else is neutral or weak — digits, punctuation, whitespace,
            // currency, emoji. Keep looking: they carry no direction of their own.
            else -> Unit
        }
        i += Character.charCount(codePoint)
    }
    // No strong character anywhere ("42", "!!!", ""). Nothing to honour; use the
    // app's own direction rather than guessing.
    return LayoutDirection.Ltr
}
