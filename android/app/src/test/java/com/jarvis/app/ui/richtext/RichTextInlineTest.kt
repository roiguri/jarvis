package com.jarvis.app.ui.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [style]'s output — the [AnnotatedString] emphasis, strikethrough and inline code turn
 * into once a [RenderPalette] is applied — is plain inspectable data, so this is tested
 * without Compose UI or a device, same as [RichTextTest]. [RichTextTest] owns the
 * theme-independent block model ([RenderableBlock.runs]) these assertions style; this
 * file starts from that model and checks what [style] built from it.
 */
class RichTextInlineTest {

    private val fakePalette = RenderPalette(
        chipBackground = Color(0xFFEEEEEE),
        linkColor = Color(0xFF0000FF),
        mutedColor = Color(0xFF888888),
        // Not under test here - RichTextBlockTest owns headings/blockquotes.
        headingStyles = List(6) { TextStyle() },
        headingPrimaryColor = Color(0xFF111111),
        headingRuleColor = Color(0xFFDDDDDD),
        blockQuoteBarColor = Color(0xFFCCCCCC),
        // Not under test here - RichTextCodeTest owns the fenced code card.
        codeBlockSurfaceColor = Color(0xFFEEEEEE),
        codeBlockHeaderColor = Color(0xFFEEEEEE),
        // Not under test here - RichTextTableTest owns the table grid.
        tableBorderColor = Color(0xFFCCCCCC),
        tableHeaderBackgroundColor = Color(0xFFEEEEEE),
    )

    /** Every [SpanStyle] whose range covers [index] — a run can be under more than one. */
    private fun stylesCovering(annotated: AnnotatedString, index: Int): List<SpanStyle> =
        annotated.spanStyles.filter { index >= it.start && index < it.end }.map { it.item }

    @Test
    fun `bold produces a FontWeight-Bold span over exactly the emphasised run`() {
        val blocks = parseMessageBlocks("**bold**")
        val annotated = style(blocks[0], fakePalette)
        assertEquals("bold", annotated.text)
        val span = annotated.spanStyles.single()
        assertEquals(FontWeight.Bold, span.item.fontWeight)
        assertEquals(0, span.start)
        assertEquals(4, span.end)
    }

    @Test
    fun `italic produces a FontStyle-Italic span over exactly the emphasised run`() {
        val blocks = parseMessageBlocks("*italic*")
        val annotated = style(blocks[0], fakePalette)
        assertEquals("italic", annotated.text)
        val span = annotated.spanStyles.single()
        assertEquals(FontStyle.Italic, span.item.fontStyle)
        assertEquals(0, span.start)
        assertEquals(6, span.end)
    }

    @Test
    fun `strikethrough produces a TextDecoration-LineThrough span over exactly the run`() {
        val blocks = parseMessageBlocks("~~strike~~")
        val annotated = style(blocks[0], fakePalette)
        assertEquals("strike", annotated.text)
        val span = annotated.spanStyles.single()
        assertEquals(TextDecoration.LineThrough, span.item.textDecoration)
        assertEquals(0, span.start)
        assertEquals(6, span.end)
    }

    @Test
    fun `nesting composes - bold inside italic covers the inner run with both styles`() {
        val blocks = parseMessageBlocks("*outer **inner** outer*")
        val annotated = style(blocks[0], fakePalette)
        assertEquals("outer inner outer", annotated.text)

        val innerIndex = annotated.text.indexOf("inner")
        val stylesOnInner = stylesCovering(annotated, innerIndex)
        assertTrue(stylesOnInner.any { it.fontStyle == FontStyle.Italic })
        assertTrue(stylesOnInner.any { it.fontWeight == FontWeight.Bold })

        // The outer-only run (before "inner") is italic but not bold - nesting must not
        // leak the inner style outside the range it actually covers.
        val outerOnlyIndex = annotated.text.indexOf("outer")
        val stylesOnOuterOnly = stylesCovering(annotated, outerOnlyIndex)
        assertTrue(stylesOnOuterOnly.any { it.fontStyle == FontStyle.Italic })
        assertTrue(stylesOnOuterOnly.none { it.fontWeight == FontWeight.Bold })
    }

    @Test
    fun `bidi still resolves from the plain text - an emphasised Hebrew word resolves RTL`() {
        val blocks = parseMessageBlocks("*שלום*")
        assertEquals(1, blocks.size)
        assertEquals("שלום", blocks[0].plainText)
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
        // And the emphasis still applies - bidi resolution must not have cost the style.
        val annotated = style(blocks[0], fakePalette)
        assertEquals(FontStyle.Italic, annotated.spanStyles.single().item.fontStyle)
    }

    @Test
    fun `an inline code span renders as a flat monospace chip - font and background, no shape`() {
        val blocks = parseMessageBlocks("a `git status` command")
        val annotated = style(blocks[0], fakePalette)
        val codeIndex = annotated.text.indexOf("git status")
        val stylesOnCode = stylesCovering(annotated, codeIndex)
        // Flat SpanStyle only - no drawBehind, no rounded corners, no separate char-range
        // bookkeeping. The background rides the same span as the font, same as bold or
        // italic; there is nothing else for the renderer to draw.
        assertTrue(stylesOnCode.any { it.fontFamily == FontFamily.Monospace })
        assertTrue(stylesOnCode.any { it.background == fakePalette.chipBackground })
    }

    @Test
    fun `a code span inside a Hebrew sentence keeps the block RTL and still gets the chip`() {
        val blocks = parseMessageBlocks("הרץ `git commit` כדי לשמור.")
        assertEquals(1, blocks.size)
        // The block's own direction, resolved from its plain text, stays RTL - Compose's
        // native bidi lays the Latin code run out LTR inside it without any manual isolate.
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)

        val annotated = style(blocks[0], fakePalette)
        val codeIndex = annotated.text.indexOf("git commit")
        val stylesOnCode = stylesCovering(annotated, codeIndex)
        assertTrue(stylesOnCode.any { it.fontFamily == FontFamily.Monospace })
        assertTrue(stylesOnCode.any { it.background == fakePalette.chipBackground })
    }
}
