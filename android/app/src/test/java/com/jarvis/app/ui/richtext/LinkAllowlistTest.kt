package com.jarvis.app.ui.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The renderer's one trust boundary. Two things are under test, both off-device: the pure
 * [isAllowedLinkScheme] predicate (its whole truth table), and what a link becomes once
 * parsed and styled — an accent-coloured tap target when allowed, inert text with a muted
 * raw target when rejected. The accent/muted *colours* come from a fake [RenderPalette] with
 * deliberately distinct values so an assertion can tell them apart; on-glass is the user's.
 */
class LinkAllowlistTest {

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

    private fun stylesCovering(annotated: AnnotatedString, index: Int): List<SpanStyle> =
        annotated.spanStyles.filter { index >= it.start && index < it.end }.map { it.item }

    private fun linkAnnotations(annotated: AnnotatedString): List<LinkAnnotation.Url> =
        annotated.getLinkAnnotations(0, annotated.length).map { it.item as LinkAnnotation.Url }

    // --- the pure predicate ---

    @Test
    fun `http and https are the only allowed schemes`() {
        assertTrue(isAllowedLinkScheme("http://example.com"))
        assertTrue(isAllowedLinkScheme("https://example.com"))
    }

    @Test
    fun `the scheme test is case-insensitive`() {
        assertTrue(isAllowedLinkScheme("HTTPS://example.com"))
        assertTrue(isAllowedLinkScheme("HtTp://example.com"))
    }

    @Test
    fun `dangerous and merely-unsupported schemes are both rejected`() {
        assertFalse(isAllowedLinkScheme("javascript:alert(1)"))
        assertFalse(isAllowedLinkScheme("file:///etc/passwd"))
        assertFalse(isAllowedLinkScheme("data:text/html,<script>"))
        assertFalse(isAllowedLinkScheme("mailto:me@example.com"))
        assertFalse(isAllowedLinkScheme("tel:+15551234"))
        // Deferred, not allowed yet (architecture §10/§5).
        assertFalse(isAllowedLinkScheme("jarvisapp://connect"))
    }

    @Test
    fun `a scheme-less destination is rejected - deny by default`() {
        assertFalse(isAllowedLinkScheme("/relative/path"))
        assertFalse(isAllowedLinkScheme("example.com"))
        assertFalse(isAllowedLinkScheme(""))
    }

    // --- accepted links ---

    @Test
    fun `an https link is a tappable, accent-coloured link over exactly its display text`() {
        val blocks = parseMessageBlocks("[docs](https://example.com)")
        val annotated = style(blocks[0], fakePalette)
        assertEquals("docs", annotated.text)

        val range = annotated.getLinkAnnotations(0, annotated.length).single()
        assertEquals(0, range.start)
        assertEquals(4, range.end)
        val url = range.item as LinkAnnotation.Url
        assertEquals("https://example.com", url.url)
        assertEquals(fakePalette.linkColor, url.styles?.style?.color)
        // Underlined so link-ness does not rest on colour alone.
        assertEquals(TextDecoration.Underline, url.styles?.style?.textDecoration)
    }

    @Test
    fun `a struck-through link keeps both the strikethrough and the underline`() {
        val blocks = parseMessageBlocks("~~[docs](https://example.com)~~")
        val annotated = style(blocks[0], fakePalette)
        val decoration = linkAnnotations(annotated).single().styles?.style?.textDecoration
        assertTrue(decoration!!.contains(TextDecoration.Underline))
        assertTrue(decoration.contains(TextDecoration.LineThrough))
    }

    @Test
    fun `a link nested in bold keeps the bold on its tap target`() {
        val blocks = parseMessageBlocks("**[docs](https://example.com)**")
        val annotated = style(blocks[0], fakePalette)
        val url = linkAnnotations(annotated).single()
        assertEquals(FontWeight.Bold, url.styles?.style?.fontWeight)
        assertEquals(fakePalette.linkColor, url.styles?.style?.color)
    }

    @Test
    fun `an accepted link in a Hebrew sentence keeps the block RTL and stays tappable`() {
        val blocks = parseMessageBlocks("ראה [קישור](https://example.com) עכשיו")
        assertEquals(1, blocks.size)
        // Compose's native bidi lays the Latin link text LTR inside RTL without a manual
        // isolate; the block's own direction, from its plain text, stays RTL.
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
        assertEquals(1, linkAnnotations(style(blocks[0], fakePalette)).size)
    }

    // --- rejected links ---

    @Test
    fun `a javascript link renders as inert text with its raw target in a muted parenthetical`() {
        val blocks = parseMessageBlocks("[click me](javascript:steal())")
        val annotated = style(blocks[0], fakePalette)
        assertEquals("click me (javascript:steal())", annotated.text)

        // Never a live tap.
        assertTrue(linkAnnotations(annotated).isEmpty())
        // The display text is ordinary body text - not dimmed.
        val onText = stylesCovering(annotated, annotated.text.indexOf("click me"))
        assertTrue(onText.none { it.color == fakePalette.mutedColor })
        // The raw target is dimmed to the muted colour.
        val onUrl = stylesCovering(annotated, annotated.text.indexOf("javascript"))
        assertTrue(onUrl.any { it.color == fakePalette.mutedColor })
    }

    @Test
    fun `a rejected link whose display text is its target shows the URL once, muted, not doubled`() {
        val blocks = parseMessageBlocks("[javascript:x](javascript:x)")
        val annotated = style(blocks[0], fakePalette)
        // Dedup: "javascript:x", not "javascript:x (javascript:x)".
        assertEquals("javascript:x", annotated.text)
        assertTrue(linkAnnotations(annotated).isEmpty())
        assertTrue(stylesCovering(annotated, 0).any { it.color == fakePalette.mutedColor })
    }

    @Test
    fun `a rejected link in a Hebrew sentence keeps the block RTL and shows the target`() {
        val blocks = parseMessageBlocks("ראה [קישור](javascript:x) עכשיו")
        assertEquals(1, blocks.size)
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
        val annotated = style(blocks[0], fakePalette)
        assertTrue(annotated.text.contains("(javascript:x)"))
        assertTrue(linkAnnotations(annotated).isEmpty())
    }
}
