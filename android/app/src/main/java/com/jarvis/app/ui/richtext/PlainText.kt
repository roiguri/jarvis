package com.jarvis.app.ui.richtext

/**
 * A message's markdown, reduced to the plain text a notification body reads (architecture
 * §5: "the notification body is derived here, and only here... the message's markdown
 * stripped to plain text client-side"). Walks the same [parseMessageBlocks] AST [RichText]
 * renders from, so a heading's `#`, a quote's `>`, emphasis markers, and fence backticks are
 * already gone by the time [RenderableBlock.plainText] is read — this function does not
 * re-derive anything the parse step already stripped, it only decides how [RenderableBlock]s
 * join into one readable string and how the two kinds whose content is not simply
 * [RenderableBlock.plainText] — [BlockKind.ListItem] and [BlockKind.Table] — render as text.
 *
 * A [BlockKind.ListItem]'s own [BlockKind.ListItem.marker] is prefixed (indented two spaces
 * per nesting level beyond the first) so a list still reads as a list rather than a run of
 * unmarked lines — the same marker [RichText] draws, not a re-derived one. A [BlockKind.Table]
 * carries its content on [BlockKind.Table.rows], not [RenderableBlock.runs] (see
 * [buildTableBlock]), so each row becomes one line, its cells joined by `" | "` — readable as
 * a row of values without claiming to be a real markdown table (no header rule, no column
 * padding).
 *
 * An accepted [org.commonmark.node.Link]'s plain text is its display text alone — no URL
 * appended — matching what [appendLink] already leaves on the run when the scheme is allowed.
 * A rejected link keeps [appendLink]'s own `text (scheme:rest)` parenthetical (or the deduped
 * bare target when the display text already was the URL); both are already baked into the
 * run's literal text at parse time, so neither needs a special case here.
 *
 * Blocks join on a blank line by default, so a heading, a paragraph, a quote, a code block,
 * and a table each read as their own paragraph. Two kinds join tighter, on a single newline:
 * consecutive [BlockKind.ListItem]s (one list's own per-item flattening, see [flattenList])
 * and consecutive [BlockKind.BlockQuote] lines (per-line flattening, see [flattenBlockQuote]) —
 * without this, a five-item list would read as five paragraphs, four blank lines apart.
 */
fun markdownToPlainText(text: String): String {
    val blocks = parseMessageBlocks(text)
    val builder = StringBuilder()
    var previousKind: BlockKind? = null
    for (block in blocks) {
        val line = plainTextForBlock(block)
        if (line.isEmpty()) continue
        if (builder.isNotEmpty()) {
            val tight = (block.kind is BlockKind.ListItem && previousKind is BlockKind.ListItem) ||
                (block.kind is BlockKind.BlockQuote && previousKind is BlockKind.BlockQuote)
            builder.append(if (tight) "\n" else "\n\n")
        }
        builder.append(line)
        previousKind = block.kind
    }
    return builder.toString()
}

/**
 * One [RenderableBlock]'s own plain-text line(s). [BlockKind.ListItem] and [BlockKind.Table]
 * carry content [RenderableBlock.plainText] alone cannot read (a marker field, a grid of
 * rows) — everything else, [RenderableBlock.plainText] already is the readable text.
 */
private fun plainTextForBlock(block: RenderableBlock): String = when (val kind = block.kind) {
    is BlockKind.ListItem -> {
        val indent = "  ".repeat((kind.depth - 1).coerceAtLeast(0))
        "$indent${kind.marker} ${block.plainText}"
    }
    is BlockKind.Table -> kind.rows.joinToString("\n") { row ->
        row.cells.joinToString(" | ") { it.plainText }
    }
    else -> block.plainText
}
