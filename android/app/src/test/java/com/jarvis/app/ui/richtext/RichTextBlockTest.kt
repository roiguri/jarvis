package com.jarvis.app.ui.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import com.jarvis.app.ui.theme.JarvisHeadingStyles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [BlockKind] — the theme-independent shape a heading level or a blockquote's own nesting
 * depth take in [RenderableBlock] — plus the pure render-time mappings that read a live
 * [RenderPalette] to turn a [BlockKind] into pixels: [headingStyle], [headingTextColor],
 * [headingHasRule], and the blockquote bar count, which is just [BlockKind.BlockQuote.depth]
 * itself (the actual bars and rule are drawn by [BlockQuoteRow] and [RichText]'s own render
 * loop, composables, so verified on glass). Same pattern as [RichTextTest]/
 * [RichTextInlineTest]: no Compose UI, no device, a fake [RenderPalette] standing in for the
 * live theme.
 */
class RichTextBlockTest {

    private val fakePalette = RenderPalette(
        chipBackground = Color(0xFFEEEEEE),
        linkColor = Color(0xFF0000FF),
        mutedColor = Color(0xFF888888),
        // The real scale, not placeholder sizes - this pins the actual dedicated heading
        // scale RichText's composable sources (not the title*/label* Material slots).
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

    // --- Headings ---

    @Test
    fun `heading levels 1 through 6 parse to their own level, in the theme-independent model`() {
        val blocks = parseMessageBlocks(
            "# One\n\n## Two\n\n### Three\n\n#### Four\n\n##### Five\n\n###### Six",
        )
        assertEquals(6, blocks.size)
        for (level in 1..6) {
            assertEquals(BlockKind.Heading(level), blocks[level - 1].kind)
        }
        assertEquals("One", blocks[0].plainText)
        assertEquals("Six", blocks[5].plainText)
    }

    @Test
    fun `a heading maps to the dedicated heading scale, largest at level 1 and smallest at level 6`() {
        val styles = (1..6).map { headingStyle(it, fakePalette) }
        assertEquals(JarvisHeadingStyles.first(), styles[0])
        assertEquals(JarvisHeadingStyles.last(), styles[5])
        // Strictly decreasing font size down the scale - a real ramp, not six copies of
        // one size.
        for (i in 0 until styles.lastIndex) {
            assertTrue(styles[i].fontSize.value > styles[i + 1].fontSize.value)
        }
    }

    @Test
    fun `every heading scale entry sizes its text in sp`() {
        // JarvisHeadingStyles lives outside JarvisTypography, so TypographyTest's reflection
        // walk never sees it - this is the sp check for the heading scale specifically. A
        // size silently swapped to dp would ignore the system font-size setting, and the
        // ordering assertion above would still pass (dp and sp compare the same as raw
        // numbers), so that alone would not have caught it.
        val offenders = JarvisHeadingStyles.filterNot { it.fontSize.isSp }
        assertTrue("these heading styles do not size in sp: $offenders", offenders.isEmpty())
    }

    @Test
    fun `heading markers are consumed from the plain text, same as any other block`() {
        val blocks = parseMessageBlocks("### A Heading")
        assertEquals(1, blocks.size)
        assertEquals(BlockKind.Heading(3), blocks[0].kind)
        assertEquals("A Heading", blocks[0].plainText)
    }

    @Test
    fun `H1 through H3 render in the primary text colour, H4 through H6 in the muted one`() {
        for (level in 1..3) {
            assertEquals(fakePalette.headingPrimaryColor, headingTextColor(level, fakePalette))
        }
        for (level in 4..6) {
            assertEquals(fakePalette.mutedColor, headingTextColor(level, fakePalette))
        }
        // Never the link/accent colour - the accent is reserved for actions, not headings.
        for (level in 1..6) {
            assertTrue(headingTextColor(level, fakePalette) != fakePalette.linkColor)
        }
    }

    @Test
    fun `only H1 and H2 draw the bottom rule`() {
        assertTrue(headingHasRule(1))
        assertTrue(headingHasRule(2))
        for (level in 3..6) {
            assertFalse(headingHasRule(level))
        }
    }

    @Test
    fun `inline emphasis inside a heading still styles - the parse-style split holds for headings too`() {
        val blocks = parseMessageBlocks("# A **bold** heading")
        assertEquals(BlockKind.Heading(1), blocks[0].kind)
        val annotated = style(blocks[0], fakePalette)
        assertEquals("A bold heading", annotated.text)
        val boldIndex = annotated.text.indexOf("bold")
        val boldSpan = annotated.spanStyles.single { boldIndex >= it.start && boldIndex < it.end }
        assertEquals(FontWeight.Bold, boldSpan.item.fontWeight)
    }

    @Test
    fun `a Hebrew heading resolves its own RTL direction, same as a Hebrew paragraph`() {
        val blocks = parseMessageBlocks("# כותרת בעברית")
        assertEquals(BlockKind.Heading(1), blocks[0].kind)
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
    }

    // --- Blockquote ---

    @Test
    fun `a single-level blockquote parses to depth 1`() {
        val blocks = parseMessageBlocks("> quoted line")
        assertEquals(1, blocks.size)
        assertEquals(BlockKind.BlockQuote(depth = 1), blocks[0].kind)
        assertEquals("quoted line", blocks[0].plainText)
    }

    @Test
    fun `a quote inside a quote is two blocks - the outer line at depth 1, the inner at depth 2`() {
        // The faithful behaviour: each line's bar count tracks its OWN nesting, not the
        // quote's deepest point - so this is two separate blocks, not one flattened block.
        val blocks = parseMessageBlocks("> outer\n> > inner")
        assertEquals(2, blocks.size)
        assertEquals(BlockKind.BlockQuote(depth = 1), blocks[0].kind)
        assertEquals("outer", blocks[0].plainText)
        assertEquals(BlockKind.BlockQuote(depth = 2), blocks[1].kind)
        assertEquals("inner", blocks[1].plainText)
    }

    @Test
    fun `three levels of nesting are three blocks, each at its own depth`() {
        val blocks = parseMessageBlocks("> one\n> > two\n> > > three")
        assertEquals(3, blocks.size)
        assertEquals(BlockKind.BlockQuote(depth = 1), blocks[0].kind)
        assertEquals("one", blocks[0].plainText)
        assertEquals(BlockKind.BlockQuote(depth = 2), blocks[1].kind)
        assertEquals("two", blocks[1].plainText)
        assertEquals(BlockKind.BlockQuote(depth = 3), blocks[2].kind)
        assertEquals("three", blocks[2].plainText)
    }

    @Test
    fun `inline emphasis inside a blockquote still styles - the parse-style split holds here too`() {
        val blocks = parseMessageBlocks("> a **bold** quote")
        assertEquals(BlockKind.BlockQuote(depth = 1), blocks[0].kind)
        val annotated = style(blocks[0], fakePalette)
        val boldIndex = annotated.text.indexOf("bold")
        val boldSpan = annotated.spanStyles.single { boldIndex >= it.start && boldIndex < it.end }
        assertEquals(FontWeight.Bold, boldSpan.item.fontWeight)
    }

    @Test
    fun `a Hebrew blockquote resolves its own RTL direction`() {
        val blocks = parseMessageBlocks("> ציטוט בעברית")
        assertEquals(BlockKind.BlockQuote(depth = 1), blocks[0].kind)
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
    }

    @Test
    fun `an English outer line keeps LTR while its nested Hebrew line resolves its own RTL`() {
        // Per-line depth AND per-line direction both hold at once - each line resolves its
        // own first-strong direction independently, never inheriting the other line's.
        val blocks = parseMessageBlocks("> English outer\n> > תגובה מקוננת בעברית")
        assertEquals(2, blocks.size)
        assertEquals(LayoutDirection.Ltr, blocks[0].direction)
        assertEquals(BlockKind.BlockQuote(depth = 1), blocks[0].kind)
        assertEquals(LayoutDirection.Rtl, blocks[1].direction)
        assertEquals(BlockKind.BlockQuote(depth = 2), blocks[1].kind)
    }

    @Test
    fun `a paragraph, a heading, and a blockquote in one message each keep their own kind`() {
        val blocks = parseMessageBlocks("Plain paragraph.\n\n## A heading\n\n> A quote")
        assertEquals(3, blocks.size)
        assertEquals(BlockKind.Paragraph, blocks[0].kind)
        assertEquals(BlockKind.Heading(2), blocks[1].kind)
        assertEquals(BlockKind.BlockQuote(depth = 1), blocks[2].kind)
    }
}
