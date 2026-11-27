package com.jarvis.app.ui.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** [accentLeadingCommand]: the opening `/command` of a sent message, and nothing else, is accented. */
class LeadingCommandTest {

    private val violet = Color(0xFF7E5FB8)

    private fun accented(text: String, command: String) =
        accentLeadingCommand(AnnotatedString(text), command, violet)

    @Test
    fun `the opening command is accented, name only`() {
        val styled = accented("/card show me", "card")
        val span = styled.spanStyles.single()
        assertEquals(0, span.start)
        assertEquals(5, span.end)
        assertEquals(violet, span.item.color)
        assertEquals(FontWeight.SemiBold, span.item.fontWeight)
    }

    @Test
    fun `a command that is the whole message is accented`() {
        assertEquals(5, accented("/card", "card").spanStyles.single().end)
    }

    @Test
    fun `a longer word that only starts with the name is left alone`() {
        val plain = AnnotatedString("/cards please")
        assertSame(plain, accentLeadingCommand(plain, "card", violet))
    }

    @Test
    fun `text that does not open with the command is left alone`() {
        val plain = AnnotatedString("see /card")
        assertSame(plain, accentLeadingCommand(plain, "card", violet))
    }
}
