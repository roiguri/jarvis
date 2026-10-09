package com.jarvis.app.ui.chat

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import com.jarvis.app.ui.richtext.SourceLink
import com.jarvis.app.ui.richtext.liveLinks

/**
 * Draws each link in the draft the way the sent message will — in [accent], underlined — so
 * the draft shows what sending produces.
 *
 * It only adds spans: no character is added, removed or moved, so the stored draft is exactly
 * what was typed and the caret counts in the user's own offsets. The link stays inert — a tap
 * places the caret and a long-press selects — because the composer is where a URL is edited.
 *
 * The parse is kept for the last text seen: the field asks for its output on every layout,
 * and re-parsing an unchanged draft each time would cost a parse per frame for nothing.
 */
internal class LinkAccentTransformation(private val accent: Color) : OutputTransformation {
    private var parsedText: String? = null
    private var links: List<SourceLink> = emptyList()

    override fun TextFieldBuffer.transformOutput() {
        val text = asCharSequence().toString()
        if (text != parsedText) {
            parsedText = text
            links = liveLinks(text)
        }
        val style = SpanStyle(color = accent, textDecoration = TextDecoration.Underline)
        for (link in links) addStyle(style, link.start, link.end)
    }
}
