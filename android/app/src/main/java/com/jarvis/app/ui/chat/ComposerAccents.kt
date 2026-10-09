package com.jarvis.app.ui.chat

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.ui.richtext.SourceLink
import com.jarvis.app.ui.richtext.liveLinks

/**
 * Accents in the draft: each link drawn the way the sent message will — in [accent], underlined —
 * and a declared `/command` opening the draft in [commandAccent], its own hue and no underline,
 * so it reads as neither a link nor an action.
 *
 * It only adds spans: no character is added, removed or moved, so the stored draft is exactly
 * what was typed and the caret counts in the user's own offsets. Nothing it draws is tappable —
 * the composer is where text is edited.
 *
 * The link parse is kept for the last text seen: the field asks for its output on every layout,
 * and re-parsing an unchanged draft each time would cost a parse per frame for nothing.
 */
internal class ComposerAccentTransformation(
    private val accent: Color,
    private val commandAccent: Color,
    private val commands: List<CommandDto>,
) : OutputTransformation {
    private var parsedText: String? = null
    private var links: List<SourceLink> = emptyList()

    override fun TextFieldBuffer.transformOutput() {
        val text = asCharSequence().toString()
        if (text != parsedText) {
            parsedText = text
            links = liveLinks(text)
        }
        declaredCommandRange(text, commands)?.let { range ->
            addStyle(SpanStyle(color = commandAccent, fontWeight = FontWeight.SemiBold), range.first, range.last + 1)
        }
        val linkStyle = SpanStyle(color = accent, textDecoration = TextDecoration.Underline)
        for (link in links) addStyle(linkStyle, link.start, link.end)
    }
}
