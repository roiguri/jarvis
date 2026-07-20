package com.jarvis.app.ui.richtext

import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Hebrew layout correctness is not eyeball-verifiable in code review, which is
 * exactly why the resolution rule is a pure function with tests rather than a
 * condition buried in a composable.
 */
class MessageDirectionTest {

    @Test
    fun `english runs left to right`() {
        assertEquals(LayoutDirection.Ltr, resolveMessageDirection("You said: hello"))
    }

    @Test
    fun `hebrew runs right to left`() {
        assertEquals(LayoutDirection.Rtl, resolveMessageDirection("שלום, מה שלומך?"))
    }

    @Test
    fun `arabic runs right to left`() {
        assertEquals(LayoutDirection.Rtl, resolveMessageDirection("مرحبا"))
    }

    @Test
    fun `a hebrew sentence carrying english is still hebrew`() {
        // THE realistic message. Not "a Hebrew message" — a Hebrew sentence with
        // English identifiers, a URL and numbers in it. First-strong wins: the
        // embedded Latin must not flip the paragraph.
        assertEquals(
            LayoutDirection.Rtl,
            resolveMessageDirection("הקוד ב-MessagesApi.kt נכשל עם 500 ב-https://example.com"),
        )
    }

    @Test
    fun `an english sentence carrying hebrew is still english`() {
        assertEquals(
            LayoutDirection.Ltr,
            resolveMessageDirection("The file is called שלום.txt"),
        )
    }

    @Test
    fun `leading neutrals are skipped, not counted`() {
        // A message opening with a digit, a bullet, a quote or a bracket must not be
        // sentenced to LTR by punctuation that has no direction of its own.
        assertEquals(LayoutDirection.Rtl, resolveMessageDirection("1. שלום"))
        assertEquals(LayoutDirection.Rtl, resolveMessageDirection("\"שלום\""))
        assertEquals(LayoutDirection.Rtl, resolveMessageDirection("   • שלום"))
        assertEquals(LayoutDirection.Rtl, resolveMessageDirection("(שלום)"))
        assertEquals(LayoutDirection.Ltr, resolveMessageDirection("1. hello"))
    }

    @Test
    fun `an emoji is neutral and does not decide direction`() {
        assertEquals(LayoutDirection.Rtl, resolveMessageDirection("👍 שלום"))
        assertEquals(LayoutDirection.Ltr, resolveMessageDirection("👍 hello"))
    }

    @Test
    fun `text with no strong character at all falls back to LTR`() {
        assertEquals(LayoutDirection.Ltr, resolveMessageDirection("42"))
        assertEquals(LayoutDirection.Ltr, resolveMessageDirection("!!!"))
        assertEquals(LayoutDirection.Ltr, resolveMessageDirection(""))
        assertEquals(LayoutDirection.Ltr, resolveMessageDirection("   "))
    }
}
