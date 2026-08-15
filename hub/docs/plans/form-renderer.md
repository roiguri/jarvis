# P21.3 — the `form` renderer

Eleven slices, plus an optional tail — ten planned, and `7a` which the renderer turned up. Reasoning lives in ARCH §9 (Stage 21) and `docs/design/blocks.md`;
this file is the slicing and nothing more, and is deleted when the bin closes.

The design is Claude Design project `9e8f2146-d1f6-48ed-9511-d23fdf626786`, file
**`Jarvis Chat - Blocks.dc.html`**, section *"Lifecycle — log-a-set block"* — K0 · K1 · K2 · K3 · K5 ·
K6 · K7. There is **no K4**; the design says why (*"cancelled has no meaning for a form"*). Every
user-visible string below is quoted from there, never invented.

---

## Slice 0 — Record the settled taxonomy in ARCH

**Goal.** The eight taxonomy decisions become doc *before* they become code. ARCH §9's `P21.3`
paragraph currently describes the taxonomy as the undecided part of the work — so writing the models
first would leave the highest-authority doc contradicting the code it governs.

**`blocks.md` is deliberately not touched here, and not until slice 9.** It holds *invariants* — what
must stay true and what breaks if it changes — and an invariant written before the code exists is a
guess. ARCH records the decision, which is settled now; `blocks.md` records what the decision turned
out to mean, which is settled only at the close. **This works because the plan file outlives every
slice** and is deleted only after slice 9, so nothing discovered along the way is lost in between —
each slice that learns something a later reader needs writes it *here*, and slice 9 moves it.

**Files.**
- `docs/JARVIS_APP_ARCHITECTURE.md` — §9 Stage 21's `P21.3` paragraph: the taxonomy as settled, with
  the reasoning for each call. Its prior-art passage stays; what changes is that the question it poses
  now has an answer

**Done when.** ARCH §9 states the taxonomy and why each call went the way it did; **no `CONTRACT.md`
edit** (generated); no `blocks.md` edit; no code.

**Depends on.** independent

---

## Slice 1 — Generalise the block-action machinery

**Goal.** The tap/render machinery `confirmation` ships with is block-generic in everything but its
names and one member. Make that true in the code before a second kind needs it. No behaviour change:
the confirmation card draws H0–H7 exactly as it does today.

`ConfirmationRenderState.Locked(outcome: ConfirmationOutcome)` is the one genuinely kind-specific
member — `confirmed|cancelled|expired` is confirmation's vocabulary, not blocks'. It generalises to
`Resolved(serverState: String)`, each card mapping the raw string to its own vocabulary, which is what
lets `form` carry `logged|expired` through the same type. **The pinned trade-off in
`confirmationOutcomeFor`'s KDoc — an unrecognised state folding into `EXPIRED` — moves with the
mapping, unchanged.**

**Files.**
- new `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/BlockActionState.kt` — `BlockTapState`,
  `BlockRenderState`, `blockRenderState(state, localTap)`, moved out of `ConfirmationBlockCard.kt`
- `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/ConfirmationBlockCard.kt` — consumes the
  generic types; keeps `ConfirmationOutcome` and its own `Resolved` → outcome mapping
- `android/app/src/main/java/com/jarvis/app/ui/chat/ChatViewModel.kt` — `confirmationTapsFlow`,
  `confirmationTaps`, `confirmationTimeoutJobs`, `tapConfirmation`, `CONFIRMATION_AWAITING_GRACE_MS`,
  `CONFIRMATION_AWAITING_TIMEOUT_MS` become block-generic
- `android/app/src/main/java/com/jarvis/app/ui/chat/ChatComponents.kt` — `MessageRow`'s
  `confirmationTapState` parameter becomes `blockTapState`
- `android/app/src/main/java/com/jarvis/app/ui/chat/ChatScreen.kt` — the per-row plumbing
- renamed: `android/app/src/test/java/com/jarvis/app/ui/chat/blocks/ConfirmationRenderStateTest.kt`
  → `BlockRenderStateTest.kt`; `android/app/src/test/java/com/jarvis/app/ui/chat/`
  `ChatViewModelConfirmationTapTest.kt` → `ChatViewModelBlockTapTest.kt`

**Done when.** The full Android suite is green and the confirmation card behaves identically across
all eight of its states on glass.

**No fact currently pinned by a test may stop being pinned** — which is a different bar from *no
assertion changes*, and the difference is the whole of this slice. `Resolved` carries a raw string
where `Locked` carried an outcome, so every assertion naming it changes shape; that is the change,
not a symptom of one. What must not happen is the four assertions covering confirmation's own
vocabulary — `confirmed`/`cancelled`/`expired`, and an unrecognised value folding into `expired` —
quietly becoming assertions about a string passing through. That fold is a recorded trade-off against
a version-skewed hub, and its test is what makes it pinned rather than incidental. So the vocabulary
gets its own test against `confirmationOutcomeFor`, which widens to `internal`: module-scoped, visible
to the test source set, invisible to everything that ships. **Whether that function belongs in the
data layer instead** — interpreting the contract's per-kind `state` vocabulary is arguably a model
concern, and it would then be public for a real reason rather than for a test — is left to slice 2,
which is already taking this file apart, and the new test is what would prove such a move changed
nothing.

**Depends on.** independent

---

## Slice 2 — Extract the shared block chrome

**Goal.** Five composable groups sitting private inside `ConfirmationBlockCard.kt` (798 lines) are
block *grammar*, not confirmation-specific — and the design says so for each: K1 is *"the same
awaiting line as H1, naming this block's action"*, K2's row is identical, K3 is *"the same footer
grammar as H3 — glyph, chip, verb"*, K5 shares H5's dashed rule and hollow glyph. Move them out
**before** a second card needs them, so the move is provable against the confirmation card alone. No
behaviour change.

**Extract for the two consumers that exist — `confirmation` and `form` — and nothing more.** `card`
and `buttons` are not built and are not designed, so nothing here is shaped around a guess about
them; whatever they need is settled when they are built.

They land in `ui/chat/blocks/`, **not `ui/components/`**: both consumers live in this package, and
`ui/components/` is the cross-*screen* bin, where `JarvisPrimaryButton` is a full-width screen CTA —
a different job from a content-sized pill inside a chat bubble, which is the test `M15.4` already
applied to `JarvisTextField`. `ActionErrorStrip.kt` is the precedent: already generic, already outside
the card, and **not touched by this slice** — it needs nothing.

**Files.** Three, on three axes — container, control, resolution-time content.
- new `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/BlockCard.kt` — the card box (max
  width, shape, border width, surface) **and the container-level height interpolation between
  render-state branches**, which is what the form's collapse-on-submit needs too.
  `STATE_TRANSITION_DURATION_MS` becomes a shared token here rather than staying private: it already
  times both the height interpolation and the error strip's fade, and a second card redeclaring its
  own `180` is how one timing becomes two
- new `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/BlockPill.kt` — **the tappable
  primitive alone.** `ConfirmationPill` is the one place in this codebase that implements CLAUDE.md's
  paired touch-target rule correctly — the 48 dp box carrying the target with `indication = null`, the
  clipped shape carrying the ripple off a shared `MutableInteractionSource` — and a rule this repo has
  broken twice is worth inheriting rather than re-deriving. **Its containing `Row` does not come with
  it:** confirmation's is two right-aligned pills in cancel-then-confirm order and a form's is one
  full-width button, so a shared *row* would already fight the two kinds that exist. The primitive
  underneath fights neither
- new `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/BlockFooters.kt` — the resolved footer,
  parameterised on what actually varies (dashed rule · glyph · optional chip · verb and its colour);
  the label chip; the awaiting row and `PulsingDots`; the timed-out row and its clock glyph
- `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/ConfirmationBlockCard.kt` — consumes them,
  keeping what is genuinely its own: `ConfirmationOutcome` and its mapping (**including the pinned
  unrecognised-state trade-off in `confirmationOutcomeFor`'s KDoc**), the confirm/cancel labels and
  their defaults, `ConfirmationActionButtons`' *arrangement* — order, destructive tint, commit-alpha
  dimming — and `"Expired - no answer"`
- **No `blocks.md` edit here.** The render-layer invariants land at slice 9, after every slice that
  could still change them has run — an invariant written mid-bin is a guess that later slices rewrite.
  What this slice owes a future kind is recorded *below*, in this file, and slice 9 is what moves it
  into the doc.
- `android/app/src/test/java/com/jarvis/app/ui/chat/blocks/` — whatever the extraction forces on the
  render-state test; **no assertion changes**

**What slice 9 must carry into `blocks.md` from this slice**, written here as it is learned and moved
there once the bin has stopped changing it.

*What a kind gets:* `BlockCard(modifier, errorStrip, content)` — the bordered surface, the
container-level height interpolation, **and the failure strip below it**; `BlockPill` — the tappable
primitive with both halves of the touch-target/ripple pair; `BlockResolvedFooter(verb, verbColor,
dashed, chipText?, glyph)`; `BlockAwaitingRow(tappedLabel)`; `BlockTimedOutRow()`.

*What a kind supplies itself:* its own prose or rows, its own action-row arrangement and count, any
tonal styling, its own glyph, and the vocabulary the footer never interprets.

**The error strip moved into the container, which this slice did not set out to do.** It was going to
stay with the confirmation card, but the strip is not drawn *inside* the card box — it sits below it,
inside an outer column, and it is held one render past the state that produced it so its exit
animation still has something to draw. That hold is subtle enough that a second kind would have
re-derived it wrongly or not at all, and the strip is already the design's own example of chrome that
"carries to any block type we add later". Leaving it behind would have meant duplicating the one part
of the container a new kind is most likely to get subtly wrong.

Stated once so it is not mistaken for settled: **the shared set is proven against two kinds, not
four.** The title-and-body pair stays unextracted here because it has one consumer. Whether any of
this fits `card` or `buttons` is not examined and not designed for — that is answered when they are
built.

**Done when.** The Android suite is green with no assertion changed; `ConfirmationBlockCard.kt` holds
only confirmation-specific drawing; the confirmation card is unchanged on glass across H0–H7,
including the height interpolation between states and the dashed rule on expiry; and what the doc owes
a later kind is written down here, ready for slice 9 to move.

**Depends on.** after slice 1

---

## Slice 3 — The wait starts at the tap, not the `202`

**Goal.** A tap draws nothing until `POST /v1/actions` answers. The card holds `Live`, both pills stay
`clickable` and fire their ripple, and the ViewModel silently drops the second tap — so a control
visibly responds to a finger and does nothing. Against a local hub that window is milliseconds and
invisible; behind a stalled link it is seconds, which is how it was found on glass. **The waiting
state covers both halves of the wait — the request in flight and the agent thinking — because the
reader cannot tell them apart and does not need to: whichever one fails, the error strip says so.**

**This is the one deliberate behaviour change in the machinery work**, which is why it is its own
slice rather than folded into slice 1 or 2, and why it needs its own pass on glass.

`Committed` is set **at the tap**, before the POST, and the grace starts there rather than at the
`202`. A fast resolve still goes straight to resolved with no dots; a slow one now shows the dots it
should. `Success` becomes a no-op for state, since the work already happened. **Every failure path
must cancel the pending grace and timeout jobs** — they cannot dangle today because nothing starts
them until after success, and that stops being true here.

**The cost, accepted:** a tap that fails now draws a commit — and past the grace, the dots — before
reverting to live buttons and an error strip. A state is shown that turned out not to have happened,
which today cannot occur. It is judged worth it because the reversal never happens silently: the
buttons return at the same instant the strip explains why, so the sequence reads *waiting → couldn't
send, here are your buttons back*. Leaving them gone is not an option — a failed tap must stay
retryable (architecture §4).

**No `blocks.md` edit.** It already claims *"on tap the buttons commit immediately (inert, no layout
change, no second action)"* — today an overstatement, and true once this lands. The code is catching
up to the doc, which is the sign the design always intended this.

**A commit is never taken back faster than it can be read — found on glass, and not in this slice's
original shape.** With the retraction accepted in principle, a *fast* failure turned out to be
unreadable in practice: the only thing that changes between live and committed is the untapped
control's opacity, so a refusal landing a few frames after the tap dimmed one button and undimmed
it. One button blinking, which reads as a fault in the app rather than as an answer. So a failure
arriving inside the grace window cancels the promotion and **waits out the rest of the window**
before showing the error, giving the commit a legible beat; a failure arriving later settles at
once, since the dots have already been up. It needs no constant of its own — a commit is shown for
at least as long as it takes to decide whether to draw the dots. **A resolution is deliberately
exempt**: that moves the card forward rather than taking anything back, and delaying it would slow
the only path every tap actually takes.

**This is a second instance of `P17.7`'s family — a state shown for less time than the eye can
parse — and the first one anybody has fixed.** `P17.7` itself (dots flashing when a resolution lands
just past the grace) is untouched here and still open, but the shape of the remedy now exists in the
codebase: a minimum display duration for a transient state. Worth saying so in `blocks.md` at the
close, so whoever picks up `P17.7` finds a pattern rather than a blank page.

**Files.**
- `android/app/src/main/java/com/jarvis/app/ui/chat/ChatViewModel.kt` — `Committed` and the grace move
  to the tap; the failure paths cancel both jobs. **`blockTapInFlightFlow` is expected to become
  dead** once the `Committed` guard fires synchronously at tap time and covers the same double-tap —
  delete it if so, and keep it only if a race proves it still earns its place
- `android/app/src/test/java/com/jarvis/app/ui/chat/ChatViewModelBlockTapTest.kt`

**Done when.** A tap commits the buttons with no layout change before any network answer; the dots
appear 250 ms after the *tap*; a fast resolve still never draws them; a failed or refused tap cancels
its grace and timeout, reverts to live buttons, and shows the strip in the same frame; no tap is ever
accepted and dropped. **`P17.7` is re-read, not deleted** — its boundary flash survives, now measured
from the tap.

**Depends on.** after slice 2

---

## Slice 4 — The contract: the `form` taxonomy, `logged|expired`, `values` on the action

**Goal.** Grow `form` from `fields: [{field_id, label}]` into a taxonomy a renderer can draw, and give
the action path a way to carry what was typed. Hub-side only; nothing renders it yet.

```
FormField   { field_id: str, type: Literal["text","number"], unit: str|None,
              default: str|float|None }
FormRow     { label: str, fields: list[FormField] }              # >= 1
FormPayload { callback_id: str, title: str, subtitle: str|None,
              rows: list[FormRow], submit_label: str = "Submit" }
FormBlock   { kind: "form", state: Literal["logged","expired"]|None, summary, payload }

ActionRequest { message_id, action_id, values: dict[str, str|float|None]|None }
ActionUpdate  { …, values }                                      # relayed unchanged
```

`fields` is **replaced** by `rows`, not carried alongside (§7c). Nothing produces a form today.

**No SQL migration:** a block rides as a JSON blob on `messages`, and `bot_updates.payload` is TEXT
JSON, so neither change touches a column.

**Files.**
- `backend/jarvis_app_backend/messages/models.py` — the models, and **the two rules are enforced
  differently on purpose**, because `blocks.md` prefers structure over a validator: *"a
  `model_validator` would move a guarantee the type system already makes into code that has to be
  right."*
  `default` agreeing with `type` is **structural** — `FormField` is a discriminated union on `type`
  (`TextField{type:"text", default: str|None}` · `NumberField{type:"number", default: float|None}`,
  `Field(discriminator="type")`), the same tagged-union technique `Block` itself uses, so
  `{type:"number", default:"sixty"}` is unrepresentable rather than caught. `unit` on a multi-field
  row is **the one genuine `model_validator`**, on `FormRow` — it constrains fields against each
  other and no type can express it. `ConfirmationPayload` needed neither, which is why this is worth
  writing down rather than looking like an inconsistency.
  Also `ActionRequest.values` (its docstring's *"No `values` field here"* is now wrong and goes)
- `docs/JARVIS_APP_ARCHITECTURE.md` — §5's `POST /v1/actions` bullet, *"A `values` field for submitted
  form data arrives with the `form` renderer, which is the only thing that would read it"*, becomes
  false **the moment this slice lands**, not at the end of the bin. It is the exact twin of the
  `models.py` docstring above and retires in the same commit, so the contract and the doc that
  describes it never disagree
- `backend/jarvis_app_backend/bot/models.py` — `ActionUpdate.values`
- `backend/jarvis_app_backend/bot/db.py` — `enqueue_action_update` stamps `values` from the same
  transaction as `block_kind`/`callback_id`
- `backend/jarvis_app_backend/routes/actions.py` — `_validate_tap`'s `form` branch (the reserved
  `"submit"`, alongside `confirmation`'s reserved pair). **It enforces two separate rules and so
  needs `values` threaded into it from `post_action`, widening its signature past
  `(block, action_id)`:** the form-only key strictness (no unknown key, no missing declared key) and
  the cross-kind rule that a non-`form` tap may carry no `values` at all.
  `_declared_action_ids`' docstring already says `form` declares none — that stays true
- `docs/CONTRACT.md` + `docs/contract_version.txt` — regenerated via `scripts/export_contract.py`,
  never hand-edited
- `backend/tests/test_messages.py`, `test_actions.py`, `test_bot_updates.py`, `test_contract_drift.py`

**Done when.** The backend suite is green; a `form` with `rows` round-trips; **each of these is a
422** — a `default` disagreeing with its field's `type` · a multi-field row with a unit-less field · an
unknown key in `values` · a declared `field_id` missing from `values` · `values` on a `confirmation`
tap · a `state` outside `logged|expired` · a second interactive block on one message; and `values`
reaches `GET /bot/v1/updates` unchanged.

**Depends on.** after slice 0

---

## Slice 5 — A producer: the `fake_agent` demo, and the Track B handoff

**Goal.** Nothing can be verified without something that sends a form. `fake_agent` gains the local
producer; the real agent gets its handoff **now** rather than at the end, so staging is not the first
time `jarvis-agent` sees this.

**Files.**
- `scripts/fake_agent.py` — a `/logset` slash demo beside `/confirm`: sends the workout `form`, reads
  `values` off the action update, PATCHes `logged`, and sweeps `expired` on the same TTL timer
- `backend/tests/test_fake_agent.py`
- the handoff prompt for the `jarvis-agent` repo — send a `form`; route on `block_kind`; read `values`
  (every declared key present, `null` for blank); PATCH `logged`; PATCH `expired` for a `callback_id`
  the store has never seen

**Done when.** `/logset` in the local dev loop produces a block the hub accepts and the phone shows as
the unknown-block chip (its renderer arrives in slice 6); `test_fake_agent.py` covers send → action
carrying `values` → PATCH `logged`, and the TTL sweep to `expired`; the handoff prompt is written and
shown to the user before slice 7 needs it.

**Depends on.** after slice 4

---

## Slice 6 — The card, server-state only: K0 · K3 · K5

**Goal.** Decode `form` on Android and draw the three states that come from the hub's own `state` —
open, logged, expired. No tapping yet, so this is provable from a fixture alone.

**Files.**
- `android/app/src/main/java/com/jarvis/app/data/model/Block.kt` — `FormBlock`, `FormPayload`,
  `FormRow`, `FormField`; a `BlockSerializer` decode branch and a `serialize` branch
- new `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/FormBlockCard.kt` — drawn inside slice
  2's `BlockCard`, with K3's and K5's footers from `BlockFooters.kt` and the `Log workout` button as
  a full-width `BlockPill` rather than a new control — **if that needs a variant 1b did not expose,
  the pill's seam is wrong and it is fixed there.** **The input boxes are local to this file and do
  not reuse `JarvisTextField`** — that is onboarding's *labelled* field,
  where these are 44–52 dp unlabelled boxes with the unit outside them; `M15.4` ruled on this exact
  shape, *"a different job, not a different skin"*
- `android/app/src/main/java/com/jarvis/app/ui/chat/ChatComponents.kt` — the `when (block)` branch the
  compiler now forces open
- `android/app/src/test/java/com/jarvis/app/data/chat/BlockDecodeTest.kt`,
  `android/app/src/test/java/com/jarvis/app/data/cache/MessageCacheBlockTest.kt`, new
  `android/app/src/test/java/com/jarvis/app/ui/chat/blocks/FormRenderStateTest.kt`

Three renderer rules, each derived from the design's own settled strings rather than added to the
payload:
- **A row collapses by writing each filled box as its value and its own `unit`, joined with ` · `.**
  That yields `8 reps · 60 kg`, `10 reps · 42.5 kg`, `22.5 kg` and `plank 3×45s`. Expired replaces
  the whole value with a single `—`, keeping the row name.
  **This deviates from the mock, which draws `8 × 60 kg`, and the deviation is the point.** An
  operator asserts a relationship between two values that only holds in one domain — reps and kilos
  multiply where a systolic and a diastolic do not, and no renderer can tell those apart. Keeping
  only the trailing unit also discarded exactly what the hub's mandatory-`unit`-per-multi-field-row
  rule exists to preserve, which is the contradiction that surfaced it: the contract calls the units
  load-bearing and the renderer threw them away. **The `·` collision with the subtitle's own
  separator is accepted**, not overlooked — one glyph joining two things on one card, against an
  operator that is wrong outside the gym.
- **`subtitle` is agent-supplied and carries the domain noun; the renderer appends the state suffix.**
  `"4 exercises"` is vocabulary only the producer can write, so it cannot be composed from
  `rows.size`; ` · tap a field to log`, ` · sent`, `` and ` · not logged` are pure state. The same
  agent string is what K3's resolved chip reuses.
- **A number field filters input rather than validating it.** The keyboard is numeric and a keystroke
  that would make the value unparseable is refused, so no field-level error state is needed — the
  design draws none, and inventing one is out of scope. An emptied field holds `null`.

**Done when.** K0 draws the rows with editable fields, unit suffixes and the button `Log workout`; a
number field cannot be typed into an unparseable state and an emptied one holds `null`; K3 draws the
check glyph, the `4 exercises` chip and the verb `logged`; K5 draws the dashed rule, `Expired -
nothing logged` and `—` in every value slot — **the plain hyphen is house style, not a typo to fix:
the confirmation card already ships `Expired - no answer`**; a malformed `form` still
degrades to `UnknownBlock`; theme tokens only, `sp` typography, every field's touch target ≥ 48 dp
**with press feedback moved back onto the drawn shape** (CLAUDE.md's paired rule — check both),
landscape intact.

**Depends on.** after slice 2, slice 4

**What it turned out to mean — for `blocks.md` at the close.** The shared chrome held under a second
kind, but not untouched, and both changes are render-layer invariants rather than incidents:
`BlockPill` gained `fillWidth` because the drawn stadium and the tap box must be one rectangle in
*both* directions — a full-width target around a label-width shape is the same defect as a
label-width target under a full-width shape; and the check and expired glyphs left the confirmation
card for `BlockFooters.kt`, where **the expired ring takes no colours**, because expiry is the block
system's own state and has no kind's vocabulary to tint it, while the check takes two because the
tint says *which kind of affirmative*. The cross stayed private — only a kind that offers a negative
can reach it. **What a kind still supplies itself** is now proven rather than predicted: its outcome
vocabulary, its own glyph if it has one the system does not, and its content rows.

**Deliberate divergences from the mock, so nobody later reads them as drift.** The card ships at
`BlockCard`'s 330 dp / 18 dp rather than the form mock's 344 dp / 16 dp — a second kind sitting a
hair wider than the first reads as a mistake in the thread. The submit pill keeps `BlockPill`'s
14.5 sp rather than the mock's 15 sp, for the same reason. Row hairlines use `borderCard`, which
collapses the mock's `.07` row rule and `.08` footer rule onto one token. An editable row is ~6 dp
taller than the mock's, because a 48 dp touch target around a 38 dp box cannot be had for less.

**And one honesty gap this slice could not close from the render layer.** K3 draws its row values
from the block's `payload`, which carries what the agent *proposed* — the hub records a resolution
as a `state` and never as data, and the submitted `values` live only on the `bot_updates` row, which
is deleted the moment the agent acks it. So a `logged` card is right only while this device still
holds the draft in composition; restored from history, or opened on a second device, it draws the
agent's guesses under the word *logged*. The mock cannot see this — its K3 values happen to equal
K0's defaults. It is a §7b problem and it is the hub's to fix, not the card's.

---

## Slice 7 — Submit: `values` on the wire, K1 · K2 · K6 · K7

**Goal.** The tap that carries a payload. Everything here is slice 1's generic machinery with one new
argument, plus the four live-only states.

**Files.**
- `android/app/src/main/java/com/jarvis/app/data/actions/ActionsApi.kt` — `values` on
  `ActionRequestBody` and the `post` signature
- `android/app/src/main/java/com/jarvis/app/ui/chat/ChatViewModel.kt` — the block tap carries `values`
- `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/FormBlockCard.kt` — submit wiring; K1's
  collapsed rows above slice 2's awaiting row, K2's timed-out row from the same file, K6/K7 through
  the already-generic `ActionErrorStrip`. **No new chrome should be needed here** — if a state wants
  something 1b did not expose, that is a seam 1b got wrong, and it is fixed there
- `android/app/src/test/java/com/jarvis/app/ui/chat/ChatViewModelBlockTapTest.kt`

**Done when.** Submit collapses each row to its joined value and removes the button, so a second
submit is impossible, under `Sent ` + **Log workout** + ` - waiting for Jarvis` — **the shipped
string, hyphen included, drawn by slice 2's shared row with nothing form-specific added.** The
design writes that line with an em dash and the neighbouring expired line with a plain hyphen; the
shipped card normalised both to a hyphen, and this bin keeps that rather than splitting the dash
style across two rows of one card. The POST carries **every**
declared `field_id`, `null` for a blank one; timeout draws `Jarvis hasn't answered` and offers no
retry, values still visible; offline draws `Can't send while offline — nothing was queued` with no
retry; send-failed draws `Couldn't send - nothing was logged` **and no `Retry` either** — see below;
**both failures leave the
card live with every typed value intact** — the one place this differs from confirmation, because here
the payload is the user's own work; and a real resolution over SSE beats any local tap state.

**Corrected before the code: K7 gets no `Retry`, against what the mock draws.** This line originally
said `with Retry`, quoting the mock faithfully; the mock is wrong here and the codebase already knows
it. `ActionErrorStrip` records the reversal and why — a retry replaying a saved `action_id` beside
controls that are still live and can pick a *different* one is two affordances that can disagree,
found on a device when a tap on Cancel sent the stale Confirm. **A form makes that strictly worse
rather than merely repeating it:** the retry would replay the values captured at the failed tap while
the live button sends whatever is in the boxes now, so a user who corrects a number after the failure
has two controls that submit different payloads and no way to tell which is which. The live submit
button is the retry, exactly as the live pills are for a confirmation. Recorded here rather than
quietly built the other way, because the mock is the source for every string in this bin and a
deviation from it has to be visible.

**Depends on.** after slice 3, slice 5, slice 6

**What it turned out to mean — for `blocks.md` at the close.**
- **The shared chrome held with nothing added**, which is what slice 2 claimed and this is the first
  slice that could test it. K1, K2, K6 and K7 are the shared rows with a form's own collapsed values
  above them; the only per-kind strings are the two error messages.
- **`values` must be built as a `JsonObject`, and this is an invariant rather than a style choice.**
  `protocolJson` sets `explicitNulls = false`. A map of nullable values loses exactly the keys the
  hub requires — `null` means *seen and left empty*, absence is refused — so the natural modelling
  turns every partly-filled submission into a `422`. The same object is what keeps `8` from
  re-encoding as `8.0`, which is the promise the handoff makes to the agent.
- **Nothing stores a payload to replay.** A failure returns the card to live controls the user may
  then edit, so the retry is a fresh tap carrying fresh values. Proven on glass: a submit after a
  failed one carried the corrected numbers, read back off the agent's own log.
- **A positive outcome proves delivery; an expiry proves nothing.** `logged`/`confirmed`/`cancelled`
  can only exist because the agent PATCHed them, and it can only have done that after pulling the
  action update — which carries the values inline, so receipt of the tap *is* receipt of the
  content. `expired` is ambiguous by construction between *nobody tapped* (the agent's own TTL
  sweep) and *you tapped and the agent had forgotten the form* (the unknown-handle rule). Both are
  honestly served by `Expired - nothing logged`, and neither the hub nor the app can tell them
  apart. **A reader will assume this is symmetric.** It is not.
- **And what a resolved card does *not* promise.** `logged` is the agent's word. The hub relays and
  never decides; the app cannot verify the claim and does not try. Slice 7a fixes *which values*
  are shown — it does not, and cannot, make `logged` mean a record exists somewhere.

**A third dev-loop trap, for the same list as slice 9's other two.** Reaching the offline pre-flight
on this rig needs **Tailscale off *and* flight mode on**. Either alone leaves a validated link, so
`isOnline()` truthfully returns true and the tap lands on `Failed` instead: flight mode alone was
already recorded as a trap, and dropping Tailscale alone additionally kills the `adb reverse` tunnel
the app talks through, so the hub becomes unreachable while the phone stays online.

---

## Slice 7a — The hub records what was submitted, so a resolved form is a receipt

**Goal.** Close the gap slice 6 found: `logged` draws the agent's `default`s rather than what was
typed, everywhere but the device that typed it and only until that process dies. ARCH §9 holds the
decision and why the two alternatives were refused; this is the how.

**Numbered `7a` rather than renumbered into the sequence.** Twenty-six cross-references in this file
point at slices by number, and the renumber pass earlier in this bin already missed two that were
line-wrapped. A letter costs nothing and moves nothing.

**Files.**
- `backend/jarvis_app_backend/messages/models.py` — `values: dict[str, str | int | float | None] |
  None = None` on `FormBlock`, beside `state` and **not** inside `FormPayload`. Same union as
  `ActionRequest.values`, including its documented `bool`→`int` coercion — one vocabulary for the
  submitted value, declared once
- `backend/jarvis_app_backend/routes/bot.py` — the send route refuses a `form` block that arrives
  carrying `values`. **This is the new rule and it needs its own error**, not a generic 422: the
  agent is being told the field exists but is not its to write, which is a different mistake from a
  malformed one
- `backend/jarvis_app_backend/routes/actions.py` — **two things.** The write, inside `post_action`'s
  existing transaction and beside `enqueue_action_update`, from the dict `_validate_tap` just
  checked — **never a second read**, since a re-read could disagree with what was validated, the
  same reasoning `enqueue_action_update` already documents for `block_kind` and `callback_id`. And
  a second refusal beside the existing `already_resolved`: a tap naming a block that already has an
  **unacked action update queued** is refused `already_pending`. See *the race* below
- `backend/jarvis_app_backend/messages/db.py` — the block-JSON update this needs; `update_message_blocks`
  today takes a `state` and only a `state`
- `docs/CONTRACT.md`, `docs/contract_version.txt` — regenerated, never hand-edited
- `android/app/src/main/java/com/jarvis/app/data/model/Block.kt` — `values` on `FormBlock`. Carry it
  as `JsonPrimitive` per field rather than a typed number: the hub promises a whole number stays
  whole (`8`, not `8.0`), and only the raw literal keeps that promise through a re-encode
- `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/FormBlockCard.kt` — the precedence the
  card reads its row values through: **server `values` → local draft → `default`**. Server wins
  outright, for the same reason server `state` does
- `android/app/src/main/java/com/jarvis/app/ui/chat/ChatViewModel.kt` — `already_pending` is read
  the way `already_resolved` already is, off the `422`'s own `code`, and settles the tap as
  **`Awaiting`** rather than `Failed`. It is not a failure: it says the earlier tap landed
- tests: `backend/tests/test_actions.py`, `backend/tests/test_bot.py`,
  `android/.../data/chat/BlockDecodeTest.kt`, `android/.../ui/chat/blocks/FormRenderStateTest.kt`

**The race, found in review and folded in rather than tracked separately.** `post_action` refuses a
tap on a block already *resolved*; nothing refused one while an earlier tap was still *outstanding*,
and `bot_updates` has no uniqueness constraint. Two taps both validate, both enqueue, and the agent
receives one decision twice — **already wrong, and made unsurvivable by this slice**, since whichever
`values` write commits last decides what the card shows: the agent can act on the first submission
while the block displays the second under the word `logged`.
**It needs no adversarial timing.** A request *timeout* is indistinguishable on the device from a hub
that never received the tap; both settle as `Failed`, which correctly returns the card to live
controls (§4), so an ordinary retry after a lost `202` is the whole of it. `BlockTapState.Failed`'s
own doc — *"nothing was ever accepted"* — is true for `Unreachable` and has always overstated
`Timeout`; **that overstatement is what this closes.** The client cannot close it alone, because it
genuinely cannot tell the two apart; only the hub can, because only the hub holds the queue.
**Folded into this slice rather than filed**, because shipping the write without the guard means
knowingly landing a data-corruption path in the slice whose whole purpose is fixing a §7b failure.
`confirmation` gets the guard for free and stops double-sending, which it has always been able to do.

**Three things that follow and are worth stating rather than rediscovering.**
- **No migration.** Blocks ride as JSON, and `values` is optional, so every row already written
  decodes unchanged.
- **No new event.** Nothing publishes at tap time and nothing needs to: the client already holds its
  own draft, and it learns the stored values on the `message_updated` carrying the resolution —
  the first moment it has any use for them.
- **K1 and K2 gain a server-side source too**, not just K3. A card restored mid-wait currently has
  nothing to collapse its rows from; after this it does.
- **A tap that later expires still draws dashes**, and that stays right: `expired` means nothing was
  logged, whatever was submitted on the way there.

**Done when.** A submitted form, resolved `logged`, shows the submitted values after a force-stop
and on a second device; a whole number comes back whole; an agent sending `values` on a `form` block
is refused with an error naming why; **a second tap on a block with one already outstanding is
refused `already_pending`, and the card reads that as awaiting rather than as a second failure**; a
block written before this slice still decodes; the contract regenerates and the APK is rebuilt
against it (a contract change is an Android change).

**Depends on.** after slice 7 — nothing can submit before it, so nothing can verify this

**What it turned out to mean — for `blocks.md` at the close.**
- **`values` on a block is the contract's first client-written field**, and refusing it on an
  agent's send is what makes it mean anything: it is evidence of what a user submitted, and
  evidence the agent can author is not evidence. Refused, never stripped — silently dropping a
  field the caller set tells them it worked.
- **One block, one outstanding tap.** The hub refuses a second while the first is unacked
  (`already_pending`), because only the hub holds the queue — a device cannot tell a lost `202`
  from a tap that never arrived, and both leave it correctly offering a retry. The client reads
  the refusal as *waiting*, not as failure.
- **A settle that lands on `Awaiting` must arm its own timeout.** `settleBlockTap` cancels the
  timeout job, and every other route into `Awaiting` runs through the grace promotion which arms
  it in passing. This one does not, and a card waiting with no budget never reaches
  `Jarvis hasn't answered`.
- **What a receipt still is not.** `logged` remains the agent's word. This slice fixes *which
  values* a resolved card shows; it cannot make the word mean that a record exists anywhere.

---

## Slice 8 — Unsubmitted typing survives, in saved instance state

**Goal.** K0 is flagged **persisted · survives restart** in the design, and today it is not: typing
into a form and scrolling it out of the chat list loses everything, before process death is even in
the picture.

**ARCH §4 named Room and was amended here** — the reasoning is in §4 and in **D51**, which keeps the
table with a revisit trigger. The short of it: `rememberSaveable` covers a rotation, a system-killed
background process, *and* the scroll-out case, which is the one that actually happens and which the
table was never aimed at; the table buys only a swipe-from-recents and a distant cold start, and
costs a `ChatDatabase` version bump that drops every cached message to add it.

**This is about *unsubmitted* typing and nothing else.** Slice 7a made a resolved form a receipt on
the hub, so no draft stands behind a `logged` card and losing one costs a half-filled form, never a
record. That is also why the receipt could not have been built here: the same destructive-migration
property that makes the table expensive makes it an unreliable home for anything that must not be
lost.

**Files.**
- `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/FormBlockCard.kt` — the draft map becomes
  `rememberSaveable` with a `Saver`. **The key question is the key**: it is `callback_id` today, and
  the list's own `SaveableStateProvider` is already scoped per row, so whether an explicit key is
  still needed is the one thing to settle rather than assume
- `android/app/src/test/java/com/jarvis/app/ui/chat/blocks/FormRenderStateTest.kt` — the `Saver`'s
  own round trip, which is the only part of this a unit test can reach

**Done when.** Values typed into K0 survive **rotation**, **scrolling the row out of the list and
back**, and a **system-killed background process** (`adb shell am kill`, not a swipe — the two are
different cases and only one is claimed); a resolved or expired card is unaffected; **no
`ChatDatabase` version bump**, so no cache wipe; and the `Saver` round-trips an empty map, a map
with blanks, and unicode.

**Depends on.** after slice 7

**What it turned out to mean — for `blocks.md` at the close.** The mechanism is a `Saver` over a flat
alternating list, and two of its choices are invariants rather than details. **An emptied box saves
as empty**, never dropped: clearing a box is a state the user chose, and restoring it as absent
refills it from the agent's default and silently undoes the clearing. **A malformed list restores as
`null`**, never salvaged: `null` means *could not restore*, which lands the card on those same
defaults — where it starts anyway — while pairing off whatever survived would invent a draft nobody
typed and present it as theirs.

**Verified on glass: rotation, and the row scrolling out of the list and back.** The
system-killed-process case was **not** exercised — skipped by choice, and covered only by the
`Saver`'s round trip. It is the case `rememberSaveable` is named for, so anyone reopening this
should know it rests on the unit test rather than on a device.

---

## Slice 9 — Close: the docs that still describe a deferred renderer

**Goal.** Several passages state, correctly today and wrongly once a form actually draws, that
`confirmation` is the only rendered kind. They are reconciled the slice they become false, not at
whatever point is convenient — which is why §5's `values` sentence is **not** here: it dies in slice
4, with the contract change that falsifies it.

**And this is where `blocks.md` is written**, for both halves of the bin at once — the contract
invariants settled in slice 4 and the render-layer invariants settled in slice 2. Neither was written
when it was decided, because an invariant is *what must stay true*, and the slices between here and
there are exactly what could still have changed it. Everything they owe this doc is already recorded
in this plan, slice by slice; this slice moves it and then the plan is deleted.

**Files.**
- `docs/design/blocks.md` — three additions and one correction. **The `form` contract invariants**
  in the doc's own idiom (constraint · why · what breaks): rows rather than a flat field list · `unit`
  mandatory on a multi-field row · no field `label`, no `required`, no `placeholder` · `default` is
  the prepopulation and must agree with its `type` · typed end to end with the phone filtering input ·
  the reserved `"submit"` · `values` strictness in both directions · **and `values` on the block as
  the contract's first hub-owned field** (slice 7a), written at the tap and refused on an agent's
  send, the invariant being that a resolved form records what was *submitted* rather than echoing
  what was proposed. **The render-layer section** —
  what a kind gets and what it supplies itself, carried from slice 2, and stated as proven against two
  kinds rather than as a general law. And the **MVP scope** section's last two sentences, now false
- `docs/JARVIS_APP_ARCHITECTURE.md` — §8's *"MVP renders exactly one block kind"* passage
- `docs/JARVIS_APP_CHECKLIST.md` — the `P21.3` slices ticked off, progress and ordering only

**Two dev-loop traps this bin hit, to raise with the owner at the close** — both cost real
confusion, neither is in `jarvis-dev-loop`, and both bite *any* backend change rather than anything
about forms. **The local hub serves the code it started with:** `dev_stack.sh start` reports "hub
already up" without restarting, and `stop` removed the pid file while leaving the process holding
the port, so a day-old hub kept refusing a contract the tests had long since accepted — pytest
builds its own app in-process and never touches it. **And a contract change is an Android change:**
`build.gradle.kts` bakes `docs/contract_version.txt` into `BuildConfig.CONTRACT_VERSION` at build
time, so regenerating the contract skews the installed APK against the hub even when no `.kt` file
moved, and `ContractGuard` correctly refuses to talk.

**Done when.** No doc anywhere still describes the `form` renderer as deferred or `confirmation` as
the only rendered kind — a sweep across ARCH, `docs/design/*.md` and the checklist, not just the
passages named above, since this bin has already turned up one claim that had drifted across four
documents; `blocks.md` answers *"what do I get for free, what must I write myself, and what is still
unknown"* for a kind that does not exist yet; the checklist records what shipped and what was deferred
out of the tail below.

**Depends on.** after slice 8

---

## Slices 10+ *(optional — may be deferred out of this bin)* — the rest of the type vocabulary

**Goal.** Extend `type` from `text|number` to the prior art's full set — `select`, `toggle`, `date`,
`time`. **These start in Claude Design, not in code:** there is no mock for a picker, a switch or an
options list anywhere on the Blocks board, and nothing in this repo draws one.

Ordered `8a` design (Blocks board, user approves) → `8b` contract extension (`options` for `select`,
`bool` re-entering the value union with `toggle`) → `8c` renderers. **The four names do not enter the
enum until `8c` draws them** — otherwise they are a promise the phone cannot keep.

**Done when.** Either all three land, or the bin closes at slice 9 and this tail becomes its own
checklist entry with the design question stated.

**Depends on.** after slice 9

---

# Appendix — the Track B handoff

**Kept here rather than in a doc of its own, and it dies with this file.** Track B lives in the
`jarvis-agent` repo and coordination with it runs through handoff prompts, not a companion doc in
this one — so this is scaffolding for the bin, parked where it can be found until it is carried
across. It is needed **before slice 7**, where submit goes on the wire, so that staging is not the
first time the real agent meets this contract.

Hand the section below to `jarvis-agent` as-is; it is written to be read by someone who cannot see
this repo.

## Handoff: the `form` block is on the wire

The hub now accepts a new interactive block kind, **`form`** — a small set of labelled boxes the
user fills in and submits in one go. This is what the agent needs to do to send one, read what came
back, and close it out. Everything here is on the Bot API you already use; there is no new endpoint
and no new auth.

**Deploy order matters:** the hub validates strictly, so it must be running this contract before the
agent sends its first `form`. A `form` sent to an older hub is a `422`, not a degraded render.

---

### 1 · Sending a form

`POST <hub-base-url>/bot/v1/messages`, exactly as you send any other block.

```json
{
  "text": "Got it — push day. Fill in what you hit.",
  "blocks": [{
    "kind": "form",
    "summary": "Push day: 4 exercises to log",
    "payload": {
      "callback_id": "workout-2026-08-14-push",
      "title": "Push day",
      "subtitle": "4 exercises",
      "submit_label": "Log workout",
      "rows": [
        { "label": "Bench press", "fields": [
            { "field_id": "bench_reps",   "type": "number", "unit": "reps", "default": 8  },
            { "field_id": "bench_weight", "type": "number", "unit": "kg",   "default": 60 } ] },
        { "label": "Cable fly", "fields": [
            { "field_id": "fly_weight",   "type": "number", "unit": "kg",   "default": 22.5 } ] },
        { "label": "Core finisher", "fields": [
            { "field_id": "core",         "type": "text",   "default": "plank 3×45s" } ] }
      ]
    }
  }]
}
```

#### The rules the hub enforces, so you get a 422 rather than a broken card

- **`type` is `text` or `number`. Nothing else.** No choice, toggle, date or time yet — those have no
  design and nothing can draw them. Sending one is a `422`.
- **`default` must match its `type`.** `{"type": "number", "default": "sixty"}` is refused.
  (One wrinkle: `true` is accepted and becomes `1`, because a bool is an int in Python. Don't rely
  on it; nothing should be sending booleans.)
- **A row with two or more fields must give every one of them a `unit`.** Two bare boxes on one row
  are indistinguishable to a screen reader, which has only the row's label to read. A row with a
  single field needs no unit.
- **A row must have at least one field.**
- **`callback_id` is required**, and must be unique per live form — see §3.
- **Never send `values` on a form block.** That field records what the *user* submitted and the hub
  stamps it when their tap arrives; a send carrying it is refused with `client_authored_field`. It
  exists so a resolved form is evidence of what was typed, and evidence you can write is not
  evidence — a form arriving pre-stamped with a submission nobody made would render on the phone
  under the word *logged*.
- **One interactive block per message.** Two forms means two messages.
- Unlike `confirmation`, a form's payload carries **no prose**, so put your sentence in the
  message's own `text` or the card opens cold.

#### Why `default` matters more than it looks

A form is **corrected, not composed**. Every box should arrive prefilled with your best guess — last
week's weights, the usual reps — so submitting unchanged is the common case. There is no placeholder
and no per-field label; `unit` is the only text beside a box.

---

### 2 · Reading the submit

The tap arrives on your existing `GET <hub-base-url>/bot/v1/updates` long-poll, as a
`type: "action"` update:

```json
{
  "update_id": 8814,
  "type": "action",
  "message_id": 412,
  "action_id": "submit",
  "block_kind": "form",
  "callback_id": "workout-2026-08-14-push",
  "values": { "bench_reps": 8, "bench_weight": 62.5, "fly_weight": null, "core": "plank 3×45s" }
}
```

- **Route on `block_kind`.** The hub stamps it so you can switch on a type rather than sniff the
  payload. A `form` always arrives with `action_id: "submit"` — that is the only action it has, and
  it is reserved the way `"confirm"`/`"cancel"` are for a confirmation.
- **`values` names every field you declared.** Not a subset — the hub refuses a partial body. So you
  never have to ask whether a key is missing because the user skipped it or because something got
  lost.
- **`null` means "seen and left empty".** That is the whole reason absence is impossible: `null` is
  informative, a missing key would be ambiguous.
- **Types come back as sent:** a whole number stays a whole number (`8`, not `8.0`), a decimal stays
  a decimal, a `text` field is a string.
- **`values` only ever appears on a `form`.** A tap on any other kind that carries it is rejected by
  the hub, so if you see it, the block declared fields.
- **One block delivers exactly one action, so you need no dedup of your own.** The hub refuses a
  second tap while an earlier one for that block is still unacked. This changed: before, a phone
  whose `202` was lost could legitimately retry and you would receive the same decision twice, with
  nothing distinguishing the copies. If you built anything defensive around that, it is now dead
  code.

---

### 3 · Resolving it

`PATCH <hub-base-url>/bot/v1/messages/{message_id}` with `state` and nothing else:

```json
{ "state": "logged" }
```

**A form's vocabulary is `logged` or `expired`. There is no `cancelled`** — a form has nothing to
decline. Sending `cancelled` is a `422`.

The hub relays; it never decides. Until you PATCH, the user's card sits waiting.

#### The rule that is easy to miss

**A tap naming a `callback_id` your store has never seen must be answered by PATCHing `expired`.**

Your pending-decision store is in memory, so a deploy forgets what was outstanding. From the user's
side an orphaned form looks live until they tap it — and if that tap goes unanswered the card waits
forever. An unknown handle *means* the decision is gone, so say so.

Tell that apart from a `callback_id` you have **already resolved**: re-affirm the outcome you
already recorded rather than expiring over it. The hub refuses a `state` change once one is set, so
getting this backwards means every second tap trips a guard.

**Expiry is yours alone.** The hub holds no clock over a block and will never expire anything. If
you want untapped forms to lapse, sweep your own store on a TTL.

---

### Checklist

- [ ] Hub deployed with the `form` contract **before** the agent sends one
- [ ] Send: `rows` of `fields`, every box with a `default`, units on any multi-field row
- [ ] **Never** set `values` on a block you send — the hub refuses it
- [ ] Prose goes in the message's `text` — the form payload has none
- [ ] Route on `block_kind == "form"`, action is always `"submit"`
- [ ] Read `values`: every declared `field_id` present, `null` = left empty
- [ ] Resolve with `PATCH {"state": "logged"}`
- [ ] Unknown `callback_id` → `PATCH {"state": "expired"}`
- [ ] Already-resolved `callback_id` → re-affirm, don't expire
- [ ] Sweep your own store if you want a TTL; the hub has no clock
