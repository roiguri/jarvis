# Stage 8 — finding things

Scaffolding for this bin only; deleted at its close — the commits are the record. Reasoning lives
in ARCH §9 (Stage 8) and `docs/design/chat.md`. **`P8.1` (starred messages) is not in this plan**
and `B4` is Track B.

Two features, one branch, **one contract bump**: `M6` (search by word) and `D31` (step to a date).
They share a landing and nothing else — a hit and a chosen date both resolve to a message id
(ARCH §9).

## How this plan is built, and why it says so

An earlier attempt at this bin was deleted. It worked and its tests passed; what was wrong with it
was the *shape*, and these four rules are what that cost bought:

1. **One slice, one commit, one verify.** No slice lands without `jarvis-verify` in slice mode
   against its own *Done when*. Last time four slices shipped with no independent review.
2. **A slice's commit contains that slice.** Last time paging had no commit of its own (folded
   into the overlay's) and a cross-cutting component rename rode inside a search slice. Neither is
   reviewable after the fact.
3. **A slice's doc debt lands inside the slice.** Last time the walk-back promised `chat.md` an
   invariant and shipped without it.
4. **No field without a reader** (CLAUDE.md). Last time the walk exposed an in-flight flag nothing
   read, guarded by a test that never observed it true. If a state is wanted, it arrives with the
   thing that reads it — see `S6`.

## Slices

### S1 — `M6.1` The index and the endpoint · independent

**Goal.** `GET /v1/search?q=&limit=&offset=` answers over message text and block summaries,
newest-first, from an FTS5 index the migration creates, backfills and keeps true by trigger.

**Files.** `backend/jarvis_app_backend/migrations/0002_*.sql` · `messages/db.py` ·
`messages/models.py` · `routes/search.py` · `app.py` · `docs/CONTRACT.md` (regenerated, never
hand-edited) · `docs/contract_version.txt` · `backend/tests/test_search.py`

**Done when.** An ordinary FTS5 table, backfilled by explicit `INSERT … SELECT` — *not*
`VALUES('rebuild')`, which cannot backfill this shape (ARCH §9). Triggers cover INSERT, UPDATE and
**DELETE**, with the UPDATE scoped to the columns the indexed body reads so a delivery stamp does
not rewrite an index row. A word in a sent message finds it; a word in a block's `summary` finds
its message; a message edited by `PATCH /bot/v1/messages/{id}` is findable by its new words and
not its old; a deleted message leaves no index row. Punctuation and FTS operators in `q` return
results or nothing, never a 500. Empty `q` is 422. `limit`/`offset` page with an honest
`has_more`. The handler is `def`, not `async def`, so the query runs off the event loop (§4).
A test stands up a pre-`0002` database with rows in it, runs the migration, and finds them.
Contract drift test green.

### S2 — `M6.2` The wait and the notice become shared · independent · **pure move**

**Goal.** `AppSpinner`/`AppNotice` move from `ui/apps/` to `ui/components/` as
`WaitingGlyph`/`ScreenNotice`. Nothing else.

**Why here, and the alternative.** The move is earned by a non-app screen needing them, which is
`S3`. Doing it as its own commit *before* `S3` keeps both reviewable: a pure move is verifiable by
inspection, and `S3` then reads as one feature. **Flip it if you'd rather** — `S3` first using the
old names, this immediately after — but they must not be one commit.

**Files.** `ui/apps/AppNotice.kt` → `ui/components/WaitingGlyph.kt` · every caller (memory ×2,
travel, fitness ×3)

**Done when.** Identical rendering — this slice changes no pixel and no behaviour. Every caller
updated, no stale references anywhere, imports left in sorted order. No test's *assertions* change;
only names and imports. `assembleDebug` and the full unit suite green.

### S3 — `M6.3` The overlay opens and searches · after S1, S2

**Goal.** A search affordance in the chat top bar opens a full-screen search destination; typing
queries the hub; every state it can reach is drawn.

**The top bar is not the mock's any more.** `main` mirrored it for the drawer — menu on the
leading edge, identity trailing — so the mock's trailing-side search icon has nowhere to go as
drawn. Where the icon lands is a judgement this slice must make and show on glass, not assume.

**Files.** `ui/navigation/Destinations.kt` · `ui/navigation/JarvisNavHost.kt` ·
`ui/chat/ChatComponents.kt` (the top bar) · `ui/search/SearchScreen.kt` ·
`ui/search/SearchViewModel.kt` · `data/chat/SearchApi.kt` · unit tests

**Done when.** A destination, not a layer over the chat — that screen derives scroll anchoring,
the dividers, the read cursor and the jump-FAB from its own list indices (`chat.md`), none of
which has an opinion about a result list. The icon is at the 48 dp floor. **Five states, and the
mock draws three:** idle, in flight, results, no-match naming the term, and **unreachable — which
must never render as "no matches"** (§7b: that is the app making a claim about history it never
reached). Typing debounces into one request; changing the term cancels the one in flight. A
result row is **not** tappable yet — `S5` is what makes it mean something, and a row that answers
a touch by doing nothing is the promise §7b refuses. Rotation keeps the query and its results.
Theme tokens, `sp` type, 48 dp targets, landscape intact.

### S4 — `M6.4` More results than one page · after S3

**Goal.** Scrolling to the foot of the results fetches the next page.

**Files.** `ui/search/SearchViewModel.kt` · `ui/search/SearchScreen.kt` · tests

**Done when.** A query matching more than one page loads the next on scroll, appends without
duplicating, and stops at the end. A failed page does not discard what is already shown and offers
a retry. The count does not claim a total the hub has not given (`has_more` means *at least*).
**Its own commit** — last time this was folded into the overlay's and became unreviewable.

### S5 — `M6.5` A hit lands you in the thread · after S3

**Goal.** Tapping a result opens the thread at that message, with context loaded around it.

**Walk back, do not window — and the reason is contiguity.** The cache is one unbroken
newest-first range (`chat.md`, *The cache is newest-first*), which is what lets the back cursor
alone answer *"is it cached"*. A window fetched around the target would leave the tail, a gap and
an island, and the APPEND cursor, the day dividers, the unread divider and the read cursor all
assume adjacency. So: repeat the existing `before_id` backfill until the target is cached. One
round trip per page is the price.

**Files.** `ui/chat/ChatScreen.kt` · `ui/chat/ChatViewModel.kt` · `data/cache/MessageCache.kt` ·
`ui/navigation/JarvisNavHost.kt` · **`docs/design/chat.md`** · tests

**Done when.** Tapping a hit far above the cached tail lands on it, marked on arrival. **The walk
has one stop condition — the back cursor must move**: a page that merged nothing older than where
it started cannot get closer, whether it came back empty or held only rows already cached. The
read cursor, the unread divider and the jump-FAB are unaffected by the trip. You can scroll out of
the landing in both directions. A target the hub cannot reach says so. **`chat.md` gains the
invariant in this commit** — contiguity, the single stop condition, and who clears a focus
request — not in a follow-up.

**Not in this slice:** any in-flight indicator for the walk. Whether one is needed is a glass
question (`V2`), and a flag nothing reads is what CLAUDE.md forbids. If glass says yes, it lands
as its own slice with its reader.

### S6 — `D31.1` The hub answers "which message at this instant" · independent

**Goal.** `GET /v1/messages/at?ts=<ISO-8601 UTC>` → `{"id": <int>}` for the first message **at or
after** `ts`, or `{"id": null}` when there is none.

**Files.** `routes/messages.py` · `messages/db.py` · `messages/models.py` · `docs/CONTRACT.md`
(regenerated) · `docs/contract_version.txt` · `backend/tests/test_messages.py`

**Done when.** A `ts` inside a day with messages returns that day's first. A `ts` on an empty day
returns the next message after it, whatever day that is. A `ts` after the last message returns
`{"id": null}` — an answer, not an error. A `ts` before the first returns the first. Malformed or
missing `ts` is 422. Indexed on `created_at`, off the event loop (§4). **The contract hash moves
once against `main` across this branch, shared with `S1`** — no second bump.

### S7 — `D31.2` The calendar sheet, designed · independent · **design step**

**Goal.** A mock, before code. Nothing in the brief draws this.

**Files.** the Claude Design project (ARCH §1) — a new `Jarvis Chat - Step to a Date.dc.html`

**Done when.** The sheet and the affordance that opens it are drawn against the app's tokens and
the search overlay's type scale, and it **must not read as a filter over the results** — it is
navigation sharing a surface with search, and the icon is the only thing distinguishing them. Two
states nothing else implies: **the landing that missed** (the chosen day was empty, the thread
moved to a later one, and the surface says which), and **past the end** (a date after the last
message). The owner has seen it and agreed before `S8` starts.

### S8 — `D31.3` The overlay's calendar steps the thread to a date · after S5, S6, S7

**Goal.** The affordance opens the sheet; a picked day lands the thread on that day's first
message, reusing `S5`'s walk.

**Files.** `ui/search/SearchScreen.kt` · `ui/search/SearchViewModel.kt` ·
`ui/search/DatePickerSheet.kt` · `data/chat/HistoryApi.kt` · `ui/navigation/JarvisNavHost.kt` ·
tests

**Done when.** The affordance is at the 48 dp floor and reads as *go to a date*, not as a filter.
The picked local date resolves to the UTC instant of **local** midnight in the same zone the day
dividers bucket on — bucketing on the raw UTC date is wrong for three hours in twenty-four and
invisible to anyone testing during the working day. It calls `S6` and hands the id back through
the **same** door a tapped hit uses, into `S5`'s walk: **no new landing code and no second
hand-off.** An empty day lands on the nearest following message **and the surface names the day it
landed on** (§7b). A date past the last message says so and the thread does not move. Rotation
keeps the sheet's state. Theme tokens, `sp` type, landscape intact.

**Not in this slice:** the day divider. `DayDivider`'s KDoc forbids it ever taking a tap — the
pinned pill floats over messages that take a long-press, and the pinned and in-list pills are one
component on purpose (ARCH §9).

## Order

`S1`, `S2`, `S6` and `S7` are independent of everything and of each other. `S3` needs `S1` and
`S2`; `S4` and `S5` need `S3`; `S8` needs `S5`, `S6` and `S7`.

## Verification

**Per slice, before the next one depends on it:** `jarvis-verify` in **slice mode**, given that
commit's diff and this slice's *Done when* — never the builder's reasoning. A slice does not
count as landed until it has a verdict.

**V1 — glass, the owner's.** `jarvis-dev-loop` + `jarvis-dev-device`; the pilot installs and hands
over. Needs a thread long enough to be real: the local seeder takes `--days`, and ~500 gives ~2000
messages, so a hit at the top is ~40 round trips of 50. Judges the icon's placement (`S3`), the
five states, paging (`S4`), and above all whether the walk (`S5`) **reads as a jump or as a hang**
— which is what decides the in-flight indicator `S5` deliberately does not build.

**V2 — `jarvis-verify`, branch mode.** The pre-merge gate over `main...finding`, distinct from the
per-slice passes.

**V3 — staging (`jarvis-deploy-stage`) · not optional.** Two independent reasons: the migration
backfills an index over real-shaped history and is this branch's one irreversible act, and the
contract bump needs its agent handoff and round-trip. It is also where §4's chronic case — an FTS5
query over a long history on the single worker — stops being an argument.

**V4 — merge, then `jarvis-deploy-promote`.** Rollback is not a checkout: `0002` is forward-only
and §7c has no down-migration.
