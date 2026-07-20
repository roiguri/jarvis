package com.jarvis.app.ui.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [BlockKind.Table] — the one block kind that stays a single [RenderableBlock] instead of
 * flattening per-line (see [BlockKind.Table]'s own KDoc for why), while its cells still
 * resolve direction independently, the same per-unit discipline [RichTextListTest] already
 * covers for a list item. Same pattern as the other block tests: no Compose UI, no device,
 * a fake [RenderPalette] standing in for the live theme. [TableCard]'s actual grid/border
 * drawing is a composable, verified on glass, not here — but [columnWidths], the pure
 * function [TableGrid] calls to decide each column's shared width, is Compose-free and
 * covered below.
 */
class RichTextTableTest {

    private val fakePalette = RenderPalette(
        chipBackground = Color(0xFFEEEEEE),
        linkColor = Color(0xFF0000FF),
        mutedColor = Color(0xFF888888),
        headingStyles = List(6) { TextStyle() },
        headingPrimaryColor = Color(0xFF1C1815),
        headingRuleColor = Color(0xFFAAAAAA),
        blockQuoteBarColor = Color(0xFFCCCCCC),
        // Not under test here - RichTextCodeTest owns the fenced code card.
        codeBlockSurfaceColor = Color(0xFFEEEEEE),
        codeBlockHeaderColor = Color(0xFFEEEEEE),
        tableBorderColor = Color(0xFFCCCCCC),
        tableHeaderBackgroundColor = Color(0xFFDDDDDD),
    )

    // Exactly the torture fixture's two tables (scripts/fake_agent.py, MARKDOWN_TORTURE's
    // "## Tables" section) - an English feature/status table and a Hebrew name/role table,
    // each with one bold cell.
    private val englishTable = """
        | **Feature** | Status |
        |-------------|--------|
        | **tables**  | yes    |
        | code        | yes    |
    """.trimIndent()

    private val hebrewTable = """
        | **שם** | תפקיד |
        |--------|-------|
        | רועי | מפתח |
        | ג'רוויס | **עוזר** |
    """.trimIndent()

    // --- Structure ---

    @Test
    fun `a table parses to one block holding a header row and its body rows, cell text in order`() {
        val blocks = parseMessageBlocks(englishTable)
        assertEquals(1, blocks.size)
        val table = blocks[0].kind as BlockKind.Table
        assertEquals(3, table.rows.size)
        assertEquals(listOf("Feature", "Status"), table.rows[0].cells.map { it.plainText })
        assertEquals(listOf("tables", "yes"), table.rows[1].cells.map { it.plainText })
        assertEquals(listOf("code", "yes"), table.rows[2].cells.map { it.plainText })
    }

    @Test
    fun `header row cells carry header true, body row cells carry header false`() {
        val blocks = parseMessageBlocks(englishTable)
        val table = blocks[0].kind as BlockKind.Table
        assertTrue(table.rows[0].cells.all { it.header })
        assertTrue(table.rows[1].cells.none { it.header })
        assertTrue(table.rows[2].cells.none { it.header })
    }

    @Test
    fun `a paragraph, a table, and another paragraph in one message each keep their own kind`() {
        val blocks = parseMessageBlocks("Plain paragraph.\n\n$englishTable\n\nAnother paragraph.")
        assertEquals(3, blocks.size)
        assertEquals(BlockKind.Paragraph, blocks[0].kind)
        assertTrue(blocks[1].kind is BlockKind.Table)
        assertEquals(BlockKind.Paragraph, blocks[2].kind)
    }

    // --- Direction: per cell, never once for the whole table ---

    @Test
    fun `every cell of the English table resolves its own LTR direction`() {
        val blocks = parseMessageBlocks(englishTable)
        assertEquals(1, blocks.size)
        val table = blocks[0].kind as BlockKind.Table
        for (row in table.rows) {
            for (cell in row.cells) {
                assertEquals(LayoutDirection.Ltr, cell.direction)
            }
        }
        assertEquals(LayoutDirection.Ltr, blocks[0].direction)
    }

    @Test
    fun `every cell of the Hebrew table resolves its own RTL direction`() {
        val blocks = parseMessageBlocks(hebrewTable)
        assertEquals(1, blocks.size)
        val table = blocks[0].kind as BlockKind.Table
        for (row in table.rows) {
            for (cell in row.cells) {
                assertEquals(LayoutDirection.Rtl, cell.direction)
            }
        }
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
    }

    @Test
    fun `an English table and a Hebrew table in one message each resolve their own cells independently`() {
        // The case the plan calls out by name: neither table's cells inherit the other's
        // direction, and neither latches the whole message to one script.
        val blocks = parseMessageBlocks("$englishTable\n\n$hebrewTable")
        assertEquals(2, blocks.size)
        val english = blocks[0].kind as BlockKind.Table
        val hebrew = blocks[1].kind as BlockKind.Table
        assertTrue(english.rows.flatMap { it.cells }.all { it.direction == LayoutDirection.Ltr })
        assertTrue(hebrew.rows.flatMap { it.cells }.all { it.direction == LayoutDirection.Rtl })
        assertEquals(LayoutDirection.Ltr, blocks[0].direction)
        assertEquals(LayoutDirection.Rtl, blocks[1].direction)
    }

    // --- Styling: the parse/style split holds per cell ---

    @Test
    fun `a bold header cell styles as bold - the parse-style split holds for table cells too`() {
        val blocks = parseMessageBlocks(englishTable)
        val table = blocks[0].kind as BlockKind.Table
        val featureHeader = table.rows[0].cells[0]
        assertTrue(featureHeader.header)
        assertEquals("Feature", featureHeader.plainText)
        val annotated = styleTableCell(featureHeader, fakePalette)
        assertEquals("Feature", annotated.text)
        assertEquals(FontWeight.Bold, annotated.spanStyles.single().item.fontWeight)
    }

    @Test
    fun `a plain header cell carries header status without a bold span of its own`() {
        val blocks = parseMessageBlocks(englishTable)
        val table = blocks[0].kind as BlockKind.Table
        val statusHeader = table.rows[0].cells[1]
        assertTrue(statusHeader.header)
        assertEquals("Status", statusHeader.plainText)
        assertTrue(styleTableCell(statusHeader, fakePalette).spanStyles.isEmpty())
    }

    @Test
    fun `a bold body cell styles as bold even though it is not a header`() {
        val blocks = parseMessageBlocks(hebrewTable)
        val table = blocks[0].kind as BlockKind.Table
        val boldBodyCell = table.rows.last().cells[1]
        assertFalse(boldBodyCell.header)
        assertEquals("עוזר", boldBodyCell.plainText)
        val annotated = styleTableCell(boldBodyCell, fakePalette)
        assertEquals(FontWeight.Bold, annotated.spanStyles.single().item.fontWeight)
    }

    // --- Tolerance: a malformed table renders best-effort, never blank ---

    @Test
    fun `a row with fewer cells than its header still renders, not dropped or blanked`() {
        val blocks = parseMessageBlocks("| A | B | C |\n|---|---|---|\n| 1 | 2 |")
        assertEquals(1, blocks.size)
        val table = blocks[0].kind as BlockKind.Table
        // The row itself is never dropped for the mismatch - commonmark's own leniency
        // pads the missing trailing cell empty rather than blanking the whole row.
        assertEquals(2, table.rows.size)
        assertEquals(listOf("A", "B", "C"), table.rows[0].cells.map { it.plainText })
        assertTrue(table.rows[0].cells.all { it.header })
        assertTrue(table.rows[1].cells.isNotEmpty())
        assertTrue(table.rows[1].cells.none { it.header })
        assertEquals("1", table.rows[1].cells[0].plainText)
        assertEquals("2", table.rows[1].cells[1].plainText)
    }

    @Test
    fun `a header-only table with no body rows still renders, not blank`() {
        val blocks = parseMessageBlocks("| A | B |\n|---|---|")
        assertEquals(1, blocks.size)
        val table = blocks[0].kind as BlockKind.Table
        assertEquals(1, table.rows.size)
        assertEquals(listOf("A", "B"), table.rows[0].cells.map { it.plainText })
        assertTrue(table.rows[0].cells.all { it.header })
    }

    // --- columnWidths: every cell in a column shares one width ---

    @Test
    fun `a column's width is the longer of its two cells, not each row's own`() {
        // The bug the user hit on glass: row 1's short cell must not stay narrower than
        // row 2's long cell in the same column - both end up at the long cell's width.
        val widths = columnWidths(listOf(listOf(10, 80), listOf(60, 20)))
        assertEquals(listOf(60, 80), widths)
    }

    @Test
    fun `a column already agreeing across every row keeps that width`() {
        val widths = columnWidths(listOf(listOf(40, 15), listOf(40, 15), listOf(40, 15)))
        assertEquals(listOf(40, 15), widths)
    }

    @Test
    fun `a row shorter than the widest row never shrinks a column another row already widened`() {
        // The same tolerance buildTableBlock's KDoc documents for a mismatched cell count:
        // a missing trailing cell contributes nothing, it never counts as a zero-width cell.
        val widths = columnWidths(listOf(listOf(10, 20, 30), listOf(50)))
        assertEquals(listOf(50, 20, 30), widths)
    }

    @Test
    fun `a table with only one row still gets a width per column`() {
        val widths = columnWidths(listOf(listOf(12, 34, 56)))
        assertEquals(listOf(12, 34, 56), widths)
    }

    @Test
    fun `no rows means no columns`() {
        assertEquals(emptyList<Int>(), columnWidths(emptyList()))
    }
}
