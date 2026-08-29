# D31 — step to a date

Scaffolding for this bin only; deleted at its close — the commits are the record. Reasoning lives
in ARCH §9 (Stage 8) and `docs/design/chat.md`. `P8.1` (starred), `P8.2` (pin) and `B4` are not in
this bin.

**This bin opens after `M6` has merged to `main`** (`docs/plans/search.md`). That ordering is the
whole reason the split is safe: ARCH §9 binned the two together because they *share a landing*, and
warns that built apart the landing gets built twice and the second one differs in some small way
that only shows up on glass. Sequencing removes the risk rather than accepting it — `S3` finds the
landing already on `main` and is **forbidden to add a second one**.

**This bin bumps the contract a second time, and it is lockstep.** `contract.py` hashes models plus
every mounted endpoint, so `/v1/messages/at` moves the hash; `ContractGuard` bakes it into the APK
and blocks sending on mismatch. `M6` moved it too — so **both bins merge to `main` before one
`jarvis-deploy-promote`**, and the owner pays one hub deploy and one release APK for the pair.

## What this bin changes, in full

**Database — additive only.** One migration, `0003`: an index on `messages.created_at`. No table
and no column changes.

**API — one new endpoint; nothing existing changes shape.** `GET /v1/messages/at?ts=` →
`{"id": <int>}` or `{"id": null}`. Client-only: no `/bot/v1/*` surface moves.

## Satisfied precondition — the design

The mock is **`Jarvis Chat - Step to a Date.dc.html`** in the design project (ARCH §1). It has been
read and it answers all three questions this plan required of it, so the precondition is met — it
was never a slice, having produced no commit, no test and no verdict.

- **Not a filter** — the sheet says so in as many words: *"Opens the thread at that day. It doesn't
  change your search."* That string is the mock's, and it ships.
- **The landing that missed** — a toast: *"No messages on Aug 6 — opened Aug 7"*. Both days named.
- **Past the end** — a toast, *"No messages after Today — nothing to step to"*, **and the confirm
  button is disabled**. The thread does not move.

**What the mock settles beyond those three**, and `S3` builds to it:

- **The affordance lives in the search overlay's top row**, beside the back arrow — confirming ARCH
  §9's choice of the search chrome over the thread's date pill.
- **Select-then-confirm, not tap-to-jump.** A tapped day is *selected*; a **"Step to day"** button
  commits it, with **Cancel** beside it. The sheet carries selection state.
- **A month/year chooser** — the month label toggles a 12-month grid with a year stepper, so
  reaching last March is not twelve taps. It shares one fixed-height stage with the day grid so the
  sheet never resizes.
- **The toast is the only thing that reports where the jump landed** (the mock says so), alongside
  the thread's own pinned day pill.
- **Today is ringed, not filled**; the selected day is the filled disc.

**What the mock deliberately leaves open, and `V1` decides:** the affordance has **two placements**
drawn as a switchable prop — *outside* the search pill as a sibling of the back arrow, or *inside*
it after the clear button. The mock picks neither.

**Where `S3` deviates from the mock, deliberately: the day grid carries no message-density.** The
mock mutes days with no messages and draws a dot under days that have them, from a hardcoded `HAS`
fixture. **ARCH §9 declined precisely that** — it needs a second endpoint answering *which days have
messages*, which is a contract addition for a nicety — and ARCH's own rule for this collision is
that the mock owns style and the agent owns data (§9, `M14`). So every day renders alike; **Today**
keeps its ring and the selection keeps its filled disc, neither of which needs server data. The
honesty this forfeits is already paid for elsewhere: an empty day lands on the next one **and the
toast names it**, which is §7b satisfied by arriving rather than by refusing to move. **Do not
"restore" the dots without the endpoint** — that is the drift this paragraph exists to stop.

**What the mock does not settle:** its thread top bar draws the mark and wordmark leading with the
search icon trailing, which is the mirror of `main`'s bar. It was drawn before the drawer mirroring,
so it is not evidence for where `M6`'s search icon goes.

## How this plan is built, and why it says so

Carried from `M6`, and the reasons are the same — an earlier attempt at this work was deleted for
its shape, not its correctness:

1. **One slice, one commit, one verify** — `jarvis-verify` in slice mode against that slice's own
   *Done when*, never the builder's reasoning.
2. **A slice's commit contains that slice** — no cross-cutting rename riding along, no sub-feature
   folded into a neighbour's commit.
3. **A slice's doc debt lands inside the slice**, not in a follow-up.
4. **No field without a reader** (CLAUDE.md) — a state arrives with the thing that reads it.

**`S2`|`S3` is a horizontal split, deliberately, and it is the only one** — the same cut `M6` made
between its query path and its screen, for the same reason: the local-midnight resolution is an
off-by-a-timezone bug that unit tests catch and glass does not. Collapse the two if it looks
unearned; nothing else depends on the seam.

## Slices

### S1 — `D31.1` The hub answers "which message at this instant" · independent

**Goal.** `GET /v1/messages/at?ts=<ISO-8601 UTC>` → `{"id": <int>}` for the first message **at or
after** `ts`, or `{"id": null}` when there is none.

**Files.** `backend/jarvis_app_backend/migrations/0003_*.sql` · `messages/db.py` ·
`messages/models.py` · `routes/messages.py` · `docs/CONTRACT.md`
(regenerated by `scripts/export_contract.py`, never hand-edited) · `docs/contract_version.txt` ·
`backend/tests/test_messages.py`

**Done when.** A `ts` inside a day with messages returns that day's first. A `ts` on an empty day
returns the next message after it, whatever day that is. A `ts` after the last message returns
`{"id": null}` — **an answer, not an error**. A `ts` before the first returns the first. Malformed
or missing `ts` is 422. The handler is `def`, not `async def`, so it runs off the event loop (§4).

**There is no index on `messages.created_at` today** (`schema.sql` indexes only `devices.user_id`
and `attachments.message_id`), so this slice carries **migration `0003`** to add one. `id` is
`AUTOINCREMENT` and correlates with `created_at` in practice, but nothing enforces that, so the
lookup orders on `created_at` and pays for the index rather than leaning on a coincidence. **The contract hash moves in this commit** and the drift test is
green; `docs/contract_version.txt` is regenerated, not edited.

**Its own endpoint, not a parameter on `GET /v1/messages`** (ARCH §9): two cursor spaces on one
route would need mutual-exclusion validation, and a date would land by a different path than a hit —
which is the duplication this work exists to avoid.

### S2 — `D31.2` A local day becomes a message id · after S1 · **horizontal, see above**

**Goal.** The ViewModel half: a picked local date resolves to an instant, calls `S1`, and hands the
id to `M6`'s landing. Nothing user-visible.

**Files.** `data/chat/HistoryApi.kt` · `ui/search/SearchViewModel.kt` · unit tests

**Done when.** The picked local date resolves to the UTC instant of **local midnight in the same
zone the day dividers bucket on** — bucketing on the raw UTC date is wrong for three hours in
twenty-four and invisible to anyone testing during the working day, so a test pins a zone and a date
that straddles. The resolved id goes back through **the same door a tapped hit uses**: **no new
landing code and no second hand-off** (ARCH §9). The two outcomes `S3` will draw are both reachable
and distinguishable here — *landed on a later day than the one picked* (carrying **which** day it
landed on) and *past the last message*, which moves the thread not at all. Neither is a field
nothing reads.

### S3 — `D31.3` The calendar sheet · after S2, and after the mock is checked against the list above

**Goal.** An affordance in the search surface opens the sheet; a picked day lands the thread on that
day's first message, reusing `M6`'s walk.

**Files.** `ui/search/SearchScreen.kt` · `ui/search/DatePickerSheet.kt` ·
`ui/navigation/JarvisNavHost.kt` · tests

**Done when.** The affordance is at the 48 dp floor and reads as *go to a date*, **not as a filter**;
if it is drawn smaller than the floor, the target goes on an invisible box and the press feedback is
moved back onto the shape by hand (CLAUDE.md — two rules, checked as a pair). An empty day lands on
the nearest following message **and the surface names the day it landed on** (§7b — a calendar that
refuses to move is one you can only probe). A date past the last message says so and the thread does
not move. Rotation keeps the sheet's state. Theme tokens, `sp` type, landscape intact.

**Not in this slice:** the day divider. `DayDivider`'s KDoc forbids it ever taking a tap — the
pinned pill floats over messages that take a long-press, and the pinned and in-list pills are one
component on purpose (ARCH §9). Greying out empty days is also out: it needs a second endpoint
answering *which days have messages*, which is a second contract addition for a nicety (ARCH §9).

## Order

`S1` is independent. `S2` needs `S1`. `S3` needs `S2` and the mock check.

## Verification

**Per slice, before the next one depends on it:** `jarvis-verify` in **slice mode**, given that
commit's diff and this slice's *Done when*. A slice does not count as landed until it has a verdict.

**V1 — glass, the owner's · after `S3`.** `jarvis-dev-loop` + `jarvis-dev-device`; the pilot installs
and hands over. Needs a thread with real spread — `backend/.dev-hub/seed_dev_thread.py --days 500` —
including at least one **empty** day to land past and a date beyond the newest message. Judges
whether the sheet reads as navigation or as a filter, and whether the landing that missed explains
itself.

**V2 — `jarvis-verify`, branch mode.** The pre-merge gate over `main...step-to-a-date`, distinct from
the per-slice passes. It carries one extra question no slice owns: **is there exactly one landing
path in the tree**, shared by a tapped hit and a picked date?

**V3 — staging (`jarvis-deploy-stage`) · not optional.** `0003` is a schema change against real
data, and the bump wants its round-trip against the real staging agent.

**No agent handoff is owed by this bin.** `jarvis-deploy-promote`'s agent gate asks whether a
`/bot/v1/*` endpoint or a bot-consumed model changed; `/v1/messages/at` is client-only, as is `M6`'s
`/v1/search`. The prod agent keeps working — but it holds its own copy of the expected hash and will
log a skew warning at startup until `jarvis-agent` is updated (ARCH §5: the tripwire warns, it never
hard-fails).

**V4 — merge to `main`, then `jarvis-deploy-promote` — once, covering this bin and `M6` together.**
`M6`'s `0002` migration is forward-only and §7c has no down-migration, so rollback is not a checkout.
