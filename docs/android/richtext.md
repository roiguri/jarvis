# Markdown renderer — invariants

The one component every block's prose routes through (architecture §5): a hand-written
Compose walk over a commonmark AST, from AST to pixels. `RichText.kt` and its siblings
(`MessageDirection.kt`, `LinkAllowlist.kt`, `PlainText.kt`). What follows is what must stay
true, and what breaks if it changes — not a walkthrough.

## Parse once, style at render — never bake a theme value into the cache

The cache holds a **theme-independent** block model: each `RenderableBlock` is a list of
`(text, {Bold|Italic|Strike|Code})` runs plus its resolved direction. A pure
`style(block, palette)` turns those runs into an `AnnotatedString` against a live
`RenderPalette` at render time. The two steps have different lifetimes on purpose — the
parse is expensive and text-only (same text always parses the same), styling is cheap and
theme-dependent.

**Any theme-scoped value a block needs — a colour, a token that lives in a
`CompositionLocal` — is a `RenderPalette` field read at render, never stored on the cached
block.** A baked colour goes stale the moment M9 flips the theme, and re-parsing to recolour
throws away the expensive step. `RenderPalette` grows one field per later coloured span; that
is by design, not scope creep.

## Direction resolves per block, never per message

First-strong-character direction (`Character.getDirectionality`, walking **code points, not
UTF-16 units**, so a surrogate-pair emoji never derails the paragraph it opens) is resolved
**independently** for every paragraph, every list item, every table cell, every blockquote
line — from that block's own clean text. Never once for the whole message.

The failure this prevents is real: a whole bubble latching to one direction forever (the
`claude-code-rtl-extension` webview bug is the negative test case). An English paragraph
followed by a Hebrew one must each take their own side; a mixed list sides each item to its
own script.

**Placement — which side of the column a block sits on — is computed against the column's
own ambient direction (the app chrome, permanently LTR), outside each block's own
`CompositionLocalProvider`.** Compute it *after* switching to the block's direction and "end"
means that block's own end (physical left for an RTL block), flipping the very side the code
exists to fix. Role position ≠ text direction: the provider wraps each block's own subtree
only, never `MessageRow`'s `Column` (its alignment sets the pill side) nor the timestamp/tick
footer.

## Code is always LTR — and no manual bidi isolates, ever

A fenced or inline code run reads left-to-right regardless of content. Direction is hard-set
at parse **and** defensively overridden at render (`TextStyle.textDirection = Ltr`), because
Compose's own first-strong heuristic re-derives RTL from a Hebrew string literal or Arabic
comment despite the ambient LTR.

**Native Compose bidi already lays a Latin run (inline code, a bare URL) out LTR inside RTL
text — do not add manual isolate characters (LRI/PDI U+2066/U+2069).** They were tried and
flip the *whole* block's direction. That RTL-extension lesson was for a CSS webview, not a
native text engine, and it does not port.

## Model A: parse at render, cache the parse — the layout cost is the real cost

The expensive part is **text layout (~15 ms/frame), not the parse (sub-ms)** — and layout is
client-side and format-independent, so neither a contract change nor parse-at-ingest removes
it. So the wire stays plain markdown in `text` (no entities, no render-model IR), and the
parse is cached, not the layout.

The cache key is **`CachedMessage.localId + text`**, never `serverId` (null before a send is
acked — keying on it collides every unsent message onto one entry). `text` in the key forces
a re-parse when `message_updated` edits text in place. The M3.1.5 fast-fling loop rebuilds the
same rows automatically and repeatedly, so this shared cache is what keeps markdown parsing
off the main thread on those thrashing frames — `remember` alone would not (a row leaving and
re-entering composition re-parses).

## One pathological message degrades alone, and wholly

`MAX_NODE_DEPTH` (64) is checked **once over the whole parsed document**. Tripping it degrades
the entire message to one literal text block — not just the subtree that crossed the limit.
An LLM can emit a huge table or a deep nested list; this bounds the re-parse cost of exactly
that message without a per-node guard on every walk. The fixture ships a separate
guard-crossing trigger precisely because a guard-crossing list embedded in the torture message
would blank every other section.

## The link scheme allowlist is the milestone's one trust boundary

Only `http`, `https` and `mailto` targets are live taps, drawn in the accent **and underlined**
so link-ness never rests on colour alone. A rejected scheme is **never a live tap** and renders
transparently: the link text as ordinary body text, then the raw target in a muted
parenthetical — `text (scheme:rest)`. Neutral, no warning icon, because "rejected" serves two
cases identically — dangerous (`javascript:`, `file:`, `data:`) and merely unsupported
(`tel:`, `jarvisapp:`); a ⚠ on a `tel:` cries wolf. Growing the allowlist (e.g. `jarvisapp://`
when deep links land) is the one place to change this. The accent and muted colours are
`RenderPalette` tokens read at render, like every other colour.

**There are two dedups, and they must not be the same test.** A link whose visible text already
*is* its target would otherwise print twice — `url (url)`. Autolinks complicate this because the
parser *invents* schemes it did not read: a bare `me@example.com` arrives as
`mailto:me@example.com`, a bare `www.x.com` as an `http://` target the author never typed.

`LABEL_AND_URL` (the Copy/Share reducer in `PlainText.kt`) therefore ignores the scheme when
deduping — pasting `me@example.com (mailto:me@example.com)` echoes a prefix the user never
wrote. It is safe there precisely because **only allowed links reach it**: a rejected link
carries no `Run.linkUrl`, its target having been resolved into a visible parenthetical at parse
time.

`appendLink`'s rejection branch keeps **exact** equality. It gains nothing from the looser test —
a rejected autolink's destination is always textually identical to its display text, so plain
equality already collapses every case that reaches it — and it would lose something: the branch
prints the *destination* when it dedups, so `[example.com](javascript://example.com)` would
render as the bare target `javascript://example.com`, discarding the label the author chose to
show. Two branches, two questions, two tests.

**`mailto` is allowed but not guaranteed.** Unlike a browser, a mail handler can be absent, and
the platform open path throws when nothing receives a target. A `UriHandler` wrapper provided
at the theme root swallows exactly that, so no link tap anywhere in the app can crash it; the
cost is a tap that silently does nothing on such a device, which architecture §5 records as a
knowingly-taken debt rather than an oversight.

## Wide content scrolls inside its own block

A table or code block routinely exceeds the message column. Each wraps in its own
`horizontalScroll` so the block scrolls sideways while the vertical chat list never scrolls
horizontally and the row is never forced narrow. **The scrolling child must not `fillMaxWidth`**
(it needs its own intrinsic/unbounded width, or there is nothing to scroll) while the viewport
around it *is* bounded (`fillMaxWidth` on the card) so there is something to clip against. A
scroll-progress indicator is drawn only when `maxValue > 0` — a block that fits shows none,
because a scroller that cannot move would lie about there being more to see.

## Table columns share a width; cells keep their own direction

A GFM table measures every cell's natural width in a first pass, takes each column's max, and
re-lays every row at that shared width (a two-pass `SubcomposeLayout`) — so columns line up
down the grid. This is orthogonal to direction: each cell still resolves its **own** first-strong
direction, and the table's own block placement is driven by the whole-table first-strong,
unaffected by any single cell. Ragged rows are tolerated (a short row never shrinks a column).

## The copy affordance copies source, and stays out of the text flow

The code-fence copy control puts the fence's **raw literal** (`codeBlockSource`) on the
clipboard — never `style()`'s themed render, which would hand back rendering instead of the
markdown the agent sent. It sits **outside** the code's text flow (a future `SelectionContainer`
must never sweep up the icon) and **outside** the horizontal scroll (it stays pinned, not
scrolling away with wide code). Its required 48 dp touch target overflows below the visible
header rather than inflating the header's height.

## The plain-text strip is the notification body's only source

`markdownToPlainText` walks the AST to readable plain text — architecture §5's "derived here,
and only here." It reuses `parseMessageBlocks`'s parser directly, **never a second `Parser`
configuration**, so an extension added to the render path (or here) cannot silently diverge
between what renders and what a notification says. M-push (Stage 6) is its caller; it ships
before that caller deliberately, so the strip lives with the renderer that owns the AST rather
than M-push reaching into these internals later.

## The parser is the only off-the-shelf piece

`commonmark-java` (the project's first dependency) is the parser and nothing more — we own
everything from AST to pixels. It tolerates incomplete input (an unclosed fence, a half-written
table) for free, which is what lets streaming arrive later without a renderer rewrite. GFM
tables, strikethrough and autolinks are extensions on the same parser; task lists and thematic
breaks are **not** registered (post-MVP — see the checklist), so a `---` renders nothing today.

The autolink extension carries the parser's one third-party transitive (`org.nibor.autolink`) —
every other artifact here is `org.commonmark` on a single pinned version. It has no options: it
detects URLs, `www.` hosts and emails together or not at all, which is why admitting bare URLs
forced a decision about the other two rather than allowing them to be deferred.
