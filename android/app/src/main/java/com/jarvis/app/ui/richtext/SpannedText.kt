package com.jarvis.app.ui.richtext

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan

/**
 * A message's markdown, reduced to the [Spanned] a notification body posts — the one Android
 * surface downstream of a notification that can render more than a bare [String].
 * [markdownToPlainText] drops every markdown marker outright; this keeps exactly the two this
 * surface *can* show, as [StyleSpan] ranges over the same stripped text: **bold** and *italic*.
 * Everything else a notification has no form for regardless — a heading's size, a code span's
 * monospace, a table's grid, a link's tap target — flattens to its own plain run, the identical
 * block-by-block reduction [markdownToPlainText] already applies to all of them; only the
 * emphasis handling differs between the two functions.
 */
fun markdownToSpanned(text: String): Spanned = spannedOfBlocks(parseMessageBlocks(text))

/**
 * [blocks] joined the same way [plainTextOfBlocks] joins them — a blank line between ordinary
 * blocks, a single line break between consecutive list items or consecutive quote lines (see
 * that function's own doc for why) — but built as a [Spanned] instead of a plain [String], so a
 * bold/italic run keeps its [StyleSpan] through the join.
 */
internal fun spannedOfBlocks(blocks: List<RenderableBlock>): Spanned {
    val builder = SpannableStringBuilder()
    var previousKind: BlockKind? = null
    for (block in blocks) {
        val line = SpannableStringBuilder()
        appendBlock(line, block)
        if (line.isEmpty()) continue
        if (builder.isNotEmpty()) {
            val tight = (block.kind is BlockKind.ListItem && previousKind is BlockKind.ListItem) ||
                (block.kind is BlockKind.BlockQuote && previousKind is BlockKind.BlockQuote)
            builder.append(if (tight) "\n" else "\n\n")
        }
        builder.append(line)
        previousKind = block.kind
    }
    return builder
}

/**
 * One [RenderableBlock]'s own spanned line(s) — [BlockKind.ListItem] keeps its marker (a plain
 * character, not a span: a notification has no bullet glyph of its own) and [BlockKind.Table]
 * reads its grid off [BlockKind.Table.rows] the same way [plainTextForBlock] does; everything
 * else is just its own runs.
 */
private fun appendBlock(builder: SpannableStringBuilder, block: RenderableBlock) {
    when (val kind = block.kind) {
        is BlockKind.ListItem -> {
            val indent = "  ".repeat((kind.depth - 1).coerceAtLeast(0))
            builder.append("$indent${kind.marker} ")
            appendRuns(builder, block.runs)
        }
        is BlockKind.Table -> kind.rows.forEachIndexed { rowIndex, row ->
            if (rowIndex > 0) builder.append("\n")
            row.cells.forEachIndexed { cellIndex, cell ->
                if (cellIndex > 0) builder.append(" | ")
                appendRuns(builder, cell.runs)
            }
        }
        else -> appendRuns(builder, block.runs)
    }
}

/**
 * [runs] appended in order — always [Run.text] alone, never [Run.linkUrl]: the same reading
 * [DISPLAY_TEXT_ONLY] gives a link run, so an accepted link degrades to its label with no tap
 * target rather than the `label (url)` a Copy/Share export would append. Bold/italic become a
 * [StyleSpan] over exactly the run's own range; every other [InlineStyle] (code, strikethrough,
 * a rejected link's muted parenthetical) contributes its text with no span at all — a
 * notification has no rendering for any of them.
 */
private fun appendRuns(builder: SpannableStringBuilder, runs: List<Run>) {
    for (run in runs) {
        val start = builder.length
        builder.append(run.text)
        val end = builder.length
        if (end == start) continue
        val style = when {
            InlineStyle.Bold in run.styles && InlineStyle.Italic in run.styles -> Typeface.BOLD_ITALIC
            InlineStyle.Bold in run.styles -> Typeface.BOLD
            InlineStyle.Italic in run.styles -> Typeface.ITALIC
            else -> null
        }
        if (style != null) {
            builder.setSpan(StyleSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
