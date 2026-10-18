# Long-press selection menu — invariants

The long-press message actions (Copy · Share · Save · Pin/Unpin, and later Star · Delete). What
must stay true, and what breaks if it changes — not a walkthrough of the code.

## Actions are set-based units, never per-message code

Every action `perform`s on the **selection set** through one text join (`joinForExport`); a single
selected message is the size-1 case. Copy, Share and Save ship; Star and Delete add as more units
on the same set. There is no `copyOne`/`copyMany` fork — a per-message
action would be the unnatural shape here, because the selection *is* a set. This is also what makes
the growth cheap: a new action is one unit plus one bar affordance, not a surface rebuild.

## Selection is a set of `localId`, and empty means inactive

`MessageSelection` holds selected `localId`s (`enter`/`toggle`/`clear`); when the set empties, it goes
inactive. Keyed on `localId` — the Room PK, stable across Paging reloads — **not** a list index, which
a backfill would invalidate under the reader.

**The set resolves from the cache by `localId`, never from the pager's window**
(`ChatViewModel.messagesByLocalIds`). A far jump evicts the selected rows from memory and a
long-press on the pinned bar selects a message outside the window; Room still holds both, so the
selection survives any scroll and every action reads the resolved list — `messages.filter { it in
selection }` over the pager's snapshot is the regression to watch for: it would make Copy, Share
and Unpin act on nothing after a jump. **A selection ends only when its messages no longer exist**
(`selectionResolvedToNothing`, judged once the read for the current ids has answered) — a history
rebuild, never a scroll. Export order is unaffected: every export sorts by thread order (below).

**Pin and Unpin are the one exception to "set-based"**: they exist only for a selection of exactly
one synced message, and they **swap** in one slot — Pin when it has no live pin, Unpin when it does —
so they are absent, not dimmed, rather than offering an action that cannot apply.

## The tint is a run, and each gap is painted exactly once

Adjacent selected messages read as **one continuous band**. The load-bearing rule: each inter-message
gap is filled by **exactly one side** — the upper row extends its band down across the gap, the lower
row zeroes its top bleed — so a run is one fill per gap, never two overlapping translucent rects.
Two `accent @15%` fills overlapping compound to a **darker seam** at the join; that seam was the
original glitch, and painting the gap once is what avoids it. A non-selected row *or a divider* (day
or unread) breaks the run; an isolated selection keeps the normal 2dp gap to its neighbours.

## Export order is thread order, never `createdAt`

`joinForExport` sorts by the cache's canonical order — `serverId` ascending, tiebroken by `localId`,
unsent (null `serverId`) last — the same order `MessageDao` lays the thread out. **Not `createdAt`**:
it is coarse (whole-minute granularity), so messages in one minute tie, and a stable sort then falls
back to *selection* order — which is what shipped and read as a bug on glass. The export must follow
the conversation, independent of tap order.

## Copy and Share emit sanitized plain text, not markdown source

Both run every message through M2.5's plain-text pipeline (`markdownToPlainText` / `plainTextOfBlocks`)
before joining — **plain-only**, no raw-markdown escape hatch. Raw markdown would paste its own
syntax (`#`, `**`, backticks) into a plain field; sanitizing is the honest choice for the common paste
target. Links render `label (url)` (the URL survives); code content stays **verbatim** (only the
fences/backticks drop); headings/emphasis/quotes flatten to their text. Reusing the existing pipeline
(the notification body already used it) keeps the export consistent with what is rendered, and avoids
a second, drifting markdown stripper.

**The M4 guard (§7b):** this pipeline is text-only. When media arrives, a message whose payload is an
attachment (empty/caption `text`) must **not** be silently Copied/Shared as empty — the actions become
kind-aware (real stream + MIME via `ACTION_SEND`/`_MULTIPLE`, image to clipboard), or don't offer
text-copy on a media-only message. Never the degraded-but-silent version.

## The top bar and the selection bar are one `ChatBar`, pinned to one height

Both bars render through `ChatBar`, which owns the height, window insets, horizontal padding, and the
bottom-hairline decoration slot. Sharing the component is **not enough** — the height must be a pinned
floor (`CHAT_BAR_CONTENT_HEIGHT`), or a bar's height is content-driven and the shorter-content bar
(icons, 48dp) sits shorter than the taller one (the 76dp→60dp mark). With the floor, both resolve to
the same height by construction, and one change to it moves both — which is how the bars were tightened
together. Icon touch targets stay ≥48dp via `minimumInteractiveComponentSize()` even when the visual
bar is shorter.

## The gesture keeps the bubble's own taps

Long-press enters selection; while active, a **tap toggles** a message; while inactive, tap is
untouched, so a message's links (and, later, M5 block buttons) still receive it. This is the whole
reason the actions live in the **top bar** and only a tint sits behind the bubble — a menu on the
bubble, or a tap that opened one, would contend with the message's own interactive content.

## The mark is a shared constant across chat and menu

`MARK_CANVAS` sizes the mark on both the chat top bar and the menu-panel header, so the mark does not
jump when one screen becomes the other. Changing it (the tighten from 76dp to 60dp) moves both
deliberately — it is a shared identity metric, not a per-screen number.
