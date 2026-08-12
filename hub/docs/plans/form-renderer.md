# P21.3 — the `form` renderer

Nine slices, plus an optional tail. Reasoning lives in ARCH §9 (Stage 21) and `docs/design/blocks.md`;
this file is the slicing and nothing more, and is deleted when the bin closes.

The design is Claude Design project `9e8f2146-d1f6-48ed-9511-d23fdf626786`, file
**`Jarvis Chat - Blocks.dc.html`**, section *"Lifecycle — log-a-set block"* — K0 · K1 · K2 · K3 · K5 ·
K6 · K7. There is **no K4**; the design says why (*"cancelled has no meaning for a form"*). Every
user-visible string below is quoted from there, never invented.

---

## Slice 0 — Record the settled taxonomy in ARCH and `blocks.md`

**Goal.** The eight taxonomy decisions become doc *before* they become code. ARCH §9's `P21.3`
paragraph currently describes the taxonomy as the undecided part of the work, and `blocks.md` has no
`form` invariants at all — so writing the models first would leave the highest-authority doc
contradicting the code it governs.

**Files.**
- `docs/JARVIS_APP_ARCHITECTURE.md` — §9 Stage 21's `P21.3` paragraph: the taxonomy as settled, with
  the reasoning for each call. Its prior-art passage stays; what changes is that the question it poses
  now has an answer
- `docs/design/blocks.md` — a `form` section in the doc's own idiom (constraint · why · what breaks):
  rows rather than a flat field list · `unit` mandatory on a multi-field row · no field `label`, no
  `required`, no `placeholder` · `default` is the prepopulation and must agree with its `type` ·
  typed end to end with the phone filtering input · the reserved `"submit"` · `values` strictness in
  both directions

**Done when.** ARCH §9 states the taxonomy and why each call went the way it did; `blocks.md` carries
each rule with what breaks if it changes; **no `CONTRACT.md` edit** (generated); no code.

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

**Done when.** The full Android suite is green with **no test assertion changed — only names**, and the
confirmation card behaves identically across all eight of its states on glass.

**Depends on.** independent

---

## Slice 1b — Extract the shared block chrome

**Goal.** Five composable groups sitting private inside `ConfirmationBlockCard.kt` (798 lines) are
block *grammar*, not confirmation-specific — and the design says so for each: K1 is *"the same
awaiting line as H1, naming this block's action"*, K2's row is identical, K3 is *"the same footer
grammar as H3 — glyph, chip, verb"*, K5 shares H5's dashed rule and hollow glyph. Move them out
**before** a second card needs them, so the move is provable against the confirmation card alone. No
behaviour change.

They land in `ui/chat/blocks/`, **not `ui/components/`**: both consumers live in this package, and
`ui/components/` is the cross-*screen* bin (`TopBar`, `SearchField`, `JarvisTextField`).
`ActionErrorStrip.kt` is the precedent — the design called it a reusable strip that carries to any
block type, and it already sits outside the card, generic.

**Files.**
- new `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/BlockCard.kt` — the card box (max
  width, shape, border width, surface) **and the container-level height interpolation between
  render-state branches**, which is what the form's collapse-on-submit needs too
- new `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/BlockFooters.kt` — the resolved footer,
  parameterised on what actually varies (dashed rule · glyph · optional chip · verb and its colour);
  the label chip; the awaiting row and `PulsingDots`; the timed-out row and its clock glyph
- `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/ConfirmationBlockCard.kt` — consumes them,
  keeping only what is genuinely its own: `ConfirmationOutcome` and its mapping, the confirm/cancel
  labels and their defaults, the two-pill action row, the destructive tone, `"Expired - no answer"`
- `android/app/src/test/java/com/jarvis/app/ui/chat/blocks/` — whatever the extraction forces on the
  render-state test; **no assertion changes**

**Done when.** The Android suite is green with no assertion changed; `ConfirmationBlockCard.kt` holds
only confirmation-specific drawing; and the confirmation card is unchanged on glass across H0–H7 —
including the height interpolation between states and the dashed rule on expiry.

**Depends on.** after slice 1

---

## Slice 2 — The contract: the `form` taxonomy, `logged|expired`, `values` on the action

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
- `backend/jarvis_app_backend/messages/models.py` — the four models; `FormRow`'s `model_validator` for
  the mandatory-`unit` rule; `ActionRequest.values` (its docstring's *"No `values` field here"* is now
  wrong and goes)
- `backend/jarvis_app_backend/bot/models.py` — `ActionUpdate.values`
- `backend/jarvis_app_backend/bot/db.py` — `enqueue_action_update` stamps `values` from the same
  transaction as `block_kind`/`callback_id`
- `backend/jarvis_app_backend/routes/actions.py` — `_validate_tap`'s `form` branch (the reserved
  `"submit"`, alongside `confirmation`'s reserved pair) and the `values` key check;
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

## Slice 3 — A producer: the `fake_agent` demo, and the Track B handoff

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
the unknown-block chip (its renderer arrives in slice 4); `test_fake_agent.py` covers send → action
carrying `values` → PATCH `logged`, and the TTL sweep to `expired`; the handoff prompt is written and
shown to the user before slice 5 needs it.

**Depends on.** after slice 2

---

## Slice 4 — The card, server-state only: K0 · K3 · K5

**Goal.** Decode `form` on Android and draw the three states that come from the hub's own `state` —
open, logged, expired. No tapping yet, so this is provable from a fixture alone.

**Files.**
- `android/app/src/main/java/com/jarvis/app/data/model/Block.kt` — `FormBlock`, `FormPayload`,
  `FormRow`, `FormField`; a `BlockSerializer` decode branch and a `serialize` branch
- new `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/FormBlockCard.kt` — drawn inside slice
  1b's `BlockCard`, with K3's and K5's footers coming from `BlockFooters.kt`. **The input boxes are
  local to this file and do not reuse `JarvisTextField`** — that is onboarding's *labelled* field,
  where these are 44–52 dp unlabelled boxes with the unit outside them; `M15.4` ruled on this exact
  shape, *"a different job, not a different skin"*
- `android/app/src/main/java/com/jarvis/app/ui/chat/ChatComponents.kt` — the `when (block)` branch the
  compiler now forces open
- `android/app/src/test/java/com/jarvis/app/data/chat/BlockDecodeTest.kt`,
  `android/app/src/test/java/com/jarvis/app/data/cache/MessageCacheBlockTest.kt`, new
  `android/app/src/test/java/com/jarvis/app/ui/chat/blocks/FormRenderStateTest.kt`

Three renderer rules, each derived from the design's own settled strings rather than added to the
payload:
- **A row collapses by joining its field values with ` × `, then appending the last field's `unit` if
  it has one.** That yields `8 × 60 kg`, `10 × 42.5 kg`, `22.5 kg` and `plank 3×45s` exactly — `reps`
  drops out because only the trailing unit survives. Expired replaces the whole value with a single
  `—`, keeping the row name.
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

**Depends on.** after slice 1b, slice 2

---

## Slice 5 — Submit: `values` on the wire, K1 · K2 · K6 · K7

**Goal.** The tap that carries a payload. Everything here is slice 1's generic machinery with one new
argument, plus the four live-only states.

**Files.**
- `android/app/src/main/java/com/jarvis/app/data/actions/ActionsApi.kt` — `values` on
  `ActionRequestBody` and the `post` signature
- `android/app/src/main/java/com/jarvis/app/ui/chat/ChatViewModel.kt` — the block tap carries `values`
- `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/FormBlockCard.kt` — submit wiring; K1's
  collapsed rows above slice 1b's awaiting row, K2's timed-out row from the same file, K6/K7 through
  the already-generic `ActionErrorStrip`. **No new chrome should be needed here** — if a state wants
  something 1b did not expose, that is a seam 1b got wrong, and it is fixed there
- `android/app/src/test/java/com/jarvis/app/ui/chat/ChatViewModelBlockTapTest.kt`

**Done when.** Submit collapses each row to its joined value and removes the button, so a second
submit is impossible, under `Sent **Log workout** — waiting for Jarvis`; the POST carries **every**
declared `field_id`, `null` for a blank one; timeout draws `Jarvis hasn't answered` and offers no
retry, values still visible; offline draws `Can't send while offline — nothing was queued` with no
retry; send-failed draws `Couldn't send — nothing was logged` with `Retry`; **both failures leave the
card live with every typed value intact** — the one place this differs from confirmation, because here
the payload is the user's own work; and a real resolution over SSE beats any local tap state.

**Depends on.** after slice 3, slice 4

---

## Slice 6 — Local drafts in Room

**Goal.** ARCH §4's offline-widget row: *"forms keep local drafts in Room until submitted"* — the half
that had no form to draft before now. K0 is flagged **persisted · survives restart** in the design;
typed-but-unsent values must survive process death.

The draft table lands here, with the slice that first reads it, not earlier. Room is a cache with
`fallbackToDestructiveMigration`, so a version bump drops drafts — the same accepted cost
`ChatDatabase.kt` already names for read state.

**Files.**
- new `android/app/src/main/java/com/jarvis/app/data/cache/FormDraft.kt` — entity keyed by the
  message's `serverId`, values as a JSON blob
- `android/app/src/main/java/com/jarvis/app/data/cache/MessageDao.kt` (or a new DAO) and
  `ChatDatabase.kt` — entity list + version bump
- `android/app/src/main/java/com/jarvis/app/ui/chat/blocks/FormBlockCard.kt`,
  `android/app/src/main/java/com/jarvis/app/ui/chat/ChatViewModel.kt` — read on compose, write on
  edit, delete on resolution
- new `android/app/src/test/java/com/jarvis/app/data/cache/FormDraftTest.kt`

**Done when.** Values typed into K0 survive process death; a resolved or expired block leaves no draft
row behind; nothing writes a draft for a message that has no `serverId` yet.

**Depends on.** after slice 5

---

## Slice 7 — Close: the docs that still describe a deferred renderer

**Goal.** Several passages state, correctly today and wrongly after slice 6, that only `confirmation`
renders and that `values` arrives later. They are reconciled once they are false, not before.

**Files.**
- `docs/JARVIS_APP_ARCHITECTURE.md` — §5's `POST /v1/actions` bullet (*"A `values` field … arrives
  with the `form` renderer"*) and §8's *"MVP renders exactly one block kind"* passage
- `docs/design/blocks.md` — the **MVP scope** section's last two sentences
- `docs/JARVIS_APP_CHECKLIST.md` — `P21.3` recorded, progress and ordering only

**Done when.** No doc still says `values` is unread or that `confirmation` is the only rendered kind;
the checklist records what shipped and what was deferred out of the tail below.

**Depends on.** after slice 6

---

## Slices 8+ *(optional — may be deferred out of this bin)* — the rest of the type vocabulary

**Goal.** Extend `type` from `text|number` to the prior art's full set — `select`, `toggle`, `date`,
`time`. **These start in Claude Design, not in code:** there is no mock for a picker, a switch or an
options list anywhere on the Blocks board, and nothing in this repo draws one.

Ordered `8a` design (Blocks board, user approves) → `8b` contract extension (`options` for `select`,
`bool` re-entering the value union with `toggle`) → `8c` renderers. **The four names do not enter the
enum until `8c` draws them** — otherwise they are a promise the phone cannot keep.

**Done when.** Either all three land, or the bin closes at slice 7 and this tail becomes its own
checklist entry with the design question stated.

**Depends on.** after slice 7
