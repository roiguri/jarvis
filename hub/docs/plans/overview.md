# P25.28 — the trip overview

Branch `overview`, based on `origin/main`. Client-only: no contract change, no hub change, no
migration, no agent work — `tile` already returns the whole window in `days[]` with `lodging[]`
alongside. Reasoning in ARCH §9, Stage 25; the invariants this bin settles go to
[apps.md](../design/apps.md).

**The overview is a second lens on one tile, not a second screen.** It draws from the
`TravelViewModel` already in hand, so it costs no query, cannot disagree with the strip behind it,
and never touches `AppDestination` — a destination addresses the app from *outside* a screen, while
this is a control inside one. `AppHeader` and `TripCard` never move; only the area below them
swaps.

**Mock:** `Jarvis Travel - Month Overview.dc.html`, layout **W2** — weekdays down the side, each
trip week a column. Weeks run **Sunday to Saturday**.

**Four departures from the mock, each decided with the owner:**

- **No month paging.** `tile` returns the trip window and nothing else, so arrows walking real
  months would lead to blank screens forever (§7b). The arrows survive with a different job — see
  `P25.28.4` — and the mock's "swipe sideways for the rest of April" footnote is dropped, since
  hidden empty weeks are automatic once only trip weeks are drawn.
- **The entry chip reads `OVERVIEW`, not `CALENDAR`.**
- **`+N` on a day with more tags than fit**, where the mock silently truncates at two.
- **No `Ask` button and no `Find a bed`** — the app→composer mechanism is `P25.10`'s, and a button
  that opens chat without the pre-fill is §7b's lie in miniature.

---

## Doc first, in its own commit

`P25.28`'s checklist line says the view carries *"only the bed and the day's tags — no stops, no
times"*, which W2 contradicts on both counts. It was written while the design question was open and
is now stale. The line is re-cut and `apps.md` gains the settled invariants **before any code**.

**Files.** `docs/JARVIS_APP_CHECKLIST.md` · `docs/design/apps.md`

## P25.28.1 — The grid: the weeks, and the ones that don't fit · independent

**Goal.** A pinned `OVERVIEW` chip at the head of the date strip opens the grid over the same tile;
the trip's weeks draw as columns with Sunday–Saturday as rows, day numbers only, paged when there
are more weeks than fit. Back returns to the itinerary.

**Paging is this slice's own layout contract, not a later addition.** A grid built without it has
to answer *what happens to week three* somehow — squeeze, clip or overflow — and every one of those
answers gets deleted the day paging lands. It is also **not a rare path**: `fake_agent`'s `during`
trip is Tue 4 – Sun 16 Aug 2026, which is **three Sunday-start columns**, so the first run against
the existing fixture already meets the case.

**The calendar arithmetic is the risk in this bin**, which is why the shell lands before any cell
content: the later slices fill a grid this one proves is correctly shaped.

**Files.** `ui/apps/travel/TravelOverviewModel.kt` (new, pure) ·
`ui/apps/travel/TravelOverviewGrid.kt` (new) · `ui/apps/travel/TravelScreen.kt` ·
`ui/apps/travel/TravelChipStrip.kt` · `res/drawable/ic_travel_overview.xml` (new) ·
`test/…/travel/TravelOverviewModelTest.kt` (new)

**Done when.**

- Weeks bucket Sunday–Saturday from the payload's **own dates** — no device clock anywhere, which
  is the rule the whole travel screen already holds to.
- Only weeks the trip touches are drawn. A day inside such a week but outside the trip is a
  **dimmed number, inert** — including an `outside_window` day carrying items, which the itinerary
  filters out entirely and which the overview must not claim exists.
- Column count is derived from available width against a minimum, so **landscape gets more columns
  rather than breaking** and a cell never gets too narrow to read.
- Arrows appear **only** when the trip has more weeks than fit, and page the weeks. `before` (two
  columns) draws none; `during` (three) draws them.
- The heading names the span currently visible — `Aug 2026`, or `Apr – May 2027` when the visible
  columns straddle a month.
- The page shown first is the one holding `is_today` on a trip under way, the first otherwise —
  mirroring `defaultDayIndex`.
- The chip is **pinned and does not scroll with the days**, costing that width permanently. Its
  drawn shape is under 48 dp, so it takes an invisible box **and** the ripple moved back onto the
  clipped shape by hand — both halves, checked as a pair.
- `BackHandler` returns to the itinerary and only leaves the app from there. The mode and the page
  survive rotation.
- `AppHeader` and `TripCard` are untouched and never move between lenses.
- Unit-tested: a trip starting mid-week, one ending mid-week, one spanning a month boundary, a
  one-day trip, page bucketing at one, two and three columns, and the heading's straddle case.

## P25.28.2 — A cell says what the day holds · after P25.28.1

**Goal.** Bed, tags and the day's stop line inside each 74 dp cell.

**Files.** `ui/apps/travel/TravelOverviewModel.kt` · `ui/apps/travel/TravelOverviewGrid.kt` ·
`test/…/travel/TravelOverviewModelTest.kt`

**Done when.**

- The bed is derived through **`stayRoleOn`, the frame's own function** — one derivation, so the
  two views cannot disagree about which bed a date has.
- A night with no booking draws the dashed no-bed treatment; **the trip's last day draws none**,
  because it is a departure rather than a night (`isNight`'s existing rule).
- Up to **two tag chips, then `+N`**; each chip ellipsizes on its own.
- The stop line is `stopCount`'s figure with the day's first and last clock times. A day with
  nothing scheduled says so rather than `0 stops` — the same reasoning `dayMetaText` already
  applies.
- The cell height is fixed, so the grid reads as a grid; on a screen too short for seven rows the
  grid scrolls rather than the cell degrading.
- Unit-tested: no lodging at all, a handover day, the trip's last day, a day with six tags, and a
  day whose only items are untimed.

## P25.28.3 — The day sheet, and the way back into the day · after P25.28.2

**Goal.** Tapping a cell gives a quick read of that day, and one control leads into the full day.

**Files.** `ui/apps/travel/TravelOverviewSheet.kt` (new) · `ui/apps/travel/TravelScreen.kt` ·
`ui/apps/travel/TravelOverviewModel.kt`

**Done when.**

- The sheet is `ui/components/BottomDrawer` — `TravelUntimedSheet`'s shell, not a second one.
- The stay line reuses **`TravelFrameModel`'s phrasing** (`night 2 of 3`, `checkout tomorrow at
  11:00`) rather than the mock's `Nihonbashi`, which has no field on the wire.
- Tags are the day's **full set**, which is where the cell's `+N` leads.
- The plan list is `scheduleOrder(day.items)` with the repo's own category colours
  (`categoryColors(categoryGlyph(resolveBadge(…)))`), never the mock's separate five-colour map.
- **Untimed items are named, not dropped** — the sheet is the day's whole content, and the three
  readings of a day must still partition it.
- **Open in itinerary** sets the strip's selection to that day and leaves the overview. **Not the
  mock's "Open the full day"** — the sheet reuses the frame and the timeline rather than a compact
  variant, so it already *is* the full day and the control names where it goes instead. Pure
  in-process state: no `AppDestination`, no nav entry.

---

## Not in this bin

`P25.10`'s app→composer mechanism, and every button that rides it — the mock's `Ask` and
`Find a bed` (`P25.15`). Its blocker was never the transport: it is what a pre-fill does when a
turn is already running, which is the item's own argument.

**Shared infrastructure for app-internal levels.** Memory's levels are *query* state — its path
lives in the ViewModel and every level change issues a load — while the overview's are *view*
state over a tile already held. A holder over both would unify one `BackHandler` line and nothing
else, so travel's level stays travel's until a second app wants the same shape.
