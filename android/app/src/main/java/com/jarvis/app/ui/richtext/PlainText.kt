package com.jarvis.app.ui.richtext

/**
 * How a [Run] carrying [InlineStyle.Link] becomes plain text — the one thing that differs
 * between the notification body ([markdownToPlainText]'s own default) and a Copy/Share export
 * (`joinForExport` in `ui/chat/MessageAction.kt`). Every other run — code, emphasis, a rejected
 * link's already-resolved parenthetical — reads the same regardless: parse time has already
 * stripped its markup, so nothing downstream of it needs to know which reader is asking.
 */
internal fun interface LinkPlainText {
    fun of(run: Run): String
}

/** The notification body's own choice: the display text alone, no URL appended. */
internal val DISPLAY_TEXT_ONLY = LinkPlainText { it.text }

/**
 * A Copy/Share export's own choice: `display (url)`, so a plain-text paste still carries the
 * destination a rendered link would otherwise only show as an underline. Deduped to the url
 * alone when the display text already IS the url — a bare autolink — so an autolink never
 * doubles up as `url (url)`.
 *
 * The dedup ignores a scheme the author never typed ([withoutScheme]): a bare `me@example.com`
 * is autolinked to `mailto:me@example.com` and a bare `www.x.com` to `https://www.x.com`, and
 * pasting either back as `me@example.com (mailto:me@example.com)` echoes a prefix the user
 * never wrote and gains them nothing. Only *allowed* links reach this at all — a rejected one
 * carries no [Run.linkUrl], its target having already been resolved into a visible
 * parenthetical at parse time — so loosening the test here cannot hide a scheme the way it
 * would in [appendLink]'s rejection branch.
 */
internal val LABEL_AND_URL = LinkPlainText { run ->
    val url = run.linkUrl
    if (url == null || run.text == url || run.text == withoutScheme(url)) run.text else "${run.text} ($url)"
}

/**
 * A message's markdown, reduced to the plain text a notification body reads (architecture
 * §5: "the notification body is derived here, and only here... the message's markdown
 * stripped to plain text client-side"). Parses fresh via [parseMessageBlocks] — a notification
 * has no cached [RenderableBlock]s to reuse, unlike a message already on screen (see
 * [plainTextOfBlocks], which a caller holding those blocks already — a `localId`-keyed
 * [parseAndCache] hit — can call directly instead of re-parsing).
 */
fun markdownToPlainText(text: String): String = plainTextOfBlocks(parseMessageBlocks(text), DISPLAY_TEXT_ONLY)

/**
 * Reduces already-parsed [blocks] to plain text — the join [markdownToPlainText] itself is a
 * thin wrapper over. A heading's `#`, a quote's `>`, emphasis markers, and fence backticks are
 * already gone by the time a [Run]'s own [Run.text] is read; this function does not re-derive
 * anything the parse step already stripped, it only decides how [RenderableBlock]s join into
 * one readable string, how a [Run] carrying a link reads (per [linkText]), and how the two
 * kinds whose content is not simply a straight run concatenation — [BlockKind.ListItem] and
 * [BlockKind.Table] — render as text.
 *
 * A [BlockKind.ListItem]'s own [BlockKind.ListItem.marker] is prefixed (indented two spaces
 * per nesting level beyond the first) so a list still reads as a list rather than a run of
 * unmarked lines — the same marker [RichText] draws, not a re-derived one. A [BlockKind.Table]
 * carries its content on [BlockKind.Table.rows], not [RenderableBlock.runs] (see
 * [buildTableBlock]), so each row becomes one line, its cells joined by `" | "` — readable as
 * a row of values without claiming to be a real markdown table (no header rule, no column
 * padding).
 *
 * Blocks join on a blank line by default, so a heading, a paragraph, a quote, a code block,
 * and a table each read as their own paragraph. Two kinds join tighter, on a single newline:
 * consecutive [BlockKind.ListItem]s (one list's own per-item flattening, see [flattenList])
 * and consecutive [BlockKind.BlockQuote] lines (per-line flattening, see [flattenBlockQuote]) —
 * without this, a five-item list would read as five paragraphs, four blank lines apart.
 */
internal fun plainTextOfBlocks(blocks: List<RenderableBlock>, linkText: LinkPlainText = DISPLAY_TEXT_ONLY): String {
    val builder = StringBuilder()
    var previousKind: BlockKind? = null
    for (block in blocks) {
        val line = plainTextForBlock(block, linkText)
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
 * One [RenderableBlock]'s own plain-text line(s), per [linkText]'s choice for a link run.
 * [BlockKind.ListItem] and [BlockKind.Table] carry content a straight run concatenation alone
 * cannot read (a marker field, a grid of rows) — everything else is just its own runs joined.
 */
private fun plainTextForBlock(block: RenderableBlock, linkText: LinkPlainText): String = when (val kind = block.kind) {
    is BlockKind.ListItem -> {
        val indent = "  ".repeat((kind.depth - 1).coerceAtLeast(0))
        "$indent${kind.marker} ${runsToPlainText(block.runs, linkText)}"
    }
    is BlockKind.Table -> kind.rows.joinToString("\n") { row ->
        row.cells.joinToString(" | ") { runsToPlainText(it.runs, linkText) }
    }
    else -> runsToPlainText(block.runs, linkText)
}

/**
 * [runs] joined to plain text, substituting [linkText]'s own reading for a run that carries an
 * accepted link (styled [InlineStyle.Link] with a non-null [Run.linkUrl] — a rejected link
 * carries neither, so it always falls to [Run.text] alone, already resolved at parse time).
 */
private fun runsToPlainText(runs: List<Run>, linkText: LinkPlainText): String = buildString {
    for (run in runs) {
        append(if (InlineStyle.Link in run.styles && run.linkUrl != null) linkText.of(run) else run.text)
    }
}
