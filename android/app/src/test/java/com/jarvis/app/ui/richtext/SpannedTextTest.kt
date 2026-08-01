package com.jarvis.app.ui.richtext

import android.graphics.Typeface
import android.text.style.StyleSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [markdownToSpanned] — the notification body's own reduction, keeping exactly what a
 * notification can render (bold, italic, line breaks) as real [StyleSpan]s rather than the
 * markers [markdownToPlainText] simply drops. Robolectric, not a plain JVM test: [android.text.SpannableStringBuilder]
 * needs the real framework class behind it, the same reasoning [com.jarvis.app.messaging.NotifierTest]
 * already runs under.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpannedTextTest {

    private fun styleSpansOf(spanned: android.text.Spanned) = spanned.getSpans(0, spanned.length, StyleSpan::class.java)

    @Test
    fun `bold syntax is dropped and a bold span covers the word`() {
        val spanned = markdownToSpanned("**bold** plan")

        assertEquals("bold plan", spanned.toString())
        val spans = styleSpansOf(spanned)
        assertEquals(1, spans.size)
        assertEquals(Typeface.BOLD, spans[0].style)
        assertEquals(0, spanned.getSpanStart(spans[0]))
        assertEquals(4, spanned.getSpanEnd(spans[0]))
    }

    @Test
    fun `italic syntax is dropped and an italic span covers the word`() {
        val spanned = markdownToSpanned("_italic_ text")

        assertEquals("italic text", spanned.toString())
        val spans = styleSpansOf(spanned)
        assertEquals(1, spans.size)
        assertEquals(Typeface.ITALIC, spans[0].style)
    }

    @Test
    fun `bold and italic nested together get one bold-italic span`() {
        val spanned = markdownToSpanned("***both***")

        assertEquals("both", spanned.toString())
        val spans = styleSpansOf(spanned)
        assertEquals(1, spans.size)
        assertEquals(Typeface.BOLD_ITALIC, spans[0].style)
    }

    @Test
    fun `a link degrades to its label text alone, with no span of any kind`() {
        val spanned = markdownToSpanned("[Example](https://example.com)")

        assertEquals("Example", spanned.toString())
        assertTrue(spanned.getSpans(0, spanned.length, Any::class.java).isEmpty())
    }

    @Test
    fun `a heading flattens to its own plain text, no bold applied on its behalf`() {
        val spanned = markdownToSpanned("### A Heading")

        assertEquals("A Heading", spanned.toString())
        assertTrue(styleSpansOf(spanned).isEmpty())
    }

    @Test
    fun `a bullet list flattens, keeping its marker as plain text`() {
        val spanned = markdownToSpanned("- one\n- two")

        assertEquals("• one\n• two", spanned.toString())
    }

    @Test
    fun `a fenced code block flattens to its own content, no monospace span`() {
        val spanned = markdownToSpanned("```python\nprint(1)\n```")

        assertEquals("print(1)", spanned.toString())
        assertTrue(spanned.getSpans(0, spanned.length, Any::class.java).isEmpty())
    }

    @Test
    fun `a table flattens to pipe-joined rows`() {
        val spanned = markdownToSpanned("| A | B |\n|---|---|\n| 1 | 2 |")

        assertEquals("A | B\n1 | 2", spanned.toString())
    }

    @Test
    fun `a blockquote flattens, its marker dropped`() {
        val spanned = markdownToSpanned("> quoted line")

        assertEquals("quoted line", spanned.toString())
    }

    @Test
    fun `two paragraphs keep the blank line between them, bold surviving in the second`() {
        val spanned = markdownToSpanned("First.\n\nSecond **bold**.")

        assertEquals("First.\n\nSecond bold.", spanned.toString())
        val spans = styleSpansOf(spanned)
        assertEquals(1, spans.size)
        assertEquals(Typeface.BOLD, spans[0].style)
    }

    @Test
    fun `a hard line break inside one paragraph is preserved`() {
        val spanned = markdownToSpanned("one\\\ntwo")

        assertEquals("one\ntwo", spanned.toString())
    }
}
