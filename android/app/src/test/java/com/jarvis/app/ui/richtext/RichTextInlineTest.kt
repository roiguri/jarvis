package com.jarvis.app.ui.richtext

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure [AnnotatedString] output of the inline walk — bold/italic/strikethrough
 * spans and their nesting — is plain inspectable data, so this is tested without
 * Compose UI or a device, same as [RichTextTest].
 */
class RichTextInlineTest {

    /** Every [SpanStyle] whose range covers [index] — a run can be under more than one. */
    private fun stylesCovering(annotated: AnnotatedString, index: Int): List<SpanStyle> =
        annotated.spanStyles.filter { index >= it.start && index < it.end }.map { it.item }

    @Test
    fun `bold produces a FontWeight-Bold span over exactly the emphasised run`() {
        val blocks = parseMessageBlocks("**bold**")
        assertEquals(1, blocks.size)
        val annotated = blocks[0].text
        assertEquals("bold", annotated.text)
        val span = annotated.spanStyles.single()
        assertEquals(FontWeight.Bold, span.item.fontWeight)
        assertEquals(0, span.start)
        assertEquals(4, span.end)
    }

    @Test
    fun `italic produces a FontStyle-Italic span over exactly the emphasised run`() {
        val blocks = parseMessageBlocks("*italic*")
        assertEquals(1, blocks.size)
        val annotated = blocks[0].text
        assertEquals("italic", annotated.text)
        val span = annotated.spanStyles.single()
        assertEquals(FontStyle.Italic, span.item.fontStyle)
        assertEquals(0, span.start)
        assertEquals(6, span.end)
    }

    @Test
    fun `strikethrough produces a TextDecoration-LineThrough span over exactly the run`() {
        val blocks = parseMessageBlocks("~~strike~~")
        assertEquals(1, blocks.size)
        val annotated = blocks[0].text
        assertEquals("strike", annotated.text)
        val span = annotated.spanStyles.single()
        assertEquals(TextDecoration.LineThrough, span.item.textDecoration)
        assertEquals(0, span.start)
        assertEquals(6, span.end)
    }

    @Test
    fun `nesting composes - bold inside italic covers the inner run with both styles`() {
        val blocks = parseMessageBlocks("*outer **inner** outer*")
        assertEquals(1, blocks.size)
        val annotated = blocks[0].text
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
    fun `the plain text of a styled block has its markers consumed`() {
        val blocks = parseMessageBlocks("**bold**")
        assertEquals("bold", blocks[0].text.text)
    }

    @Test
    fun `bidi still resolves from the plain text - an emphasised Hebrew word resolves RTL`() {
        val blocks = parseMessageBlocks("*שלום*")
        assertEquals(1, blocks.size)
        assertEquals("שלום", blocks[0].text.text)
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
        // And the emphasis still applies - bidi resolution must not have cost the style.
        assertEquals(FontStyle.Italic, blocks[0].text.spanStyles.single().item.fontStyle)
    }
}
