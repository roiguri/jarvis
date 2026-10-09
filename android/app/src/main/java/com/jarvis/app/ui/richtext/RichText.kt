package com.jarvis.app.ui.richtext

import android.content.ClipData
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalLayoutDirection
import com.jarvis.app.ui.theme.JarvisHeadingStyles
import com.jarvis.app.ui.theme.LocalJarvisColors
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.Block
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as MarkdownText
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser

/**
 * The markdown renderer's socket — the same component every later block calls for its
 * own prose (architecture §5). Every top-level block — paragraph, heading, list,
 * quote, whatever the parser produced — renders as one [AnnotatedString]: inline
 * emphasis (bold, italic, strikethrough) becomes a [SpanStyle] over the run it covers,
 * a link becomes an accent-coloured tap target or, if its scheme is rejected, inert
 * text (see [appendLink]), and everything else the parser does not yet have a dedicated
 * rendering for (block kinds beyond a paragraph) reduces to its literal text, so a block
 * kind this renderer does not special-case yet still shows its words instead of going blank.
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
    leadingCommand: String? = null,
    leadingCommandColor: Color = Color.Unspecified,
) {
    val palette = RenderPalette(
        chipBackground = LocalJarvisColors.current.chipBackground,
        linkColor = MaterialTheme.colorScheme.primary,
        mutedColor = LocalJarvisColors.current.textSecondary,
        headingStyles = JarvisHeadingStyles,
        headingPrimaryColor = MaterialTheme.colorScheme.onSurface,
        headingRuleColor = LocalJarvisColors.current.borderDivider,
        blockQuoteBarColor = LocalJarvisColors.current.borderGhost,
        // Same token as the inline code chip — a fenced block is the same "this is
        // code" surface, just bigger, not a second design decision.
        codeBlockSurfaceColor = LocalJarvisColors.current.chipBackground,
        // One step past codeBlockSurfaceColor on the same ink-tint ramp — visibly a
        // distinct strip without reading as the heavy GitHub-style header this app tried
        // and rejected on glass.
        codeBlockHeaderColor = LocalJarvisColors.current.borderField,
        tableBorderColor = LocalJarvisColors.current.borderHairline,
        // Same token as the inline code chip / fenced code card — a header row is the
        // same "this is a distinct surface" decision, not a second one.
        tableHeaderBackgroundColor = LocalJarvisColors.current.chipBackground,
    )
    val blocks = remember(localId, text) { parseAndCache(localId, text) }
    // Keyed on palette too: a theme switch re-styles (cheap — no AST work) without
    // touching parseAndCache, so the shared parse cache still serves the parse.
    val styledBlocks = remember(localId, text, palette, leadingCommand, leadingCommandColor) {
        blocks.mapIndexed { index, block ->
            val styled = style(block, palette)
            if (index == 0 && leadingCommand != null) accentLeadingCommand(styled, leadingCommand, leadingCommandColor) else styled
        }
    }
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
                    when (val kind = block.kind) {
                        is BlockKind.Heading -> Column(
                            // IntrinsicSize.Max, not fillMaxWidth: the column sizes itself
                            // to its widest child (the heading text) so the rule below can
                            // fillMaxWidth *within that*, matching the text's own measured
                            // width — never the message column's, which every block here
                            // deliberately hugs rather than fills (see this file's own KDoc).
                            modifier = Modifier
                                .width(IntrinsicSize.Max)
                                .padding(top = HEADING_TOP_SPACING),
                        ) {
                            Text(
                                text = styledBlocks[index],
                                style = headingStyle(kind.level, palette),
                                color = headingTextColor(kind.level, palette),
                                // TalkBack registers this as a heading, not merely larger text.
                                modifier = Modifier.semantics { heading() },
                            )
                            if (headingHasRule(kind.level)) {
                                Spacer(modifier = Modifier.height(HEADING_RULE_GAP))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(HEADING_RULE_THICKNESS)
                                        .background(palette.headingRuleColor),
                                )
                            }
                        }
                        is BlockKind.BlockQuote -> BlockQuoteRow(
                            depth = kind.depth,
                            barColor = palette.blockQuoteBarColor,
                        ) {
                            Text(
                                text = styledBlocks[index],
                                color = color,
                                fontSize = fontSize,
                                lineHeight = lineHeight,
                            )
                        }
                        is BlockKind.ListItem -> ListItemRow(
                            marker = kind.marker,
                            depth = kind.depth,
                            color = color,
                            fontSize = fontSize,
                        ) {
                            Text(
                                text = styledBlocks[index],
                                color = color,
                                fontSize = fontSize,
                                lineHeight = lineHeight,
                            )
                        }
                        is BlockKind.CodeBlock -> CodeBlockCard(
                            language = kind.language,
                            code = styledBlocks[index],
                            rawSource = codeBlockSource(block),
                            surfaceColor = palette.codeBlockSurfaceColor,
                            headerColor = palette.codeBlockHeaderColor,
                            languageColor = palette.mutedColor,
                            color = color,
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                        )
                        is BlockKind.Table -> TableCard(
                            rows = kind.rows,
                            palette = palette,
                            color = color,
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                        )
                        BlockKind.Paragraph -> Text(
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
}

/** Paragraph-equivalent spacing lost when one flowing [Text] became several. Visual only. */
private val BLOCK_SPACING: Dp = 6.dp

/**
 * Extra room above a heading, on top of [BLOCK_SPACING] — modest on purpose: enough that a
 * heading reads as a new section starting, not so much that it reads as a second message.
 */
private val HEADING_TOP_SPACING: Dp = 4.dp

/** The gap between a heading's text and its [BlockKind.Heading]-level bottom rule, and the rule's own thickness. */
private val HEADING_RULE_GAP: Dp = 4.dp
private val HEADING_RULE_THICKNESS: Dp = 1.dp

/** Width of one nesting level's bar, and the gap before the quoted [content] follows. */
private val QUOTE_BAR_WIDTH: Dp = 3.dp
private val QUOTE_BAR_GAP: Dp = 4.dp

/**
 * A [BlockKind.BlockQuote]'s left bar(s) + indent, ahead of its quoted [content]. One bar
 * per nesting [depth] — a quote inside a quote draws two, side by side, not one thicker
 * bar — so depth reads the same way it would counting `>` markers in the source. [Row]'s
 * own [IntrinsicSize.Min] height, plus [fillMaxHeight] on each bar, stretches every bar to
 * [content]'s measured height without either side needing to know the other's size up
 * front. Ordered by the ambient [LocalLayoutDirection] already installed above this call
 * (the block's own direction), so an RTL quote's bar falls on its physical right — its own
 * start — for free, the same way [Row] would for any other start-anchored child.
 */
@Composable
private fun BlockQuoteRow(depth: Int, barColor: Color, content: @Composable () -> Unit) {
    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
        repeat(depth) {
            Box(
                modifier = Modifier
                    .padding(end = QUOTE_BAR_GAP)
                    .fillMaxHeight()
                    .width(QUOTE_BAR_WIDTH)
                    .background(barColor),
            )
        }
        content()
    }
}

/** One nesting level's indent, and the gap between a list item's marker and its text. */
private val LIST_INDENT_STEP: Dp = 16.dp
private val LIST_MARKER_GAP: Dp = 6.dp

/**
 * One [BlockKind.ListItem]'s marker + indent, ahead of its own [content] — the same [Row]
 * trick as [BlockQuoteRow]: this item's own direction is already installed as the ambient
 * [LocalLayoutDirection] by the render loop above, so [Row] places [marker] on *this item's*
 * physical start — left for an LTR item, right for an RTL one — without this function
 * knowing or caring which. That is the entire mechanism behind a mixed list's per-item
 * marker side: nothing here is list-wide, because no [RenderableBlock] here is list-wide —
 * every item is already its own block (see [flattenList]) with its own resolved direction.
 * [depth] shifts the indent one [LIST_INDENT_STEP] per nesting level; [marker] itself already
 * carries whatever glyph or number [depth] implies (see [bulletMarkerForDepth]/[flattenList]) —
 * this function just places it, it does not choose it.
 */
@Composable
private fun ListItemRow(
    marker: String,
    depth: Int,
    color: Color,
    fontSize: TextUnit,
    content: @Composable () -> Unit,
) {
    Row {
        Spacer(modifier = Modifier.width(LIST_INDENT_STEP * (depth - 1)))
        Text(text = marker, color = color, fontSize = fontSize)
        Spacer(modifier = Modifier.width(LIST_MARKER_GAP))
        content()
    }
}

/**
 * A [BlockKind.CodeBlock]'s card: [language] (when the fence carried one) sits above
 * [code] on a [surfaceColor] background. Unlike every other block this file renders —
 * which hug their own text, see this file's own top KDoc — this one deliberately
 * `fillMaxWidth`s: [code] scrolls horizontally on its own (`Modifier.horizontalScroll`)
 * inside the inner [Row], and a scrollable region needs a *bounded* viewport to clip
 * against, or there is nothing for it to scroll past. The [Text] holding [code] itself
 * must NOT `fillMaxWidth`, or it would measure at the viewport's width instead of its own
 * (possibly wider) natural one, leaving nothing to scroll; `softWrap = false` keeps a long
 * line from wrapping into the viewport instead of overflowing it. [code]'s own
 * [TextDirection.Ltr] is forced explicitly, not left to the platform default: the ambient
 * [LocalLayoutDirection] the render loop above already installs is [LayoutDirection.Ltr]
 * (see [buildCodeBlock]), but Android's own unspecified-[TextStyle.textDirection] default
 * is a first-strong heuristic biased toward — never fixed to — that ambient direction, so
 * code opening with an RTL character (a Hebrew string literal, an Arabic comment) would
 * still resolve the paragraph itself back to RTL without this override.
 *
 * The header row — [language] alone now, when present — sits above the
 * horizontally-scrolling code [Row]. [CodeCopyButton] is **not** a child of it: the button's
 * own [COPY_BUTTON_TOUCH_TARGET] touch target (the app's 48dp floor) used to force the whole
 * coloured header tall enough to contain it, which read as an oversized strip for a single
 * caption-sized label. Instead [CodeCopyButton] is a **card-level overlay**, a direct child
 * of this function's own root [Box] aligned [Alignment.TopEnd] — so its 48dp reaches past
 * the header into the gap/code area beneath rather than dictating the header's own height,
 * while its *visible* glyph stays pinned near the top of that 48dp box (see
 * [CodeCopyButton]'s own KDoc), lined up with the header label's line. The overlay sits
 * outside both [code]'s own layout (so a future `SelectionContainer` selecting/copying that
 * text never sweeps up the icon along with it) and the horizontally-scrolling code [Row]
 * (so it stays pinned top-right rather than scrolling with wide code) — a card-level overlay
 * satisfies both at once. [rawSource] is [codeBlockSource]'s output, the fence's own literal
 * content — never [code], which is [style]'s themed rendering of the same runs and not what
 * a copy affordance should reproduce.
 *
 * The header renders as a **compact strip**, only when [language] is non-null (nothing to
 * show, nothing drawn, when it is not): its own [headerColor] — a subtle shade distinct from
 * [surfaceColor] (the card, and [code]'s own, background), restrained rather than the heavy
 * full-strip treatment this app tried and rejected on glass — is padded tightly around the
 * label alone ([CODE_BLOCK_PADDING] on every side of the header [Row] itself), so the colour
 * wraps only the label's own line, not the 48dp the copy overlay still needs. The label
 * itself carries [CODE_LABEL_ICON_CLEARANCE] of its own end padding so a long language string
 * runs out before the copy overlay's glyph, never under it. [CODE_HEADER_GAP] is **neutral**
 * space below the strip, on the card's own [surfaceColor] — the code content's own top
 * padding, never part of [headerColor]'s box — so the card always reads as strip, then
 * breathing room, then code, regardless of what [headerColor] is. The root [Box] is
 * `.clip()`ped to [CODE_BLOCK_CORNER_RADIUS] rather than carrying the shape on
 * `.background()` alone: a shaped background only clips *that* modifier's own fill, not a
 * child's — and the header row paints its own [headerColor] background, so an unclipped card
 * would let a square header corner poke past the card's own rounding.
 *
 * A thin [HorizontalScrollIndicator] sits below the code [Row], reading the same
 * [codeScrollState] the [Row]'s own [Modifier.horizontalScroll] drives — never a second
 * source of truth for how far the block has scrolled.
 */
@Composable
private fun CodeBlockCard(
    language: String?,
    code: AnnotatedString,
    rawSource: String,
    surfaceColor: Color,
    headerColor: Color,
    languageColor: Color,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
) {
    val codeScrollState = rememberScrollState()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CODE_BLOCK_CORNER_RADIUS))
            .background(surfaceColor),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (language != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(headerColor)
                        .padding(CODE_BLOCK_PADDING),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = language,
                        color = languageColor,
                        fontSize = CODE_LANGUAGE_FONT_SIZE,
                        lineHeight = CODE_LANGUAGE_FONT_SIZE,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = CODE_LABEL_ICON_CLEARANCE),
                        // The ambient body TextStyle's line box (font padding plus its own
                        // unspecified/inherited line height) is asymmetric around the glyph — it
                        // was measured for prose, not an 11sp caption — so Alignment.CenterVertically
                        // above centers that oversized, off-centre box, not the visible letters,
                        // which is what read as bottom-aligned. Dropping the font padding and
                        // centering the glyph inside its own tight line (same fix as
                        // ChatComponents.kt's JumpButtonBadge count) makes the box and the glyph
                        // coincide, so centering the box centers the label too.
                        style = TextStyle(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            lineHeightStyle = LineHeightStyle(
                                alignment = LineHeightStyle.Alignment.Center,
                                trim = LineHeightStyle.Trim.Both,
                            ),
                        ),
                    )
                }
            }
            Column(
                modifier = Modifier.padding(
                    start = CODE_BLOCK_PADDING,
                    end = CODE_BLOCK_PADDING,
                    top = CODE_HEADER_GAP,
                    bottom = CODE_BLOCK_PADDING,
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(codeScrollState),
                ) {
                    Text(
                        text = code,
                        color = color,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        fontFamily = FontFamily.Monospace,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
                    )
                }
                // languageColor doubles as the indicator's base tone — it is already the
                // theme's muted/secondary token (see RenderPalette.mutedColor), the same
                // "light, restrained" tone this indicator wants; alpha alone tells track from
                // thumb apart, so no separate RenderPalette field earns its keep here.
                HorizontalScrollIndicator(
                    scrollState = codeScrollState,
                    trackColor = languageColor.copy(alpha = SCROLL_TRACK_ALPHA),
                    thumbColor = languageColor.copy(alpha = SCROLL_THUMB_ALPHA),
                    modifier = Modifier.padding(top = SCROLL_INDICATOR_GAP),
                )
            }
        }
        CodeCopyButton(
            source = rawSource,
            tint = languageColor,
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}

/**
 * A [BlockKind.Table]'s grid: one row per [TableRowData], each cell bordered and padded,
 * [palette]'s [RenderPalette.tableHeaderBackgroundColor] behind a header cell — the same
 * "this is a distinct surface" reasoning as [CodeBlockCard]'s own
 * [RenderPalette.codeBlockSurfaceColor], not a second design decision. Like
 * [CodeBlockCard], this scrolls its own content horizontally rather than letting a wide
 * table force the row (or the vertical chat list) to overflow: [TableGrid] carries
 * [Modifier.horizontalScroll] and is left unbounded so it can measure wider than the
 * outer [fillMaxWidth] viewport it scrolls within — the same split [CodeBlockCard]
 * already uses, for the same reason. A real table's columns still have to line up though —
 * column N of row 2 reading a different width than column N of row 1 does not read as a
 * table — so [TableGrid] gives every column one shared width (the widest natural width
 * any cell in that column measures to, via [columnWidths]) rather than letting each row
 * size its own cells; a column that is genuinely wide still pushes the whole table past
 * the viewport into the [horizontalScroll] above, it just no longer staggers.
 *
 * The render loop above already wraps this whole call in a
 * [CompositionLocalProvider]`(LocalLayoutDirection provides block.direction)` sourced
 * from the *table's* own first-strong text (see [buildTableBlock]) — which is what
 * mirrors an RTL table's columns right-to-left the same way a paragraph mirrors, for
 * free. Each [TableCellData] then installs a **second**, narrower
 * [CompositionLocalProvider] (see [TableCellContent]) around its own cell — from
 * [TableCellData.direction], resolved independently at parse time, exactly like
 * [flattenList]'s per-item direction — so one cell's script never leaks into its
 * neighbour's, the same discipline every other per-line/per-item block in this file
 * already holds to. Unifying a column's *width* never touches this: the shared width only
 * changes how much slack space a cell's own [Box] has to give away, and that slack is
 * given away on the cell's own start side — which [TableCellData.direction] still
 * decides — so a short Hebrew cell in a column a longer row widens still sits flush
 * against its own right edge, not the table's left one.
 *
 * A row's own cell count can differ from another row's — commonmark's own tolerance for
 * a table whose row is short or long against its header (see [buildTableBlock]'s KDoc).
 * [TableGrid] carries that straight through: a column past a short row's own cell count
 * contributes nothing to that row (see [columnWidths]), and nothing here pads or
 * truncates a row to force a cell count every row does not have.
 *
 * A thin [HorizontalScrollIndicator] sits below [TableGrid], reading the same
 * [scrollState] [TableGrid]'s own [Modifier.horizontalScroll] drives — hoisted here rather
 * than [rememberScrollState]'d inside [TableGrid] so this sibling can read its progress.
 */
@Composable
private fun TableCard(
    rows: List<TableRowData>,
    palette: RenderPalette,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
) {
    val scrollState = rememberScrollState()
    Column(modifier = Modifier.fillMaxWidth()) {
        TableGrid(rows, palette, color, fontSize, lineHeight, scrollState)
        HorizontalScrollIndicator(
            scrollState = scrollState,
            trackColor = palette.mutedColor.copy(alpha = SCROLL_TRACK_ALPHA),
            thumbColor = palette.mutedColor.copy(alpha = SCROLL_THUMB_ALPHA),
            modifier = Modifier.padding(top = SCROLL_INDICATOR_GAP),
        )
    }
}

/**
 * [TableCard]'s two-pass measurement: Compose has no built-in layout that gives every cell
 * in a column one shared width, so this measures the whole grid itself via
 * [SubcomposeLayout] rather than a plain [Row]/[Column] nesting. Two passes because the
 * second pass needs numbers ([columnWidths]'s output) the first pass alone produces —
 * a single [androidx.compose.ui.layout.Layout] measure lambda cannot re-measure the same
 * [androidx.compose.ui.layout.Measurable] twice, which is exactly what "learn every cell's
 * natural width, then re-lay-out every cell at its column's width" needs.
 *
 * Pass one composes and measures every cell (the [TABLE_MEASURE_SLOT] slot) with loose
 * constraints — the same "give me your natural width" measurement [softWrap = false]
 * already relied on before this change — and hands the per-row width lists to
 * [columnWidths], the pure function that decides each column's shared width. Pass two
 * composes the same cells again (the [TABLE_LAYOUT_SLOT] slot) and re-measures each with
 * [Constraints.fixedWidth] pinned to its own column's width; a cell's own natural width is
 * always ≤ its column's width by construction, so pass two never clips a cell, it only
 * ever gives one slack space to place per [TableCellContent]'s own direction.
 *
 * Cells recompose across the two passes — [SubcomposeLayout]'s own cost for wanting real
 * sizes before the second pass runs. Accepted, not solved: the expensive markdown work is
 * already behind the parse cache, so this pass only re-lays-out a chat message's handful of
 * table rows, bounded by the same parser depth/size guard every block shares.
 *
 * [Modifier.horizontalScroll] and [Modifier.border] sit on this [SubcomposeLayout] itself
 * — the same two modifiers the old per-row [Column] carried before this change, just moved
 * to wrap the grid as a whole now that the grid is one custom layout instead of a [Column]
 * of [Row]s. [scrollState] is [TableCard]'s own, not [rememberScrollState] here, so
 * [TableCard]'s [HorizontalScrollIndicator] can read the same scroll position this
 * [horizontalScroll] drives.
 */
@Composable
private fun TableGrid(
    rows: List<TableRowData>,
    palette: RenderPalette,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    scrollState: ScrollState,
) {
    SubcomposeLayout(
        modifier = Modifier
            .horizontalScroll(scrollState)
            .border(TABLE_BORDER_WIDTH, palette.tableBorderColor),
    ) { _ ->
        val cell: @Composable (TableCellData) -> Unit = { cellData ->
            TableCellContent(cellData, palette, color, fontSize, lineHeight)
        }

        val naturalWidths = subcompose(TABLE_MEASURE_SLOT) {
            for (row in rows) for (tableCell in row.cells) cell(tableCell)
        }.map { it.measure(Constraints()).width }
        var cursor = 0
        val naturalWidthsByRow = rows.map { row ->
            naturalWidths.subList(cursor, cursor + row.cells.size).also { cursor += row.cells.size }
        }
        val colWidths = columnWidths(naturalWidthsByRow)

        val layoutMeasurables = subcompose(TABLE_LAYOUT_SLOT) {
            for (row in rows) for (tableCell in row.cells) cell(tableCell)
        }
        cursor = 0
        val rowPlaceables = rows.map { row ->
            val placeables = row.cells.mapIndexed { columnIndex, _ ->
                val width = colWidths.getOrElse(columnIndex) { 0 }
                layoutMeasurables[cursor + columnIndex].measure(Constraints.fixedWidth(width))
            }
            cursor += row.cells.size
            placeables
        }

        val tableWidth = rowPlaceables.maxOfOrNull { placeables -> placeables.sumOf { it.width } } ?: 0
        val rowHeights = rowPlaceables.map { placeables -> placeables.maxOfOrNull { it.height } ?: 0 }
        val tableHeight = rowHeights.sum()

        layout(tableWidth, tableHeight) {
            var y = 0
            rowPlaceables.forEachIndexed { rowIndex, placeables ->
                var x = 0
                for (placeable in placeables) {
                    placeable.placeRelative(x, y)
                    x += placeable.width
                }
                y += rowHeights[rowIndex]
            }
        }
    }
}

/**
 * Each column's shared width — the max of every row's own cell width in that column, so
 * [TableGrid]'s second measurement pass can pin every cell in column N to the same
 * [Constraints.fixedWidth] regardless of which row's cell measured widest there. Pure and
 * Compose-free (plain `Int` widths, not [androidx.compose.ui.unit.Dp] or a [Constraints]),
 * so it is unit-testable without a device or Robolectric — the same reasoning [style] and
 * [styleTableCell] already follow for the render-time work around them.
 *
 * [rows] carries [TableCard]'s own leniency for a mismatched cell count (see
 * [buildTableBlock]'s KDoc) straight through: a row shorter than the widest row simply has
 * nothing to contribute past its own last column, never a zero that could shrink a column
 * another row's cell already measured wider.
 */
internal fun columnWidths(rows: List<List<Int>>): List<Int> {
    val columnCount = rows.maxOfOrNull { it.size } ?: 0
    return (0 until columnCount).map { column ->
        rows.mapNotNull { row -> row.getOrNull(column) }.max()
    }
}

/**
 * One [TableCellData]'s own bordered, padded cell — [TableGrid] composes this twice, once
 * per measurement pass (see [TableGrid]'s KDoc), so it stays a plain, side-effect-free
 * composable rather than something that assumes it runs once.
 *
 * The [CompositionLocalProvider]`(LocalLayoutDirection provides cell.direction)` here wraps
 * the whole [Box] — border, background, padding, and the [Alignment.TopStart] default
 * [Box] alignment resolves against — not just the [Text] inside it. Before column widths
 * were unified a cell's [Box] never measured wider than its own content, so which side
 * "start" fell on was moot; now [TableGrid]'s second pass can hand a cell more width than
 * its content needs, and that slack has to collapse toward the cell's *own* start — the
 * side [TableCellData.direction] says it should, independent of the table's own direction
 * or its neighbours' — not toward whichever side the table's own [LocalLayoutDirection]
 * happens to be ambient with.
 */
@Composable
private fun TableCellContent(
    cell: TableCellData,
    palette: RenderPalette,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
) {
    CompositionLocalProvider(LocalLayoutDirection provides cell.direction) {
        Box(
            modifier = Modifier
                .border(TABLE_BORDER_WIDTH, palette.tableBorderColor)
                .let {
                    if (cell.header) it.background(palette.tableHeaderBackgroundColor) else it
                }
                .padding(TABLE_CELL_PADDING),
        ) {
            Text(
                text = styleTableCell(cell, palette),
                color = color,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = if (cell.header) FontWeight.Bold else null,
                softWrap = false,
            )
        }
    }
}

/** [TableGrid]'s own two [SubcomposeLayout] slot identities — never seen past this file. */
private const val TABLE_MEASURE_SLOT = "table-measure"
private const val TABLE_LAYOUT_SLOT = "table-layout"

/** [TableCard]'s own grid line width and per-cell padding. */
private val TABLE_BORDER_WIDTH: Dp = 1.dp
private val TABLE_CELL_PADDING: Dp = 6.dp

/**
 * A thin track-and-thumb beneath [CodeBlockCard]'s and [TableCard]'s own scrolling
 * content, driven by the same [ScrollState] each card's [Modifier.horizontalScroll]
 * already uses — never a second source of truth for how far a block has scrolled.
 * Absent (draws nothing) when [ScrollState.maxValue] is 0: a block that already fits
 * the column has nothing left to scroll to, and a thumb that can never move would claim
 * otherwise (§7b honest UX). [scrollThumbGeometry] carries the fraction math, kept pure
 * so it is unit-testable without a device; this composable only draws the result.
 */
@Composable
private fun HorizontalScrollIndicator(
    scrollState: ScrollState,
    trackColor: Color,
    thumbColor: Color,
    modifier: Modifier = Modifier,
) {
    if (scrollState.maxValue <= 0) return
    val geometry = scrollThumbGeometry(
        value = scrollState.value,
        maxValue = scrollState.maxValue,
        viewportSize = scrollState.viewportSize,
    )
    Canvas(modifier = modifier.fillMaxWidth().height(SCROLL_INDICATOR_HEIGHT)) {
        val corner = CornerRadius(size.height / 2f)
        drawRoundRect(color = trackColor, cornerRadius = corner)
        drawRoundRect(
            color = thumbColor,
            topLeft = Offset(x = geometry.startFraction * size.width, y = 0f),
            size = Size(width = geometry.lengthFraction * size.width, height = size.height),
            cornerRadius = corner,
        )
    }
}

/**
 * [HorizontalScrollIndicator]'s thumb geometry as two fractions of its track, computed
 * from a [ScrollState]'s own numbers alone — pure, so it pins the math without a device.
 * [lengthFraction] is the thumb's share of the track: the viewport against the total
 * scrollable width ([viewportSize] + [maxValue], since [maxValue] is how much content
 * extends past the viewport). [startFraction] is where the thumb's leading edge sits,
 * scaled by `1 - lengthFraction` so a thumb short of the full track never overruns the
 * track's far edge at [value] == [maxValue].
 */
internal data class ScrollThumbGeometry(val lengthFraction: Float, val startFraction: Float)

internal fun scrollThumbGeometry(value: Int, maxValue: Int, viewportSize: Int): ScrollThumbGeometry {
    if (maxValue <= 0 || viewportSize <= 0) return ScrollThumbGeometry(lengthFraction = 1f, startFraction = 0f)
    val totalWidth = viewportSize + maxValue
    val lengthFraction = (viewportSize.toFloat() / totalWidth).coerceIn(0f, 1f)
    val startFraction = (value.toFloat() / maxValue).coerceIn(0f, 1f) * (1f - lengthFraction)
    return ScrollThumbGeometry(lengthFraction, startFraction)
}

/** [HorizontalScrollIndicator]'s own thickness, the gap above it, and its track/thumb alpha. */
private val SCROLL_INDICATOR_HEIGHT: Dp = 3.dp
private val SCROLL_INDICATOR_GAP: Dp = 6.dp
private const val SCROLL_TRACK_ALPHA = 0.12f
private const val SCROLL_THUMB_ALPHA = 0.4f

/**
 * The code card's copy control: taps [source] onto the system clipboard via the live
 * [LocalClipboard]. A 48dp touch target ([COPY_BUTTON_TOUCH_TARGET]) around a visually
 * smaller glyph ([CopyGlyph]) — the app's touch-target floor, same as every other
 * [androidx.compose.material3.IconButton] in this app (`ChatComponents.kt`'s menu button,
 * `AppsDrawer.kt`'s close button). [CodeBlockCard] places this as a card-level overlay
 * that overflows past the (much shorter) header strip, so [CopyGlyph] is pinned to the *top*
 * of the 48dp box — via the inner `Box(contentAlignment = Alignment.TopCenter)`, which
 * overrides [IconButton]'s own default centring by claiming the full touch target with
 * `Modifier.fillMaxSize()` and re-aligning within that — rather than [IconButton]'s own
 * default centre, so the visible glyph lines up with the header label's line even though the
 * touch target beneath it reaches well past it. [rememberCoroutineScope] is required because
 * [androidx.compose.ui.platform.Clipboard.setClipEntry] is a suspend function — the
 * platform clipboard write can block, so it is never called straight from the click
 * lambda.
 */
@Composable
private fun CodeCopyButton(source: String, tint: Color, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    IconButton(
        onClick = {
            scope.launch {
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(CODE_CLIP_LABEL, source)))
            }
        },
        modifier = modifier.size(COPY_BUTTON_TOUCH_TARGET),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            CopyGlyph(
                tint = tint,
                modifier = Modifier
                    .padding(top = CODE_BLOCK_PADDING)
                    .size(COPY_GLYPH_SIZE),
            )
        }
    }
}

/**
 * The copy control's glyph: two overlapping rounded rectangles, the conventional "copy"
 * shape. Hand-drawn rather than `Icons.Filled.ContentCopy` — that glyph is not in
 * `material-icons-core`, the only icon artifact this app depends on, and the extended set
 * is a dependency this project has already ruled out (`ChatComponents.kt`'s
 * `DeliveryTick` draws its clock/tick the same way, for the same reason). The
 * [contentDescription] lands here, on the glyph itself, matching how every other
 * `Icon(contentDescription = ...)` call site in this app carries it on the icon rather
 * than the surrounding [IconButton].
 */
@Composable
private fun CopyGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.semantics { contentDescription = "Copy code" }) {
        val stroke = COPY_GLYPH_STROKE.toPx()
        val corner = CornerRadius(COPY_GLYPH_CORNER_RADIUS.toPx())
        val sheet = Size(size.width * COPY_GLYPH_SHEET_FRACTION, size.height * COPY_GLYPH_SHEET_FRACTION)
        // Back sheet, top-left; front sheet, bottom-right, overlapping it — the same
        // silhouette Material's own ContentCopy glyph uses.
        drawRoundRect(color = tint, topLeft = Offset.Zero, size = sheet, cornerRadius = corner, style = Stroke(stroke))
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width - sheet.width, size.height - sheet.height),
            size = sheet,
            cornerRadius = corner,
            style = Stroke(stroke),
        )
    }
}

/** [CodeCopyButton]'s own touch target and glyph size, and [CopyGlyph]'s drawing constants. */
private val COPY_BUTTON_TOUCH_TARGET: Dp = 48.dp
private val COPY_GLYPH_SIZE: Dp = 16.dp
private val COPY_GLYPH_STROKE: Dp = 1.2.dp
private val COPY_GLYPH_CORNER_RADIUS: Dp = 1.5.dp
private const val COPY_GLYPH_SHEET_FRACTION = 0.68f

/** The clipboard entry's label — never shown to the user, only to the system clipboard UI. */
private const val CODE_CLIP_LABEL = "code"

/** [CodeBlockCard]'s own corner radius and background padding. */
private val CODE_BLOCK_CORNER_RADIUS: Dp = 8.dp
private val CODE_BLOCK_PADDING: Dp = 10.dp

/**
 * The **neutral** gap between the colored header strip (the language label alone, on
 * [RenderPalette.codeBlockHeaderColor] — the copy control is a separate card-level overlay,
 * see [CodeBlockCard]'s own KDoc) and [code] below it — rendered as the code content's own
 * top padding, on the card's [RenderPalette.codeBlockSurfaceColor], never inside the
 * header's own coloured box. So the card always reads as strip, then breathing room, then
 * code — never the header's colour bleeding into the gap.
 */
private val CODE_HEADER_GAP: Dp = 10.dp

/**
 * The language label's own end padding, so a long language string runs out before the
 * copy overlay's glyph rather than under it — roughly the glyph's own [COPY_GLYPH_SIZE]
 * plus a small margin, not the full [COPY_BUTTON_TOUCH_TARGET] the overlay's touch area
 * claims (most of which overflows below the header strip, past the label's own line).
 */
private val CODE_LABEL_ICON_CLEARANCE: Dp = 24.dp

/** The language label's own size — deliberately smaller than body text, a caption not prose. */
private val CODE_LANGUAGE_FONT_SIZE = 11.sp

/**
 * The theme-scoped values render-time styling needs, read live from the theme and applied
 * at render — never stored on the cached [RenderableBlock], so a theme switch re-styles
 * without a re-parse. Grows one field per later themed span or block decoration.
 *
 * [linkColor] is the accent an allowed link is drawn in; [mutedColor] is the theme's
 * secondary-text colour, which dims the inert target of a *rejected* link (see [appendLink])
 * — also doubles as a heading's own H4-H6 colour (see [headingTextColor]), the same token
 * for the same reason: inherited contrast and light/dark, not re-invented. [headingStyles]
 * is one [TextStyle] per heading level, index 0 = level 1 through index 5 = level 6 (see
 * [headingStyle]) — a level is theme-independent and lives on [BlockKind.Heading]; the
 * [TextStyle] it maps to today does not, so a future type-scale change costs no re-parse.
 * [headingPrimaryColor] is a heading's H1-H3 colour, the theme's primary text tone — never
 * the accent, which is reserved for actions (see [headingTextColor]). [headingRuleColor]
 * draws the bottom rule under an H1/H2 (see [headingHasRule]); a drawn rule, not a text
 * underline, so it never collides with a link's own underline. [blockQuoteBarColor] draws a
 * [BlockKind.BlockQuote]'s left bar(s) (see [BlockQuoteRow]) — live from the theme for the
 * same reason as everything else here. [codeBlockSurfaceColor] is a [BlockKind.CodeBlock]'s
 * card background (see [CodeBlockCard]) — the same token as the inline code chip
 * ([spanStyleFor]'s own [chipBackground] use), read again here rather than baked into the
 * cached model, for the same theme-switch-for-free reason as every other field above.
 * [codeBlockHeaderColor] shades only the header row above the code (see [CodeBlockCard]) —
 * a step past [codeBlockSurfaceColor] on the same ink-tint ramp, distinct enough to read as
 * its own row without the heavy full-strip treatment this app tried and rejected on glass.
 * [tableBorderColor] draws a [BlockKind.Table]'s grid lines; [tableHeaderBackgroundColor]
 * shades a header cell's own background (see [TableCard]) — again the same
 * distinct-surface token as [codeBlockSurfaceColor], not a new design decision.
 */
internal data class RenderPalette(
    val chipBackground: Color,
    val linkColor: Color,
    val mutedColor: Color,
    val headingStyles: List<TextStyle>,
    val headingPrimaryColor: Color,
    val headingRuleColor: Color,
    val blockQuoteBarColor: Color,
    val codeBlockSurfaceColor: Color,
    val codeBlockHeaderColor: Color,
    val tableBorderColor: Color,
    val tableHeaderBackgroundColor: Color,
)

/**
 * One inline style an emphasis, code, or link span can carry. A run can carry more than one
 * at once (nesting — a bold link, a code span inside italic). [Link] additionally reads the
 * run's [Run.linkUrl] for its tap target; [Muted] dims a rejected link's inert target.
 */
internal enum class InlineStyle { Bold, Italic, Strikethrough, Code, Link, Muted }

/**
 * One contiguous run of literal text and the [InlineStyle]s active over all of it. [text]
 * is always the clean literal — no control or bidi-isolate characters — so it is safe to
 * concatenate ([RenderableBlock.plainText]) for direction resolution or a future
 * plain-text strip without stripping anything back out first.
 */
internal data class Run(
    val text: String,
    val styles: Set<InlineStyle> = emptySet(),
    /**
     * An accepted link's tap target, carried on the run(s) covering its display text — the
     * URL itself, theme-independent, so it belongs in the cached model (the accent *colour*
     * it is drawn in does not, and stays in [RenderPalette]). Null on every non-link run.
     */
    val linkUrl: String? = null,
)

/**
 * One block of the message, reduced to what this renderer produces today: a
 * theme-independent list of styled-but-uncoloured [Run]s, the direction that block's own
 * plain characters resolve to on their own (never inherited from a neighbour), and its
 * [kind]. [style] turns the runs into pixels; nothing here knows about a palette — [kind]
 * carries only a level or a depth (plain [Int]s), never a colour or a [TextStyle].
 */
internal data class RenderableBlock(
    val runs: List<Run>,
    val direction: LayoutDirection,
    val kind: BlockKind = BlockKind.Paragraph,
) {
    /** Every run's text, concatenated — the same clean text [direction] was resolved from. */
    val plainText: String get() = buildString { for (run in runs) append(run.text) }
}

/**
 * What a [RenderableBlock] is, beyond its runs — theme-independent, so it belongs on the
 * cached model even though [RichText]'s render loop uses it to pick a live [TextStyle] or
 * bar colour from [RenderPalette]. [Heading.level] is the parser's own 1-6, unadjusted.
 * [BlockQuote.depth] is how many `>` levels deep *this specific block* sits — not the
 * quote's deepest point overall. A quote inside a quote is **two** [RenderableBlock]s, the
 * outer paragraph at depth 1 and the nested one at depth 2 (see [flattenBlockQuote]), each
 * rendered as its own [BlockQuoteRow] with that many bars.
 *
 * [ListItem] is one list item's own line, never a whole list — the same per-line flattening
 * as [BlockQuote] (see [flattenList]). [ListItem.marker] is the literal glyph already
 * decided at parse time — a bullet cycles disc/circle/square by [ListItem.depth] (see
 * [bulletMarkerForDepth]), an ordered item gets "1." (or whatever delimiter/number the
 * source's own running count implies) — structural, not themed, so it needs no
 * [RenderPalette] entry. [ListItem.depth] is this item's own nesting level, 1 at the top;
 * [ListItem.ordered] distinguishes a bullet from a numbered item where the marker string
 * alone would not (a caller cannot recover "ordered" from `"1."` alone without re-parsing
 * it).
 *
 * [CodeBlock.language] is the fence's own info-string hint (`python` in a ```python
 * fence), or null when the fence carries none — structural, read once at parse time
 * ([buildCodeBlock]), never a colour or style.
 *
 * [Table.rows] is the whole grid, unlike every other kind above: a table cannot flatten
 * into independent per-line [RenderableBlock]s the way a quote or a list does (see
 * [flattenBlockQuote]/[flattenList]) because its rows must render as one aligned unit,
 * not a stack of unrelated blocks. What *does* flatten per-unit, the same discipline as a
 * list item, is **direction** — each [TableCellData] carries its own, resolved
 * independently (see [buildTableBlock]).
 */
internal sealed interface BlockKind {
    data object Paragraph : BlockKind
    data class Heading(val level: Int) : BlockKind
    data class BlockQuote(val depth: Int) : BlockKind
    data class ListItem(val marker: String, val depth: Int, val ordered: Boolean) : BlockKind
    data class CodeBlock(val language: String?) : BlockKind
    data class Table(val rows: List<TableRowData>) : BlockKind
}

/**
 * One row of a [BlockKind.Table], header or body, in source order — see [buildTableBlock].
 */
internal data class TableRowData(val cells: List<TableCellData>)

/**
 * One cell of a [BlockKind.Table]. [runs] is theme-independent, styled the same way any
 * other block's runs are (see [styleTableCell]); [direction] is this cell's own
 * first-strong direction, resolved from its own plain text alone — never the table's, and
 * never a neighbouring cell's — the same per-unit discipline [flattenList] already holds
 * for a list item, applied here per cell instead of per line. [header] marks a
 * [org.commonmark.ext.gfm.tables.TableHead] cell so [TableCard] can bold it and shade its
 * background from [RenderPalette.tableHeaderBackgroundColor]; it carries no colour of its
 * own, same discipline as every other structural field on this model.
 */
internal data class TableCellData(
    val runs: List<Run>,
    val direction: LayoutDirection,
    val header: Boolean,
) {
    /** This cell's own runs, concatenated — the text [direction] was resolved from. */
    val plainText: String get() = plainTextOf(runs)
}

/**
 * The [TextStyle] heading [level] (1-6) renders at, from [palette]'s live typography
 * scale — see [RenderPalette.headingStyles]. The index clamp is defensive only: commonmark
 * never hands back a level outside 1-6.
 */
internal fun headingStyle(level: Int, palette: RenderPalette): TextStyle =
    palette.headingStyles[(level - 1).coerceIn(0, palette.headingStyles.lastIndex)]

/**
 * The colour a heading [level] renders in — a hierarchy, not a single heading colour:
 * H1-H3 (a heading still meant to anchor a whole section) get [RenderPalette.headingPrimaryColor],
 * the theme's primary text tone; H4-H6 (a lighter, sub-section heading) get
 * [RenderPalette.mutedColor], the same secondary tone a rejected link's target dims to.
 * Never the accent — reserved for actions (see `Color.kt`), not prose; a link earns it
 * instead, applied in this file's own [style] via [RenderPalette.linkColor].
 */
internal fun headingTextColor(level: Int, palette: RenderPalette): Color =
    if (level <= 3) palette.headingPrimaryColor else palette.mutedColor

/**
 * Whether heading [level] draws a bottom rule — H1 and H2 only, the two levels that read as
 * a whole section's own start; H3 and below sit inside a section rather than opening one.
 */
internal fun headingHasRule(level: Int): Boolean = level <= 2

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
    .extensions(listOf(StrikethroughExtension.create(), TablesExtension.create(), AutolinkExtension.create()))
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
        when (child) {
            // A quote is not one flattened block — see flattenBlockQuote's KDoc.
            is BlockQuote -> flattenBlockQuote(child, depth = 1, blocks)
            // Nor is a list — see flattenList's KDoc.
            is BulletList -> flattenList(child, ordered = false, depth = 1, blocks)
            is OrderedList -> flattenList(child, ordered = true, depth = 1, blocks)
            // Never resolveMessageDirection'd — code is always LTR. See buildCodeBlock's KDoc.
            is FencedCodeBlock -> blocks += buildCodeBlock(child)
            // Never flattened per-row — see buildTableBlock's KDoc for why a table stays
            // one block while its cells still resolve direction independently.
            is TableBlock -> blocks += buildTableBlock(child)
            else -> {
                val runs = buildRuns(child)
                val plainText = plainTextOf(runs)
                // A thematic break or similar has nothing to say; skipping it avoids an empty
                // Text taking up a paragraph's worth of vertical space for no content.
                if (plainText.isNotBlank()) {
                    blocks += RenderableBlock(runs, resolveMessageDirection(plainText), blockKindOf(child))
                }
            }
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
 * A fenced code block's [RenderableBlock] — the one block kind whose [RenderableBlock.direction]
 * is never [resolveMessageDirection]'d. Code reads left-to-right regardless of what characters
 * it contains (a Hebrew string literal, a comment in Arabic); every other block here takes its
 * direction from its own plain text, but a code block always renders LTR.
 *
 * [FencedCodeBlock.info] is the fence's language hint — the text after the opening
 * backticks, e.g. `python` in a ` ```python ` fence — and only its first token is kept;
 * commonmark allows more after it (highlight-line hints and similar) that this renderer does
 * not use. An empty or absent info string maps to a null [BlockKind.CodeBlock.language], which
 * [RichText]'s render loop reads as "no language label."
 *
 * [FencedCodeBlock.literal] is the raw code, commonmark-java's own lenient parse of it —
 * including an **unclosed** fence, where it is whatever followed the opening fence up to the
 * end of input. Only the parser's own trailing newline is trimmed; the content itself is never
 * further processed, so it renders exactly as written, blank line for blank line.
 */
private fun buildCodeBlock(node: FencedCodeBlock): RenderableBlock {
    val language = node.info?.trim()?.substringBefore(' ')?.takeIf { it.isNotEmpty() }
    val content = node.literal.removeSuffix("\n")
    return RenderableBlock(
        runs = listOf(Run(content)),
        direction = LayoutDirection.Ltr,
        kind = BlockKind.CodeBlock(language),
    )
}

/**
 * The literal text a [BlockKind.CodeBlock]'s copy control puts on the clipboard —
 * [RenderableBlock.plainText]. [buildCodeBlock] holds a fence's content as a single,
 * untouched [Run], so concatenating runs recovers exactly what the fence contained: no
 * markdown re-rendering, no [style] pass, nothing a theme could later recolour or
 * decorate. Pure and Compose-free, so it is testable without the clipboard APIs it feeds.
 */
internal fun codeBlockSource(block: RenderableBlock): String {
    require(block.kind is BlockKind.CodeBlock) {
        "codeBlockSource called on a ${block.kind}, not a BlockKind.CodeBlock"
    }
    return block.plainText
}

/**
 * A GFM [TableBlock]'s [RenderableBlock] — one block for the whole grid (see
 * [BlockKind.Table]'s KDoc for why it does not flatten per-row the way a quote or list
 * does), built from [TableHead]'s single row followed by [TableBody]'s rows, if any, in
 * source order. [RenderableBlock.runs] stays empty; a table has no single run of text to
 * hold — [BlockKind.Table.rows] carries the content instead, one [TableCellData] per
 * cell, each resolving [resolveMessageDirection] from its own plain text alone (see
 * [appendTableRows]). [RenderableBlock.direction] here is a coarser reading — the
 * first-strong direction across every cell's text in source order — used only for which
 * side of the message column the whole table's [Box] sits on, and for which physical side
 * a [Row] of cells starts from (see [TableCard]'s KDoc); it never overrides a cell's own
 * [TableCellData.direction].
 *
 * commonmark-java's table extension is itself lenient about a row with more or fewer
 * cells than its header — it does not drop the row or blank the table for the mismatch,
 * it hands back whatever [TableCell]s that row actually parsed. This walk carries that
 * leniency straight through: [appendTableRows] renders exactly the cells a [TableRow]
 * has, nothing padded to match the header and nothing dropped to force it.
 */
private fun buildTableBlock(node: TableBlock): RenderableBlock {
    val rows = mutableListOf<TableRowData>()
    var section = node.firstChild
    while (section != null) {
        when (section) {
            is TableHead -> appendTableRows(section, header = true, rows)
            is TableBody -> appendTableRows(section, header = false, rows)
            else -> Unit
        }
        section = section.next
    }
    val allText = plainTextOf(rows.flatMap { row -> row.cells.flatMap { it.runs } })
    return RenderableBlock(runs = emptyList(), direction = resolveMessageDirection(allText), kind = BlockKind.Table(rows))
}

/**
 * One [TableHead]/[TableBody] section's own rows, appended to [out] — [header] comes from
 * which section this is (only [TableHead] ever holds a header row in GFM), not from
 * asking each cell, so this stays correct regardless of what commonmark's own [TableCell]
 * carries. Each cell's [TableCellData.direction] is resolved from that cell's own plain
 * text alone — see [buildTableBlock]'s KDoc for why this, not the table's, is what a
 * table cell's script should follow.
 */
private fun appendTableRows(section: Node, header: Boolean, out: MutableList<TableRowData>) {
    var row = section.firstChild
    while (row != null) {
        if (row is TableRow) {
            val cells = mutableListOf<TableCellData>()
            var cell = row.firstChild
            while (cell != null) {
                if (cell is TableCell) {
                    val runs = buildRuns(cell)
                    cells += TableCellData(runs, resolveMessageDirection(plainTextOf(runs)), header)
                }
                cell = cell.next
            }
            out += TableRowData(cells)
        }
        row = row.next
    }
}

/**
 * The [BlockKind] a top-level node reaching this generic path (neither [BlockQuote] nor a
 * list — see [flattenBlockQuote]/[flattenList], which never call this) renders as.
 * Everything besides [Heading] stays [BlockKind.Paragraph] — the same flattened-plain-text
 * treatment every still-not-special-cased block kind (a table, a fenced code block) already
 * gets from [buildRuns].
 */
private fun blockKindOf(node: Node): BlockKind = when (node) {
    is Heading -> BlockKind.Heading(node.level)
    else -> BlockKind.Paragraph
}

/**
 * A blockquote's children, each appended to [out] as its own [RenderableBlock] at its own
 * [depth] — not one block flattened to the deepest level reached. A quote inside a quote
 * deepens only the nested paragraph; the outer paragraph stays at its own, shallower depth
 * (the user's chosen behaviour: bars track each line's own nesting, the way counting `>`
 * markers in the source would, not the quote's single deepest point). A nested [BlockQuote]
 * child recurses at `depth + 1`; anything else (a [org.commonmark.node.Paragraph], or
 * another not-yet-modeled block) becomes one [BlockKind.BlockQuote] block at the current
 * [depth], built the same way any top-level block is (runs, then direction from its own
 * plain text) — direction still resolves per line, never inherited from the quote as a
 * whole.
 */
private fun flattenBlockQuote(node: BlockQuote, depth: Int, out: MutableList<RenderableBlock>) {
    var child = node.firstChild
    while (child != null) {
        if (child is BlockQuote) {
            flattenBlockQuote(child, depth + 1, out)
        } else {
            val runs = buildRuns(child)
            val plainText = plainTextOf(runs)
            if (plainText.isNotBlank()) {
                out += RenderableBlock(runs, resolveMessageDirection(plainText), BlockKind.BlockQuote(depth))
            }
        }
        child = child.next
    }
}

/**
 * The unordered-list glyph ramp, indexed by nesting level — the classic HTML/CSS disc →
 * circle → square hierarchy, cycling if nesting goes deeper than three levels (a fourth
 * level reuses the disc, not a fourth glyph). Structural, not themed: a bullet's shape is
 * fixed at parse time from [depth] alone, the same way its indent is — see
 * [bulletMarkerForDepth]. Never applies to an ordered item; a number already distinguishes
 * its own nesting level without needing a second visual cue.
 */
private val BULLET_MARKERS = listOf("•", "◦", "▪")

/** The unordered-list glyph for nesting [depth] (1 at the top) — see [BULLET_MARKERS]. */
private fun bulletMarkerForDepth(depth: Int): String = BULLET_MARKERS[(depth - 1) % BULLET_MARKERS.size]

/**
 * A list's items, each appended to [out] as its own [RenderableBlock] — the same
 * per-line flattening discipline as [flattenBlockQuote]: a nested item is never folded into
 * its parent's text, it is its own block one [depth] deeper. That is what makes the mixed
 * list case (Hebrew and English items, each on its own side) free: [RichText]'s render loop
 * already resolves direction and placement **per block**, so once every item is its own
 * block, per-item marker side falls out of the existing per-block machinery — nothing here
 * needs to know it is inside a "mixed" list, because there is no such thing as one list-wide
 * direction to begin with.
 *
 * [ordered] and the list's own start number / delimiter (commonmark's
 * [OrderedList.getMarkerStartNumber] / [OrderedList.getMarkerDelimiter], defaulted when the
 * parser leaves them null) are read from [list] once; each [ListItem] then gets its own
 * marker from the running [number] — a **nested** [OrderedList] restarts its own numbering
 * from its own start rather than continuing the parent's count, the same way commonmark's
 * own source markup would (a nested list is a fresh `1.` unless the source says otherwise).
 * An unordered item's marker instead comes from [bulletMarkerForDepth] — [depth], not a
 * running count, since every bullet at the same depth is the same glyph.
 */
private fun flattenList(list: ListBlock, ordered: Boolean, depth: Int, out: MutableList<RenderableBlock>) {
    var number = if (list is OrderedList) list.markerStartNumber ?: 1 else 1
    val delimiter = if (list is OrderedList) list.markerDelimiter ?: "." else ""
    var item = list.firstChild
    while (item != null) {
        if (item is ListItem) {
            val marker = if (ordered) "$number$delimiter" else bulletMarkerForDepth(depth)
            appendListItem(item, marker, ordered, depth, out)
            number++
        }
        item = item.next
    }
}

/**
 * One [ListItem]'s own children, walked in source order: a plain child (its paragraph text)
 * accumulates into [Run]s; a nested [BulletList]/[OrderedList] child first flushes whatever
 * text came before it (via [flushListItemRuns]), then recurses into [flattenList] at
 * `depth + 1`, so an item with its own text both above *and* below a nested sub-list keeps
 * that text in source order without inventing a block kind to hold it.
 */
private fun appendListItem(
    item: ListItem,
    marker: String,
    ordered: Boolean,
    depth: Int,
    out: MutableList<RenderableBlock>,
) {
    val runs = mutableListOf<Run>()
    var child = item.firstChild
    while (child != null) {
        when (child) {
            is BulletList -> {
                flushListItemRuns(runs, marker, ordered, depth, out)
                flattenList(child, ordered = false, depth = depth + 1, out)
            }
            is OrderedList -> {
                flushListItemRuns(runs, marker, ordered, depth, out)
                flattenList(child, ordered = true, depth = depth + 1, out)
            }
            else -> {
                // A separator between this item's own sibling blocks (a loose item's second
                // paragraph) — mirrors appendChildRuns's own Block separator.
                if (runs.isNotEmpty()) runs += Run("\n")
                appendRun(child, emptySet(), runs)
            }
        }
        child = child.next
    }
    flushListItemRuns(runs, marker, ordered, depth, out)
}

/**
 * Emits [runs] as one [BlockKind.ListItem] block and clears them — pulled out of
 * [appendListItem] because a nested sub-list must flush whatever text came *before* it, not
 * only whatever text follows it. A blank item (nothing but a nested sub-list under its
 * marker) emits nothing for itself, same as any other empty block elsewhere in this file.
 */
private fun flushListItemRuns(
    runs: MutableList<Run>,
    marker: String,
    ordered: Boolean,
    depth: Int,
    out: MutableList<RenderableBlock>,
) {
    if (runs.isEmpty()) return
    val plainText = plainTextOf(runs)
    if (plainText.isNotBlank()) {
        out += RenderableBlock(runs.toList(), resolveMessageDirection(plainText), BlockKind.ListItem(marker, depth, ordered))
    }
    runs.clear()
}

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
        is Link -> appendLink(node, activeStyles, runs)
        else -> appendChildRuns(node, activeStyles, runs)
    }
}

/**
 * A link splits on the allowlist ([isAllowedLinkScheme]) — the renderer's one trust boundary.
 *
 * **Allowed** (`http`/`https`): the display text's runs carry [InlineStyle.Link] and the raw
 * [Run.linkUrl]; [style] draws them in the accent and makes them tappable. **Rejected**
 * (anything else): the target must never become a live tap, but it is shown *transparently*,
 * not dropped — the display text as ordinary body runs, then the raw target in a [Muted]
 * parenthetical (`text (scheme:rest)`), so the user sees a link was there and where it
 * pointed. The treatment is neutral, not a warning, because "rejected" covers both a
 * dangerous scheme (`javascript:`) and a merely-unsupported one (`mailto:`) and must not
 * cry wolf on the second.
 *
 * **Dedup:** an autolink (`<https://x>`, or any link whose visible text already *is* its
 * target) would otherwise print the URL twice — `url (url)`. When the display text equals
 * the destination, the parenthetical is dropped and the target shows once, muted. The test is
 * deliberately *exact* equality, not the scheme-insensitive one `LABEL_AND_URL` uses. It would
 * buy nothing here — a rejected autolink's target is always textually identical to its own
 * display text, so plain equality already collapses it — and it would cost the author's label:
 * `[example.com](javascript://example.com)` would render as the bare target
 * `javascript://example.com`, discarding the `example.com` they chose to show. The two branches
 * answer different questions, so they do not share a test.
 *
 * No manual bidi isolates: inside an RTL paragraph, Compose's native bidi lays the Latin
 * URL run out LTR on its own — a manual isolate character flips the whole block's direction
 * instead (observed on device, not asserted), which is the opposite of what is wanted.
 */
private fun appendLink(node: Link, activeStyles: Set<InlineStyle>, runs: MutableList<Run>) {
    // Built under the inherited activeStyles, not from scratch, so a link nested inside
    // emphasis (**[x](url)**) keeps that emphasis on its display text.
    val textRuns = mutableListOf<Run>()
    appendChildRuns(node, activeStyles, textRuns)
    val displayText = plainTextOf(textRuns)
    val destination = bareHostToHttps(node.destination, displayText)
    if (isAllowedLinkScheme(destination)) {
        for (run in textRuns) {
            runs += run.copy(styles = run.styles + InlineStyle.Link, linkUrl = destination)
        }
        return
    }
    if (displayText == destination) {
        runs += Run(destination, activeStyles + InlineStyle.Muted)
    } else {
        runs += textRuns
        runs += Run(" ($destination)", activeStyles + InlineStyle.Muted)
    }
}

/**
 * A bare `www.` host, autolinked to a cleartext `http://` target, upgraded to `https`.
 *
 * The parser invents that `http://` — the author typed `www.example.com` and no scheme at all,
 * so the scheme is this renderer's choice rather than theirs, and choosing cleartext on
 * someone's behalf is not a default worth keeping. Narrow on purpose: it fires only when the
 * destination is exactly the display text with `http://` prepended, which is the shape the
 * parser produces and nothing else. An explicitly typed `http://example.com` — whose author
 * did choose — and any `[label](http://…)` link are both left alone, and `http` stays on the
 * allowlist so neither stops working.
 *
 * Matching `www.` in lowercase only is exact, not a gap: the parser recognises a bare host in
 * that spelling alone, so an uppercase `WWW.example.com` never becomes a link for this to miss.
 */
private fun bareHostToHttps(destination: String, displayText: String): String =
    if (displayText.startsWith("www.") && destination == "http://$displayText") {
        "https://$displayText"
    } else {
        destination
    }

/** A link the renderer makes live: where it sits in the source, and the target a tap opens. */
internal data class SourceLink(val start: Int, val end: Int, val destination: String)

// The renderer's own parser with source positions switched on. A second link finder would be a
// second answer to "is this a link", and the composer's accent exists to promise what sending
// will produce — so the two must ask the same parser, extensions included.
private val SOURCE_SPAN_PARSER: Parser = Parser.builder()
    .extensions(listOf(StrikethroughExtension.create(), TablesExtension.create(), AutolinkExtension.create()))
    .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
    .build()

/**
 * The links in [text] that [parseMessageBlocks] would make live, in source order, as ranges of
 * [text] itself — what the composer accents before the message is sent.
 *
 * Every rule a link passes in [appendLink] is applied here the same way: the bare-`www.`
 * upgrade, then the scheme allowlist. A link inside code is never a [Link] node, so it is never
 * returned. Over the same input guards the renderer degrades to plain text, so this returns
 * nothing either. A link that spans several source lines (a `[label](url)` whose label wraps)
 * is returned as one range from its first character to its last.
 */
internal fun liveLinks(text: String): List<SourceLink> {
    if (text.length > MAX_INPUT_LENGTH) return emptyList()
    val document: Node = SOURCE_SPAN_PARSER.parse(text)
    if (nodeDepth(document, MAX_NODE_DEPTH) >= MAX_NODE_DEPTH) return emptyList()
    val links = mutableListOf<SourceLink>()
    fun visit(node: Node) {
        if (node is Link) {
            val textRuns = mutableListOf<Run>()
            appendChildRuns(node, emptySet(), textRuns)
            val destination = bareHostToHttps(node.destination, plainTextOf(textRuns))
            val spans = node.sourceSpans
            if (isAllowedLinkScheme(destination) && spans.isNotEmpty()) {
                val first = spans.first()
                val last = spans.last()
                links += SourceLink(first.inputIndex, last.inputIndex + last.length, destination)
            }
            return
        }
        var child = node.firstChild
        while (child != null) {
            visit(child)
            child = child.next
        }
    }
    visit(document)
    return links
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
 * on every theme change and trivial to unit-test with a fake [RenderPalette]. A
 * [BlockKind.Table] block carries its content on [BlockKind.Table.rows] instead of
 * [RenderableBlock.runs] (see [buildTableBlock]'s KDoc), so this call is meaningless for
 * one — [styleTableCell] is the per-cell equivalent [TableCard] calls instead.
 */
internal fun style(block: RenderableBlock, palette: RenderPalette): AnnotatedString = styleRuns(block.runs, palette)

/**
 * [styled] with its opening `/[command]` drawn in [color], semi-bold — the declared command a
 * sent message opened with, drawn as the composer drew it. Applied at style time, over the
 * cached parse, because whether a name is declared is the agent's live list and not the text:
 * the list arriving or changing re-styles without re-parsing. Untouched unless the block's text
 * really opens with that name followed by whitespace or its end.
 */
internal fun accentLeadingCommand(styled: AnnotatedString, command: String, color: Color): AnnotatedString {
    val end = command.length + 1
    val text = styled.text
    if (!text.startsWith("/$command", ignoreCase = true)) return styled
    if (text.length > end && !text[end].isWhitespace()) return styled
    return AnnotatedString.Builder(styled).apply {
        addStyle(SpanStyle(color = color, fontWeight = FontWeight.SemiBold), 0, end)
    }.toAnnotatedString()
}

/**
 * One [TableCellData]'s own runs, styled independently — the same pass [style] runs over
 * a whole block's runs, scoped here to a single cell so each cell styles (and, via
 * [TableCard]'s own direction override, reads) on its own.
 */
internal fun styleTableCell(cell: TableCellData, palette: RenderPalette): AnnotatedString =
    styleRuns(cell.runs, palette)

private fun styleRuns(runs: List<Run>, palette: RenderPalette): AnnotatedString = buildAnnotatedString {
    for (run in runs) {
        val url = run.linkUrl
        if (InlineStyle.Link in run.styles && url != null) {
            // A LinkAnnotation is what makes the run tappable — Text renders it interactive
            // and opens the URL via the platform LocalUriHandler, no click wiring here. The
            // accent, an underline, and any inherited emphasis ride its TextLinkStyles,
            // applied now from the live palette, never baked into the cached run. The
            // underline carries link-ness on its own, so a link is legible as a link without
            // relying on colour alone; it composes with (never replaces) an inherited
            // strikethrough on the rare struck-through link.
            val base = spanStyleFor(run.styles, palette)
            val linkStyle = base.copy(
                color = palette.linkColor,
                textDecoration = base.textDecoration?.plus(TextDecoration.Underline) ?: TextDecoration.Underline,
            )
            withLink(LinkAnnotation.Url(url, TextLinkStyles(style = linkStyle))) { append(run.text) }
        } else {
            val start = length
            append(run.text)
            val end = length
            if (run.styles.isNotEmpty()) {
                addStyle(spanStyleFor(run.styles, palette), start, end)
            }
        }
    }
}

/**
 * One [SpanStyle] combining every flag in [styles] — Compose merges the fields of a
 * single [SpanStyle] for free, so a run carrying more than one [InlineStyle] (bold
 * inside italic) needs no special-casing beyond setting every field its styles ask for.
 * [InlineStyle.Code] gets a flat [SpanStyle.background] — no corner radius, no padding,
 * just [palette]'s chip colour behind the monospace run. [InlineStyle.Muted] dims the run
 * to the secondary-text colour (a rejected link's inert target). [InlineStyle.Link] carries
 * no colour here — its accent rides the [TextLinkStyles] in [style], so this stays whatever
 * emphasis the link text also had.
 */
private fun spanStyleFor(styles: Set<InlineStyle>, palette: RenderPalette): SpanStyle = SpanStyle(
    fontWeight = if (InlineStyle.Bold in styles) FontWeight.Bold else null,
    fontStyle = if (InlineStyle.Italic in styles) FontStyle.Italic else null,
    textDecoration = if (InlineStyle.Strikethrough in styles) TextDecoration.LineThrough else null,
    fontFamily = if (InlineStyle.Code in styles) FontFamily.Monospace else null,
    background = if (InlineStyle.Code in styles) palette.chipBackground else Color.Unspecified,
    color = if (InlineStyle.Muted in styles) palette.mutedColor else Color.Unspecified,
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
