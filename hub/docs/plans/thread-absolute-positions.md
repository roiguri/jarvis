# The thread on absolute positions — plan

Bin `M20`, absorbing `P17.6`. Reasoning lands in ARCH §9 in `M20.0`; this file is the slice list
only, and is deleted at the bin's close. `quote-reply` (`M19`) waits on this bin: its parked
`M19.2` (stash on that branch) becomes a one-line caller of the landing built here.

**Why:** with Paging placeholders off the thread renders a floating window with relative indices.
A landing re-anchors by rebuilding that window, so the same row index means a different message
before and after the swap — proven on glass (target at row 134 of 184 in the old window, row 18 of
313 in the new; the list kept 134 and landed ~116 rows too old). The same relative window is
`P17.6`'s fling loop. Placeholders on gives every message a stable absolute position.

## Slices

### M20.0 — The reversal into ARCH §9 and chat.md · *independent*
- **Goal:** doc before code. ARCH §9 `P17.6` rewritten: placeholders-off reversed, why (the
  glass-proven landing bug, the fling loop, the rejected bound-based patch). `chat.md`'s
  newest-first / deep-fling / `buildThreadRows` bridge, re-anchor / anchored refresh key /
  anchor release, divider-suppression and scroll-hint sections rewritten to the target design.
  Checklist carries the bin.
- **Files:** `docs/JARVIS_APP_ARCHITECTURE.md`, `docs/design/chat.md`, `docs/JARVIS_APP_CHECKLIST.md`.
- **Done when:** no stale reference to the anchor, `peek` rendering or `pagingIndexByRow`.

### M20.1 — One absolute pager, headers on messages, a landing that is one scroll · *after M20.0*
- **Goal:** fixes the landing and the fling loop together.
  - Pager: `enablePlaceholders = true`, a `jumpThreshold`, Room's own source; the anchor,
    `isAnchored`, `releaseAnchor`, the re-pager and `LANDING_CONTEXT_ROWS` deleted, with every
    caller; `DeepAnchoredPagingSource` and its test deleted.
  - The list is `items(count, key)` straight over Paging — list position = message position; the
    row-to-paging map and the manual scroll hint go.
  - Day and unread dividers become headers carried by a message (a pure `decorate` over the older
    neighbour); a header waits while that neighbour is a placeholder.
  - A placeholder row; visibility scan, sticky pill, selection run edges, follow-bottom and the
    thinking row made placeholder-aware.
  - Landing: walk if uncached → absolute position from Room → `scrollToItem` → confirm the target
    is there, one bounded re-query if a live arrival moved it.
- **Files:** `ui/chat/ChatViewModel.kt`, `ChatScreen.kt`, `ThreadRows.kt`, `FocusRequest.kt`,
  `DeepAnchoredPagingSource.kt` (deleted), tests (`ThreadRowsTest`, `ResolveVisibleMessagesTest`,
  `ChatViewModelFocusTest`, `DeepAnchoredPagingSourceTest` deleted).
- **Done when:** tests — `decorate` (placeholder/loaded neighbour, day change, oldest in cache,
  bad date), run edges at headers and placeholders, landing index incl. an arrival mid-landing and
  the bounded retry, focus (cached, out of reach, failed walk, second tap cancels). Glass — search
  and pin land on a target inside the shown window (the row-134 repro), cached outside it, and
  uncached; repeat taps; a deep fast fling no longer flickers.

### M20.2 — Read state on absolute coordinates · *after M20.1*
- **Goal:** the unread divider is pinned to a message id frozen at visit start, its position
  from Room; `decideLanding` takes the absolute divider index and a cache-wide read anchor.
- **Files:** `ui/chat/ReadSession.kt`, `data/cache/MessageDao.kt`, `MessageCache.kt`,
  `ChatViewModel.kt`, `ChatScreen.kt` (open landing, FAB two-stage tap and re-arm,
  advance-on-read), tests (`ReadSessionTest`, `VisitTest`).
- **Done when:** glass — opening with unread lands on the divider, also when it is beyond the
  first page; the FAB's two-stage tap; rotation keeps the divider; advance-on-read never marks a
  placeholder read.

### M20.3 — Edges, and `P17.6` closed · *after M20.2*
- **Goal:** selection resolved from Room by `localId` (survives a jump); `maxSize`; final
  placeholder visuals; checklist closes `P17.6`.
- **Files:** `data/cache/MessageDao.kt`, `ui/chat/PinDuration.kt` (`resolveSelected`),
  `ChatScreen.kt`, `ChatViewModel.kt`, checklist.
- **Done when:** the full glass sweep — live arrivals while scrolled up and mid-landing, header
  pop-in never moves what is being read, the FAB from deep jumps rather than crawls, follow-bottom
  on send and on a reply, rotation restores exactly, sticky pill over a placeholder, selection
  runs across a header and across a jump, splash and empty state on a fresh cache.

**Staging before merge:** not needed for correctness (client-only, no contract) — a release
build on glass against prod data is the deeper check, decided at merge.

## Settled with the owner

1. **An empty slot is a quiet skeleton** — a faint bubble-shaped block in the chip colour, no fake
   text lines. Rarely seen: a page loads from the local cache in milliseconds.
2. **`androidx.paging:paging-testing`, test-only**, to pin the far jump and the exact-position
   reload (`M20.1`).
3. **`maxSize` ≈ 500 rows** (10 pages, above Paging's 250 floor here). Memory holds the
   neighbourhood being read; the disk keeps everything.
4. **The sticky pill hides** while the topmost visible slot is still empty — no date is known for it.
5. **A landed message sits near the middle** of the screen, with context before and after it.
6. **The unread divider shows whenever there is a real boundary**, however far back (`M20.2`);
   with no read anchor (the `M17.8` case) there is still none.

**Next after this bin:** `quote-reply` resumes (`M19.2`, `M19.3`), then the background download of
the whole history — filed on the checklist in `M20.0`.
