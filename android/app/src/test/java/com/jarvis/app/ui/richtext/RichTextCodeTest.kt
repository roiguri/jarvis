package com.jarvis.app.ui.richtext

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [BlockKind.CodeBlock] — the theme-independent shape a fenced code block takes in
 * [RenderableBlock] — plus [buildCodeBlock]'s two departures from every other block kind
 * in this file: its direction is never [resolveMessageDirection]'d (code is always LTR,
 * regardless of content), and it tolerates an unclosed fence (commonmark-java's own lenient
 * parse of one) rather than dropping the block. Also covers [codeBlockSource], the pure
 * helper the copy control reads from — Compose-free and clipboard-free, unlike the control
 * itself. Same pattern as [RichTextBlockTest]/[RichTextListTest]: no Compose UI, no device,
 * a fake [RenderPalette] standing in for the live theme. The surface-colour/language-label
 * rendering and the copy control's actual clipboard write ([CodeBlockCard],
 * [CodeCopyButton]) are composables and, like the width policy noted throughout this
 * package, verified on glass, not here.
 */
class RichTextCodeTest {

    private val fakePalette = RenderPalette(
        chipBackground = Color(0xFFEEEEEE),
        linkColor = Color(0xFF0000FF),
        mutedColor = Color(0xFF888888),
        headingStyles = List(6) { TextStyle() },
        headingPrimaryColor = Color(0xFF1C1815),
        headingRuleColor = Color(0xFFAAAAAA),
        blockQuoteBarColor = Color(0xFFCCCCCC),
        codeBlockSurfaceColor = Color(0xFFDDDDDD),
        codeBlockHeaderColor = Color(0xFFD5D5D5),
        // Not under test here - RichTextTableTest owns the table grid.
        tableBorderColor = Color(0xFFCCCCCC),
        tableHeaderBackgroundColor = Color(0xFFEEEEEE),
    )

    @Test
    fun `a fenced code block parses to its own kind, carrying the fence's language hint`() {
        val blocks = parseMessageBlocks("```python\ndef hello() -> str:\n    return \"world\"\n```")
        assertEquals(1, blocks.size)
        assertEquals(BlockKind.CodeBlock("python"), blocks[0].kind)
        assertTrue(blocks[0].plainText.contains("def hello() -> str:"))
        assertTrue(blocks[0].plainText.contains("return \"world\""))
    }

    @Test
    fun `a fence with no info string carries a null language hint, not an empty one`() {
        val blocks = parseMessageBlocks("```\nplain content\n```")
        assertEquals(1, blocks.size)
        assertEquals(BlockKind.CodeBlock(null), blocks[0].kind)
        assertNull((blocks[0].kind as BlockKind.CodeBlock).language)
    }

    @Test
    fun `only the fence's first info token is kept as the language, not the whole info string`() {
        // commonmark allows anything after the language in the info string (highlight-line
        // hints and similar); this renderer has no use for the rest, so it is dropped.
        val blocks = parseMessageBlocks("```python extra=stuff\ncode\n```")
        assertEquals(BlockKind.CodeBlock("python"), blocks[0].kind)
    }

    @Test
    fun `an unclosed fence still renders its content - never blank`() {
        // No closing fence anywhere in the input. commonmark-java parses this leniently,
        // treating everything after the opening fence as the block's own content - this
        // must render best-effort, not disappear.
        val blocks = parseMessageBlocks("```python\ndef hello():\n    return 1")
        assertEquals(1, blocks.size)
        assertEquals(BlockKind.CodeBlock("python"), blocks[0].kind)
        assertTrue(blocks[0].plainText.isNotBlank())
        assertTrue(blocks[0].plainText.contains("def hello():"))
        assertTrue(blocks[0].plainText.contains("return 1"))
    }

    @Test
    fun `a code block is always LTR, even when its own content is pure Hebrew`() {
        // Every other block kind resolves direction from its own plain text (see
        // RichTextBlockTest/RichTextListTest) - a paragraph this Hebrew would resolve RTL.
        // A code block never does: code reads left-to-right regardless of what characters
        // it contains.
        val blocks = parseMessageBlocks("```\nשלום עולם\n```")
        assertEquals(1, blocks.size)
        assertEquals(LayoutDirection.Ltr, blocks[0].direction)
        // Sanity: the same text as a plain paragraph *does* resolve RTL, so this is the
        // code path actually overriding the direction, not a coincidence of the input.
        assertEquals(LayoutDirection.Rtl, resolveMessageDirection("שלום עולם"))
    }

    @Test
    fun `a Hebrew paragraph next to a code block resolves independently - LTR is not inherited or leaked`() {
        val blocks = parseMessageBlocks("שלום עולם\n\n```\nשלום עולם\n```")
        assertEquals(2, blocks.size)
        assertEquals(BlockKind.Paragraph, blocks[0].kind)
        assertEquals(LayoutDirection.Rtl, blocks[0].direction)
        assertEquals(BlockKind.CodeBlock(null), blocks[1].kind)
        assertEquals(LayoutDirection.Ltr, blocks[1].direction)
    }

    @Test
    fun `code content styles to plain text with no inline spans - it is never re-parsed as markdown`() {
        // A fence's content is literal, never itself markdown - "**bold**" inside a fence
        // must stay literal asterisks, not become a bold span.
        val blocks = parseMessageBlocks("```\n**not bold**\n```")
        val annotated = style(blocks[0], fakePalette)
        assertEquals("**not bold**", annotated.text)
        assertTrue(annotated.spanStyles.isEmpty())
    }

    @Test
    fun `codeBlockSource returns the fence's exact raw content`() {
        val blocks = parseMessageBlocks("```python\ndef hello() -> str:\n    return \"world\"\n```")
        assertEquals("def hello() -> str:\n    return \"world\"", codeBlockSource(blocks[0]))
    }

    @Test
    fun `codeBlockSource is never markdown-rendered - literal asterisks stay literal`() {
        // Same fixture as the styling test above: the copy source must match what the
        // fence actually contains, not a re-parsed or re-escaped version of it.
        val blocks = parseMessageBlocks("```\n**not bold**\n```")
        assertEquals("**not bold**", codeBlockSource(blocks[0]))
    }

    @Test
    fun `codeBlockSource tolerates an unclosed fence, same as the block it reads from`() {
        val blocks = parseMessageBlocks("```python\ndef hello():\n    return 1")
        assertEquals("def hello():\n    return 1", codeBlockSource(blocks[0]))
    }

    @Test
    fun `codeBlockSource rejects a block that is not a code block`() {
        val blocks = parseMessageBlocks("just a paragraph")
        assertEquals(BlockKind.Paragraph, blocks[0].kind)
        try {
            codeBlockSource(blocks[0])
            org.junit.Assert.fail("expected an IllegalArgumentException for a non-code block")
        } catch (expected: IllegalArgumentException) {
            // Expected: codeBlockSource is only meaningful for a BlockKind.CodeBlock.
        }
    }
}
