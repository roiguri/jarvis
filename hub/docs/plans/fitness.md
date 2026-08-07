# M15 — the fitness app

Branch `fitness`, based on `travel`. App-only: no contract change, no hub change, no migration.
Adding an app is a folder under `ui/apps/` and one line in `AppCatalog.entries`.

**The mock owns style, the agent owns data** — `M14`'s rule, inherited. Where the mock
describes a route (`// GET /v1/tiles/fitness`) or builds a value client-side (its `FRIENDS`
table), it is describing its fixture; the relay and the payload are authoritative.

Source: `Jarvis Fitness.dc.html` and `Jarvis Fitness - Stats Card.dc.html`.

---

## M15.0 — The app exists and answers · independent

**Goal.** Fitness is a tile on the grid that opens a screen, loads through the relay, and is
honest about all four outcomes.

**Files.** `ui/apps/AppCatalog.kt` · `ui/apps/fitness/FitnessScreen.kt` ·
`ui/apps/fitness/FitnessViewModel.kt` · `data/apps/FitnessDto.kt` ·
test `FitnessViewModelTest.kt`

**Done when.** The tile appears only when the agent declares `fitness`; the screen wears the
shared `AppHeader` and the shared loading / didn't-answer / error-with-retry notices; the
header subtitle comes from the payload; `toFitnessUiState` is unit-tested over every
`NetworkOutcome`. `ic_app_fitness.webp` already exists — `M8.0` extracted all seven icons.

*Agent handoff #1 first: declare the `fitness` namespace and its `tile` entry.*

## M15.1 — The plan stats card · after M15.0

**Goal.** The year grid and the plan rows — the one card that answers "how is training going".

**Files.** `ui/apps/fitness/FitnessStatsCard.kt` · `ui/apps/fitness/FitnessYearGrid.kt` ·
test `FitnessYearGridTest.kt`

**Done when.** A column per month, a square per week, five-level ramp; short months pad with
spacers so columns align; the footer shows the range start and the year total. Plan rows show
streak, short name and done/target, with done ≥ target changing the count's colour. Three plans
or fewer do not scroll; more scroll under a bottom fade — same card height either way.

## M15.2 — Next 72 hours · after M15.0

**Goal.** The upcoming sessions list.

**Files.** `ui/apps/fitness/FitnessSessionRows.kt`

**Done when.** Each card draws the kind pill, title, when, registration status and the friends
line when the payload carries one; the section count matches the list. **Cards are not tappable
in this slice** — the sheet is `M15.6` — and each reads as complete without a tap affordance.

## M15.3 — History, the Workouts tab · after M15.0

**Goal.** The segmented tabs, and the session log behind the first one.

**Files.** `ui/apps/fitness/FitnessScreen.kt` · `ui/apps/fitness/FitnessSessionRows.kt`

**Done when.** Tabs reuse `ui/components/SegmentedSwitch.kt` unchanged. Each row draws the kind
pill, title, date and summary; a missed session is dimmed and carries the Missed tag. Paging
shows "Load N more · M earlier" while more exist and the all-loaded line once none do.

## M15.4 — History, the Lifts & PRs tab · after M15.3

**Goal.** Per-exercise logged history, searchable.

**Files.** `ui/components/SearchField.kt` (new, shared) · `ui/apps/fitness/FitnessLifts.kt`

**Done when.** The search field is a **shared** component, not fitness's own — it is the second
filter-a-visible-list control in the app and `JarvisTextField` is onboarding's labelled form
field, not this. It filters by exercise name and clears; each exercise card shows its entry
count and its entries with date, load, reps, the PB badge and the note; a search matching
nothing draws the no-match state naming the query.

## M15.5 — The states the mock does not draw · after M15.4

**Goal.** Design each unfixtured state, then build it. The mock draws one populated fixture and
nothing else, so each of these is decided before it is coded rather than invented in passing.

**Done when.** No plans (the card is omitted, not drawn hollow) · no upcoming sessions · empty
history · no lifts logged at all — which is **not** `M15.4`'s search miss, and collapsing the
two would tell a first-time reader their search failed · and the whole tile empty, which is one
screen with nothing on it rather than four stacked empty states. None reads as a failed load.

## M15.6 — The session sheet · after M15.5 **and** after the rebase onto travel's shared drawer

**Goal.** The detail sheet, and the tap that opens it.

**Files.** `ui/apps/fitness/FitnessSessionSheet.kt` · edits to `FitnessSessionRows.kt`

**Done when.** The sheet is travel's shared drawer, not a second one. An upcoming session shows
its WOD and friends line; a history session shows result, notes, exercise log, cardio grid and
the pain row. The cards from `M15.2` and `M15.3` open it.

---

## Not in this bin

Every action button the mock draws — the header **Ask**, **Cancel registration** with its
confirm step and toast, and **Ask Jarvis to modify / about this**. The fitness entry is a
`GET`, so each is either a write it cannot express or a sentence pushed into the composer, and
a button that opens the chat without the pre-fill is the same failure `P25.12`–`P25.16` are
parked on. Every screen's shipped state reads as complete without them.

Filed as **`P25.28`** (cancelling a registration) and **`P25.29`** (the three composer
pre-fills) — because this file is deleted at the bin's close, and `P25.23` is the precedent for
what that loses.

The chat view and the in-chat fitness tile are the mock showing navigation, not fitness work.
