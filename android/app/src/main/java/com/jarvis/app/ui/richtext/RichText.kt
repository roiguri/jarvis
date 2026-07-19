package com.jarvis.app.ui.richtext

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.node.Block
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Node
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as MarkdownText
import org.commonmark.parser.Parser

/**
 * The markdown renderer's socket — the same component every later block calls for its
 * own prose (architecture §5). Every top-level block — paragraph, heading, list,
 * quote, whatever the parser produced — renders as one [AnnotatedString]: inline
 * emphasis (bold, italic, strikethrough) becomes a [SpanStyle] over the run it covers,
 * everything else the parser does not yet have a dedicated rendering for (a link's
 * target, a code span's chip background, block kinds beyond a paragraph) reduces to its
 * literal text, so a block kind this renderer does not special-case yet still shows its
 * words instead of going blank.
 *
 * Direction resolves **per block**, independently, via [resolveMessageDirection] — never
 * once for the whole message — from the block's own plain text (`AnnotatedString.text`,
 * which drops every span and keeps only the characters). [CompositionLocalProvider]
 * scopes each block's own [Text] only; it must never widen to wrap this function's own
 * [Column], or a caller relying on [LocalLayoutDirection] outside (a pill's side, a
 * footer's alignment) would inherit a direction that has nothing to do with it.
 *
 * [localId] is [com.jarvis.app.data.cache.CachedMessage.localId] — the cache key, never
 * `serverId` (null before a send is acked, so keying on it would collide every unsent
 * message onto the same cache entry).
 *
 * This composable does **not** `fillMaxWidth` — the width is the caller's decision
 * ([modifier]), because the two roles disagree: the user pill hugs its content and the
 * assistant fills a fraction of the column. A default fill here would silently stretch
 * every user bubble full-width.
 */
@Composable
fun RichText(
    text: String,
    localId: Long,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
) {
    val blocks = remember(localId, text) { parseAndCache(localId, text) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(BLOCK_SPACING)) {
        for (block in blocks) {
            // Scoped to this one Text — see the KDoc above for why it must not widen.
            CompositionLocalProvider(LocalLayoutDirection provides block.direction) {
                Text(text = block.text, color = color, fontSize = fontSize, lineHeight = lineHeight)
            }
        }
    }
}

/** Paragraph-equivalent spacing lost when one flowing [Text] became several. Visual only. */
private val BLOCK_SPACING: Dp = 6.dp

/**
 * One block of the message, reduced to what this renderer produces today: styled text
 * plus the direction that text's plain characters resolve to on their own (never
 * inherited from a neighbour).
 */
internal data class RenderableBlock(val text: AnnotatedString, val direction: LayoutDirection)

/**
 * Parser guards that bound two specific hazards — **not** parse time in general.
 *
 * [MAX_INPUT_LENGTH] skips the parser entirely above this many characters, so an
 * enormous message can't hold the parse thread or its output in memory unboundedly.
 * [MAX_NODE_DEPTH] caps how far the depth walk — and later the render walk — descends,
 * so a short-but-deep input (thousands of one-character blockquote markers) can't
 * overflow the stack. Both degrade the same way: one plain-text block over the raw string.
 *
 * What these do **not** bound is parse *time* for input that is under the length cap yet
 * pathologically wide or delimiter-dense — a flat several-thousand-item list, a run of
 * unmatched brackets — which commonmark can take tens to hundreds of milliseconds to
 * parse on the main thread. That is accepted, not solved: the message source is our own
 * agent (and the user's own composer), not an adversary, so such input is not a real
 * threat; typical content parses in well under a frame. Whether it needs a true
 * complexity bound or an off-thread parse is a question for the phase-close device
 * profile against real messages, not a guess made here.
 */
private const val MAX_INPUT_LENGTH = 20_000
private const val MAX_NODE_DEPTH = 64

private val MARKDOWN_PARSER: Parser = Parser.builder()
    .extensions(listOf(StrikethroughExtension.create()))
    .build()

/** Parses [text] to [RenderableBlock]s, degrading to a single plain-text block over the guard. */
internal fun parseMessageBlocks(text: String): List<RenderableBlock> {
    if (text.length > MAX_INPUT_LENGTH) {
        return listOf(plainTextFallback(text))
    }
    val document: Node = MARKDOWN_PARSER.parse(text)
    if (nodeDepth(document, MAX_NODE_DEPTH) >= MAX_NODE_DEPTH) {
        return listOf(plainTextFallback(text))
    }

    val blocks = mutableListOf<RenderableBlock>()
    var child = document.firstChild
    while (child != null) {
        val annotated = buildInlineAnnotatedText(child)
        // A thematic break or similar has nothing to say; skipping it avoids an empty
        // Text taking up a paragraph's worth of vertical space for no content.
        if (annotated.text.isNotBlank()) {
            blocks += RenderableBlock(annotated, resolveMessageDirection(annotated.text))
        }
        child = child.next
    }
    if (blocks.isEmpty()) {
        blocks += RenderableBlock(AnnotatedString(""), LayoutDirection.Ltr)
    }
    return blocks
}

private fun plainTextFallback(text: String) =
    RenderableBlock(AnnotatedString(text), resolveMessageDirection(text))

/**
 * The tree's depth, capped at [limit]: recursion stops descending the instant a branch
 * reaches the cap, so the walk itself never costs more stack than the cap allows —
 * exactly the property that makes it safe to run on a document we do not yet trust.
 */
private fun nodeDepth(node: Node, limit: Int, currentDepth: Int = 0): Int {
    if (currentDepth >= limit) return currentDepth
    var max = currentDepth
    var child = node.firstChild
    while (child != null) {
        val childDepth = nodeDepth(child, limit, currentDepth + 1)
        if (childDepth > max) max = childDepth
        if (max >= limit) return max
        child = child.next
    }
    return max
}

/**
 * Builds one block's [AnnotatedString], consuming every inline marker and turning
 * [Emphasis] / [StrongEmphasis] / [Strikethrough] into a [SpanStyle] over the run they
 * cover. [withStyle] pushes a style on entering the node and pops it on leaving, so a
 * node nested inside another (bold inside italic) recurses while its parent's style is
 * still open — the two spans overlap on that inner run, and Compose merges overlapping
 * [SpanStyle]s field-by-field, so the run ends up both bold and italic rather than one
 * replacing the other.
 */
private fun buildInlineAnnotatedText(node: Node): AnnotatedString = buildAnnotatedString {
    appendNode(node, this)
}

private fun appendNode(node: Node, builder: AnnotatedString.Builder) {
    when (node) {
        is MarkdownText -> builder.append(node.literal)
        is Code -> builder.append(node.literal)
        is FencedCodeBlock -> builder.append(node.literal)
        is IndentedCodeBlock -> builder.append(node.literal)
        is HtmlBlock -> builder.append(node.literal)
        is HtmlInline -> builder.append(node.literal)
        is SoftLineBreak -> builder.append(' ')
        is HardLineBreak -> builder.append('\n')
        is Emphasis -> builder.withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
            appendChildren(node, builder)
        }
        is StrongEmphasis -> builder.withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            appendChildren(node, builder)
        }
        is Strikethrough -> builder.withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
            appendChildren(node, builder)
        }
        else -> appendChildren(node, builder)
    }
}

private fun appendChildren(node: Node, builder: AnnotatedString.Builder) {
    var child = node.firstChild
    while (child != null) {
        appendNode(child, builder)
        // A separator between sibling BLOCKS (list items, nested quote paragraphs) —
        // not between inline runs, which already carry their own
        // SoftLineBreak/HardLineBreak. Without it, a two-item list flattens to one
        // run-on word ("onetwo").
        if (child is Block && child.next != null) builder.append('\n')
        child = child.next
    }
}

/**
 * The shared parse cache. `remember(localId, text)` in [RichText] kills the
 * re-parse-per-recomposition case, but it dies the moment a row leaves composition —
 * and the paging list rebuilds visible rows on its own, repeatedly, as it scrolls. This
 * is the survivor: a small **bounded** cache keyed past a single row's lifecycle, so a
 * rebuilt row hits a lookup instead of re-parsing markdown on the main thread mid-scroll.
 * Bounded rather than unbounded on purpose — a long session must not grow this without
 * limit. The size must clear the window Paging rebuilds during a fast fling, or a rebuilt
 * row evicts before the loop revisits it and re-parses on the very frames that are already
 * thrashing: REFRESH reloads `initialLoadSize` (pageSize * 3 = 150) rows, so the capacity
 * sits above that with headroom, not at some round number. Still not tuned against a
 * device profile — that is a phase-close question.
 */
internal class ParsedBlocksCache(private val capacity: Int) {
    private val entries = object : LinkedHashMap<String, List<RenderableBlock>>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<RenderableBlock>>): Boolean =
            size > capacity
    }

    @Synchronized
    fun get(key: String): List<RenderableBlock>? = entries[key]

    @Synchronized
    fun put(key: String, value: List<RenderableBlock>) {
        entries[key] = value
    }
}

private const val CACHE_CAPACITY = 256

/** One process-wide cache, shared by every [RichText] call site. */
internal val sharedParsedBlocksCache = ParsedBlocksCache(CACHE_CAPACITY)

/** `localId + text`, never `serverId` — see [RichText]'s KDoc for why. */
internal fun parsedBlocksCacheKey(localId: Long, text: String): String = "$localId:$text"

/**
 * Looks up [cache] before parsing, and stores the result — the function [RichText] calls.
 *
 * The miss-parse-put is deliberately not atomic: two callers racing the same key can both
 * parse, and the later `put` wins. That costs a redundant parse, never a wrong result —
 * the value is an immutable list, and every `(localId, text)` parses to the same blocks —
 * so it is not worth a lock across the parse. Harmless today regardless: composition of a
 * given row is single-threaded.
 */
internal fun parseAndCache(
    localId: Long,
    text: String,
    cache: ParsedBlocksCache = sharedParsedBlocksCache,
): List<RenderableBlock> {
    val key = parsedBlocksCacheKey(localId, text)
    cache.get(key)?.let { return it }
    val blocks = parseMessageBlocks(text)
    cache.put(key, blocks)
    return blocks
}
