package com.jarvis.app.ui.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import com.jarvis.app.ui.theme.JarvisHeadingStyles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [BlockKind.ListItem] — one list item's own line, flattened out of a `BulletList`/
 * `OrderedList` the same way [BlockKind.BlockQuote] flattens a quote (see
 * [RichTextBlockTest]'s blockquote section) — plus the direction/placement behaviour that
 * makes a **mixed** list's per-item marker side fall out of the existing per-block render
 * loop rather than needing its own logic. Same pattern as the other block tests: no Compose
 * UI, no device, a fake [RenderPalette] standing in for the live theme.
 */
class RichTextListTest {

    private val fakePalette = RenderPalette(
        chipBackground = Color(0xFFEEEEEE),
        linkColor = Color(0xFF0000FF),
        mutedColor = Color(0xFF888888),
        headingStyles = JarvisHeadingStyles,
        headingPrimaryColor = Color(0xFF1C1815),
        headingRuleColor = Color(0xFFAAAAAA),
        blockQuoteBarColor = Color(0xFFCCCCCC),
        // Not under test here - RichTextCodeTest owns the fenced code card.
        codeBlockSurfaceColor = Color(0xFFEEEEEE),
        codeBlockHeaderColor = Color(0xFFEEEEEE),
        // Not under test here - RichTextTableTest owns the table grid.
        tableBorderColor = Color(0xFFCCCCCC),
        tableHeaderBackgroundColor = Color(0xFFEEEEEE),
    )

    // --- Bullet lists ---

    @Test
    fun `a bullet list item parses to a bullet marker at depth 1, unordered`() {
        val blocks = parseMessageBlocks("- one\n- two")
        assertEquals(2, blocks.size)
        assertEquals(BlockKind.ListItem(marker = "•", depth = 1, ordered = false), blocks[0].kind)
        assertEquals("one", blocks[0].plainText)
        assertEquals(BlockKind.ListItem(marker = "•", depth = 1, ordered = false), blocks[1].kind)
        assertEquals("two", blocks[1].plainText)
    }

    @Test
    fun `the list marker is consumed from the plain text, same as any other block`() {
        // "- " must not survive into plainText - it is structure, not content, exactly like
        // "#" for a heading or ">" for a blockquote.
        val blocks = parseMessageBlocks("- one")
        assertEquals("one", blocks[0].plainText)
    }

    @Test
    fun `every unordered marker is the same bullet glyph regardless of the source's own dash, star, or plus`() {
        val dash = parseMessageBlocks("- one").single()
        val star = parseMessageBlocks("* one").single()
        val plus = parseMessageBlocks("+ one").single()
        for (block in listOf(dash, star, plus)) {
            assertEquals(BlockKind.ListItem(marker = "•", depth = 1, ordered = false), block.kind)
        }
    }

    // --- Ordered lists ---

    @Test
    fun `an ordered list numbers each item in source order`() {
        val blocks = parseMessageBlocks("1. alpha\n2. beta\n3. gamma")
        assertEquals(3, blocks.size)
        assertEquals(BlockKind.ListItem(marker = "1.", depth = 1, ordered = true), blocks[0].kind)
        assertEquals("alpha", blocks[0].plainText)
        assertEquals(BlockKind.ListItem(marker = "2.", depth = 1, ordered = true), blocks[1].kind)
        assertEquals(BlockKind.ListItem(marker = "3.", depth = 1, ordered = true), blocks[2].kind)
    }

    @Test
    fun `an ordered list honours its own start number`() {
        val blocks = parseMessageBlocks("5. five\n6. six")
        assertEquals(BlockKind.ListItem(marker = "5.", depth = 1, ordered = true), blocks[0].kind)
        assertEquals(BlockKind.ListItem(marker = "6.", depth = 1, ordered = true), blocks[1].kind)
    }

    @Test
    fun `an ordered list carries its own delimiter, not always a period`() {
        val blocks = parseMessageBlocks("1) alpha\n2) beta")
        assertEquals(BlockKind.ListItem(marker = "1)", depth = 1, ordered = true), blocks[0].kind)
        assertEquals(BlockKind.ListItem(marker = "2)", depth = 1, ordered = true), blocks[1].kind)
    }

    // --- Nesting ---

    @Test
    fun `the torture message's nested list flattens to four items - two at depth 1, two at depth 2, in source order`() {
        val blocks = parseMessageBlocks("- one\n  - one-a\n  - one-b\n- two")
        assertEquals(4, blocks.size)
        assertEquals("one", blocks[0].plainText)
        assertEquals(BlockKind.ListItem(marker = "•", depth = 1, ordered = false), blocks[0].kind)
        assertEquals("one-a", blocks[1].plainText)
        // Both depth-2 siblings share the same circle glyph - the ramp keys off depth, not
        // running position within the list.
        assertEquals(BlockKind.ListItem(marker = "◦", depth = 2, ordered = false), blocks[1].kind)
        assertEquals("one-b", blocks[2].plainText)
        assertEquals(BlockKind.ListItem(marker = "◦", depth = 2, ordered = false), blocks[2].kind)
        assertEquals("two", blocks[3].plainText)
        assertEquals(BlockKind.ListItem(marker = "•", depth = 1, ordered = false), blocks[3].kind)
    }

    @Test
    fun `a nested ordered list restarts its own numbering rather than continuing the parent's`() {
        val blocks = parseMessageBlocks("1. outer one\n   1. inner one\n   2. inner two\n2. outer two")
        assertEquals(4, blocks.size)
        assertEquals(BlockKind.ListItem(marker = "1.", depth = 1, ordered = true), blocks[0].kind)
        assertEquals(BlockKind.ListItem(marker = "1.", depth = 2, ordered = true), blocks[1].kind)
        assertEquals(BlockKind.ListItem(marker = "2.", depth = 2, ordered = true), blocks[2].kind)
        assertEquals(BlockKind.ListItem(marker = "2.", depth = 1, ordered = true), blocks[3].kind)
    }

    @Test
    fun `three levels of nesting are three depths, same discipline as blockquote nesting`() {
        val blocks = parseMessageBlocks("- one\n  - two\n    - three")
        assertEquals(3, blocks.size)
        assertEquals(1, (blocks[0].kind as BlockKind.ListItem).depth)
        assertEquals(2, (blocks[1].kind as BlockKind.ListItem).depth)
        assertEquals(3, (blocks[2].kind as BlockKind.ListItem).depth)
    }

    @Test
    fun `a nested bullet list cycles disc, circle, square by depth`() {
        // The classic HTML-list glyph ramp: depth 1 stays the filled disc, depth 2 switches
        // to a hollow circle, depth 3 to a filled square - a visual cue for nesting on top
        // of indent, not a colour (structural, so no RenderPalette entry - see
        // bulletMarkerForDepth's KDoc).
        val blocks = parseMessageBlocks("- one\n  - two\n    - three")
        assertEquals(BlockKind.ListItem(marker = "•", depth = 1, ordered = false), blocks[0].kind)
        assertEquals(BlockKind.ListItem(marker = "◦", depth = 2, ordered = false), blocks[1].kind)
        assertEquals(BlockKind.ListItem(marker = "▪", depth = 3, ordered = false), blocks[2].kind)
    }

    @Test
    fun `a fourth nesting level cycles the bullet marker back to the disc`() {
        // The ramp has three glyphs; nesting deeper than that repeats it rather than
        // inventing a fourth, so depth 4 renders identically to depth 1.
        val blocks = parseMessageBlocks("- one\n  - two\n    - three\n      - four")
        assertEquals(4, blocks.size)
        assertEquals(BlockKind.ListItem(marker = "•", depth = 1, ordered = false), blocks[0].kind)
        assertEquals(BlockKind.ListItem(marker = "◦", depth = 2, ordered = false), blocks[1].kind)
        assertEquals(BlockKind.ListItem(marker = "▪", depth = 3, ordered = false), blocks[2].kind)
        assertEquals(BlockKind.ListItem(marker = "•", depth = 4, ordered = false), blocks[3].kind)
    }

    @Test
    fun `an ordered item's marker is unaffected by nesting depth - only its own number changes`() {
        // The disc-circle-square ramp is an unordered-only concern; a numbered item at any
        // depth keeps counting, never switching to a bullet glyph.
        val blocks = parseMessageBlocks("1. outer\n   1. inner")
        assertEquals(BlockKind.ListItem(marker = "1.", depth = 1, ordered = true), blocks[0].kind)
        assertEquals(BlockKind.ListItem(marker = "1.", depth = 2, ordered = true), blocks[1].kind)
    }

    // --- Direction: per item, never once for the whole list ---

    @Test
    fun `a Hebrew bullet list resolves RTL direction per item`() {
        val blocks = parseMessageBlocks("- פריט ראשון בעברית\n- פריט שני")
        assertEquals(2, blocks.size)
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
        assertEquals(LayoutDirection.Rtl, blocks[1].direction)
    }

    @Test
    fun `a mixed-direction list sides each item to its own script, never one list-wide direction`() {
        // The case the plan calls out by name: Hebrew and English items in ONE list must
        // each resolve their OWN first-strong direction - an LTR item stays LTR even with
        // an RTL sibling immediately before or after it, and vice versa. This is what makes
        // the per-item marker side (verified on glass; see ListItemRow's KDoc for the
        // mechanism) correct without any list-wide direction concept existing at all.
        val blocks = parseMessageBlocks("- English item\n- פריט בעברית\n- Another English item")
        assertEquals(3, blocks.size)
        assertEquals(LayoutDirection.Ltr, blocks[0].direction)
        assertEquals(LayoutDirection.Rtl, blocks[1].direction)
        assertEquals(LayoutDirection.Ltr, blocks[2].direction)
        // Every item is still its own ListItem block at depth 1 - direction varies, nothing
        // else about the block's kind does.
        for (block in blocks) {
            assertEquals(BlockKind.ListItem(marker = "•", depth = 1, ordered = false), block.kind)
        }
    }

    @Test
    fun `reversing a mixed list's order does not flip which item resolves which direction`() {
        // The same "whole bubble latches to one direction" regression RichTextTest pins for
        // paragraphs (and RichTextBlockTest for a nested blockquote line), here for lists.
        val blocks = parseMessageBlocks("- פריט בעברית\n- English item")
        assertEquals(2, blocks.size)
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
        assertEquals(LayoutDirection.Ltr, blocks[1].direction)
    }

    @Test
    fun `a nested item resolves its own direction independently of its parent item's`() {
        val blocks = parseMessageBlocks("- English outer\n  - תת-פריט מקונן בעברית")
        assertEquals(2, blocks.size)
        assertEquals(LayoutDirection.Ltr, blocks[0].direction)
        assertEquals(LayoutDirection.Rtl, blocks[1].direction)
    }

    // --- Styling & structure ---

    @Test
    fun `inline emphasis inside a list item still styles - the parse-style split holds for lists too`() {
        val blocks = parseMessageBlocks("- a **bold** item")
        assertEquals(BlockKind.ListItem(marker = "•", depth = 1, ordered = false), blocks[0].kind)
        val annotated = style(blocks[0], fakePalette)
        assertEquals("a bold item", annotated.text)
        val boldIndex = annotated.text.indexOf("bold")
        val boldSpan = annotated.spanStyles.single { boldIndex >= it.start && boldIndex < it.end }
        assertEquals(FontWeight.Bold, boldSpan.item.fontWeight)
    }

    @Test
    fun `a paragraph, a list, and another paragraph in one message each keep their own kind`() {
        val blocks = parseMessageBlocks("Plain paragraph.\n\n- one\n- two\n\nAnother paragraph.")
        assertEquals(4, blocks.size)
        assertEquals(BlockKind.Paragraph, blocks[0].kind)
        assertTrue(blocks[1].kind is BlockKind.ListItem)
        assertTrue(blocks[2].kind is BlockKind.ListItem)
        assertEquals(BlockKind.Paragraph, blocks[3].kind)
    }
}
