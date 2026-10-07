package com.jarvis.app.ui.chat

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer

/** Replace `[start, end)` of the draft with [text], then put the caret at [caret]. */
internal data class ListEdit(val start: Int, val end: Int, val text: String, val caret: Int)

// The marker must be followed by whitespace, as CommonMark requires — that is what keeps `**bold`,
// `---` and `-1` from reading as list items. Nine digits is CommonMark's own ceiling on a number.
private val LIST_MARKER = Regex("""^([ \t]*)(?:([-*+])|(\d{1,9})([.)]))([ \t]+)""")

/**
 * What Enter does to a list item, given the draft just after a newline landed at [newlineAt].
 *
 * The line that newline ended continues: the next line starts with the same indent, the same
 * bullet (or the next number, same delimiter) and the same gap — exactly what the user would have
 * typed. Later items are never renumbered: the renderer numbers a sent list itself, so the only
 * characters touched are the ones at the caret. An item with nothing in it ends the list instead —
 * its marker goes, along with the newline, leaving the caret on an empty line — but only when the
 * line below is empty too, so Enter at the start of an item's text still splits it.
 *
 * Null when the line is not a list item, which leaves the newline as typed.
 */
internal fun listContinuation(text: CharSequence, newlineAt: Int): ListEdit? {
    if (text.getOrNull(newlineAt) != '\n') return null
    val lineStart = if (newlineAt == 0) 0 else text.lastIndexOf('\n', newlineAt - 1) + 1
    val line = text.substring(lineStart, newlineAt)
    val match = LIST_MARKER.find(line) ?: return null
    val (indent, bullet, number, delimiter, gap) = match.destructured

    val restStart = newlineAt + 1
    val restEnd = text.indexOf('\n', restStart).let { if (it < 0) text.length else it }
    val itemBlank = line.substring(match.range.last + 1).isBlank()
    if (itemBlank && text.substring(restStart, restEnd).isBlank()) {
        return ListEdit(lineStart, restStart, "", lineStart)
    }

    val marker = if (bullet.isNotEmpty()) bullet else "${number.toLong() + 1}$delimiter"
    val inserted = indent + marker + gap
    return ListEdit(restStart, restStart, inserted, restStart + inserted.length)
}

/**
 * Where a single typed newline landed, or null when the edit was anything else.
 *
 * The edit is read as the one span between what [before] and [after] share at either end, with
 * the caret closing it — an Enter is that span ending in a newline. A composing word the IME
 * commits in the same batch rides in the span, so newlines are refused only *before* its last
 * character: a pasted block keeps exactly the text it carried.
 */
internal fun typedNewlineAt(
    before: CharSequence,
    after: CharSequence,
    selectionStart: Int,
    selectionEnd: Int,
): Int? {
    val caret = selectionStart
    if (caret != selectionEnd || caret == 0 || after[caret - 1] != '\n') return null
    // A deletion can leave a newline before the caret too; only a span that grew the text typed one.
    if (after.length <= before.length) return null
    val tailLength = after.length - caret
    if (tailLength > before.length || !before.endsWith(after.subSequence(caret, after.length))) return null
    val changeStart = before.commonPrefixWith(after).length
        .coerceAtMost(minOf(caret - 1, before.length - tailLength))
    if (after.subSequence(changeStart, caret - 1).contains('\n')) return null
    return caret - 1
}

/**
 * Continues a markdown list on Enter. An [InputTransformation] sees only what the user types, so
 * words a share or the restored draft put in the field are never rewritten — the draft's other
 * writers all go through `TextFieldState.edit`, which this never runs on.
 */
internal object ListContinuationTransformation : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val text = asCharSequence()
        val newlineAt = typedNewlineAt(originalText, text, selection.start, selection.end) ?: return
        val edit = listContinuation(text, newlineAt) ?: return
        replace(edit.start, edit.end, edit.text)
        placeCursorBeforeCharAt(edit.caret)
    }
}
