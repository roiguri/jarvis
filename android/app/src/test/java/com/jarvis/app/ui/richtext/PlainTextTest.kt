package com.jarvis.app.ui.richtext

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [markdownToPlainText] — the notification-body reduction (architecture §5) of the same AST
 * [RichText] renders. Covers every [BlockKind] and inline [InlineStyle] this file's parser
 * produces: markers, fences, and emphasis characters must all be gone from the output, while
 * the two kinds whose content is not simply [RenderableBlock.plainText] — [BlockKind.ListItem]
 * (a marker field) and [BlockKind.Table] (a grid of rows) — must still read as a list and a
 * table. No Compose UI, no device, no [RenderPalette] — this function is one step upstream of
 * styling entirely.
 */
class PlainTextTest {

    // --- One block, no markdown left over ---

    @Test
    fun `a plain paragraph passes through unchanged`() {
        assertEquals("Plain paragraph.", markdownToPlainText("Plain paragraph."))
    }

    @Test
    fun `a heading loses its marker but keeps its text`() {
        assertEquals("A Heading", markdownToPlainText("### A Heading"))
    }

    @Test
    fun `bold, italic, and strikethrough markers are stripped, the text kept`() {
        assertEquals(
            "bold italic strike",
            markdownToPlainText("**bold** *italic* ~~strike~~"),
        )
    }

    @Test
    fun `inline code loses its backticks but keeps its content`() {
        assertEquals("a code span", markdownToPlainText("a `code` span"))
    }

    @Test
    fun `a blockquote loses its marker but keeps its text`() {
        assertEquals("Quoted line", markdownToPlainText("> Quoted line"))
    }

    @Test
    fun `a fenced code block loses its fence and language hint but keeps its content`() {
        assertEquals(
            "def hello():\n    return 1",
            markdownToPlainText("```python\ndef hello():\n    return 1\n```"),
        )
    }

    @Test
    fun `an unclosed fence still degrades to its content, not dropped`() {
        assertEquals("still here", markdownToPlainText("```python\nstill here"))
    }

    // --- Links: accepted vs. rejected, and the dedup case ---

    @Test
    fun `an accepted link renders as its display text alone, no URL appended`() {
        assertEquals("Example", markdownToPlainText("[Example](https://example.com)"))
    }

    @Test
    fun `a rejected link keeps its text and shows its raw target in a parenthetical`() {
        assertEquals(
            "Click here (javascript:alert(1))",
            markdownToPlainText("[Click here](javascript:alert(1))"),
        )
    }

    @Test
    fun `a rejected link whose display text already is the URL shows it once, not twice`() {
        assertEquals(
            "javascript:alert(1)",
            markdownToPlainText("[javascript:alert(1)](javascript:alert(1))"),
        )
    }

    // --- Lists: marker kept, structure readable, items joined tight ---

    @Test
    fun `a bullet list item keeps its bullet marker, not a raw dash`() {
        assertEquals("• one", markdownToPlainText("- one"))
    }

    @Test
    fun `an ordered list item keeps its number and delimiter`() {
        assertEquals("1. alpha", markdownToPlainText("1. alpha"))
    }

    @Test
    fun `consecutive list items join on a single newline, not a blank line`() {
        assertEquals(
            "• one\n• two\n• three",
            markdownToPlainText("- one\n- two\n- three"),
        )
    }

    @Test
    fun `ordered list items number in source order, joined tight`() {
        assertEquals(
            "1. alpha\n2. beta\n3. gamma",
            markdownToPlainText("1. alpha\n2. beta\n3. gamma"),
        )
    }

    @Test
    fun `a nested list item is indented under its parent, marker still readable`() {
        assertEquals(
            "• one\n  ◦ one-a\n  ◦ one-b\n• two",
            markdownToPlainText("- one\n  - one-a\n  - one-b\n- two"),
        )
    }

    // --- Blockquote nesting: also joined tight, same discipline as a list ---

    @Test
    fun `a nested blockquote's lines join on a single newline, each losing its own marker`() {
        assertEquals(
            "outer\ninner",
            markdownToPlainText("> outer\n> > inner"),
        )
    }

    // --- Table: cells become one line per row, pipe-joined ---

    @Test
    fun `a table's cells become readable lines, one row per line, cells pipe-joined`() {
        val table = """
            | Feature | Status |
            |---------|--------|
            | tables  | yes    |
            | code    | yes    |
        """.trimIndent()
        assertEquals(
            "Feature | Status\ntables | yes\ncode | yes",
            markdownToPlainText(table),
        )
    }

    @Test
    fun `a table cell's own emphasis is stripped, same as any other run`() {
        val table = "| **Feature** | Status |\n|---|---|\n| tables | yes |"
        assertEquals(
            "Feature | Status\ntables | yes",
            markdownToPlainText(table),
        )
    }

    // --- Multi-block messages: paragraph-separated, except lists/quotes join tight ---

    @Test
    fun `a paragraph, a heading, and a list in one message separate on blank lines, the list itself joined tight`() {
        assertEquals(
            "Intro paragraph.\n\nHeading\n\n• item one\n• item two",
            markdownToPlainText("Intro paragraph.\n\n## Heading\n\n- item one\n- item two"),
        )
    }

    @Test
    fun `a paragraph followed by a table separates on a blank line`() {
        val table = "| A | B |\n|---|---|\n| 1 | 2 |"
        assertEquals(
            "Intro.\n\nA | B\n1 | 2",
            markdownToPlainText("Intro.\n\n$table"),
        )
    }

    @Test
    fun `two ordinary paragraphs separate on a blank line`() {
        assertEquals(
            "First.\n\nSecond.",
            markdownToPlainText("First.\n\nSecond."),
        )
    }
}
