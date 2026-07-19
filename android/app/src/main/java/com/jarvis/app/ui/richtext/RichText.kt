package com.jarvis.app.ui.richtext

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import com.jarvis.app.ui.theme.LocalJarvisColors
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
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
 * target, block kinds beyond a paragraph) reduces to its literal text, so a block kind
 * this renderer does not special-case yet still shows its words instead of going blank.
 *
 * Parsing and styling are two different steps with two different lifetimes. The parsed
 * [RenderableBlock]s are theme-independent — cached and shared (see
 * [ParsedBlocksCache]) because the same text always parses to the same runs. [style]
 * turns those runs into an [AnnotatedString] against a live [RenderPalette]; it is cheap
 * enough to redo on every theme change without paying for the parse again.
 *
 * Direction resolves **per block**, independently, via [resolveMessageDirection] — never
 * once for the whole message — from the block's own clean text ([RenderableBlock.plainText]).
 * [CompositionLocalProvider] scopes each block's own [Box] (and the [Text] inside it) only;
 * it must never widen to wrap this function's own [Column], or a caller relying on
 * [LocalLayoutDirection] outside (a pill's side, a footer's alignment) would inherit a
 * direction that has nothing to do with it.
 *
 * Each block's placement — which side of the [Column] its [Box] sits on — is a physical
 * [Alignment.Start]/[Alignment.End] computed from the block's own direction, but resolved
 * against the **[Column]'s** ambient direction: the app chrome, permanently
 * [LayoutDirection.Ltr] (see [MessageDirection.kt]'s KDoc) — never against the direction
 * that block's own [CompositionLocalProvider] is about to install underneath it. The
 * ordering matters: computed *after* switching to the block's own direction, "end" would
 * mean that block's own end — the physical *left* for an [LayoutDirection.Rtl] block —
 * which flips the very side this exists to fix. So [Alignment.End]/[Alignment.Start] is
 * decided once per block, outside the [CompositionLocalProvider], and only the [Text]
 * beneath it — never the [Box]'s own placement — sees the block's direction.
 *
 * The [Box] carries that alignment, not a width: a block that claims the whole row (as a
 * `fillMaxWidth` would) is invisible to the assistant, whose caller already fixes a width,
 * but wrong for the user pill, whose caller deliberately leaves width to content — every
 * block would then stretch the pill full-width regardless of [modifier]. Aligning instead
 * of filling lets a block hug its own text and still land on the correct side.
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
    val palette = RenderPalette(chipBackground = LocalJarvisColors.current.chipBackground)
    val blocks = remember(localId, text) { parseAndCache(localId, text) }
    // Keyed on palette too: a theme switch re-styles (cheap — no AST work) without
    // touching parseAndCache, so the shared parse cache still serves the parse.
    val styledBlocks = remember(localId, text, palette) { blocks.map { style(it, palette) } }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(BLOCK_SPACING)) {
        for (index in blocks.indices) {
            val block = blocks[index]
            // Resolved at the Column's own ambient (LTR chrome) direction — see the KDoc
            // above for why this must happen before, not inside, the block's own
            // CompositionLocalProvider below.
            val placement = if (block.direction == LayoutDirection.Rtl) Alignment.End else Alignment.Start
            Box(modifier = Modifier.align(placement)) {
                // Scoped to this Text only — see the KDoc above for why it must not widen.
                CompositionLocalProvider(LocalLayoutDirection provides block.direction) {
                    Text(
                        text = styledBlocks[index],
                        color = color,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                    )
                }
            }
        }
    }
}

/** Paragraph-equivalent spacing lost when one flowing [Text] became several. Visual only. */
private val BLOCK_SPACING: Dp = 6.dp

/** The theme colours [style] needs. Grows one field per later coloured span (link, blockquote, code block). */
internal data class RenderPalette(val chipBackground: Color)

/** One inline style an emphasis or code span can carry. A run can carry more than one at once (nesting). */
internal enum class InlineStyle { Bold, Italic, Strikethrough, Code }

/**
 * One contiguous run of literal text and the [InlineStyle]s active over all of it. [text]
 * is always the clean literal — no control or bidi-isolate characters — so it is safe to
 * concatenate ([RenderableBlock.plainText]) for direction resolution or a future
 * plain-text strip without stripping anything back out first.
 */
internal data class Run(val text: String, val styles: Set<InlineStyle> = emptySet())

/**
 * One block of the message, reduced to what this renderer produces today: a
 * theme-independent list of styled-but-uncoloured [Run]s, plus the direction that
 * block's own plain characters resolve to on their own (never inherited from a
 * neighbour). [style] turns this into pixels; nothing here knows about a palette.
 */
internal data class RenderableBlock(val runs: List<Run>, val direction: LayoutDirection) {
    /** Every run's text, concatenated — the same clean text [direction] was resolved from. */
    val plainText: String get() = buildString { for (run in runs) append(run.text) }
}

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
        val runs = buildRuns(child)
        val plainText = plainTextOf(runs)
        // A thematic break or similar has nothing to say; skipping it avoids an empty
        // Text taking up a paragraph's worth of vertical space for no content.
        if (plainText.isNotBlank()) {
            blocks += RenderableBlock(runs, resolveMessageDirection(plainText))
        }
        child = child.next
    }
    if (blocks.isEmpty()) {
        blocks += RenderableBlock(emptyList(), LayoutDirection.Ltr)
    }
    return blocks
}

private fun plainTextFallback(text: String) =
    RenderableBlock(listOf(Run(text)), resolveMessageDirection(text))

private fun plainTextOf(runs: List<Run>): String = buildString { for (run in runs) append(run.text) }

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
 * Builds one block's [Run]s: a walk that carries the set of [InlineStyle]s active at
 * each point down through the recursion, adding to it on the way in and never mutating
 * the caller's copy, so unwinding back out of a nested node restores exactly the set
 * that was active before it. The call stack itself is the "active style stack" — each
 * frame holds its own immutable [Set], so `*outer **inner** outer*` recurses
 * `{}` → `{Italic}` → `{Italic, Bold}` on the way into "inner" and is back to
 * `{Italic}` the moment that frame returns, for the " outer" text that follows.
 */
private fun buildRuns(node: Node): List<Run> {
    val runs = mutableListOf<Run>()
    appendRun(node, emptySet(), runs)
    return runs
}

private fun appendRun(node: Node, activeStyles: Set<InlineStyle>, runs: MutableList<Run>) {
    when (node) {
        is MarkdownText -> runs += Run(node.literal, activeStyles)
        is Code -> runs += Run(node.literal, activeStyles + InlineStyle.Code)
        is FencedCodeBlock -> runs += Run(node.literal, activeStyles)
        is IndentedCodeBlock -> runs += Run(node.literal, activeStyles)
        is HtmlBlock -> runs += Run(node.literal, activeStyles)
        is HtmlInline -> runs += Run(node.literal, activeStyles)
        is SoftLineBreak -> runs += Run(" ", activeStyles)
        is HardLineBreak -> runs += Run("\n", activeStyles)
        is Emphasis -> appendChildRuns(node, activeStyles + InlineStyle.Italic, runs)
        is StrongEmphasis -> appendChildRuns(node, activeStyles + InlineStyle.Bold, runs)
        is Strikethrough -> appendChildRuns(node, activeStyles + InlineStyle.Strikethrough, runs)
        else -> appendChildRuns(node, activeStyles, runs)
    }
}

private fun appendChildRuns(node: Node, activeStyles: Set<InlineStyle>, runs: MutableList<Run>) {
    var child = node.firstChild
    while (child != null) {
        appendRun(child, activeStyles, runs)
        // A separator between sibling BLOCKS (list items, nested quote paragraphs) —
        // not between inline runs, which already carry their own
        // SoftLineBreak/HardLineBreak. Without it, a two-item list flattens to one
        // run-on word ("onetwo").
        if (child is Block && child.next != null) runs += Run("\n", activeStyles)
        child = child.next
    }
}

/**
 * Applies [palette] to [block]'s runs, producing the [AnnotatedString] [RichText] renders.
 * A pure function — no [Composable], no cache of its own — so it is cheap to call again
 * on every theme change and trivial to unit-test with a fake [RenderPalette].
 */
internal fun style(block: RenderableBlock, palette: RenderPalette): AnnotatedString = buildAnnotatedString {
    for (run in block.runs) {
        val start = length
        append(run.text)
        val end = length
        if (run.styles.isNotEmpty()) {
            addStyle(spanStyleFor(run.styles, palette), start, end)
        }
    }
}

/**
 * One [SpanStyle] combining every flag in [styles] — Compose merges the fields of a
 * single [SpanStyle] for free, so a run carrying more than one [InlineStyle] (bold
 * inside italic) needs no special-casing beyond setting every field its styles ask for.
 * [InlineStyle.Code] gets a flat [SpanStyle.background] — no corner radius, no padding,
 * just [palette]'s chip colour behind the monospace run.
 */
private fun spanStyleFor(styles: Set<InlineStyle>, palette: RenderPalette): SpanStyle = SpanStyle(
    fontWeight = if (InlineStyle.Bold in styles) FontWeight.Bold else null,
    fontStyle = if (InlineStyle.Italic in styles) FontStyle.Italic else null,
    textDecoration = if (InlineStyle.Strikethrough in styles) TextDecoration.LineThrough else null,
    fontFamily = if (InlineStyle.Code in styles) FontFamily.Monospace else null,
    background = if (InlineStyle.Code in styles) palette.chipBackground else Color.Unspecified,
)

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
