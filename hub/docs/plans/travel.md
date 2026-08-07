# travel — the second app

Scaffolding for one bin. Deleted at close; the commits are the record. **Progress is tracked in
the checklist under `M14`, not here** — this file holds only the *how*.

**Spec:** the payload is mirrored below, from the agent's handoff; `Jarvis Travel.dc.html` in Claude
Design is the mock. **Invariants:** `docs/design/apps.md`. **Reasoning:** ARCH §9, Stage 25.

**The division that settles most questions: the mock owns style, the agent owns data.** Stated in
full in ARCH §9, Stage 25 — not restated here. Its standing consequences: eleven categories, not the
mock's four; `maps_url` from the payload, not the mock's constructed search URL; `Ask` /
`Modify in chat` / `Schedule to trip` not built (`P25.10`, `P25.12`, `P25.13`); and the wishlist rebuilt as
one filtered list rather than the mock's two hops.

`role` is `"stay"` on `lodging` entries and both arrays carry the same item shape, so **one Kotlin
type reads `days[].items` and `lodging`**.

**The mock deliberately runs ahead of the build, and that is a standing rule for reading it.** It
keeps every Jarvis-action button — `Ask`, `Modify in chat`, `Schedule to trip`, `Add something`,
`Find stays`, `Set a time in chat` (`P25.10`, `P25.12`–`P25.16`) — so the full intent survives in one
place for the day they can be built. **None of them ship.** The consequence every affected slice
carries: *the shipped state must read as complete with the button removed*, never as a layout with a
hole where a control was drawn.

**One thing in the mock is not deferred but unbuildable**, and must not be mistaken for the above:
the wishlist's *"N saves for Rome stay hidden"* note. No client work reaches it — the payload carries
only the current trip's wishlist, so the count does not exist on this side at all. It would need an
agent-side change first, and is **recorded as `P25.23`** so it survives this file's deletion.

**Quality bars are a done-when on every UI slice, never a slice of their own** (CLAUDE.md: applied
to a file as it is written) — theme tokens, `sp` type, 48 dp targets *and* the press-feedback half
of that rule, landscape, StrictMode.

---

## The payload, as it actually ships

**Mirrored here so no slice has to go fetch it again, and deliberately *here* rather than in
`docs/design/`.** `apps.md` forbids that: a payload shape written into a design doc reads as
something this repo enforces, and nothing does — a drift surfaces as a screen that will not render,
never as a `422`. This file is scaffolding, it says on its first line that it is deleted at close,
and what survives it is `data/apps/TravelDto.kt`, which is where `apps.md` says the shape belongs.

**Source of truth is `gateway/apps/travel.py` in `roiguri/jarvis-agent`. If this and the payload
disagree, the payload is right.** Taken from that repo's `TRAVEL_APP_HANDOFF.md`, itself written
from a real response rather than a sketch.

```json
{
  "trip": {
    "trip_id": "portugal_2027",
    "destination": "Lisbon & Porto",
    "destination_name": "Portugal",
    "country": "Portugal",
    "start_date": "2027-05-02", "end_date": "2027-05-05",
    "timezone": "Europe/Lisbon",
    "status": "draft", "is_current": true, "notes": null,
    "today": "2026-08-06", "position": "before"
  },
  "days": [
    { "date": "2027-05-01", "day_number": 0, "outside_window": true, "is_today": false,
      "items": [
        { "entry_id": 1, "item_type": "transit", "title": "Night flight in",
          "start_date": "2027-05-01", "end_date": "2027-05-02",
          "start_time": "22:40", "end_time": "06:10",
          "from_location": "Tel Aviv", "to_location": "Lisbon",
          "confirmation_code": "XY-9988", "notes": null,
          "crosses_midnight": true, "place": null, "role": "start" }
      ] },
    { "date": "2027-05-02", "day_number": 1, "outside_window": false, "is_today": false,
      "items": [
        { "entry_id": 1, "role": "end", "title": "Night flight in", "…": "…" },
        { "entry_id": 3, "role": "single", "title": "Cervejaria Ramiro",
          "start_time": "20:00", "end_time": null,
          "place": { "place_id": 1, "title": "Cervejaria Ramiro",
                     "address": "Av. Alm. Reis 1 H, Lisboa",
                     "maps_url": "https://maps.google.com/?cid=1",
                     "lat": null, "lng": null,
                     "category": "restaurant", "type_label": null } }
      ] },
    { "date": "2027-05-03", "day_number": 2, "outside_window": false,
      "is_today": false, "items": [],
      "tags": [ { "entry_id": 7, "title": "Slow day",
                  "notes": "Maya lands 21:00, so nothing is booked before noon." } ] }
  ],
  "lodging": [
    { "entry_id": 2, "item_type": "lodging", "title": "Hotel do Chiado",
      "start_date": "2027-05-02", "end_date": "2027-05-05",
      "confirmation_code": "BK-9", "place": null }
  ],
  "wishlist": [
    { "category": "restaurant",
      "items": [ { "wishlist_id": 1, "place_id": 1, "title": "Cervejaria Ramiro",
                   "city": null, "address": "Av. Alm. Reis 1 H, Lisboa",
                   "maps_url": "…", "lat": null, "lng": null,
                   "type_label": null, "notes": "go early", "priority": 2 } ] }
  ]
}
```

**Nullability — anything not in the right column is always present and non-null.** Arrays are always
present and may be empty.

| Always present | Nullable |
|---|---|
| `trip.trip_id` · `destination` · `destination_name` · `timezone` · `status` · `is_current` · `today` · `position` | `trip.country` · `notes` · `start_date` · `end_date` |
| `days[].date` · `outside_window` · `is_today` · `items` · `tags` | `days[].day_number` |
| tag `entry_id` · `title` | tag `notes` |
| item `entry_id` · `item_type` · `title` · `start_date` · `crosses_midnight` · `role` | item `end_date` · `start_time` · `end_time` · `from_location` · `to_location` · `confirmation_code` · `notes` · `place` |
| `place.place_id` · `title` | `place.address` · `maps_url` · `lat` · `lng` · `category` · `type_label` |
| wishlist group `category` · `items`; item `wishlist_id` · `title` · `priority` | wishlist item `place_id` · `city` · `address` · `maps_url` · `lat` · `lng` · `type_label` · `notes` |

**Three things the table does not say.**

- **`trip` itself may be `null`** — no trip is pinned. Legitimate and empty, not an error (DG7).
  **`days` arrives empty in exactly two cases**: that one, and an undated trip with nothing
  scheduled. A dated trip always contributes its own window whatever its `position`, so a finished
  trip returns its full history (DG6).
- **`trip.destination` is never null**, and it is *the trip's own title* when it has one — the
  destination's name otherwise. `destination_name` is the destination it belongs to, which may be a
  country while the trip is titled after its cities. **So the mock's name/region pair maps onto
  these two exactly**, and the card's rule needs no substitution.
- **`wishlist` arrives grouped by category**, `[{category, items[]}]`, pre-sorted. `M14.7` flattens
  it client-side; that is a client decision, not the payload's shape.

**Entry and errors.** `GET /v1/apps/travel/q/tile`, optionally `?trip_id=`; omit it for the current
trip, which is what this screen does. `not_found` for a `trip_id` that does not exist,
`invalid_request` for an undeclared param — both caller mistakes. Anything else is an internal
fault and reads as one.

---

## Answered — the payload's shape

**`item_type` is `place | lodging | transit | note | tag`**, closed and enforced agent-side by both a
constant and a `CHECK` constraint, so a fallback is unreachable rather than merely unlikely. **The
two vocabularies overlap on purpose:** `lodging` and `transit` are category values *and* item types,
so a saved hotel and a lodging row wear the same label.

**A `tag` never reaches `items`, and that is why the client never sees the type at all.** It is an
itinerary row agent-side — same table, same `entry_id` space, so it is rescheduled and removed like
anything else — but it labels the day rather than taking a slot in it, so the agent excludes it from
day placement the way it already excludes `lodging`, and sends it on `days[].tags` instead. The
client therefore reads a shape, not a discriminator: a tag has no time, no place, and nothing to
open in Maps, so a row model built for bookings would carry four fields it must never fill.

**A multi-day tag arrives once per day it covers**, like every other spanning row, and each copy
carries the same `entry_id` — which is what tells a repeat across three days from three separate
tags with the same name.

**`unsorted` is a synthetic wishlist heading, never a stored value.** It cannot appear in
`place.category`; a place a classifier could not place carries **null**. **A null category draws the
same neutral chip as `other`** — see DG2; the earlier rule that it drew nothing was reversed, because
the two mean the same thing and no reader can separate them. The wishlist must file
every place under something; the timeline has no such obligation and stays silent rather than guess.

```kotlin
val badge: String? = place?.category   // the eleven, or null
    ?: when (itemType) {
        "transit", "lodging" -> itemType   // already category values
        else -> null                       // an unclassified place draws no chip
    }
```

**Days outside the trip window are not shown**, so the two documents' disagreement over whether
`day_number` is null or ≤ 0 there stops mattering. **This does not drop their items** — an item
appears on every day it touches, so a flight leaving the evening before Day 1 still lands on Day 1 as
an arrival. **Accepted cost:** an item touching *only* out-of-window days has no in-window day to
appear on and is not shown. `day_number` is still read for the `Day N` label; if it is ever absent on
an in-window day the chip falls back to its date alone — a guard, not a design case.

## Open — none

**`priority` and `city` were the last two, and they have since parted company.** `priority` is still
planned-not-now (`P25.17`) — nothing orders by it, so it does not enter the DTO, and **the wishlist
orders by title**, which needs no question asked of anyone and is explainable on sight.

**`city` came back into the bin as `M14.11` and therefore enters the DTO**, which is the rule
working rather than bending: a field is carried the day something reads it, and the city axis is
that day. It stayed out for exactly as long as nothing grouped by it.

---

## Components — what is shared, and with what

**Written down because the sharing is the part that goes wrong.** `P15.2` is this repo's own
precedent: a second copy of a card's geometry is how two surfaces drifted apart once already.

**Free — already exists, travel adds nothing.** `AppHeader` is the entire top bar (back at 48 dp,
icon, name, subtitle, trailing slot) · `guardedUriHandler` behind `LocalUriHandler` for the Maps tap
· `LocalJarvisColors` · the catalog's single parameterised route.

**Shared across both tabs — one implementation, two callers.**

| Component | Itinerary | Wishlist |
|---|---|---|
| `TravelPlaceCard` — title, category icon, `type_label`, notes, address, Maps | in a timeline row | full width |
| `TravelCategoryIcon` | the card's badge | the card's badge, **and** the filter chips (icon + text) |
| `TravelChipStrip` — horizontal, single-select, scrolls the selection into view | the day strip | the filter strip |
| `TravelMaps` — the predicate, the `geo:` fallback, the button | on cards | on cards |

**`TravelChipStrip` shares mechanics, not appearance.** A day chip marks *where you are*; a filter
chip marks *what you are excluding*. Same scroll-and-select behaviour, two chip renderings passed in.

**Itinerary only.** `TravelTimeColumn` (role-driven) · the connector's dot and line ·
`TravelLodgingCard` · the day meta line.

**Screen level.** The trip card and its status pill · the segmented tabs.

**Two independent axes, and conflating them is the mistake this section exists to prevent:**

- **`item_type` decides the card's content** — `place` is the ordinary card; `transit` has
  `from_location → to_location` and no address; `note` has no address and **no Maps action**.
- **`role` decides *placement first*, then the time column.** `stay` and `continuation` have no
  moment, so they go to the day's pinned frame and never take a slot; `single`, `start` and `end`
  take slots, and only then does the 46 dp column ask which of them it is. **Placement before
  presentation** — reading it the other way round produces a time column with a case meaning "not
  actually on the timeline".

A single `when` over the pair is twenty branches for what is two small decisions, and every new
`item_type` or `role` would multiply it again.

**Promoted to `ui/apps/` — app-agnostic, and each has real evidence for it.**

- **`CompactPill`** — the small pill with a full-size touch target, moved to `ui/apps/AppPill.kt`
  **under its own name**. Travel is trying a **compact toggle in place of segmented tabs**, which
  turns memory's Formatted/Raw pill from a *latent* second caller into the actual one. **It already
  implements CLAUDE.md's two-part touch-target rule correctly** — an invisible 48 dp box,
  `indication = null`, a shared `MutableInteractionSource`, and the ripple moved back onto the
  clipped shape. Travel writing its own would reimplement exactly the rule this repo has half-missed
  twice. **So this is a promotion, not a new component**, and travel's view switch is *built from* the
  pill rather than being it. **Deliberately not named `AppViewSwitch`:** of its three callers only one
  is a view switch — the others draw a back pill (`‹ All files`) and a `Done` button, and
  `AppViewSwitch(text = "Done")` would be a name that lies. `MenuPanelScreen` already imports it
  across from `ui/apps/memory/`, which is a third caller's worth of evidence for the move.
- **The state notices** — the centred spinner, the "didn't answer" notice, the error-with-retry.
  **Two callers already exist**: memory has them private, travel needs all three. Extracted and
  migrated in `M14.0`. **The `Centred` duplication is a duplication of the name, not of the box**:
  memory's is `fillMaxWidth()` with 56 dp of vertical padding because it sits inside a `LazyColumn`
  item, the reader's is `fillMaxSize()` below the header, and each is right where it is. Collapsing
  them into one shared box would move a screen, which DG13 calls a defect — so **the shared notices
  take a `Modifier` and each caller passes its own centring**. Both private helpers still go.

**Everything else stays in `ui/apps/travel/`**, because its vocabulary or its content is travel's:
the place card, category chip, trip card, status pill, time column, connector, lodging card.

**`SegmentedSwitch`'s highlight slides between segments, which the mock does not do** (the mock
cross-fades each label's background in place, with no moving element at all). The owner's call over
the mock, recorded so a later reader with the mock open does not "restore" it.

**`TravelChipStrip` stays local, deliberately, and the reasoning is worth keeping.** Its mechanics
are generic and it has two callers — but both are travel's. *Two uses inside one app is evidence it
is well factored, not that it is shared vocabulary.* Promoting on that basis is how `AppCatalog`'s
three-way-drift failure gets reintroduced. It moves the day a second app wants a strip.

**`ui/components/` is decided by *kind*, not by *caller count* — the owner's rule, and it settles
three things this plan had been recording one at a time as exceptions.** `SegmentedSwitch`,
`BottomDrawer` and the wishlist's tab rail each went up on their first caller and each was written
down as a deliberate departure. **Three exceptions is the test being wrong, not three lapses.**

The test is what a thing *is*:

- **A generic interaction or layout primitive goes to `ui/components/` on sight** — tabs, buttons,
  switches, drawers, containers. It needs no second caller, because a second caller is not what
  makes it generic; the vocabulary is. Waiting for one only guarantees the second author writes a
  private copy first, which is `P15.2`'s failure with extra steps.
- **A specific component never goes**, however many callers it has. `TravelPlaceCard` has two and
  stays; the chips stay; `StatusChip` is already there but is hardwired to connection semantics and
  is not a model for anything.
- **`ui/apps/` is unchanged and still counts callers** — see `CompactPill` and the state notices
  above. That layer is *app chrome*, not a primitive: a thing every app happens to want is only
  known to be that once a second app wants it.

**`TravelChipStrip` stays put, and the new test does not move it.** Its mechanics are generic but
its name is not, and both callers are travel's — see below. Whether it is really a primitive under
a better name is a question for the day a second app wants a strip, not for this bin.

---

## Design gaps — parallel track, owned by the user

The mock draws one trip, mid-flight, fully populated, with no failures. Everything below is a state
the payload can produce that the mock does not show. **Each is designed before the build slice that
draws it.** Detail is given so each can be designed without re-reading the payload.

- **DG1 · Untimed and multi-day items — designed, bar the case that left.** `role` is `single` ·
  `start` · `end` · `continuation`, and `start_time` may be null on any of them. **`continuation` is
  no longer a time-column case at all**: it has no moment, so by the same argument that took lodging
  out of the slots it joins the day's pinned frame (DG3). The 46 dp column therefore answers four
  cases, not five. *Blocks `M14.3`.*
- **DG2 · The category system — now icons, and they are assets we do not have.** Eleven values —
  `restaurant · cafe · dessert · bar · market · sights · outdoors · shopping · lodging · transit ·
  other`. **Decided: a drawn icon replaces the text chip on the timeline**, shrinking it and
  distinguishing types faster; the wishlist keeps the word *with* the icon beside it. **`other` and
  `unsorted` merge into one `Other` group** — both mean "don't know" and no user can tell which
  applies — so it is eleven, not twelve.

  **The dependency is the constraint.** `app/build.gradle.kts` pulls `material-icons-core` only
  (~40 UI glyphs); `Restaurant`, `LocalCafe`, `Hotel` and the rest live in `material-icons-extended`,
  which this repo deliberately refuses — `D28` and the staged-chip work both record it. **So the
  icons ship as vector XML in `res/drawable/`**, the way `M8.0` brought in the app icons.

  **The mock supplies nine of the eleven, and translating them is mechanical rather than a redraw.**
  Each is stroke-only `<path>` data in a `0 0 24 24` box — `M L H V C A z` only, no fills,
  gradients, masks or clip paths — which maps one-for-one onto `VectorDrawable` `pathData` with
  `strokeWidth 1.9`, round caps and joins. The nine: `restaurant · cafe · dessert · bar · market ·
  sights · outdoors · shopping · transit`.

  **Colour is four families, not eleven tints**, and two are already ours: `outdoors` is `#5F8455` =
  **`Success`**, `transit` is `#5B7893` = **`Accent`**. The other two are new pairs — amber
  `#A6603A` over five food-and-drink categories (`restaurant · cafe · dessert · bar · market`), and
  purple `#8A6291` over `sights · shopping`. Backgrounds are the foreground at ~11–13 %.

  **The two the mock does not supply are decided:**
  - **`other` draws a pin**, authored, in **neutral grey with no colour family**. It is a real value
    meaning *classified and none of these*, so it earns a mark — but not one that implies a kind.
  - **`lodging` reuses the mock's own `stay` glyph and its neutral grey**, exactly as the mock draws
    it in the pinned frame. It is the one category with no tint, deliberately.

  **Sizes and slots differ by surface, and the difference is real.** On a card the glyph is 15 dp
  inside its own 26 dp rounded-square chip (radius 8) filled with the category's tint, in a slot
  left of the title. On the wishlist's filter chips (`M14.7`) it is the same 15 dp but **inline with
  the label, with no chip**, and dimmed to ~72 % when that filter is inactive.

  **Do not copy the mock's fallback.** Its lookup silently resolves an unknown category to
  `transit`, so a mis-keyed value would render as a blue bus rather than failing visibly. That is an
  accident of its code, not a rule.

  **A null category draws the neutral pin, not nothing** — reversing an earlier call. `other` and
  a null category say the same thing, and no reader can tell *looked and gave up* from *never
  looked*; drawing one of them as a hole in the row was a distinction the payload does not
  support. **A `note` still carries no badge**, because it is not a place and has no kind to
  name — so the absent-badge layout case survives, with one occupant instead of two. **Settled at
  `M14.5`, and the answer reversed once inside that slice: a note draws a glyph after all — but not
  a badge.** It was first settled as *no mark at all*, on the reasoning that a required title leaves
  nothing for one to add; the owner then took the note-container mock's `1c` glyph, a page with its
  corner turned up, and put it **bare in front of the title** — no 26 dp chip, no category tint.

  **The two are different marks and both rules hold at once.** `resolveBadge` still answers `null`
  for a note, so the *badge* case still draws nothing and still has its one occupant; the note glyph
  is drawn by the card beside the title, not by `TravelCategoryIcon`, and says *this row is a
  remark* where a badge would have claimed a kind it does not have. The ragged left edge survives in
  a milder form — a note's title is indented past a bare glyph rather than a chip — and is accepted.
  *Blocks `M14.3`, `M14.7`.*
- **DG3 · The day's pinned frame — redesigned wholesale by the frame-library mock, and most of what
  this entry used to say is superseded.** Pinned above the timeline as **fixed chrome under the date
  strip** — that part stands, and the reason stands with it: the hotel address stays reachable at any
  scroll position. Everything about *what a row is* changed.

  **One row model, one or two cells, five tones.** A row holds one cell normally and **two side by
  side for a handover**, split by a hairline — **dashed** when the right cell is a cliff, solid
  otherwise. The tones are `stay · out · in · event · cliff`, and **the tone carries the meaning
  rather than the shape**: `out` is the only one with a background (a faint wash) and a muted name,
  because the bed you have left should recede; `in` is green with a full-ink name, because the bed
  you are going to is the live one; `cliff` is amber with a muted name; `event` takes the category's
  own colour. So a day mixing them stacks with no new rules.

  **Four contents on that one row.** A **stay** (`TONIGHT`, or `LAST NIGHT` on the final night, meta
  `night 3 of 5`) · a **handover** (`OUT` and `IN`, meta the check-out and check-in times) · a
  **cliff** (`NO BED` after a checkout with nothing following, or `NO STAY` for a day with no lodging
  at all) · a **multi-day event** (`ALL DAY`, `day 2 of 3`, from `days[].items` — on **every** day it
  covers, decided by having no clock position there rather than by its `role`; see `M14.6`).

  **Collapsed is 29 dp; expanded adds a label line, a name, and the note.** Three deliberate
  departures from the mock, all the owner's:
  - **Always collapsed by default**, including a lone row — the mock opens a solo row expanded
    ("density follows count"), and that is dropped.
  - **One row expanded at a time**, which the mock left open. Together with the above this **retires
    the height problem** that forced DG3's old degrade-with-count rule: at most one row is ever tall,
    so the arithmetic that made collapsing compulsory no longer applies and collapsing is now a
    default the user overrides by tapping.
  - **The note is outlined, not filled** — the same treatment the in-card note already took, so a
    stay's note and an event's note stay the same object in two places.

  **Four smaller departures, all the owner's, all recorded so a reader with the frame library open
  does not restore them.** The design drops a cell's glyph on a handover to buy width; **every bed
  case wears the lodging glyph instead**, so a bed row looks like one before it is read, and the
  directional arrows go — they said what the `OUT`/`IN` labels beside them already said. The
  design's **`Edit in chat` is not built** (`P25.13`, whose mechanism does not exist), leaving Maps
  as the row's only action, and **there is no collapse chevron** — the row is already the target.
  The **count moved off the label row onto a line of its own** under it, because beside the label it
  competed with the time and the Maps button and truncated; and that line says **`checkout tomorrow
  at 11:00`** rather than the design's `out 11:00`, which read as a time belonging to tonight when it
  belongs to tomorrow morning. On a handover, a cell with no count **reserves the line anyway**, so
  the two hotel names sit level either side of the split.

  **Two knowing exceptions to CLAUDE.md's 48 dp touch-target rule live in this frame, and both are
  recorded in the code.** The note slip is ~36 dp, and **a collapsed row is 29 dp** — the frame's
  primary interaction and its default state. The rule's remedy is *unavailable* rather than skipped:
  rows are stacked flush and each is itself a control, so an invisible 48 dp box would overhang its
  neighbours and swallow their taps, trading one row's reach for another's. Raising the band to 48 dp
  was considered and declined — the frame is fixed chrome, and three rows would cost ~144 dp of the
  day's scroll instead of ~87 dp. Both keep the rule's second half for free, since each band and slip
  *is* its drawn shape, so the press indication already lands on what was tapped.

  **`confirmation_code` is settled out for good.** This was the slice that might have wanted it;
  the design puts the **address in the note slip** (`address · notes`) and never draws the code. So
  nothing in this bin reads it and it stays out of the DTO — closing the loose end DG9 left open.

  **Check-in and check-out times have no defined field, and that is being fixed agent-side rather
  than designed around** (owner's call). A lodging row's `start_time`/`end_time` become check-in and
  check-out — the two columns already exist and already reach the payload, so this is a meaning and a
  constraint change, not a wire change, and both sides meet at the same two fields.
  *Blocks `M14.6`.*
- **DG4 · ~~The date strip's edge chips~~ — cut, not designed.** Out-of-window days are not shown,
  so the strip holds only numbered trip days. Kept numbered so the others do not shift.
- **DG5 · ~~The status pill~~ — settled, from the mock.** Four states: `during` → `Day 3 of 8` ·
  `before` → `in X days` (singular at 1; X is never 0, since a trip starting today reports `during`)
  · `after` → `Finished` · `undated` → `Someday`.

  **The mock's 7 dp mark is dropped — the owner's call, against the mock.** It draws a filled dot
  for `during` and a hollow ring for `before`; both go, and with them the dot device anywhere it
  would have followed. The four strings already say which state it is, and a mark that appears on
  two states out of four is a second, weaker way of saying it.

  **A finished trip fades in its badge alone.** The mock dims the whole card — surface, title and
  subtitle together — and that is **overruled**: the title reads exactly like every other title,
  and the muted pill is the only thing carrying that the trip is over.

  **Colours are derived, never fresh hexes**: the mock's `#5F8455` and `#5B7893` are already the
  `Success` and `Accent` tokens, so the pill's fills are those at 13 %, and both themes follow
  whatever the tokens do. **The mock is light-only**, which is why its exact foregrounds are not
  reproduced.

  **Pairs with DG6:** the pill carries the *state*, the card's subtitle carries the *facts*, so an
  undated trip shows `Someday` here and `No dates yet` there — never the same absence stated twice.
  The undated subtitle names no duration at all, rather than `0 days`.
- **DG6 · ~~The undated trip~~ — settled at its slice.** `start_date`/`end_date` null, `days: []`,
  `lodging: []`, `wishlist` populated; scheduling into it is refused agent-side, so this is
  long-lived, not transitional. **The card was already right** — `Someday` from DG5, `No dates yet`
  from `M14.1` — so what this settles is the screen under it.

  **It opens on the wishlist**, the only tab it has anything to draw in. **The itinerary tab stays
  reachable and says why it is empty**: the empty day's dashed panel one level up — a calendar
  glyph, `Nothing to schedule yet`, and `The days appear once this trip has dates.` The copy
  deliberately does not repeat `No dates yet` from two lines above it; DG5's pairing rule holds
  here too, with the pill carrying the state, the card's subtitle the facts, and this the tab's own
  emptiness.

  **The panel keys on `days` being empty, and no other trip can reach it.** Verified in the agent's
  `day_span`: it seeds its edges from `trip.start_date` whenever there is one, so a dated trip
  always contributes its own window and returns at least those days — and nothing anywhere trims
  days by `position`. A second, position-neutral wording was written for a finished trip and
  **dropped**, because a state the payload cannot produce is a string nobody can ever read.
- **DG7 · ~~No trip, and the failure states~~ — settled at its slice.** `trip: null` is legitimate
  and empty, not an error — the agent returns it explicitly rather than as a `404` for that exact
  reason.

  **The screen is the header, then one dashed panel where the trip card would sit** — an outline
  suitcase, `Nothing on the calendar`, and `When Jarvis opens a trip for you, it lands here.` **The
  subtitle is not the mock's**: there the panel carried a `Plan a trip` button, which does not ship
  (`P25.26`), and without both the state would be the app's only one-line empty state.

  **The mock's two copy levels collapse to one.** It draws `No trips yet` on a first run against
  `Nothing on the calendar` for a returning user, and **the payload carries no signal separating
  them** — nothing on this side knows whether a trip ever existed, and guessing would be inventing
  history.

  **The mock's `SAVED PLACES` section is not built, and cannot be** (`P25.27`): the agent selects
  the wishlist `WHERE w.destination_id = ?`, so a null trip has no destination to reach saves
  through and `wishlist` arrives empty. It groups by `city` besides, which the payload neither
  carries reliably nor groups on.

  **No tab row** — the toggle lives inside the trip card, and there is no card.

  **The three fixed elements under failure — the question this gate was opened for — were answered
  by `M14.1` and are unchanged**: the header always survives, and until a tile has ever arrived the
  notice takes the whole area beneath it. **The trap it names is what keeps the two apart**: a
  silent agent draws `Jarvis didn't answer` with a retry, a null trip draws a dashed panel with
  none, and neither borrows the other's words.
- **DG8 · ~~An empty day~~ — settled from the mock.** Every in-window day is on the strip, including
  ones with `items: []`, and such a day draws a **dashed-border panel**, centred: an outline icon, a
  title, a subtitle. **The copy turns on whether the day is today** — `Nothing planned for today` /
  `The day is wide open.` against `Nothing planned for 16 Apr` / `A free day — ask Jarvis to fill it
  in.` (the weekday is stripped there, unlike the day-meta line).

  **The day-meta line gets its own answer**, since it is derived from the items and would otherwise
  have nothing to say: it reads `Tue 14 Apr · 4 stops` normally, singular at one, and
  `Thu 16 Apr · nothing planned` when empty. It carries the **full** date including the weekday,
  where the chip carries only `Day 3` and `14 Apr`.

  **The dashed border is the state's whole argument** — it says *deliberately empty* where a blank
  space could not tell *nothing planned* from *failed to load*, and one of those would be a lie.

  **The mock's "Add something" button does not ship** (`P25.14`), and the state reads complete
  without it — **on the mock's own evidence**, not our assertion: the wishlist's empty state in the
  same file is title-and-subtitle with no control at all. The icon, title and subtitle are the
  finished state; the button was additive.
- **DG9 · The card — its note line, and the three shapes.**

  **The note line: tap to expand, one-line truncation collapsed.** Decided. Three rulings come with
  it. **The tap is offered only where it does something** — a note that already fits has nothing to
  expand, and Compose can tell us via `hasVisualOverflow`, so a dead affordance is avoidable and
  therefore not allowed (§7b).

  **The tap is the note's container, and on an ordinary card that is ~36 dp — under 48 dp, knowingly.**
  The mock puts its handler on the note itself; a card-wide tap and a trailing chevron were both
  offered and declined. The slip's own padding takes a one-line note from ~19 dp to ~36 dp, which is
  still short of the bar, so this stays **a knowing exception to CLAUDE.md's 48 dp rule** — recorded
  here and in the code so a later reader does not take it for the rule being missed a third time. Two
  things make it defensible: the target is the card's full width, and no invisible box could grow it
  vertically without covering the title above and the address below, so it would steal area rather
  than add it. It settles the rule's second half for free: the slip *is* the drawn shape, so the
  ripple already belongs to it and there is nothing to move back. And the original worry about *"two
  tap targets, so the icon must consume its own"* never materialises — the Maps icon is in the footer
  row, outside the slip entirely.

  **Collapsed height is one line, except on a `note`, where it is three.** Decided, and the reason
  is the *card* rather than the note: a `note` has no place, so it draws no address line and no Maps
  action, and the room those occupy on every other card is free. Three lines spend it on the only
  content a note has. The mechanism is identical everywhere — same overflow test, same tap, one
  constant that differs by `item_type`.

  **The note is housed on a paper slip — `1d` of the note-container mock, with all four corners
  rounded.** Warm amber stock, a hairline amber rule, 11 dp radius. **The mock's one squared corner
  is dropped, the owner's call**, so nothing else has to explain why a single corner is sharp;
  recorded because a later reader with `1d` open would otherwise restore it. **Colours are derived,
  never fresh** — the same rule DG5 ran on, and it pays out twice here: the slip's rule is
  `WarningBorder` *exactly* (`#DCAF5E`) and its stock is `WarningSurface` to within a rounding step.
  They are aliased under travel's own names rather than used as `warning*`, because a note is not a
  warning and the borrowed name would read as a defect. Only the ink is new: `#6A5A3C`, deliberately
  **not** `OnWarningSurface` — that is a banner's emphatic voice, and this is a paragraph.

  **On a `note` item the whole card is the slip.** The card's own stock and rule become the amber
  pair, and the note text then sits plainly on it rather than in a slip inside a slip. **This is what
  settles the tap target**, which was the awkward part of the earlier ruling: *the note's container is
  what you tap* — the amber slip inside an ordinary card, and the card itself when the card is the
  slip. On an ordinary card that lifts a one-line note's target from ~19 dp of bare text to ~36 dp of
  slip, and on a note card it clears 48 dp outright, so the exception recorded below now bites in one
  place instead of two.

  **What a `note` actually is, since an earlier reading of it here was wrong and drove a ruling that
  has now been removed.** It was recorded as "its whole content *is* the note, so collapsed to one
  line the card is nearly blank", and neither half holds. Agent-side a note's **title is required**
  (`tools/travel/itinerary.py`: *"a {kind} needs a title"*), and `notes` is optional extra text
  carried identically by all four `item_type`s. A note is *a titled thing on a day that points at no
  place* — a to-do or reminder — and it is also the **fallback type**: anything scheduled that does
  not resolve to a place and is not a stay or a leg lands as one. So a note card is a place card
  minus the address and the action, which is what leaves it the room above.

  **The three shapes.** `place` is the ordinary card. `transit` swaps the mono address line for a
  `from_location → to_location` pair — **the one genuinely new element**, drawn nowhere in the mock
  or the repo. `note` is title and text alone. **And an action only exists on `place`:** `maps_url`,
  `lat` and `lng` all hang off `place`, which is null on transit and note, so those two have no Maps
  button rather than a hidden one. Also `confirmation_code`, which is in the payload and appears
  nowhere in the mock — undrawn, it leaves the DTO. *Blocks `M14.5`.*
- **DG10 · The wishlist as one filtered list.** The mock's bucket grid was drawn for a pile spanning
  three trips; ours arrives scoped to one, where eleven categories over ~5–25 places leaves most
  buckets holding one. **Decided: one flat list under a horizontal category filter strip** — the
  itinerary's own skeleton, so both tabs read alike. Needs: the filter chip in both states (sibling
  of the day chip, but the day strip's solid `#1C1815` selection may be too heavy for a filter), and
  the card, which gains `type_label` under the title. *Blocks `M14.7`.*
- **DG11 · The wishlist empty state.** The mock has one, but its copy leans on the "hidden saves"
  concept, which is unbuildable — the payload carries only this trip's wishlist. Needs new copy.
  *Blocks `M14.7`.*
- **DG12 · The filter strip's second axis — city — settled from the mock, and not the shape this
  gate proposed.** For a country destination holding several cities, *where* beats *what kind*.
  **Two stacked chip rows is the failure mode**, and the gate's own answer to that was one row with
  a leading control switching its axis. **The mock does something else and it is better**: a **tab
  row above the chip row**, both visible at once — bare labels with a 2.5 dp underline on a hairline,
  which is a lighter weight than a chip and so does not read as a second chip row. Nothing switches
  axis, so neither axis is ever hidden behind the other, and the count on each chip can mean *within
  this city* instead of *across all of them*.

  **The row is `All`, then the cities alphabetically, then `Anywhere` — and that is two departures
  from the mock, both the owner's, both taken on glass.** The mock leads with `Anywhere`, its bucket
  for saves carrying no city, and has no all-cities tab at all: every tab narrows, so **no tab shows
  the whole list**, and the least-filed saves outrank a view of everything. So `All` leads and means
  every save, the placeless included, matching the chip strip's own `All` directly below it;
  `Anywhere` keeps its meaning but moves to the tail, and appears only when something is in it.

  **The rail is drawn when two of its tabs would narrow to different things, which is not the same
  as "two cities".** `All` narrows nothing by construction, so a trip whose every save sits in one
  city gives `All` and that city the same list — a control that cannot change what you see, and the
  dead affordance §7b forbids. But **one city beside some placeless saves is three different
  lists**, and a city count alone would hide the rail and strand those saves with no way to reach
  them. So the count is of groups that hold something: `cities + (1 if any placeless)`, and the rail
  needs two. Most trips are one city and nothing else, and draw nothing.

  **Switching city keeps the category only if the new city carries it**, and otherwise falls back to
  `All` — a filter that survived into a city with nothing under it would show an empty list the user
  did not ask for, under a chip the strip does not even draw there.

  *(Previously struck through as cut with `P25.18`; that line no longer exists — the work came up
  into the bin as `M14.11`. Blocks it.)*
- **DG15 · The "now" line in today's timeline.** A marker showing where in the day you currently
  are, drawn between rows. Only ever on the day that `is_today`. Needs: its form, and what it does at
  the ends — before the first item, after the last, and on a day whose items are all untimed and so
  have no clock positions to sit between. **Designed at its slice, not now** (owner's call).
  *Blocks `M14.9`.*
- **DG14 · ~~Marking *today* in the day strip~~ — settled from the mock, and the objection recorded
  here was based on a misreading.** It is **not** a dot at the chip's corner that changes colour. It
  is a **concentric ring around the whole chip**: a 2 dp gap in the page colour, then a ~1.5 dp ring
  of the ink at 46 %, and **the ring is identical whether the chip is selected or not**.

  **That dissolves the objection rather than answering it.** The complaint was that one dot carried
  two unrelated facts and changed colour to do it. In fact **selection is the fill** and **today is
  the ring's presence** — two marks, one fact each, and neither borrows the other's channel. The
  mock's own note says why the gap is what does the work: a darker border would vanish into the dark
  selected fill, and a ring without a gap would read as the unselected chip's own hairline.

  All three combinations therefore draw cleanly: today-and-selected is dark fill plus ring,
  today-unselected is light fill plus ring, selected-not-today is dark fill and no ring.
  **This does not reopen DG5** — the status pill still carries no mark, because there the four
  strings already say the state and a mark would be a second voice. Here the chip's text says only
  which day it is, so *today* has nothing else saying it.
- **DG13 · ~~The shared state notice~~ — settled: unchanged.** `M14.0` is a **pure move**. Memory's
  spinner, "didn't answer" notice and error-with-retry are lifted as they are, and any visual
  difference in memory afterwards is a defect, not an improvement. `P25.8`'s better-loading-state
  complaint stays memory's own later work, and stays unbundled from this: its skeleton-rows remedy
  assumes a file listing, which a shared component cannot have without becoming a thing each app
  configures.

---

## Slices

### T0 · The docs, before the code — `independent`, scope `docs`

**No checklist box of its own**, because what it produces *is* the `M14` entry.

**Goal.** Record the bin where the docs own it, so no code lands against an unwritten plan.

**Files.** `docs/JARVIS_APP_CHECKLIST.md` · `docs/JARVIS_APP_ARCHITECTURE.md` ·
`docs/design/apps.md`

**Done when.** `M14.0`–`M14.10` and `B8` sit under Stage 25. `P25.12`–`P25.19` sit under Stage 25 with their reasoning in **§9**, not §10 —
they are planned work, not "may never be built". ARCH §9, Stage 25 carries the bin's reasoning. `apps.md` no longer claims the
second app restores the three deletions, since it does not.

### M14.0 · Shared app chrome, before travel needs it — `after T0`

**Goal.** Lift the state notices out of memory so travel does not become a fourth copy.

**Files.** `ui/apps/AppNotice.kt` · `ui/apps/AppPill.kt` · `ui/apps/memory/MemoryScreen.kt` ·
`ui/apps/memory/MemoryReaderScreen.kt` · `ui/menu/MenuPanelScreen.kt`

**Done when.** The centred spinner, the "didn't answer" notice and the error-with-retry live in
`ui/apps/`, and **both** memory screens use them — deleting both private `Centred` helpers, whose
two different boxes become a `Modifier` each caller passes. **`CompactPill` moves too**, out of
`MemoryScreen.kt` and into `ui/apps/AppPill.kt` **under its own name**: it is already public and
already carries the correct 48 dp box + moved-ripple implementation, so travel inherits that rather
than rewriting it, and `MenuPanelScreen` stops importing across into `ui/apps/memory/` to get it.
**Memory's behaviour is unchanged**; this is a move, and the only permitted visual
difference is whatever DG13 deliberately asks for. Verified on glass in the memory app, since that
is the app this slice can break. DG13 first — and *declining* DG13 is a valid answer that makes this
a pure refactor.

### M14.1 · The tile appears and the trip is real — `after M14.0`

**Goal.** The whole path end to end at its smallest: catalogued, declared, tapped, queried,
rendered. Proves the relay works for a second namespace before any of the screen exists.

**Files.** `ui/apps/AppCatalog.kt` · `data/apps/TravelDto.kt` · `ui/apps/travel/TravelScreen.kt` ·
`ui/apps/travel/TravelViewModel.kt` · `scripts/fake_agent.py` · `test/…/ui/apps/AppCatalogTest.kt`

**Done when.** A travel tile draws when the agent declares it, and opens on a screen with the
`AppHeader` and the trip card, from the real payload. **The card's two lines are `destination` as
the title, then `dates · duration · destination_name`** — narrow name over broad context. The mock
draws a trip *name* on that first line, which the payload has no field for; `destination` takes its
place, and the mock's own subtitle rule survives intact, since it already drops the region when it
repeats the title. **`destination_name` is suppressed when it equals `destination`**, since an
untitled trip carries the destination's name in both and would otherwise say "Portugal / 2–5 May ·
4 days · Portugal". Duration is kept though derivable, because it is the one thing the dates do not
say at a glance. **An undated trip's subtitle is `No dates yet`** and names no duration.

**Two deliberate departures from the mock, both the owner's, both recorded so nobody restores them.**
The app bar's subtitle is the catalog's static **"Everything Jarvis planned for you"**, not the
mock's `Tokyo 2026 · 12–19 April` — trip facts there would state twice what the card beneath states
once, and a line about *data* would be a claim there is a trip when `trip: null` is legitimate. And
the status pill's dot is dropped in every state (DG5).

**The subtitle line is a row, not a `Text`.** The mock puts the Itinerary/Wishlist toggle on it,
beside the dates; `M14.2` builds that toggle, so this slice lays the row out to receive it rather
than leaving `M14.2` to restructure the card.
**The card reads dates but never a clock, which is what keeps `M14.9` separate.** `Day 3 of 8` is
`position` and `day_number`, computed agent-side in the trip's timezone; `in X days` is arithmetic
over `start_date` and **`trip.today`, both of which are in the payload**. So this slice needs no
device clock at all, and `M14.9` is left owning the things that do: the "now" line, the conversion
through `trip.timezone`, and the re-fetch on resume. **Accepted until then:** the payload is a
snapshot, so an app left open across midnight in the trip's timezone keeps reporting the old
`in X days`. Bounded — it needs the app open across a date boundary — and `M14.9` is the fix.

**`fake_agent` declares `travel` and answers `tile`**, with a fixture carrying what a real trip will
not: an undated trip, a null trip, an item crossing midnight, an empty day, a place with no
`maps_url` — *this is what makes every later slice verifiable locally, and nothing else supplies it.*
**The three failure states land here, not later** — loading, agent-timeout and error, drawn with
`M14.0`'s shared notices. They cost this slice almost nothing and they are what makes it *shippable*:
the relay not answering is the likeliest thing to happen in local development, and a screen with no
branch for it blanks. A timeout must already be distinguishable from an empty answer on the first day
there is a screen at all.
`AppCatalogTest`'s shipped-catalog pin reads `{memory, travel}` deliberately. The DTO declares **only
fields something reads**. `AppCatalog.kt`'s comment about restoring the disabled rendering is
corrected to match ARCH's decision, since this is the slice that makes it stale. DG5 first.

### M14.2 · The view switch, the strip, and the day — `after M14.1`

**Goal.** The skeleton both views hang from, and the ordering that makes a day a schedule.

**Files.** `ui/apps/travel/TravelScreen.kt` ·
`ui/apps/travel/TravelChipStrip.kt` · `ui/apps/travel/TravelModels.kt` ·
`test/…/ui/apps/travel/TravelScheduleTest.kt`

**Done when.** The view switch is **the mock's own two-label track, not `M14.0`'s `CompactPill`** —
this reverses an earlier call. `CompactPill` shows one word and flips on tap (memory's Formatted/Raw);
the mock shows *both* words at once with the active one lifted on a pale track, so the inactive
destination is always legible. A one-word pill would hide half the control's meaning, and on a
two-tab screen that is the wrong trade. **`M14.0`'s promotion is unaffected** — it stood on
`MenuPanelScreen` already importing the pill across from `ui/apps/memory/`, which was a real second
caller regardless of what travel does. It still buys back fixed height on a screen already spending
~330 dp of 908 above the scroll, and **it sits on the trip card's second row**, which `M14.1` built
as a Row for exactly this. `TravelChipStrip` lists every in-window day —
`outside_window` filtered out — and scrolls the selection into view. The day opens on `is_today` when
`position` is `during`, otherwise the first. Items are ordered **as a schedule** — by the time each
occupies *that* day (an `end` at its arrival, a `start` at its departure),
**untimed items excluded entirely** — by a pure function unit-tested with no Compose. *(The v2 mock
moved untimed items off the timeline into a drawer, superseding the earlier "untimed sort last"
rule: an item with no time is not late in the day, it is not on the clock at all. The drawer itself
is `M14.10`.)* Selected day survives rotation and
process death. **Rows are deliberately minimal here — time and title** — so the ordering is provable
before any card exists. DG8 first.

### M14.3 · The place card — `after M14.2`

**Goal.** The card both tabs will use, built once.

**Files.** `ui/apps/travel/TravelPlaceCard.kt` · `ui/apps/travel/TravelCategoryIcon.kt` ·
`ui/apps/travel/TravelTimeColumn.kt` · `test/…/ui/apps/travel/TravelBadgeTest.kt`

**Done when.** The timeline draws real cards: title, category icon, `type_label`, notes and address.
**The icon is the card's own, in both tabs** — no slot, no flag — so the card is literally identical
wherever it is placed. The icon resolves through the documented fallback, and an unclassified place
draws **none** without leaving a hole. `TravelTimeColumn` renders all four role cases. **The card takes no
itinerary-specific parameter** — the timeline supplies the time column and connector *around* it, so
`M14.7` can place the same card full-width with nothing to strip out. Badge resolution and the
role→time mapping are pure and unit-tested. DG1, DG2 first.

### M14.4 · The Maps action — `after M14.3`

**Goal.** The one action a card gets.

**Files.** `ui/apps/travel/TravelMaps.kt` · `test/…/ui/apps/travel/TravelMapsTest.kt`

**Done when.** `maps_url` opens through `LocalUriHandler`, so `guardedUriHandler` covers a missing
handler. A pure predicate admits `https` only; the `geo:` fallback is **constructed** from `lat`/
`lng` with `Locale.ROOT`, never parsed from a string. The button is absent — not disabled — when
neither is available, **which is every `transit` and `note` item**, since both have a null `place`
and the URL hangs off it. **Icon only**, so: a content description, and the 48 dp target on an
invisible box with the ripple moved back onto the icon — *both* halves of CLAUDE.md's rule, which has
been half-missed twice before. The truth table is unit-tested off-device. `ui/richtext`'s allowlist
is not touched.

### M14.4b · The card that runs off the day — `after M14.4`

**Goal.** A journey spanning midnight looks like one thing crossing two days, not two things.

**Files.** `ui/apps/travel/TravelPlaceCard.kt` · `ui/apps/travel/TravelTimeColumn.kt`

**Done when.** An item's card says which edge of the day it continues past. From the mock: an
**arrival** (`role = end`) loses its **top** border and fades in from above, with the extra top
padding that makes room for the fade; a **departure** (`role = start`) loses its **bottom** border
and fades out below. A `single` is unchanged, bordered on all four sides.

**Why it is its own slice rather than part of `M14.4`.** The time column and the rail already carry
the cross-day story — the `±1` marks and the stub of line above an arrival's dot — and they were
provable without touching the card. The container is the same story told a third way, and it is the
only part that changes a card's *shape*: the seam `M14.3` protects, where the timeline supplies the
time column and connector **around** an unmodified card, is the thing most at risk here. **A fade
that reaches into the card is the first thing in this bin that would make the card know it is on a
timeline** — and `M14.7` puts that same card in a flat list, where a top border missing for a
reason that does not exist would be a defect. Whatever this slice does must therefore be supplied
from outside the card, or be a parameter the wishlist can leave alone.

**Not deferred, and it was never assigned.** It is written down here because it fell between
`M14.5`'s content variants and `M14.6`'s pinned frame and belonged to neither, which is how a
drawn thing silently never ships.

### M14.5 · The transit and note cards, and the expanding note — `after M14.4`

**Goal.** The two content variants, and the note that opens.

**Files.** `ui/apps/travel/TravelPlaceCard.kt` · `test/…/ui/apps/travel/TravelCardTest.kt`

**Done when.** `transit` shows `from_location → to_location` where the address goes; `note` shows
neither address nor Maps — **which is why this lands after `M14.4`**, since "no Maps button" asserts
nothing until some card has one. **Branching is on `item_type` only** — the time column is untouched, which
is the proof the two axes stayed separate. The note line truncates and expands on tap, **the
tap offered only when the text actually overflows** — collapsed at one line everywhere and **three on
a `note`**, which has the room because it draws no address and no action (DG9) — with the Maps icon
consuming its own tap. Expanded
state survives recomposition and list recycling. `confirmation_code` stays out of the DTO: nothing
here draws it, and `M14.6` is the slice that may want it.

**A one-sided transit leg is guarded, not designed.** `from_location` and `to_location` are
independently nullable, so a half route is expressible today; the client draws whichever endpoint it
has, with no dangling arrow. That is a guard against a state the payload should not be able to
produce, and the fix belongs agent-side — `P25.22`. DG9 first.

### M14.6 · The day's pinned frame — `after M14.3`

**Goal.** What has no moment reads as the day's frame, not as its first stop — and a day where one
bed ends and another begins reads as one handover rather than two unrelated facts.

**Files.** `ui/apps/travel/TravelDayFrame.kt` · `ui/apps/travel/TravelPlaceCard.kt` (the note slip
becomes shared) · `data/apps/TravelDto.kt` · `test/…/ui/apps/travel/TravelFrameTest.kt`

**Done when.** The frame draws in **fixed chrome under the date strip** — outside the scroll, so it
stays reachable at any position — with no time, no dot and no connector, and **nothing in it ever
appears as a slot**. It draws DG3's one row model over four contents:

- a **stay** on every night it covers — `TONIGHT`, or `LAST NIGHT` on the final one, meta `night N of M`
- a **handover** as one row of two cells when a checkout and a check-in fall on the same day
- a **cliff** — `NO BED` beside a checkout with nothing following, `NO STAY` on a day with no lodging
- a **multi-day event** — `ALL DAY`, `day N of M`, derived here

**Nights are `start_date`..`end_date - 1`, and the checkout day is its own thing** — a 2→5 May
booking is three nights and a checkout, not four days, which is why the naive span arithmetic is
wrong and why the `OUT` cell exists at all.

**An event reaches the frame on every day it covers, and it is the *times* that decide, not the
role.** Reading only `role = "continuation"` was a real defect, found on staging: the agent tags a
three-day event `start · continuation · end`, so taking the middle one alone dropped its first and
last days from the frame — and being untimed they were already excluded from the timeline, so they
appeared **nowhere at all**. A two-day event has no continuation whatsoever and vanished entirely.
So the rule is *no clock position on this day*: a continuation always, plus a `start` or `end` day of
an item carrying no times. **The overnight flight is the counter-case** and the reason times decide
it — its two edges each have a real departure and arrival, so it stays a timeline row. A `single`
untimed item is neither: one day's unscheduled errand is `M14.10`'s drawer, which this narrows to
exactly that.

**A span of one draws no count.** `day 1 of 1` is arithmetically true and useless — `ALL DAY` already
says a single-day event — so the count needs a total of two. That covers the legitimate case (no
`end_date`) and the contradictory one (equal dates on a continuation, which the agent cannot emit).
A count whose position falls outside its own span draws nothing either: **a guard, not a design
case**, because a count is the one thing on that row nobody can check by eye, so wrong is worse than
absent.

**One fix rode along, and it belongs to `M14.3`/`M14.4b` rather than here.** The time column's
day-offset mark was hardcoded `±1`, so a leg landing two days out claimed its arrival was tomorrow.
It was *uncomputable* until this slice put `start_date`/`end_date` in the DTO for the night
arithmetic — now it is derived, and a three-day leg reads `±2`.

**Collapsed at 29 dp, always collapsed on arrival, one row expanded at a time.** Expanding shows the
label line, the name, and the note — **the timeline's own note slip, outlined**, extracted from
`TravelPlaceCard` rather than reimplemented, and consuming its own tap so it never toggles the row.
Maps is the row's only action: **`Find stays` does not ship** (`P25.15`) and neither does the
design's `Edit in chat` (`P25.13`, whose mechanism does not exist) — and **a cliff row must read
complete without a button**, which it does, since the amber alert and `3 nights still unbooked` are
the whole statement.

**A day with none of the four shows no frame at all.** **The day-meta line counts stops, so nothing
in the frame is counted** — a rest day under a hotel and a festival still reads as having no stops,
which is true, and `stopCount` already excludes continuations.

Row and cell construction is pure and unit-tested off-device — the night arithmetic, the handover
pairing and the cliff detection are where this slice can be wrong. DG3 first.

### M14.7 · The wishlist tab — `after M14.3, M14.4`

**Goal.** One list of saved places, narrowed by category in place.

**Files.** `ui/apps/travel/TravelWishlist.kt` · `test/…/ui/apps/travel/TravelWishlistTest.kt`

**Done when.** A single scrolling list under a `TravelChipStrip` of `All` plus one chip per category
present, with counts; tapping filters **in place**, so there is no second destination, no back
control of ours, and back still leaves the app. **Cards are `TravelPlaceCard` with no parameter at all** — same card, same icon, only the
surrounding timeline removed. If it needs one to work here, `M14.3` got the seam wrong. **Order is by title** — not the payload's order, and not
`priority`, which waits for `P25.17` because nothing yet establishes it means the owner's own
ranking rather than something inferred. Filtering and ordering are pure and unit-tested. DG2, DG10,
DG11 first.

### M14.8 · The two states only travel has — `after M14.2`

**Goal.** The two empty states the payload can produce, neither of which is an error (§7b).

**Files.** `ui/apps/travel/TravelScreen.kt` · `ui/apps/travel/TravelViewModel.kt` ·
`test/…/ui/apps/travel/TravelUiStateTest.kt`

**Done when.** `trip: null` and `undated` each render distinctly, and **neither can be confused with
the agent-timeout `M14.1` already draws** — "nobody answered" and "you have no trip" are one branch
apart and only one of them is ever true. Undated opens on the wishlist rather than an itinerary it
cannot have. The full state mapping is unit tested, including that no failure path can reach an empty
state. DG6, DG7 first.

### M14.9 · Time grounding — `after M14.3`

**Goal.** The screen stays true as time passes, and gets its clock from the right place.

**Files.** `ui/apps/travel/TravelViewModel.kt` · `ui/apps/travel/TravelItinerary.kt` ·
`test/…/ui/apps/travel/TravelTimeTest.kt`

**Done when.** **Three sources of time are kept straight, and conflating them is the whole risk.**
*Which day is today* is the agent's, computed in the trip's timezone — `is_today`, `day_number`,
`position`, `trip.today` — and is never recomputed here. *"In X days"* is arithmetic over
`start_date` and `trip.today`, both in the payload, so it needs no clock at all. *The "now" line*
does need the device clock, and **must convert through `trip.timezone`** or it is hours wrong exactly
when you are abroad, which is when it is read.

**The payload is a snapshot**, so the screen re-fetches on resume; left open across midnight in the
trip's timezone, today would otherwise point at yesterday and the strip would open on the wrong chip.
The date arithmetic is pure and unit-tested, including the rollover. DG15 first.

### M14.10 · Untimed items — the pill and the drawer — `after M14.3`

**Goal.** The items with no clock position, off the timeline and reachable.

**Files.** `ui/apps/travel/TravelUntimedSheet.kt` · `ui/components/BottomDrawer.kt`

**Done when.** An `N more` pill sits beside the day-meta line when the day has any, and opens a
bottom sheet listing them. **The pill and the sheet land together** — neither ships without the
other. **The rows reuse `TravelPlaceCard` unchanged**: the v2 mock draws them a step smaller with a
bare dot for the category chip, and **that difference is not kept**. The timeline supplies the time
column and connector *around* the card, so a card in the drawer is already missing nothing a card on
the timeline has — shrinking it would have been the only difference between two renderings of one
thing, which is what `P15.2` warns about. DG9's card work covers it.

**`dayEmpty` is unchanged, and that reverses an earlier call in this file.** The empty panel was to
be suppressed on a day holding only untimed items; on glass the opposite is right. The panel stands
in for the **timeline**, which such a day genuinely has none of, and *nothing planned* stays true
beside a drawer — those items are on the day, just not planned for an hour of it. The pill is drawn
from the same list, so the panel never appears alone on a day that has something.

**The meta line drops its clause on such a day** and is the date alone. There is no honest count:
*nothing planned* is already said by the panel three lines below, and `0 stops` reads as a figure
that failed to arrive. So `dayMetaText` deliberately does **not** read `dayEmpty` though both turn
on the same count — the panel is about the timeline, the line is about what the day holds.

### M14.11 · The wishlist's city axis — `after M14.7`

**Goal.** On a destination spanning several cities, *where* a save is becomes as easy to narrow by
as *what kind* it is — without either axis hiding the other.

**Files.** `ui/components/TabRail.kt` · `ui/apps/travel/TravelWishlist.kt` ·
`data/apps/TravelDto.kt` · `test/…/ui/apps/travel/TravelWishlistTest.kt`

**Done when.** DG12's tab row sits above the existing chip row, both visible. `TravelWishlistItemDto`
grows `city`, which nothing has read until now. The rail runs `All`, the cities alphabetically, then
`Anywhere` when anything is placeless, and is drawn only when two of its tabs would narrow to
different things — DG12 has the reasoning and the cases. The chip strip is computed **within the
open tab**, so its counts say *here* rather than *anywhere*, and switching tab keeps the chosen
category only if the new one carries it. All of it is pure and unit-tested off Compose: which tabs
exist, what each narrows to, the category's survival across a switch, and — swept across a worked
rail rather than asserted tab by tab — that **no tab is inert**, every one after `All` landing
strictly between one entry and all of them. *Worked, not property-based:* it walks every tab of one
built rail, so it pins the consequence for that shape and does not quantify over arbitrary ones.

**A bucket is a closed set of three, not a nullable city.** `All` and `Anywhere` would both be a
null city, and the rail needs both at once; written as `All | City | Placeless` the third state
cannot be confused with the first, no combination of fields can express a tab that is two of them,
and the filter is an exhaustive `when` the compiler checks.

### M14.12 · Day tags in the frame — `after M14.6`, **agent-first**

**Goal.** What kind of day this is, said before anything booked on it — a name, and a description
when there is one.

**Files.** `data/apps/TravelDto.kt` · `ui/apps/travel/TravelDayTags.kt` ·
`ui/apps/travel/TravelDayFrame.kt` · `scripts/fake_agent.py` ·
`test/…/ui/apps/travel/TravelFrameTest.kt`

**`days[].tags` is a *new* agent-side field**, on the `feat/travel-day-tags` branch of
`roiguri/jarvis-agent` — written, reviewed and green there, not yet merged or deployed. **The agent
reaches staging first, and that is the wire rather than a preference:** the branch as first written
sent `tags` as bare strings, and a client declaring objects fails to parse the **whole tile**, so the
two shapes cannot overlap in time — the field is not additive the way an unread one would be.
`fake_agent` is what makes the slice buildable before then, and **nothing else on this screen is
touched**, so landing late costs the rest of the bin nothing.

**Two things the review of that branch settled, and they are why the DTO looks as it does.** The
shape is `{entry_id, title, notes}` rather than a bare string, because a name alone cannot be tapped,
cannot carry its description, and cannot tell one tag spanning three days from three tags sharing a
name. And a **titleless tag is dropped agent-side** rather than sent — `update` could once convert a
place-backed row into a tag, whose title lives on the `places` row, yielding `tags: [null]` and a
client that fails to parse the tile; the invariant is now enforced on the write path, with the
rendering path degrading to a missing tag rather than a crash. **So the client needs no guard of its
own**, and should not grow one: `title` is non-null in the DTO deliberately.

**Done when.** The chips sit **inside the frame, above its rows**, with a rule between them when
there are rows — the mock's T3, chosen by the owner over a row per tag (T1), a tinted header band
(T2) and a footnote under the rows (T4). *The reason it wins is scale: a tag is the one thing here a
day can carry several of, and chips are the only one of the four that holds any number of them
without the frame growing a line of chrome per tag.* Tapping a chip opens its description below the
row; tapping it again closes it; opening another switches. Selection is **keyed to the day**, like
the frame's own expanded row, so moving along the strip resets it rather than carrying one day's
open tag onto a day where it is a different tag.

**One scrolling line, not a wrapping block** — the owner's call on glass, and it reverses this
slice's first build. Wrapping spent a whole 48 dp line per overflow, so six tags cost three lines
and ~144 dp of fixed chrome before a single booking appeared; scrolling costs 48 dp for any number
of them, which is what stops a heavily tagged day from eating its own timeline. **It reuses
`TravelChipStrip`** — the date rail's and the wishlist filters' scaffold, third caller, no second
implementation of scroll-to-selection. Reopening a description scrolls its chip back into view; the
trade is that tags past the fold must be found by scrolling, which is cheap because the count is
whatever the owner wrote rather than something the screen must total up.

**The description reuses `TravelNoteSlip` outright, always open.** It is already the outlined slip
the design draws here — same border, same ink, same corner — and the *note*'s tap-to-expand is
deliberately not taken: a tap inside a tap is two gestures for one disclosure, and the chip is
already the first one. So the slip is passed `expanded = true` and `canExpand = false`, which is the
existing API saying exactly that, not a new mode.

**Every chip answers the press, including one with no description — and it spends the tap closing
whatever was open.** This too reverses an earlier call in this file, which made such a chip inert on
a §7b reading: a control that does nothing should not invite the touch. On glass the opposite is
right, and for a §7b reason of its own. *Chips read as a set*, so one refusing the press reads as
broken rather than as empty — the honesty problem moves rather than disappearing. Closing is a real
effect whenever anything is open, which is the only state where the row has something to undo, and
it makes one rule cover every chip instead of two rules the owner has to tell apart by pressing.
**A tag with no description is still never drawn selected**, because selected means *this is the
description you are reading*, and there is none.

**The frame now draws for tags alone.** It returns early on no rows today, and a day carrying a tag
and no bed or event would otherwise show nothing at all — which is the commonest tag case, not an
edge one, since a tag says what kind of day it is precisely when little is booked.

**48 dp is met, not excepted.** The chip is ~22 dp of drawn pill inside an invisible 48 dp box, with
the ripple moved back onto the clipped shape — `CompactPill`'s own implementation, which this bin
already inherits. **The frame's 29 dp exception does not extend here** and must not be read as
licence: that one stands on rows being stacked flush so a taller box would swallow its neighbour's
taps, and chips have no neighbour above or below to steal from. The box also absorbs the padding the
mock's chip row draws, so meeting the bar costs the frame ~5 dp rather than 22 — and once the strip
scrolls it costs that **once**, however many tags the day carries.

**`TravelNoteSlip` grows a `gapAbove`, defaulted to what it draws today.** The one caller that needs
it is this one, and the reason is structural rather than cosmetic: the chip's 48 dp box already hangs
~13 dp of slack over the slip, so the slip's own 8 would be a second gap measured from the box's edge
rather than from the chip you can see. Every other caller hangs the slip under *text*, which has no
such slack, so the default stands and nothing else moves.

**`fake_agent` carries a tag on a day with a frame and one on a day without**, plus a tag with no
description, a two-day tag under one `entry_id`, and six on one day for the scroll — none of which
staging can be relied on to hold.

**And every day declares `tags`, empty where it has none**, which is what the agent sends
(`tags.get(date, [])`, always present). The fixture originally left the key off on quiet days, which
exercised only the client's own default and never the shape actually on the wire — and it is the
*untagged* day that has to keep looking untouched. `during` is deliberately tagless throughout, so
one whole trip proves the screen is unchanged where nothing is tagged, while `before` interleaves
the two, which is the case that matters when stepping along the date strip.

**The rail goes to `ui/components/` on its first caller**, per the kind test above — a tab row is a
primitive, not travel vocabulary. It is text and an underline over a horizontally scrolling row,
and it knows nothing about cities. **Two things in it are worth not rediscovering.** Its rail is
sized by an intrinsic rather than `fillMaxWidth`, because a scrolling row hands its children an
unbounded width and `fillMaxWidth` against an unbounded constraint fills nothing — the underline
measured to zero and silently never drew. And it carries **no indication at all**: a tab has no
fill or outline to ripple onto, so any indication is a bare rectangle over text, which is the very
block of ink CLAUDE.md's second half exists to prevent. The 48 dp box stays; the feedback is the
selection changing weight, ink and rail on one frame.

**What `city` actually holds was settled from the agent's source, not guessed** — full reasoning in
ARCH §9, Stage 25. In short: the payload sends `COALESCE(w.city, p.city)`; `wishlist.city` is a
deliberate free-text **override** that nothing back-fills and the travel skill never asks for, and
`places.city` is Google's locality. So the axis draws Google's value in practice — correct on the
country destination it exists for (`Lisboa`, `Porto`), wrong on a big-city one where wards become
several tabs for one city. **The owner accepted that**, the remedy being an instruction to the agent.

**The client therefore does no equivalence guessing of any kind.** It groups on the string it is
sent, exactly as the agent's own `wishlist list` already does. Two spellings of one city would be
two tabs, and that is the owner's to correct at the source — a client that folded `Lisbon` into
`Lisboa` would be inventing an equivalence nobody gave it.

Local against `fake_agent` for every slice, which is why its travel fixture lands in `M14.1` rather
than at the end.

**Staging is required before merge.** The real agent is the only place the payload's actual shape is
proven, and this bin is built entirely against a contract neither repo enforces.

**Staging can walk the trip-level states, and that was not obvious.** `GET tile` answers with the
*active* trip, and which trip is active is one instruction to Jarvis away — so `during`, `before`,
`after` and `undated` are all reachable there rather than only in `fake_agent`. Staging therefore
holds **four trips**: a dense mid-flight one, an undated one, one not yet started, and one finished.

**The mid-flight trip is deliberately awkward**, because it is the one payload that has to exercise
most of what the client parses: two lodgings that overlap a multi-day continuation (so the day's
frame draws more than one card), an overnight flight landing on Day 1 from outside the window, a day
with `items: []`, untimed items, a transit and a note, a place with no `maps_url`, a place with a
null `category`, and a wishlist spanning several categories including a null one. **Its destination
is deliberately far off the device's timezone** — a small offset lets a client that ignores
`trip.timezone` pass by eye, which is the exact bug `M14.9` exists to prevent.

`fake_agent` keeps its own fixture regardless: it is fast, offline and deterministic, and a slice
should not need staging to be in a particular state to be built.

---

## At close — what must outlive this file

This plan is deleted at close, and three things in it are **invariants, not scaffolding**. They go
to `docs/design/apps.md` as *"The travel app, as the second one"*, beside the memory section — the
same move every prior phase made:

- **`item_type` decides content; `role` decides placement, and only then the time column.** The
  thing a later reader would otherwise collapse back into one `when`.
- **What has no moment is the day's frame, not a slot** — and that covers *both* a stay and an
  all-day continuation. It arrived as a rule about lodging and turned out to be a rule about time.
- **One card, two tabs** — and the seam that keeps it true: the timeline supplies the time column
  and connector *around* the card rather than inside it.
- **A null category draws no chip, while the wishlist files the same place under `unsorted`** —
  because a heading is compulsory and a chip is not. This looks like an inconsistency and is not.

And **the two-layer promotion test** belongs in that doc's **directory rule** section instead, since
it is about where client code lives and not about travel:

- **`ui/components/` takes a generic primitive on sight** — tabs, buttons, switches, drawers,
  containers. Decided by *kind*, never by caller count. `SegmentedSwitch`, `BottomDrawer` and the
  wishlist's tab rail all arrived this way, on their first caller.
- **`ui/apps/` takes app chrome on a second caller's evidence, never on the first's** — `CompactPill`
  and the state notices — which is the test `TravelChipStrip` was kept local by.

**The rule arrived by being got wrong three times**, each recorded as its own exception before
anyone noticed they were the same one. That history is the argument for the rule and is why it is
stated as two tests rather than one.
