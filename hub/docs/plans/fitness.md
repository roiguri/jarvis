# M15 — the fitness app

Branch `fitness`, based on `travel`. App-only: no contract change, no hub change, no migration.
Adding an app is a folder under `ui/apps/` and one line in `AppCatalog.entries`.

**The data contract is the agent's and already exists.** `gateway/apps/fitness.py` in
`roiguri/jarvis-agent`, with `docs/plans/archive/FITNESS_APP_PLAN.md` as its source of truth —
every sample in its handoff is a real response. **The mock owns style, the agent owns data**
(`M14`'s rule): where the mock builds a value itself, it is describing its fixture.

Five `GET` entries, `GET /v1/apps/fitness/q/<entry>`:

| Entry | Params | Answers |
|---|---|---|
| `dashboard` | — | `{plans, upcoming}` |
| `history` | `before` (cursor, optional) | `{sessions, next_before}` |
| `session` | `workout_id` | one row's full detail |
| `exercises` | — | `{exercises}` — the browse step |
| `exercise_log` | `exercise_name` | `{exercise_name, entries}` — the fetch step |

---

## M15.0 — The app exists and answers · independent

**Goal.** Fitness is a tile on the grid that opens a screen, loads `dashboard` through the relay,
and is honest about all four outcomes.

**Files.** `ui/apps/AppCatalog.kt` · `ui/apps/fitness/FitnessScreen.kt` ·
`ui/apps/fitness/FitnessViewModel.kt` · `data/apps/FitnessDto.kt` · `scripts/fake_agent.py`

**Done when.** The tile appears only when the agent declares `fitness`; the screen wears the
shared `AppHeader` and the shared notices; `toDashboardState` is unit-tested over every
`NetworkOutcome`; `FitnessDtoTest` parses the handoff's **real** responses verbatim, so a wire
name that drifts fails here rather than on staging. `ic_app_fitness.webp` already exists.

## M15.1 — The plan cards · after M15.0

**Goal.** One card per active plan: this week against its target, the streak, and the year.

**Files.** `ui/apps/fitness/FitnessStatsCard.kt` · `ui/apps/fitness/FitnessYearGrid.kt`

**Done when.** One card: the year's grid on the left, a row per plan on the right. **The grid is
the dashboard's own `marks`/`total_year`** — every completed workout with no filter by plan or
plan status — because summing the per-plan arrays cannot reach a session on a stopped plan or on
no plan. Columns are the real calendar months each `week_start` falls in. `streak_weeks` reads in
**weeks**, dimmed at zero; a plan with no `weekly_target_count` has both it and the streak null
and shows neither.

## M15.2 — Upcoming · after M15.0

**Goal.** The booked-class list from `dashboard.upcoming`.

**Files.** `ui/apps/fitness/FitnessSessionRows.kt`

**Done when.** Kind pill, when, and the posted WOD — **no status pill and no friends line**, since
the payload carries neither. A null `description` reads "Not posted yet". Times are Asia/Jerusalem
(`FitnessFormat.FITNESS_ZONE`), never the device's zone.

## M15.3 — History · after M15.0

**Goal.** The segmented tabs, and the paged session list.

**Files.** `ui/apps/fitness/FitnessScreen.kt` · `ui/apps/fitness/FitnessSessionRows.kt`

**Done when.** Tabs reuse `ui/components/SegmentedSwitch.kt` unchanged. Paging follows
`next_before` until it is null — no total is carried, so nothing counts down. `summary` is drawn
whole; there is no title and it is not re-split.

## M15.4 — Exercises · after M15.3

**Goal.** Browse every exercise; open one for its full log.

**Files.** `ui/components/SearchField.kt` (new, shared) · `ui/apps/fitness/FitnessLifts.kt`

**Done when.** The search field is **shared**, not fitness's own. Filtering is client-side over
`exercises` (the agent has no search entry). Opening a row fetches `exercise_log` and discloses it
in place. **PB is derived here** from the heaviest weight — the agent computes none.

## M15.5 — The states the mock does not draw · after M15.4

**Done when.** No active plans · nothing booked · empty history · nothing ever logged (which is
**not** M15.4's search miss) each has a drawn treatment, and none reads as a failed load.

## M15.6 — The session sheet · after M15.5, rebased onto M14.10's drawer

**Goal.** `session` detail behind a tap, in travel's `BottomDrawer`.

**Files.** `ui/apps/fitness/FitnessSessionSheet.kt` · `ui/apps/fitness/FitnessSessionRows.kt`

**Done when.** The sheet is travel's drawer, not a second one. A crossfit session shows its WOD,
notes, result and exercise log; a run shows a cardio grid built only from what was measured, plus
its pain row; a class that has not happened shows only its posted WOD. **Nothing branches on
"upcoming"** — there is one response shape, and the empty collections are the distinction.

---

## Not in this bin

Every action button the mock draws — the header **Ask**, **Cancel registration**, and **Ask Jarvis
to modify / about this** — filed as **`P25.28`** and **`P25.29`**. The agent's own plan confirms
two are architecturally blocked rather than merely unwired: **no write tool against the booking
system exists at all**.

Also designed ahead of the backend and therefore absent: attending friends, a registration status
on an upcoming class, and a planned run. Recorded in ARCH §9 so the deletion of this file does not
lose them — `P25.23`'s lesson.
