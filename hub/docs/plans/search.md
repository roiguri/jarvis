# M6 — search by word

Scaffolding for this bin only; deleted at its close — the commits are the record. Reasoning lives
in ARCH §9 (Stage 8) and `docs/design/chat.md`. `P8.1` (starred), `P8.2` (pin) and `B4` are not in
this bin.

**`D31` (step to a date) is the next bin, not this one** — `docs/plans/step-to-a-date.md`. They
were planned as one branch and split because they share a landing and nothing else. ARCH §9 warns
that building them apart builds the landing twice; the answer is that the bins are **sequential**,
so `D31` opens with this bin's walk already on `main` and is forbidden a second landing path.

**One contract bump lands here, and it is lockstep.** `contract.py` hashes models *plus every
mounted endpoint*, so `/v1/search` moves the hash; `ContractGuard` bakes it into the APK and blocks
sending on mismatch. A bump is therefore a hub deploy **and** a release APK, not a warning.
*(The shared-promote scheme with `D31` was dropped when `D31` left the focus set — this bin
promotes alone.)*

## What this bin changes, in full

**Database — additive only; no existing table or column is touched.** One migration, `0002`: a new
`messages_fts` (ordinary FTS5, one derived `body` column), three triggers on `messages`
(INSERT · `UPDATE OF text, blocks` · DELETE), and a backfill of everything written before the
triggers existed. `schema.sql` stays frozen at version 0.

**API — one new endpoint; nothing existing changes shape.** `GET /v1/search?q=&limit=&offset=`.
Client-only: no `/bot/v1/*` surface moves, so the agent is untouched.

## How this plan is built, and why it says so

An earlier attempt at this bin was deleted. It worked and its tests passed; what was wrong with it
was the *shape*, and these four rules are what that cost bought:

1. **One slice, one commit, one verify.** No slice lands without `jarvis-verify` in slice mode
   against its own *Done when*. Last time four slices shipped with no independent review.
2. **A slice's commit contains that slice.** Last time paging had no commit of its own (folded
   into the overlay's) and a cross-cutting component rename rode inside a search slice.
3. **A slice's doc debt lands inside the slice.** Last time the walk-back promised `chat.md` an
   invariant and shipped without it.
4. **No field without a reader** (CLAUDE.md). Last time the walk exposed an in-flight flag nothing
   read, guarded by a test that never observed it true. If a state is wanted, it arrives with the
   thing that reads it — see `S7`.

**Two splits here are horizontal, deliberately, and they are the only two.** `S1`|`S2` and
`S4`|`S5` each cut along a layer rather than a feature. `S1` is isolated because `0002` is the one
step no checkout undoes — **forward-only on prod** (§7c has no down-migration; a mistake is fixed by
`0003`, never by reverting), even though staging's data is disposable — and it deserves a verdict
that is not entangled with a route. `S4` is isolated because debounce-and-cancel is a race that unit tests
catch and glass does not. Every other slice is vertical. If either exception looks unearned, collapse
it — `S1`+`S2` and `S4`+`S5` each merge back into one slice without disturbing the rest.

## Slices

### S1 — `M6.1` The index · independent · **horizontal, see above**

**Goal.** An FTS5 index over message text and block summaries that the migration creates,
backfills and keeps true by trigger, read by `db.search_messages()`.

**Files.** `backend/jarvis_app_backend/migrations/0002_*.sql` · `messages/db.py` ·
`backend/tests/test_search_index.py`

**The derived body is simpler than it looks: `blocks` is a JSON column on `messages`, and a
message carries at most one block** (`OutboundReply` validates `len(blocks) <= 1`). So the body is
`text` concatenated with `json_extract(blocks, '$[0].summary')` — a scalar expression a trigger can
write inline, with no `json_each` aggregation and no join. §5 makes `summary` required on every
kind, which is what keeps kinds that do not exist yet covered by that one expression.

**Done when.** An **ordinary** FTS5 table — not external-content (there is no such column to
mirror; the body is derived) and not contentless (a re-summarised block needs `UPDATE`).
Backfilled by an explicit `INSERT INTO messages_fts(rowid, body) SELECT …`, **never**
`VALUES('rebuild')`, which cannot backfill this shape (ARCH §9). Triggers cover INSERT, UPDATE and
**DELETE**, with the UPDATE **scoped to the columns the derived body reads** — `UPDATE OF text,
blocks` — so a `delivered_at` stamp does not rewrite an index row. `db.search_messages()` returns
newest-first with an honest `has_more`, and takes `limit`/`offset`. A word in a sent message finds it; a word in a block's
`summary` finds its message; a row whose `text` or whose block's `summary` changes is findable by its
new words and **not** its old; a deleted message leaves no index row.

**No shipped write path edits a searchable word, and the test says so rather than pretending
otherwise.** `update_message_blocks` moves `state`, `stamp_block_values` adds `values`, and
`stamp_delivered` touches `delivered_at` — none of them rewrites `text` or a `summary`. So the
re-index is proved against the column write itself, and the block path is covered separately by
asserting a resolved block stays findable. Punctuation and FTS
operators in the term return results or nothing — **never** an exception. A test stands up a
**pre-`0002` database with rows in it**, runs the migration, and finds those rows.

**The migration file obeys the runner's two rules** (`migrations/README.md`): `schema.sql` is the
frozen version-0 baseline and is **never** edited to carry this table — a fresh database gets it by
replaying the baseline and then `0002`. Every statement is `;`-terminated; `_statements()` uses
`sqlite3.complete_statement`, so a trigger's `BEGIN … END` body is not severed at its inner `;`.

**The backfill is boot-blocking, and that is the number staging owes.** `_apply` runs the whole
file inside one `BEGIN IMMEDIATE`, at startup, before the hub serves — so on prod the restart waits
out the backfill. `V3` reports how long it took against real-shaped history.

### S2 — `M6.2` The endpoint · after S1

**Goal.** `GET /v1/search?q=&limit=&offset=` over `db.search_messages()`.

**Files.** `messages/models.py` · `routes/search.py` · `app.py` · `docs/CONTRACT.md`
(regenerated by `scripts/export_contract.py`, never hand-edited) · `docs/contract_version.txt` ·
`backend/tests/test_search.py`

**Done when.** The handler is `def`, not `async def`, so the query runs off the event loop (§4).
Empty `q` is 422. `limit`/`offset` page with an honest `has_more`. Punctuation and FTS operators
return 200, never a 500. **The contract hash moves in this commit** and the drift test is green;
`docs/contract_version.txt` is regenerated, not edited.

### S3 — `M6.3` The wait and the notice become shared · independent · **pure move**

**Goal.** `AppSpinner`/`AppNotice` move from `ui/apps/` to `ui/components/` as
`WaitingGlyph`/`ScreenNotice`. Nothing else. A prerequisite move, taken standalone so that it and
`S5` each stay reviewable by inspection.

**Files.** `ui/apps/AppNotice.kt` → `ui/components/WaitingGlyph.kt` · six callers
(`memory/MemoryScreen.kt`, `memory/MemoryReaderScreen.kt`, `travel/TravelScreen.kt`,
`fitness/FitnessScreen.kt`, `fitness/FitnessLifts.kt`, `fitness/FitnessSessionSheet.kt`)

**Done when.** Identical rendering — this slice changes no pixel and no behaviour. Every caller
updated, no stale references anywhere, imports left in sorted order. No test's *assertions* change;
only names and imports. `assembleDebug` and the full unit suite green.

### S4 — `M6.4` The query path · after S2 · **horizontal, see above**

**Goal.** `SearchApi` and `SearchViewModel`. Nothing user-visible.

**Files.** `data/chat/SearchApi.kt` · `ui/search/SearchViewModel.kt` · unit tests

**Done when.** Typing debounces into **one** request; changing the term **cancels** the one in
flight, and a cancelled response can never overwrite a newer term's results. The five states the
screen will draw are all reachable and distinguishable in the ViewModel — idle, in flight, results,
no-match (carrying the term), and **unreachable, which is a distinct state and not an empty result
set**. Rotation-survivable: query and results live where a config change does not drop them. Tests
observe every state; none is a field nothing reads (rule 4).

### S5 — `M6.5` The search screen · after S3, S4

**Goal.** A search affordance in the chat top bar opens a full-screen search destination that draws
every state `S4` can reach.

**Files.** `ui/navigation/Destinations.kt` · `ui/navigation/JarvisNavHost.kt` ·
`ui/chat/ChatComponents.kt` (the top bar) · `ui/search/SearchScreen.kt` · tests

**Done when.** A **destination**, not a layer over the chat — that screen derives scroll anchoring,
the dividers, the read cursor and the jump-FAB from its own list indices (`chat.md`), none of which
has an opinion about a result list. **It reuses `ui/components/SearchField.kt`** (already shared,
already carrying the clear affordance) rather than drawing a field. **The `ChatTopBar` comment
saying "No search icon. Search is a later phase" is deleted in this commit** — a comment that
outlives its claim is worse than none.

**Where the icon goes is this slice's judgement to make and show on glass, not to assume.** The bar
is no longer the mock's: `main` mirrored it for the drawer, so the menu leads and the wordmark and
mark are trailing, and the mock's trailing-side search icon has nowhere to land as drawn.

**The results state is drawn** — `Jarvis Chat - Step to a Date.dc.html` carries it, alongside the
sheet `D31` builds. A row is an avatar disc, the message text with **the matched term highlighted**,
and a relative date (*"Yesterday"*, *"Aug 5"*). **The highlight is client-side** — the term is known
locally, so the hub returns no offsets and the contract is untouched. The surface is entered by a
back arrow and leaves the thread behind, which is the mock agreeing that this is a destination.

**Five states, and the mock draws three:** idle · in flight · results · no-match naming the term ·
**unreachable — which must never render as "no matches"** (§7b: that is the app making a claim
about history it never reached). A result row is **not tappable yet** — `S7` is what makes it mean
something, and a row that answers a touch by doing nothing is the promise §7b refuses. Rotation
keeps the query and its results. The icon is at the 48 dp floor, and if it lands on a shape smaller
than that, the press feedback moves back onto the shape by hand (CLAUDE.md — that is two rules, checked
as a pair). Theme tokens, `sp` type, landscape intact.

### S6 — `M6.6` More results than one page · after S5

**Goal.** Scrolling to the foot of the results fetches the next page.

**Files.** `ui/search/SearchViewModel.kt` · `ui/search/SearchScreen.kt` · tests

**Done when.** A query matching more than one page loads the next on scroll, appends without
duplicating, and stops at the end. A failed page does not discard what is already shown and offers
a retry.

**The count header does not claim a total the hub has not given.** The mock draws a bare
*"4 results"*, which is a lie the moment there is a fifth — `has_more` means *at least*. So the
header reads **"Results"** while more pages remain and **"N results"** once the last one has landed.
Returning a real `total` from `/v1/search` was the alternative and is declined: it is a second
`COUNT` over FTS on every request on the single worker (§4's chronic case) to fill a header.
**Its own commit** — last time this was folded into the overlay's and became unreviewable.

### S7 — `M6.7` A hit lands you in the thread · after S5

**Goal.** Tapping a result opens the thread at that message, with context loaded around it.

**Walk back, do not window — and the reason is contiguity.** The cache is one unbroken
newest-first range (`chat.md`, *The cache is newest-first*), which is what lets the back cursor
alone answer *"is it cached"*. A window fetched around the target would leave the tail, a gap and
an island, and the APPEND cursor, the day dividers, the unread divider and the read cursor all
assume adjacency. So: repeat the existing `before_id` backfill (`MessageCache.kt`) until the target
is cached. One round trip per page is the price.

**Files.** `ui/chat/ChatScreen.kt` · `ui/chat/ChatViewModel.kt` · `data/cache/MessageCache.kt` ·
`ui/navigation/JarvisNavHost.kt` · **`docs/design/chat.md`** · tests

**Caching the target is not landing on it.** Placeholders are off, so Paging's snapshot is a
floating window rebuilt around the reader's position; merging the row into Room does not put it
in that window and never will on its own. The walk must therefore be followed by a **re-anchor**
of the pager at the target's absolute offset, counted in the *same order* `pagingSource` reads.
*(This slice shipped once without it: the walk made all forty trips correctly and the thread did
not move, with every test green — the screen is the part no test here covers.)*

**Done when.** Tapping a hit far above the cached tail lands on it, marked on arrival. **The walk
has one stop condition — the back cursor must move**: a page that merged nothing older than where
it started cannot get closer, whether it came back empty or held only rows already cached. The read
cursor, the unread divider and the jump-FAB are unaffected by the trip. You can scroll out of the
landing in both directions. A target the hub cannot reach says so. **`chat.md` gains the invariant
in this commit** — contiguity, the single stop condition, and who clears a focus request — not in a
follow-up.

**Known hazard to test against, not to discover on glass:** `chat.md` records a deep-fast-fling
APPEND↔REFRESH loop, and this walk drives many backfills in a row programmatically — each one a Room
write that invalidates the paging source. Whether the walk provokes that loop is a question this
slice must answer, not inherit.

**Not in this slice:** any in-flight indicator for the walk. Whether one is needed is a glass
question (`V1`, which runs **immediately after this slice**), and a flag nothing reads is what
CLAUDE.md forbids. If glass says yes, it lands as its own slice with its reader.

## Order

`S1` and `S3` are independent of everything and of each other. `S2` needs `S1`; `S4` needs `S2`;
`S5` needs `S3` and `S4`; `S6` and `S7` need `S5`.

## Verification

**Per slice, before the next one depends on it:** `jarvis-verify` in **slice mode**, given that
commit's diff and this slice's *Done when* — never the builder's reasoning. A slice does not count
as landed until it has a verdict.

**V1 — complete, 2026-08-29, all rows green.** Five findings came out of it, each fixed and
committed during the pass: a landing that never scrolled (size-keyed effect), a landing in the
wrong coordinate space (message indices vs. thread rows), an arriving message un-landing an
anchored reader (window-relative refresh key), a half-declared transition pair (and then the
right motion: a slide over a thread that declares None), and a body that ran under the landscape
cutout. The walk verdict: a jump — no in-flight indicator, re-asked once on staging.

**V1 — the manual list.** Each line is something no test in this branch can prove — rendering,
feel, or a race only a hand can produce. Judged on the seeded 2004-message thread (`carries`
lives in message 1; `morning` has 501 hits).

*The way in*
- [x] Search icon sits beside the menu, ripple stays on the icon (not a 48 dp rectangle)
- [x] Opens as a pushed screen; back returns to the thread **where you left it**
- [x] Landscape: bar, field and results all survive

*The five states*
- [x] Before typing: empty surface — no furniture, no claim
- [x] Typing `lisb`-style prefixes finds the full word mid-typing; matched run is tinted
- [x] Typing feels debounced — no request-per-keystroke jank
- [x] `zzzz`: "No matches" **names the term**
- [x] Airplane mode → search: **"Couldn't search" + retry — never "no matches"**; retry
      recovers after the network returns
- [x] Rotate with results up: query and results survive

*Paging (`morning`, 501 hits)*
- [x] Scroll to the foot: next page appends, no duplicate rows, stops at the end
- [x] Header says "Results" until the last page, then "N results"
- [x] Airplane mode mid-scroll: shown results stay, "try again" appears, works after

*The landing (`carries` → tap)*
- [x] Lands **on** the message, tinted, with context both sides
- [x] First press anywhere clears the tint — and the press still does its own job
- [x] You can scroll both directions from the landing
- [x] **Jump-FAB returns to today** (the anchor release)
- [x] Inject an agent message while landed far back (`curl` in `jarvis-dev-loop` §3): the
      thread must **not** yank you to the top of your window; FAB badge bumps instead
- [x] Unread state and read cursor look untouched after the round trip
- [x] **The verdict this pass exists for: the walk reads as a jump.** No in-flight indicator
      is built — the flag stays unbuilt with its reader. One caveat rides to `V3`: the local
      hub's round trips are near-instant, so staging's real latency re-asks this once, cheaply.
- [x] From the landing, fast-fling down through history — watch for the APPEND↔REFRESH
      flicker `chat.md` records
- [x] Search again from an anchored thread; land again — second landing behaves like the first

**V1 runs immediately after `S7`, not at the end of the branch.** `jarvis-dev-loop`
+ `jarvis-dev-device`; the pilot installs and hands over. Needs a thread long enough to be real:
`backend/.dev-hub/seed_dev_thread.py` takes `--days`, and ~500 gives ~2000 messages, so a hit at the
top is ~40 round trips of 50. Judges the icon's placement (`S5`), the five states, paging (`S6`), and
above all whether the walk (`S7`) **reads as a jump or as a hang** — which is what decides the
in-flight indicator `S7` deliberately does not build. It runs here because that decision is cheap to
act on now and expensive to act on after the branch closes.

**V2 — `jarvis-verify`, branch mode.** The pre-merge gate over `main...search`, distinct from the
per-slice passes.

**V3 — staging (`jarvis-deploy-stage`) · not optional.** Staging is where the backfill meets
real-shaped history, and where §4's chronic case — an FTS5 query over a long history on the single
worker — stops being an argument.

**Seed before you migrate, or the run proves nothing.** `deploy.md` §7 makes staging's data
disposable, so a bad `0002` is undone there by deleting the database and restarting — the runner
replays the baseline and every migration. But a rebuilt database has an **empty `messages` table**,
so the backfill inserts nothing and a correct implementation is indistinguishable from the
`VALUES('rebuild')` mistake ARCH §9 warns about. The order is therefore:

1. staging at **pre-`0002`** code,
2. `backend/.dev-hub/seed_dev_thread.py <staging-db> --days 500`,
3. **then** deploy `0002` and let the restart migrate it.

Each wipe-and-retry re-seeds at step 2. A wipe also re-runs `0001` and mints a **new
`history_epoch`**, so the phone resets its cache on next connect — expected on staging, not a bug.

**Report the backfill's duration**, since `_apply` holds it inside one transaction at boot and prod
gets no wipe.

**V4 — merge to `main` via a green PR, then `jarvis-deploy-promote`, alone.** The shared promote
with `D31` died with `D31`'s place in the focus set — holding `main` unpromoted for a bin that is
no longer next would leave prod without search indefinitely. On prod, rollback is not a checkout:
`0002` is forward-only and §7c has no down-migration, so a mistake that reaches prod is fixed by a
further migration.
