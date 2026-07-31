# Stage 5 — Confirmations end to end (A5 + M5)

Live plan for `phase/confirmations`. Deleted when the phase merges; its history stays in `main`.
Progress lives in the [checklist](../JARVIS_APP_CHECKLIST.md); the *what and why* it ratifies lives in
[ARCH](../JARVIS_APP_ARCHITECTURE.md) and [IMPL](../JARVIS_APP_IMPL.md). This file holds only the slicing,
the decisions taken while it runs, and what it hands on.

## The outcome

**At phase close, a confirmation works end to end against `fake_agent`:** Jarvis asks, the phone shows
Confirm/Cancel, a tap reaches the agent, the agent resolves it, and the buttons lock — surviving an app
restart, because the state lives in the message row.

`card`, `form` and `buttons` **are not rendered**. They render the unknown-block chip instead, which is what
finally gives that chip a producer it can be tested against. The real-agent half of confirmations is **B2**,
in the `jarvis-agent` repo; A5.3's update shape is what unblocks it.

## The callback model

Three ids, three owners. Worth reading once before any slice.

| Id | Owner | Meaning |
|---|---|---|
| `callback_id` | the **agent** | its handle for the pending decision; Track B's store is keyed by it. Hub and app never interpret it |
| `message_id` | the **hub** | identity of the message carrying the block |
| `action_id` | the **contract** | which button was tapped |

**Where each id comes from, and who writes the outcome:** the *agent* declares a block's affordances
(explicit `Action`s on `card`/`buttons`; implicit on `confirmation`, which has only two outcomes) · the
*client* names one when it taps · the *hub* validates the tap against what the block declares · the *agent*
decides the outcome and PATCHes `state`. **The hub never resolves a block** — it validates and relays. That
follows from §10 D13, and it is why there is no confirm logic hub-side at all.

`state`'s vocabulary is per kind: `confirmation` → `confirmed|cancelled|expired`; `buttons` → the selected
`action_id`.

The tap and the answer travel by different routes, and that asymmetry is the whole design:

```
phone ──POST /v1/actions──> hub ──bot_updates──> agent     (the tap)
phone <──SSE message_updated── hub <───PATCH──── agent     (the answer)
```

The POST can only say *accepted* — at that instant nothing has decided anything, and the agent has not yet
polled. So the answer arrives later on the open SSE stream. **That gap is why the block needs three render
states, not two:** live → awaiting → locked.

## Slices

**The order interleaves the two halves deliberately** — which is the checklist's ordinary convention, not a
new pattern: Stage 4 already ran `A3 → M3.2 → M4 → B1.6`. A
contiguous hub half would put four slices between the phase's start and anything visible — while the only
*unproven* thing here is on the client: the composition rule where `text` and the block render as one surface.
The endpoint, the union and the guard are well-understood plumbing. So the order front-loads the design risk:
originally **A5.1 → M5.1 → M5.2 reached glass at slice four**, using the `PATCH /bot/v1/messages/{id}` that
already exists and the `CONFIRM_BLOCK` `fake_agent` already sends, with no action endpoint in play at all.

**A design ruling after M5.1 landed moves the goalposts, and pushes glass back two slices rather than
removing the reason for the order.** *A block's payload should contain all the information necessary to
render that block* — the user's principle — reverses the composition rule this paragraph used to cite: the
question no longer lives in `text` at all, it lives in the block's own `body`, and every block gains a
required `summary`. Both A5.1 and M5.1 shipped *before* that ruling, so both are now stale in the same
place (see *Decisions taken*, and the catch-up slices below). The unproven thing is still on the client —
now it is whether the confirmation's *new* shape, rendered as an independent stacked element instead of a
bound-together surface, still reads right on glass — so the same argument for front-loading it holds. It
just cannot front-load *past* the fields it needs: **Slice 0.2 → A5.1a → M5.1a → M5.2** is the corrected
run, reaching glass at slice **six**. Nothing between the phase's start and that run is hub plumbing;
`A5.2`–`A5.6` still come after it, exactly as before. If the design does not survive contact with the
device, that is still known before the hub is built around it. It is the same instinct as IMPL's *"a file
arrives in the phase that consumes it"* — applied to a hub surface nothing calls yet.

### Slice 0 — doc reconciliation *(no code, ahead of everything)*

**Goal.** Ratify confirmation-only scope, and resolve IMPL §M5's two open items rather than carrying them.

**Route.** `/jarvis-amend` + a reviewer who has not seen the planning conversation, confirming nothing else
leans on the old wording. Not an inline edit — §8's MVP claim is load-bearing and cited.

**Files.** `JARVIS_APP_ARCHITECTURE.md` §8 (the *renders every block kind* claim) · §9 (reasoning for the
three deferred renderers) · §10 (whatever the expiry decision does to D13) · `JARVIS_APP_IMPL.md` §M5
(rewritten to confirmation-only; both open items closed) and §M2.5 (its *"M5's card bodies and form labels"*
citation goes stale) · `APP_CHANNEL_PLAN.md` B4 (which now inherits the renderers, not only the producer) ·
`JARVIS_APP_CHECKLIST.md` (new post-MVP codes for the deferred renderers).

Also: ARCH §5's *Blocks* section and its taxonomy table are **rewritten** to the base envelope (see
*Decisions taken*) — they described four models with disjoint fields. `APP_CHANNEL_PLAN.md`'s block
description and B4's emit design follow them. **§5's unknown-block paragraph gains its second cause**: the
chip was specified for version skew alone, and this phase creates a kind the hub knows and the client will
never render, which needs its own wording to stay honest under §7b (M5.5). **And §5 gains the terminal-state
rule** (A5.4–A5.5) — *widget resolution* currently describes the PATCH without saying a resolved state cannot
change. No *Client API* change: `POST /v1/actions` is already listed, and M5.4 needs no new endpoint.

**Stays true and untouched:** IMPL's contract notes at §A1 (the taxonomy is unchanged — only its
*expression* is), and §10 D13's *"expiry is the agent's"*. The hub keeps all four block kinds — see
*Decisions taken*.

**Deliberately one commit, though it is the phase's largest.** Splitting it would mean two partial conflict
enumerations over overlapping §5 sections, and a half-amended doc is exactly the failure this slice exists to
prevent.

**Done-when.** No code, so the gate is the amend's own conflict enumeration plus the blind review.
**Observable.** Nothing.

### A5.1 — the block envelope

**Goal.** All four kinds restructured onto one base — `{kind, state, payload}` — with `payload` discriminated
on `kind`. First, because both the client decoder (M5.1) and the hub's re-validation (A5.3) are written
against it, and neither should be written twice.

**Why the base and not four disjoint models:** the generic mechanisms §5 already claims are inherited for
free — `state` + PATCH + `message_updated`, one action endpoint, the unknown chip — are only conventions
today. `card` and `form` carry no `state` at all, so re-validation has teeth on two kinds of four. A base
makes the claim structural, and scaling to a new kind becomes a renderer rather than a model.

**Not an opaque bag.** `payload` is a tagged union, so `extra="forbid"` still catches a typo *inside* a known
kind and an unknown `kind` is still a 422 — §5's *"the one place agent bugs get caught"* is preserved
exactly. The same pattern the top level already uses (`Field(discriminator="kind")` strict, a callable
`Discriminator` lenient), nested one level.

**`state` stays strictly typed, and the mechanism is inheritance, not a validator.** The base declares
`state: str | None` so generic code can read it kind-agnostically; **each kind's model narrows it** —
`confirmation` to `Literal["confirmed", "cancelled", "expired"] | None`. Pydantic enforces the narrow type on
a subclass field, so the schema still refuses a confirmation PATCHed to `"maybe"` with no cross-field
validator anywhere. Do **not** implement this as a `model_validator` switching on `kind`: that would move a
guarantee the type system can make into code that has to be right.

**Carries the redundant-code sweep, because it is the same act rather than a tidy-up afterwards.**
`card.image` cannot survive a decision about what `card`'s payload *is* — nothing produces it, nothing renders
it, and its meaning was never settled (SALVAGE calls it an attachment id; the model says `str`). And
And **the hub's whole lenient-read apparatus goes** — `LenientBlockAdapter`, the `LenientBlock` union,
`UnknownBlock`, and the tag helpers behind them, plus the two tests that are their only callers. Verified
callerless in production, and *unreachable* rather than merely unused: the hub rejects an unrecognised `kind`
at the front gate (§5), so nothing unrecognised ever reaches a reader that could fall back. `messages/db.py:203`
already admits this in its own docstring. **Leniency is the client's job** (§5: *"the hub is strict… the client
is lenient"*), and M5.1 is where it lands, in the one place a block the reader cannot handle actually arrives.
Removing all of it here means touching `messages/models.py` once for one concern instead of twice.

**`form`'s payload will be restructured again** when its field taxonomy is decided, since that taxonomy is
deliberately not settled here. Expected, and free under §7c — worth knowing so it is not read as churn.

**Files.** `messages/models.py` (the four models → base + payloads, and the lenient apparatus deleted) ·
`bot/models.py` · `tests/test_messages.py` (the two lenient-adapter tests go with it) · `docs/CONTRACT.md`
(regenerated, never hand-edited) · `scripts/fake_agent.py` (its `CONFIRM_BLOCK` and `CARD_BLOCK` move to the
new shape — which is what makes this slice exercisable end to end rather than a type-level edit).

**Free here:** `messages.blocks` is a JSON column, so the shape change costs no DDL; §7c means the database
is deleted rather than migrated.

**Done-when.** `pytest backend/tests/test_messages.py backend/tests/test_bot_messages.py backend/tests/test_fake_agent.py`
**Observable.** A confirmation and a card round-trip through `POST /bot/v1/messages` → `GET /v1/messages` in
the new shape, and an unrecognised `kind` is still refused at the door with a 422. **Not here: an unknown kind
surviving a read** — an earlier draft of this slice asked for that *and* for the apparatus that provides it to
be deleted, which cannot both hold. It is **M5.1's**, on the client, which is the only side that ever meets a
block it cannot handle.

**Expected before M5.1 lands, and worth stating rather than assuming on the day:** the already-shipped app
(M1–M4) still renders correctly against a post-A5.1 hub. It does, because it never decodes `blocks` in any
shape — but that is a check, not a deduction to make under pressure.

**Discharged, and by the type rather than by argument.** `blocks` is not a declared field on `MessageDto`
(`data/chat/MessageDto.kt:24-35` declares seven fields and no more), and `protocolJson` sets
`ignoreUnknownKeys = true` (`data/model/ProtocolJson.kt:6-9`) — the single instance every decode site resolves
to, including both routes into the client, which share one `MessageDto.serializer()`. An undeclared key is
skipped as a subtree, so the envelope's *shape* cannot reach a typed field: there is no typed field to reach.
`blocks` never reaches Room either — no column, and `applyUpdate`/`toRow` touch only the declared seven. The
on-glass check was dropped on that basis, which is reading the guarantee rather than assuming it.
`MessageDtoTest.kt:44-59` corroborates the mechanism but uses the **pre-A5.1 flat shape**, so it should not be
cited as covering the new envelope.

### A5.R — the long-poll's connection race *(a repair, not confirmations work)*

**Goal.** `fetch_and_ack` stops running on a connection another thread may be closing. Coded outside the
`A5.1`–`A5.6` sequence because it is not part of the confirmations arc — it interrupts it.

**Not a flaky test — a defect in production code.** `get_updates` holds one `auth_conn` connection for the
whole long-poll (up to `timeout`, default 25s) and hands it into `run_in_threadpool(fetch_and_ack, conn,
offset)` each iteration (`routes/bot.py:86`). Cancel that coroutine mid-`execute()` and the worker thread
**keeps running** while `CancelledError` propagates and fires `auth_conn`'s `finally: conn.close()`
(`auth/dependencies.py:33`) on the event-loop thread. `db.py:20`'s comment states the assumption this breaks:
*"check_same_thread=False… never used concurrently from two threads — a request touches it sequentially."*
Four crashes in nine suite runs, byte-identical stacks, all bottoming out at `bot/db.py:60` against
`auth/dependencies.py:33`. `tests/test_fake_agent.py` alone reproduces it, 2 in 5.

**Dormant in production, one flag from live — which is why it is fixed rather than deferred.** The cancel that
fires it in tests comes from `fake_agent`'s shutdown drain reaching the server's own Task through the
in-process `ASGITransport`; a socket client cannot do that. But uvicorn's graceful-shutdown path calls
`.cancel()` on in-flight tasks once `timeout_graceful_shutdown` elapses. It is unset by default and nothing
here sets it, so a restart waits the poll out instead — but passing `--timeout-graceful-shutdown` under ~25s is
ordinary ops hardening, and then this is a segfault on every restart that catches a live poll. An ordinary
client disconnect was checked and does **not** fire it: `connection_lost` sets a flag, never cancels.

**The fix keeps the request-scoped connection and makes the cancellation safe** — catch `CancelledError`
around the `run_in_threadpool` await, await the dispatched call to completion, then re-raise. The connection is
then never closed while a worker is still inside it, which is the defect itself, and **no extra connection is
opened anywhere**. `asyncio.shield` does **not** achieve this and is recorded so it is not reached for: it
protects the *inner* task, which was never the problem — the caller is still cancelled and still runs its
`finally`.

**The shape this replaces, and the measurement that killed it** *(the user's call, on evidence)*. The first
plan here was the opposite: drop the shared connection and let each `fetch_and_ack` open and close its own on
the worker thread. Built, and it worked — the segfault went `4/20 → 0/20` on `tests/test_fake_agent.py`. But
the same 20 runs took an **intermittent hang** from `1/20` to `4/20`, and the mechanism is not incidental:
`db.py:14-38`'s `connect()` runs three pragmas including a `journal_mode=WAL` switch, and instrumentation
caught a woken long-poll doing **14 connect/close cycles in ~250ms**. A poll that resolves on its first look
adds no connects; the churn is entirely the *multi-iteration-within-one-held-poll* case, which `notifier.wait`
produces whenever sends arrive that do not match the caller's offset.

**Why the trade was refused even though it cured the crash:** a segfault exits 139 in seconds, and a hang runs
to GitHub's default job limit. Total non-clean runs barely moved (`5/20 → 4/20`) while the *cost* of each
failure went from seconds to hours. **The right question was never how often the poll loop iterates** — it was
how many `connect()` calls overlap, and what one costs. That framing error is recorded because it is the
reason a whole build was thrown away.

**Do not break the ✓✓ receipt.** `fetch_and_ack`'s ack-stamp is live shipped behaviour and the transaction
boundary is the risky part of this diff; a double-ack or a lost ack needs a test that would actually catch it.

**No ARCH entry.** This restores an invariant `db.py:20` already documents; it changes no decision.

**Done-when.** `pytest backend/tests/` — and across ≥20 wrapped runs of `backend/tests/test_fake_agent.py`
(the cheapest reproducer) the segfault is gone **and the hang count is no worse than the base's `1/20`**. One
clean run proves nothing against a ~20% intermittent fault, and the hang is the specific regression to watch.
**Observable.** The suite stops crashing without starting to hang.

### M5.1 — blocks reach the client and survive a restart

**Goal.** A confirmation block decodes, persists, and comes back after process death. **No UI.**

The client's leniency lives here: a decoder for A5.1's base envelope that knows `confirmation`'s payload and
holds every other kind's as opaque. `MessageDto.kt`'s own comment already promised this — *"the open-`kind`
leniency … now lives at the block level, and arrives with the blocks it protects."*

**Files.** `data/chat/MessageDto.kt` · new block models under `data/model/` · `data/cache/CachedMessage.kt`
(+ a converter, + the Room version bump — destructive per §7c, `fallbackToDestructiveMigration(dropAllTables = true)`
is already set) · `data/cache/MessageCache.kt` (`applyUpdate` carrying blocks).

**Done-when.** `./gradlew :app:testDebugUnitTest --tests '*BlockDecode*' --tests '*MessageCache*'`
**Observable.** **Nothing on glass — this is a scaffold, and says so.** The unknown-kind decode is pinned
here by test, because no producer for it exists yet.

---

**The catch-up: a design ruling after M5.1, respec'd rather than re-sliced.**
**A5.1 and M5.1 landed against a contract the user then changed.** *A block's payload should contain all
the information necessary to render that block* — and separately, *each block declares a representative
text*, used as fallback when the block is not rendered and for search. Concretely: `summary` moves to the
base envelope, required on every kind; `ConfirmationPayload` gains `title` (optional, conditional row) and
`body` (required, the question that used to live in `text`); `destructive` stays dropped, per the user's own
confirmation — *"we only planned to remove the destructive flag; keep the one unified styling."* Three
slices below catch the doc and the two landed slices up to that ruling. **This is not a re-slicing of the
phase** — `A5.2`–`A5.6` and `M5.3`–`M5.6` are untouched (see *Decisions taken* for the audit of each), and
the catch-up's own codes are new, appended after `M5.1` rather than renumbering it.

**Why three slices and not one, and why the A/M split rather than a single cross-stack commit.** The
temptation is to call this "one contract idea" and land it as one diff — but that was never the bar
`A5.1`/`M5.1` were held to the first time, and nothing about the ruling changes what each half's `Done-when`
can independently prove: the hub half round-trips a `summary`/`body` through `POST /bot/v1/messages` →
`GET /v1/messages` under `pytest` with no client involved, exactly as `A5.1` did; the client half decodes a
fixture and persists it under Gradle with no hub involved, exactly as `M5.1` did. Neither half's test
depends on the other landing first. Bundling them into one diff would trade a real, current convention (this
repo has paired an A slice with an M slice for every shared-contract idea in this phase) for a smaller
diff-count with no reviewability gain — a reviewer would still have to hold the hub model change and the
client decoder change as two separate mental pieces either way, just inside one commit instead of two. The
doc reconciliation, though, **is** one thing — the ARCH/IMPL/APP_CHANNEL_PLAN citations of the old shape are
one connected argument, and splitting *that* would risk exactly the half-amended-doc failure Slice 0 was
built to avoid. So: one doc slice, then the hub slice, then the client slice — the same shape Slice 0 → A5.1
→ M5.1 already used once.

### Slice 0.2 — doc reconciliation, round two *(no code, ahead of the code catch-up)*

**Goal.** Bring every doc that described the pre-ruling shape up to the ruling, the same way Slice 0 did for
the base envelope.

**Route.** `/jarvis-amend` + a blind reviewer, same as Slice 0 — this reverses claims `APP_CHANNEL_PLAN` B2
and B4 cite, and IMPL §M5's *verify* checklist assumes the old composition on glass.

**Files.**

- `JARVIS_APP_ARCHITECTURE.md` §5 *Composing a message* — the *"affordance-only blocks carry no prose"*
  claim now covers `buttons` alone; the confirmation example gains `summary`, `payload.title`, `payload.body`;
  the two reasons that kept the question in `text` (notification body, search) are recorded as answered by
  `summary` instead, not deleted — the reasoning that produced them is still worth having if `summary` is
  ever challenged. §5 *Blocks* — the envelope becomes `{kind, summary, state, payload}`; the taxonomy table's
  `confirmation` row gains `title?`/`body`, `buttons` alone keeps "no prose"; the one-block-per-message
  paragraph drops its now-false justification (*"lets the client bind `text` to the block"*) and stands on
  the addressing argument alone. §5's unknown-block paragraph — the chip is no longer a generic string once
  every block carries `summary`; it can quote what the block says instead of only announcing that something
  is hidden, which strengthens the §7b argument Slice 0 already made rather than changing it.
- `JARVIS_APP_ARCHITECTURE.md` §10 **D45 is DELETED, not struck through or reworded.** `title` ships in this
  phase, so it is no longer a deferral — §10 is titled *Deferred — not planned*, and a shipped thing has no
  business there. Precedent is explicit and already in this repo's own history: `CHECKLIST.md`'s `M4.4c.5`
  entry records *"ARCH §10's entry deleted, not reworded"* for exactly this situation (a deferral that
  shipped). The append-only rule governs **codes** — never renumbered, never reused, so no citation strands —
  not the prose of an entry whose premise is gone; deleting the entry does not reuse `D45`. **The reasoning
  does not vanish with it** — it moves to §5, beside `ConfirmationPayload.title` itself: *why* a title was
  once going to be redundant (the question lived in `text`) is worth keeping exactly where the field it now
  describes lives, framed as "this used to be redundant, here is why it no longer is," not left to be
  re-derived. (An earlier pass at this file struck `D45` through instead of deleting it, on a misapplied
  reading of the append-only rule — corrected here before anyone builds against it.)
- `JARVIS_APP_ARCHITECTURE.md` §10 **D46 gets its stale premise fixed, and the decision itself does not
  move.** *"The question lives in `text`, which the agent writes, so the words already carry the weight"* is
  now false — the question lives in `body`. The decision to drop `destructive` stands unchanged (reconfirmed
  by the user: *"we only planned to remove the destructive flag; keep the one unified styling"*) — only the
  sentence grounding *where* the words live needs re-pointing at `body`. **Do not treat this as a reversal**;
  it is the same failure mode as `D45` in miniature (a premise going stale under a decision that is still
  right), and the fix is narrower: one clause, not the entry.
- `docs/design/hub-foundations.md` (the A1 invariants doc) — **two stale claims, of two different ages, both
  owned by this slice even though only one is this ruling's fault.** *"On the read side an unrecognised kind
  decodes to a placeholder"* (§*The contract*) describes hub-side leniency that `A5.1` deleted entirely
  (`dcc2632`) — leniency moved to the client (`M5.1`) and this line has been false since, uncaught by that
  slice's own review. That drift is `A5.1`'s debt, not this ruling's. *"Affordance blocks carry no prose —
  structurally, not by rule… `buttons` and `confirmation` have no `title`/`prompt`/`body` field"* **is**
  this ruling's fault directly — `confirmation` gains exactly the fields this sentence says it cannot have.
  **Both get fixed in this slice anyway, not split into a separate one:** the file is small, cited nowhere
  else (no other doc points at `hub-foundations.md`, so there is no coordination cost to touching two
  paragraphs instead of one), and whoever is in the file fixing the second paragraph is already looking at
  the first. Left unfixed, either line is a design doc contradicting the code it claims to constrain, which
  is worse than the doc not existing. Distinguish the two causes in the commit, so a reader doesn't mistake
  A1's debt for this ruling's.
- `JARVIS_APP_IMPL.md` §M5 — the *"client composes `text` and the confirmation into one surface"* paragraph
  reverses to independent stacked elements; its *Open question* about attachments inside-or-above the
  container is answered (alongside, as its own element) rather than carried; the *verify* checklist's *"a
  confirmation arrives and reads as one thing — question and buttons, not a paragraph and a strip"* line
  is corrected to describe the new render.
- `APP_CHANNEL_PLAN.md` B2/B4 — the *"buttons and confirmation carry none [of their own prose]"* line and the
  two consequences under it (notification body, search) go stale the same way ARCH §5's did, and get the
  same fix; B4's *"MVP renders confirmation only"* paragraph is unaffected in substance.
- `JARVIS_APP_CHECKLIST.md` — the three new codes below get their unchecked lines, in position, the same way
  Slice 0 added the post-MVP renderer codes; **and, separately, the post-MVP deferred-decisions list's `D45`
  line is deleted** (its own entry, distinct from the Stage-5 slice list — same reasoning as the ARCH §10
  deletion above: it is a live deferral only until `title` ships). `D46`'s checklist line is a bare pointer
  with no stale premise in it and needs no edit.

**Stays true and untouched:** everything Slice 0 already settled that this ruling does not touch —
confirmation-only scope, the deferred-renderer codes, the terminal-state rule, `destructive` staying dropped.

**Done-when.** No code; the gate is the amend's conflict enumeration plus the blind review, same as Slice 0.
**Observable.** Nothing.

### A5.1a — catch the block envelope up to the ruling

**Goal.** `summary: str` (required) on `BlockBase`; `ConfirmationPayload` gains `title: str | None = None`
and `body: str` (required). Nothing else about the envelope changes — `state`'s inheritance-based narrowing,
the tagged union, `extra="forbid"` all stand exactly as `A5.1` left them.

**Why the base and not the payload, for `summary`.** The ruling states it once — *every* block carries it —
and the base is what makes a claim like that structural rather than four separate promises. Putting it on
`ConfirmationPayload` instead would repeat the exact mistake `A5.1` fixed for `state`: a mechanism that only
happens to work for the kinds someone remembered to add it to.

**The module docstring is now wrong in two places and both get fixed here, not left as churn for the next
reader.** *"`buttons` and `confirmation` carry no prose field at all"* — `confirmation` now does, in its own
payload; and the envelope comment needs a fourth field. Small, but exactly the kind of drift `messages/models.py`'s
own docstring exists to prevent.

**`fake_agent`'s fixtures move with the model, which is what makes this exercisable end to end rather than a
type-level edit** — same reasoning `A5.1`'s Files note gave for the first pass. `CONFIRM_BLOCK` gains a
`summary` and `payload.body`; `CARD_BLOCK` (and any other fixture block) gains `summary` — it is base-level,
not confirmation-specific, so every fixture needs it or the suite's own sends start failing the door check
this slice adds.

**Files.** `messages/models.py` (`BlockBase.summary`, `ConfirmationPayload.title`/`.body`, both docstrings) ·
`tests/test_messages.py` · `tests/test_bot_messages.py` · `tests/test_fake_agent.py` · `docs/CONTRACT.md`
(regenerated, never hand-edited) · `scripts/fake_agent.py` (`CONFIRM_BLOCK`, `CARD_BLOCK`).

**Done-when.** `pytest backend/tests/test_messages.py backend/tests/test_bot_messages.py backend/tests/test_fake_agent.py`
**Observable.** A confirmation missing `summary` is a 422; one missing `payload.body` is a 422; a card
missing `summary` is a 422 — `summary` is base-level, so the door check does not care which kind it is. A
confirmation round-trips through `POST /bot/v1/messages` → `GET /v1/messages` carrying `summary`,
`payload.title` (when sent) and `payload.body`.

**Not touched, and worth saying so rather than assuming:** `A5.5`'s not-yet-built PATCH guard (*"a PATCH may
change nothing but `state`"*) needs no new logic for the added fields — it compares the stored block against
the incoming one wholesale except for `state`, which was already kind- and field-agnostic. Adding fields to
`payload` makes the guard's existing behaviour *protect more* (a PATCH now also cannot rewrite a
confirmation's question out from under a rendered client — a sharper §7b case than the original), not
different code.

### M5.1a — catch the client decode up to the same ruling

**Goal.** Decode the base's new required `summary`, and `ConfirmationPayload`'s `title`/`body`. Still no UI —
this is `M5.1`'s scaffold, extended to the fields it was missing when it landed.

**`summary` belongs on `Block`, not only on `ConfirmationBlock`.** The sealed interface already carries
`state` at that level for the same reason (every kind, decoded or not, needs to answer one question
generically); `summary` gets the same treatment.

**`UnknownBlock` needs to peek `summary` too, and this is the one place this catch-up changes M5.1's
*design*, not just its fields.** `M5.1`'s `toUnknownBlock` already peeks `kind` and `state` off the raw
tree because a block that fails structured decode may still carry real values worth keeping — reporting
`state` as `null` for an already-resolved block would tell the one lie a staleness test can't afford. The
same argument now applies to `summary`: a `card` or `form` block decodes into `UnknownBlock` today (no
renderer, by design, `M5.5`), and until now the chip that replaces it had nothing of the block's own to
show. Once every block carries a required `summary`, `toUnknownBlock` peeking it is what lets `M5.5`'s chip
quote the block instead of only announcing that something is hidden — the chip does not change shape here,
but its producer (`UnknownBlock.summary`) now exists for it to read later.

**The class docstrings are now wrong in two places, and both get fixed here, same as `A5.1a`'s
Files note gave for the model docstring.** `Block`'s own KDoc (`Block.kt:21-28`) still says *"the base
envelope `{kind, state, payload}`"* — needs its fourth field. `ConfirmationPayload`'s KDoc
(`Block.kt:48-52`) still says *"No prose field here — the question this block asks lives in the message's
own `text`… never in the block"* — false the moment `title`/`body` exist on this very class. Small, but
exactly the kind of drift a class's own docstring exists to prevent, and leaving it would repeat the
miss `A5.1a`'s note was written to avoid.

**Files.** `data/model/Block.kt` (`Block.summary`, `ConfirmationPayload.title`/`.body`,
`toUnknownBlock` peeking `summary`, both KDocs above) · `data/chat/BlockDecodeTest.kt` ·
`data/cache/MessageCacheBlockTest.kt` (fixtures gain `summary`).

**Done-when.** `./gradlew :app:testDebugUnitTest --tests '*BlockDecode*' --tests '*MessageCache*'` — the same
selection `M5.1` used; the new cases live inside the same files.
**Observable.** **Nothing on glass, same as `M5.1`.** A confirmation fixture decodes with `title`, `body`
and `summary` populated; a card fixture decodes to `UnknownBlock` carrying its own `summary`, ready for
`M5.5` to read once that slice lands.

---

### M5.2 — a confirmation renders, and locks when resolved

**Goal.** The block draws in the message container as its own independent element, and a resolution locks it
live. **The phase's first glass moment, and the only slice carrying unproven design** — now pushed back to
slice six by the catch-up above, not slice four (see *Slices*' head note).

Buttons are **inert** — no POST yet, and no action endpoint exists at this point. Resolution is demonstrated
with a curl'd `PATCH /bot/v1/messages/{id}`, which already exists and already publishes `message_updated`.
`confirm_label`/`cancel_label` drive the wording, with the client supplying the defaults when they are null.
`title`/`body` come from the block's own `payload` now — never from the message's `text` — and `title`'s row
does not render at all when the field is absent.

**The composition rule this slice was built to prove is gone; a different, smaller design question replaces
it.** The block no longer binds to `text` — it renders as an independent stacked element, the same way
several attachments already stack (see *Decisions taken*, the reversal). What is still unproven is narrower:
does a confirmation, drawn as its own card with its own title/body, read right against the mock once it sits
among `text` and `attachments` as a peer rather than a bound partner. **Open question 2 (attachments inside
the container or above) is answered, not open** — there is no longer a container to be inside; attachments
render alongside, as their own element, like everything else. `M5.2` does not need to decide this; it only
needs to render blocks after `text`/`attachments` in the existing stacking order, same as before.

**The mock's colours are normative for the `live` state — map them, do not invent them.** From the design's
*H · confirmation* section: card `#FFFEFA`, border `rgba(28,24,21,0.08)`, radius 18, padding 16/18, max-width
330 · title 16px/800 · body 14.5px/`#6E655A` · buttons pill (`r999`), gap 8, right-aligned. Two of these
already have an exact token: `#FFFEFA` is `Surface`, and `rgba(28,24,21,.08)` is `Ink` at 8% — already
`BorderCard` (`0x141C1815`), not a fresh derivation. Two do not yet exist and are new work, not a lookup:
`#6E655A` (the body text colour) has no matching `LocalJarvisColors` entry — `TextSecondary` (`#8A8072`) is
the nearest existing token and is **not** the same colour; and the "Keep it" button's `#F5F0E6` fill has no
match either — `MenuFooter` (`#F5F1E9`) is close but is a different hex serving a different surface.
The "Delete list" button (`#B0563F` on `#FFF9F4`) is an exact match to `Destructive`/`OnDestructive` — no new
token there.

**For those two, use the near-miss tokens and mint nothing yet** *(the user's call, reversing this slice's
first instruction)*. `TextSecondary` carries the body text and `MenuFooter` the secondary button's fill, and
the card therefore renders **knowingly off-mock** until the palette is settled. The reason is not
indifference to the drift: **the mock is being revised**, so precise tokens minted against the current one
would be work done twice, and a token named for a value that is about to change is worse than an honest
placeholder. The Android bar is satisfied either way — both routes go through `LocalJarvisColors` rather
than a hex in a composable, which is what that rule actually forbids. **This is a deliberate, recorded
placeholder and not a licence to reuse a near-miss token elsewhere** — the no-near-miss rule stands
everywhere it is not explicitly suspended, and this suspension ends when the updated mock lands.

**Re-pull the design when this slice starts — the mock has been updated since the plan was written.**
`DesignSync method=get_file projectId=9e8f2146-d1f6-48ed-9511-d23fdf626786 path="Jarvis Chat - Content
Types.dc.html"`. Every colour, dimension and type value quoted above is from the **old** revision and must be
re-read rather than trusted; the same fetch is what supplies `awaiting`/`locked`. Whether the two tokens
above are still near-misses is itself a question for the new revision.

**There is one styling, not two, and it is static per button slot — not conditional on anything the block
carries.** With `destructive` dropped, nothing distinguishes an instance that "means" something dangerous
from one that doesn't; the mock's two button treatments are simply *which slot*, not *which semantics* —
`cancel_label` always renders as the neutral cream pill, `confirm_label` always renders as the rust pill on
cream, regardless of what the confirmation is actually asking. Worth stating plainly because it reads
surprising in isolation: a benign confirm ("Send it?") gets the same rust button as a destructive one
("Delete it?"). That is the accepted cost of *"keep the one unified styling"* — recorded here so a future
reader does not mistake the rust pill for a revived `destructive` flag.

**`awaiting` and `locked` are not designed yet, and this slice does not guess at them.** Only `live` is
mocked. `M5.2`'s `Done-when` was always "the state→render decision as a pure function, covering every state
the block can be in" — that promise cannot be discharged for two of the three states until the design
supplies them. **This is a real blocker, not a detail to fill in during the build:** the builder picking up
`M5.2` checks whether the design has landed first; if it has not, this is a *"decision the docs don't
answer"* under `CLAUDE.md`'s stop-and-ask rule, not a slice to build around with placeholder visuals. What
`M5.2` needs from the design, precisely, so the check is fast rather than open-ended: for **`awaiting`** —
do both buttons disable, or only the tapped one; does the tapped button carry its own visual state (a
spinner, a label change) or does the whole card dim; does `title`/`body` stay as-is. For **`locked`** — do
the buttons stay visible (one visually "selected", per Telegram-style inline-button locking) or does the
card collapse to a single outcome line; is there an icon (check / X) or a colour change (the resolved side
tinted, the other muted); does the copy change at all, or only the affordance. None of this is guessed here.

**Whether to build a shared "widget shell" now, ahead of `card`/`table`/`document` (`P21.x`), or a
confirmation-specific composable.** The design's own caption — *"same card shell as the other widgets"* —
invites building the shared shell first. **Recommendation: don't, yet.** A shell factored from one real
consumer is a guess at what a second and third consumer will need, and `card`/`table`/`document` have
visibly different content shapes (actions row, tabular data, file chrome) that this phase has no visibility
into. Building it now risks exactly the outcome §7c's reasoning warns about elsewhere in this plan — a
shape decided before the thing that would prove it right exists, needing to be redone when `P21.x` actually
lands. Build `M5.2`'s card as its own composable, with the padding/radius/elevation constants factored
cleanly (not hardcoded inline) so a *future* slice can lift the real shared shell out of two or three actual
consumers rather than one imagined one. This is a judgement call, not a locked decision — flag it if there is
a reason to prefer building the shell now that this plan does not have visibility into.

**Files.** new `ui/chat/blocks/` (the confirmation renderer) · `ui/chat/ChatComponents.kt` (blocks render
after `text`/`attachments`, as an independent element — no "slot bound to `text`" logic needed, which this
ruling removes rather than adds) · `ui/chat/ChatViewModel.kt` · `ui/theme/Color.kt` / `Theme.kt` (the two new
tokens above).

**Needs the design project** — the confirmation section of `Jarvis Chat - Content Types.dc.html` is the
authority for `live`; `awaiting`/`locked` are pending the same source, in progress in parallel. Map its
values onto `LocalJarvisColors`; never its hex.

**Done-when.** No Compose harness in this repo, so the covered part is the state→render decision as a pure
function — provable today only for `live`. `awaiting` and `locked` are not a harness gap: they are blocked
on the design supplying them (see above), and this slice cannot close for all three states until it does.
The composable itself is verified on glass.
**Observable.** `/confirm` shows the `live` card, styled to the mock, as an independent element alongside
`text`; a curl'd PATCH locks it while you watch, in whatever form `locked` turns out to be.

### A5.2 — at most one interactive block per message

**Goal.** The hub refuses a message carrying more than one interactive block, on `SendMessageRequest` and
`BotSendRequest`.

**Its own slice, next to the consumer that needs it — reversing an earlier placement in A5.1.** It rode along
there on *"this slice is settling the blocks array's shape"*, which is the same **we are touching this file
anyway** argument that got this exact validator pulled *out* of A5.3 one round earlier. It is a constraint on
*how many* blocks a message may carry, wholly independent of what shape one block takes; A5.1's own Done-when
passes with or without it. Small for a commit, and deliberately kept as one rather than papering the
inconsistency with a caveat.

**What depends on it:** A5.3's `{message_id, action_id}` addressing, which is only unambiguous because of this
rule. *(It no longer also underwrites M5.2's composition rule — that rule is reversed; see Decisions taken.
The addressing argument alone still fully justifies this slice, unchanged.)* M5.2 renders correctly without
the *enforcement* — nothing produces a two-block message today — so this lands here rather than earlier.

**Files.** `messages/models.py` · `bot/models.py`.

**Done-when.** `pytest backend/tests/test_messages.py backend/tests/test_bot_messages.py`
**Observable.** A send carrying two interactive blocks is a 422; one is accepted, as before.

### A5.3 — the action endpoint and the update it enqueues

**Goal.** `POST /v1/actions` accepts a tap on a live confirmation, and the agent's poll returns it.

**One commit by necessity.** The endpoint, the current-block-state lookup, the `BotUpdate` union widening,
and the `block_kind`/`callback_id` stamping cannot split: `BotUpdate.message` is required today, so an
action update `GET /bot/v1/updates` cannot serialize would break the live ✓✓ poll.

**Files.** new `routes/actions.py` · `messages/models.py` (the action request) · `bot/models.py`
(`BotUpdate` → a union) · `bot/db.py` (enqueue an action update) · `messages/db.py` (block lookup) ·
`app.py` (mount) · `routes/bot.py` (serialize the new type).

**Two checks, and only one of them is generic.** Staleness is kind-agnostic off the base — `state is not
None` means resolved, for every kind that will ever exist. Whether the tap names a real affordance is
**per-kind**: reserved `confirm`/`cancel` for `confirmation`, declared ids in the payload for `card`/`buttons`.
One generic check plus a small per-kind one; not a single function, and worth not expecting one.

**Free here:** `bot_updates(type, payload)` is already generic, and `fetch_and_ack` already filters
`type = 'message'` on the ack-stamp path — so no schema change, and the ✓✓ receipt cannot be corrupted.

**Done-when.** `pytest backend/tests/test_actions.py`
**Observable.** A curl'd tap appears on the agent's long-poll, carrying `block_kind` and `callback_id`.

### A5.4 — the stale tap

**Goal.** A tap on an already-resolved block is refused **with the current state**, so the app re-renders as
locked instead of hanging in *awaiting*.

Half of one invariant — *resolved is terminal* — seen from the client's side. A5.5 is the other half. They are
one rule and two code paths, and both land before the branch merges; **splitting them by commit exposes
nothing**, which is why this is two slices rather than the single bundle it was first planned as.

The refusal touches the **uniform** error envelope every endpoint shares (ARCH §5 *Conventions*), which is the
subtle thing here and the reason it is not folded into A5.3.

**Files.** `routes/actions.py` · `errors.py`.

**Its test does not depend on A5.5.** The tap-twice case needs `state` non-null before the second tap, and the
still-unguarded `update_message_blocks` writes a real one at this point — so the test stands on its own rather
than quietly requiring the guard slice.

**Done-when.** `pytest backend/tests/test_actions.py`
**Observable.** Tap twice by curl; the second returns a structured error carrying the resolved state.

### A5.5 — the PATCH guard: a resolved state cannot be overwritten

**Goal.** The agent-facing half of *resolved is terminal*: once `state` is non-null, a PATCH that would change
it is rejected.

**This is what makes the confirmation-broadcast race safe, and it is not optional.** Confirmations fan out to
Telegram and the app, first-resolve-wins (`APP_CHANNEL_PLAN` B2). So: the app's tap is accepted while `state`
is still null and queued · the Telegram resolution's PATCH lands · the agent then dequeues the app tap, does
not recognise the `callback_id` (its store entry is gone), and — under this plan's unknown-`callback_id` rule
(A5.6) — PATCHes `expired`, **overwriting a correct `confirmed`.** The UI would then report that a decision
did not happen when it did, which is §7b. **The fix belongs on the hub rather than in B2** because
`PATCH /bot/v1/messages/{id}` has no compare-and-set, so no agent can express *"expire only if still live"* —
and a hub invariant closes the whole class of races rather than this one instance of it.

**This is validation, not resolution** — the hub still never decides an outcome (§10 D13); it refuses an
illegal transition, which is the same job it already does on every other field.

**A PATCH may change `state` and nothing else.** ARCH §5 already says resolution is *"the agent PATCHes the
message (`blocks[].state`)"* — but `BotPatchRequest` is `{blocks: list[Block]}` and `update_message_blocks`
replaces the array wholesale, so today a PATCH could silently rewrite a block's `kind`, its payload, or the
array's length. That is what leaves the guard with **no reliable notion of *the same block*** to compare
against. Enforcing state-only makes it well-defined and subsumes the narrower checks it would otherwise need
(matching length, matching `kind` per position) — and it costs nothing, because an agent that wants different
content sends a message rather than editing one.

**A PATCH against a message carrying no blocks is refused**, which today's wholesale replace would happily
allow: with nothing stored, *"change only `state`"* has nothing to compare against, and a PATCH that
*introduces* a block is not resolution. This is the one case the state-only rule newly forbids rather than
merely narrows, so it is named rather than left to the implementer.

**Same-value PATCH is a no-op, not a violation.** The guard is *reject iff the current state is non-null **and**
the new state differs from it.* A5.6's `fake_agent` may re-affirm an outcome it already knows defensively, and
that must not be conflated with an illegal transition.

**An agent cannot correct a state it just wrote, and that is deliberate.** Once `message_updated` has gone out
the client has rendered the outcome, so flipping it afterwards is a decision un-happening — §7b on the other
axis. The remedy for a wrong PATCH is a new message, never a looser guard. **Written down so nobody "fixes"
this later by relaxing it.**

**The guard is read-compare-write and must run inside `db.transaction()`.** `update_message_blocks` is a
single blind `UPDATE` today (`messages/db.py:112-129`); adding a read step in autocommit is the TOCTOU
`db.transaction()`'s own docstring exists to describe — *"a bare SELECT-then-INSERT is not atomic: two callers
can both see no existing row, both act on that…"*. Two near-simultaneous PATCHes would each read `state = null`
and each believe its write legal; SQLite's row lock decides who commits **last**, not who was right. Same
`BEGIN IMMEDIATE` discipline as `fetch_and_ack`.

**Files.** `routes/bot.py` · `bot/models.py` (`BotPatchRequest`) · `messages/db.py` (`update_message_blocks`
gains the guard, inside a transaction) · `errors.py`.

**Done-when.** `pytest backend/tests/test_bot_messages.py`
**Observable.** PATCH a resolved block to a different state; refused, and the state stands. PATCH the same
state again; accepted as a no-op. PATCH a block whose `kind` or payload differs from what is stored; refused.

### A5.6 — `fake_agent` answers a confirmation, and expires an unknown one

**Goal.** The executable spec B2 copies: consume `type: "action"`, switch on `block_kind`, PATCH the block
to `confirmed`/`cancelled` — **and PATCH `expired` when it does not recognise the `callback_id`.**

That second behaviour is the one that matters, and it is why expiry can stay with the agent at all: see
*Decisions taken*. `fake_agent` demonstrating it is what stops B2 from being written without it.

**It must distinguish *never seen* from *already resolved*, and say so in its own code** — they are not the
same situation, and conflating them is what produces the false `expired` A5.5 exists to refuse. `fake_agent`
is the executable spec B2 copies, so a conflation here propagates into the agent.

**Files.** `scripts/fake_agent.py` (the `/confirm` command and `CONFIRM_BLOCK` already exist).

**Done-when.** `pytest backend/tests/test_fake_agent.py`
**Observable.** Curl a tap; the block's state flips and a `message_updated` lands on the SSE stream. Curl a
tap naming a `callback_id` it never issued; the block locks as expired.

### A5.7 — resolution carries `state` alone

**Goal.** `BotPatchRequest` becomes `{state}`. The guard keeps its terminality check and its transaction and
loses its content comparison, because a body that cannot express content has nothing to compare.

**Added mid-phase, because building `A5.6` proved the contract unimplementable by any real agent.** `A5.5`
made a resolution legal only if the PATCH echoed the stored block back byte-identical except `state`. But the
action update carries `{message_id, action_id, block_kind, callback_id}` and no content, and the Bot API has
no read — so the only source of that content is the agent's own memory of sending it. `fake_agent` passes
because it rebuilds one hardcoded block from a module constant; nothing else can.

**The expiry case is the one that cannot be patched around, and it is what forces this rather than a store
change.** The unknown-`callback_id` rule answers a tap whose decision the agent has forgotten — and the same
loss took the block's `summary` and `payload` with it. Requiring content to resolve makes the rule
unsatisfiable in exactly the situation it exists for. Retaining block content in the agent's store fixes the
ordinary path and does nothing here, which is why the fix is on the wire and not in `APP_CHANNEL_PLAN`.

**Addressing is already settled and is not re-opened.** The body names no block because `A5.2` guarantees at
most one per message and the URL already carries `message_id` — the same reasoning that kept `id` off the base
envelope. If the one-block rule is ever dropped, an address arrives with it, exactly as that decision says.

**What `A5.5` keeps.** Terminality, the `already_resolved` refusal with its `detail`, the read-compare-write
inside `db.transaction()`. Only the content comparison goes. **`state`-only is now structural rather than
validated** — the same move `A5.1` made when it put the block envelope's generic mechanisms into the type
instead of leaving them conventions.

**Files.** `bot/models.py` (`BotPatchRequest`) · `routes/bot.py` · `messages/db.py` (`update_message_blocks`
loses `_without_state`, keeps the guard) · `scripts/fake_agent.py` (stops reconstructing `CONFIRM_BLOCK`).

**Done-when.** `pytest backend/tests/test_bot_messages.py backend/tests/test_fake_agent.py`
**Observable.** A resolution PATCH carrying only `{"state": …}` settles the block. A second PATCH to a
different state is refused; the same state is a no-op. `fake_agent` expires an unknown `callback_id` without
knowing anything about the block.

### A5.8 — `fake_agent`'s store sweeps on its own TTL

**Goal.** An untapped confirmation expires by itself, on a timer, the way ARCH §5 already says an agent's
store does — so the fixture demonstrates the whole expiry rule rather than half of it.

**Added after a device session, and the gap is real rather than tidy-minded.** `A5.6` built a store keyed by
`callback_id` and the reactive half of expiry: a tap naming a handle the store never issued is answered
`expired`. But ARCH §5 attributes more than that to the agent — *"the only thing that ever writes `expired` is
the agent, whose confirmation store sweeps on its own TTL"* — and nothing in the fixture sweeps. `fake_agent`
is the executable spec `B2` copies, so a fixture modelling only the tap-driven half is one `B2` can be written
wrong from.

**The store has to grow to carry it, which is the substance of this slice.** Tap-driven resolution gets
`message_id` from the action update for free, so `A5.6`'s `dict[callback_id, state | None]` never needed one.
A sweep PATCHes a block **with no tap to source it from**, so the entry must hold `message_id` and the time it
was sent. That is why this is not a loop over the existing dict.

**A sweep and a tap can race, and the loser is refused by design.** `A5.5` makes a resolved `state` terminal,
so a sweep firing just after a tap resolved the same block gets a 422. `APP_CHANNEL_PLAN` B2 states the rule
this must follow: *"That is the correct outcome, not an error to surface, log loudly, or retry."* The sweep
swallows the refusal. **This is the first executable demonstration of that requirement** — worth more than the
sweep itself, because it is the half of `B2` a reader is most likely to implement as a retry loop.

**The TTL is a flag, not a constant** — the fixture's existing `--think-delay` sets the precedent, and a demo
that cannot show expiry inside a minute cannot show it at all.

**Files.** `scripts/fake_agent.py` (plus its tests).

**Done-when.** `pytest backend/tests/test_fake_agent.py`
**Observable.** Send a confirmation, tap nothing, wait out the TTL: the block locks as `expired` on the phone
with no interaction. Resolve one inside the TTL and it is never swept.

### M5.3 — the tap

**Goal.** The phase's point: tap Confirm on the phone, the agent resolves, the block locks.

Carries the three-state render (live → awaiting → locked), the offline pre-flight, the stale-error
re-render, and the network-failure retry state. The pre-flight is the one pattern salvaged for this path —
refuse and never touch the network — which is ARCH §4's asymmetry with queued messages, deliberately.

**Files.** new `data/actions/ActionsApi.kt` · `ui/chat/blocks/` · `ui/chat/ChatViewModel.kt`.

**The awaiting state is never persisted** — on restart the truthful render is the hub's state, which M5.4
corrects. Persisting *awaiting* would persist a claim the app cannot verify.

**The awaiting state times out, and the timeout must not offer a retry.** If the agent is down the tap sits
durably in `bot_updates` and will be delivered whenever it returns, so a retry sends a *second* action. The
copy says Jarvis has not answered; it does not invite a re-tap.

**Done-when.** `./gradlew :app:testDebugUnitTest --tests '*ActionsApi*'`
**Observable.** On the phone: tap Confirm → `fake_agent` resolves → it locks. With the network off, the tap
is refused rather than queued.

### M5.4 — reconciling a resolution the app never saw

**Goal.** A confirmation resolved while the phone was not listening stops being drawn as live.

**This is an honesty bug, not a correctness bug, and the distinction is what keeps it small.** The hub's
re-validation already makes a stale tap *safe* — A5.4 refuses it with the current state, which renders as
locked. What is wrong is only that the app **displays** a live button that isn't. So: on SSE (re)connect and on
cold start, refetch the cached messages carrying an unresolved interactive block — the client knows exactly
which, and there will normally be zero or one.

**No new endpoint.** `before_id=<id + 1>&limit=1` returns exactly the message with that id off the existing
`GET /v1/messages` (`get_page`'s `before_id` branch is `WHERE id < ? ORDER BY id DESC LIMIT ?`). ARCH §5 sets
the precedent explicitly — search jump-to-context composes `before_id`+`since_id` rather than adding
`around_id` *"only if that proves annoying"*. A one-line comment carries the constraint, since the call reads
oddly without it.

**Files.** `data/events/EventStream.kt` (the reconnect hook) · `data/cache/MessageDao.kt` (select the rows
with a live block) · `data/chat/MessagesApi.kt` · `ui/chat/ChatViewModel.kt`.

**This also covers the TTL case** — an expiry PATCH missed while offline arrives by the same route, which is
why agent-owned expiry needs nothing further here.

**Done-when.** `./gradlew :app:testDebugUnitTest --tests '*Reconcile*'`
**Observable.** Resolve a confirmation by curl with the phone in airplane mode; on reconnect the buttons lock
without a tap.

### M5.5 — the unknown-block chip

**Goal.** A block this app cannot render degrades quietly, and the rest of the message still renders.

`fake_agent`'s existing `card` is the producer — which is why this is verifiable on glass at all. The hub
rejects genuinely unknown kinds by design (§5), so without confirmation-only scope this chip could never
have been exercised end to end.

**One neutral line, not two cause-specific ones** *(decided with the user on glass, reversing this section's
earlier plan)*. The reasoning that produced the split still holds and is recorded in ARCH §5: *"update the app
to see this"* is true of version skew and a lie about a kind no version will ever render, so no single message
may offer an update. **What the split missed is that skew cannot happen yet.** The hub rejects an unrecognised
`kind` at the door, so every block reaching a phone carries a kind the hub knows — version skew requires a
deploy that adds a kind an installed APK predates, which has not occurred. Every unknown block on the device
today is the deliberately-unrendered case.

**Built, it read as the redundancy it was.** The chip's own label already says the block cannot be shown; a
cause line for the only reachable cause then restates it, because there is no action to offer — *"Can't show
this yet"* above *"This app does not show that yet."* The two-line shape only earns itself when the second
line is an action, which is true of skew alone. So the chip carries one line, honest for both causes because
it promises nothing, and **the cause machinery goes with it** — the enum, the kind-set and the selection
function are a branch, a duplicated taxonomy and a second string serving a case that cannot occur (§7c makes
reinstating them one branch and one string on the day a deploy adds a kind).

**The summary is the message's text, and the chip is left alone** *(decided with the user)*. An earlier
reading had the chip quoting `summary` inside itself — *"[Signal Lost] — this app doesn't show cards yet"*.
That is reversed: `M5.1a`'s `summary` renders as the message's own text element, above the chip, and the chip
keeps exactly the shape the design draws. It costs no new component — text and blocks already render as
independent stacked elements (see *Decisions taken*), so an unrenderable block simply contributes its plain-text
representation to the slot that already exists for prose. Slice 0's two strings stay the chip's entire content,
as the *cause* wording, unchanged.

**No conditional on `summary`'s presence** *(the user's call, and the reasoning generalises)*. It is required
on every kind (§5), so a fallback render for its absence would design for a state the contract forbids. The
client's `UnknownBlock.summary` is nullable as an artifact of lenient decoding, not because absence is a real
case — and a branch nothing can reach is the same defect as a field nothing reads. A block arriving without one
is a producer bug, and the hub's `extra="forbid"` validation is where that gets caught.

**Files.** `ui/chat/blocks/`.

**Done-when.** covered by M5.1's decode test; the render is on glass.
**Observable.** A card message shows the chip, and its `text` renders above it untouched.

### M5.6 — delete `docs/SALVAGE.md`

**Goal.** Retire the scaffolding, without stranding what cites it.

**Not a `rm`** — sized by what it orphans: `CLAUDE.md` (the routing-table row) · `JARVIS_APP_IMPL.md`
(the paragraph defining the file's life) · `JARVIS_APP_ARCHITECTURE.md` §10 D18 (cites `SALVAGE.md §2.1, §2.4`
as its evidence) · and three skills — `jarvis-plan`, `jarvis-amend`, and `jarvis-import`, whose entire premise
is the sheet.

**Worth knowing before starting:** A5 and M5 import nothing as code, so **the last import already landed in
M4** — IMPL's stated trigger has passed. What remains in the file for this phase is prior-art pointers into
an archive that stays readable.

**Done-when.** No code. Every citation above resolved, and the substance IMPL is supposed to carry actually
carried.
**Observable.** Nothing.

### Device-found refinements *(on glass, after the slices; each clears before the phase merges)*

Surfaced when the user ran the built confirmation on a device. Each is its own small slice on this branch, the
same convention M4's device-found fixes followed.

#### M5.fix-pill-ripple — the confirm/cancel ripple matches the pill, not the box behind it

**Goal.** The press ripple on a confirmation button follows the pill's stadium shape. **The pill's own look
does not change** (decided with the user) — only the touch feedback.

**The defect.** `ConfirmationPill` (`ConfirmationBlockCard.kt`) puts `.clickable` on the outer 48dp
`defaultMinSize` box and clips the stadium on an *inner* box, so the ripple paints a 48dp rectangle behind a
rounded pill. This is the square-ripple-on-a-rounded-target bug M4 already hit and named
(`M4.fix-attachment-colours`: *"clip the touch target, never shrink it"*).

**The fix, and its one real constraint.** Clip the indication to the pill's shape **before** `.clickable`, the
`CircularAttachmentAffordance`/`JumpToNewestButton` pattern adapted from a circle to a stadium. The ≥48dp
touch target is a standing quality bar and **must not shrink** — so if the visible pill is shorter than 48dp
on either axis, the ripple matches the pill while the extra hit area beyond it carries none (the same
target≠visual split `M4.fix-staged-chip-design` used). If the pill already meets 48dp, one clipped clickable
box at the pill's own size is the whole fix.

**Files.** `ConfirmationBlockCard.kt` (only `ConfirmationPill`). Watch whether the existing shared affordance
fits or whether a stadium wants its own tiny wrapper — do not force a circle helper onto a pill.

**Done-when.** No Compose harness, so the covered part is whatever pure helper falls out (likely none); the
ripple shape is on glass.
**Observable.** Press-and-hold a confirm or cancel button: the ripple is a stadium that matches the pill, not
a rectangle. The pill looks identical to before at rest.

#### M5.fix-state-jumps — kill the layout jumps between confirmation states

**Goal.** The card no longer jumps when it moves between renders (live → awaiting → timed-out → locked, and
the error strip appearing/disappearing). **De-jank only, height smoothing only — model A, decided with the
user.** No content cross-fade (`AnimatedContent`) and no bespoke motion.

**The fix.** A single `animateContentSize()` on the card's inner column, so the container's height interpolates
once between two real render states while the `when(renderState)` content swaps **atomically** inside it. The
`ActionErrorStrip` outside the card fades/expands in via `AnimatedVisibility` rather than popping.

**The one hard requirement, and the trap it names** *(the user's constraint)*. A live→resolved transition
(both directions of null-state → locked, e.g. a resolution arriving over SSE while this device never tapped)
**must animate straight to the final height** — never *buttons vanish → card shrinks to the bare question →
footer mounts → card grows*. That two-step collapse-then-grow is what happens if the buttons and the footer
get **independent** enter/exit animations (per-child `AnimatedVisibility`), each resizing the container in
turn. So: **do not stage the children independently.** One `animateContentSize` on the container plus an
atomic swap of the `when` branches gives a single monotonic height move, because `animateContentSize`
interpolates between the *measured* sizes of consecutive compositions — the live row's height and the locked
footer's height — with no intermediate empty state. The builder must confirm no frame renders the card with
neither the row nor the footer present.

**§7b holds:** height-only means there is no mid-fade instant where the awaiting row could read as tappable —
which is part of why A was chosen over a cross-fade.

**Files.** `ConfirmationBlockCard.kt`.

**Done-when.** No Compose harness; the pure `confirmationRenderState` mapping is unchanged, so its existing
test still passes. The motion is on glass.
**Observable.** A resolution arriving over SSE animates the card's height **once, straight to the resolved
height** — no collapse-then-grow. Tapping a button (live → awaiting → locked) likewise animates smoothly, and
the error strip eases in rather than popping.

#### M5.fix-awaiting-flash — only show "waiting" when there is a real wait

**Goal.** On the tap path, stop the "waiting for Jarvis" dots-row flashing for milliseconds. Found on glass:
a `confirmation` resolves fast — **B2 answers it below the LLM, no turn** — so `live → awaiting → locked`
fires as two height animations a few ms apart, and the second interrupts the first mid-tween. The dots convey
nothing when the answer is instant. **This is a production case, not a local artifact:** the below-LLM resolve
is quick over the real network too. Decided with the user — the "delay-and-skip" model (B of three options).

**The behaviour.**
- On tap the buttons **commit immediately** — non-interactive, no second action possible, and **no layout
  change** (the row stays the same height). A subtle committed cue is welcome but minimal; its exact look is
  on-glass, the user judges it.
- The dots-row appears **only if the answer has not arrived within a grace window (~250ms)** of the tap being
  accepted. A fast resolution goes straight `committed → locked` — one height animation, dots never shown.
- A genuinely slow resolution (agent busy, poor network) shows the dots as designed, then locks.

**Where it lives, and the pattern to follow.** `ChatViewModel`, not just the card. Today `tapConfirmation`
sets `ConfirmationTapState.Awaiting` the instant the `202` lands (`ChatViewModel.kt`), and that is what draws
the dots. The fix delays *setting Awaiting*: on `202`, render the committed state and start a **cancellable
delayed job** (~250ms) that promotes to `Awaiting` only if still unresolved — the exact shape of the existing
`startAwaitingTimeout`. `block.state` already wins unconditionally once `message_updated` lands
(`confirmationRenderState`), so a resolution during the grace needs nothing special: it renders `Locked` and
the pending promotion is moot (cancel the job). The awaiting **timeout** must start when Awaiting actually
begins, after the grace — not at tap.

**§7b — the committed buttons must not lie.** They look present but are inert, so the guard against a second
action must cover the committed state too (extend `tapConfirmation`'s existing double-tap guards, which today
key on `Awaiting`/in-flight). And a committed button that still looked freely live would invite a tap it will
drop — the minimal committed cue exists to answer that, not for decoration.

**Files.** `ChatViewModel.kt` (the tap-state timing, a committed state, the delayed promotion + guard) ·
`ConfirmationBlockCard.kt` (a committed render of the button row — inert, same height) · and the pure
`confirmationRenderState`/state models the two share.

**Done-when.** The pure `confirmationRenderState` mapping gains the committed case and is covered in
`ConfirmationRenderStateTest`; the ViewModel's delayed-promotion + double-tap-guard logic is unit-tested where
the existing tap tests live (the timing is testable with a virtual scheduler, the pattern `startAwaitingTimeout`
already uses). The *feel* — no flash on a fast tap, dots on a slow one — is on glass.
**Observable.** Tap Confirm against the live hub: the card goes **straight to locked with no dots flash**.
Force a slow answer (raise the agent's think-delay, or throttle) and the dots-row appears as before, then locks.

## Decisions taken

- **`destructive` is dropped, not deferred with intent** *(with the user)*. The question lives in `text`,
  which already carries the weight; a second visual channel adds emphasis, not information (§7b). It cannot
  be a safety mechanism — §7 accepts that a stolen `AGENT_TOKEN` posts confirmations as Jarvis, and such an
  attacker sets the flag to false. And a flag the agent must remember to set correctly is the
  convention-the-LLM-forgets that §5's no-prose rule exists to make unexpressible. §7c keeps it free to add
  the day a real case wants it. **This closes IMPL §M5's second open item** — resolved, not carried forward.
- **The `form` field taxonomy is not invented here** — it moves below the line with the block that needs it,
  which also closes IMPL §M5's first open item. Inventing a taxonomy for a producer that does not exist is
  the field-nothing-reads failure at schema scale.
- **`values` does not ship on the action payload.** It exists for exactly the form case; with `form`
  deferred, nothing reads it (§5). The form phase adds it.
- **The three other hub block models stay.** They are built, tested, and validating them *is* the hub's job —
  and keeping them is what gives M5.5's chip a live producer. Deleting them would also force an amendment to
  ARCH §5's taxonomy table, which otherwise stays true.
- **A confirmation tap needs a third render state**, because the POST cannot carry the outcome — the answer
  returns asynchronously over SSE after a round trip through the agent. Approved with the user.
- **Per-confirmation button wording needs no contract change** — `confirm_label`/`cancel_label` already exist.
  ~~A `title` on the block was considered and declined: with the question in `text`, a title is the
  asked-twice problem in miniature.~~ **Reversed by the ruling below** — the premise (the question lives in
  `text`) is gone, so the asked-twice problem it guarded against no longer exists. `ConfirmationPayload` now
  carries `title` (optional, conditional row) and `body` (required); see `A5.1a`.
- ~~**The question stays in `text` — but §5's stated reason is not the reason.**~~ **Reversed a second time, now
  by the user's own ruling rather than by re-derivation** — recorded rather than deleted, because the
  reasoning that produced it is worth having if this is ever challenged again. Originally: challenged by the
  user and re-examined rather than defended. §5 argued *"don't fill both is a convention the LLM forgets"*,
  and that did not survive contact with `APP_CHANNEL_PLAN` B4: **block payloads are never LLM-generated
  JSON** — tool code builds the dict, and the LLM only decides to call the tool. Two unwritten reasons carried
  it instead, and Slice 0 recorded them: the **notification body**, derived from `text` (§5 *Text*) — prose in
  the block meant `text` went null, so a confirmation reached the lock screen saying nothing about what it
  asked; and **search** — M6 indexes messages, and prose inside a JSON blob column is not in that index
  without a separate decision. **The user's principle overrides both**, rather than answering them on their
  own terms: *a block's payload should contain all the information necessary to render that block.* The two
  costs are answered by a new field instead of by keeping the question in `text`:
  - **Every block gets a required `summary`** — its plain-text representation, the fallback wherever the
    block itself cannot be shown (an old client's chip, a notification, a search snippet). It answers the
    notification-body cost — the chain now falls to a block's `summary` before the old synthesised stub,
    *"Jarvis needs your confirmation"*, which is reached only when neither `text` nor a block is present —
    and it answers the search cost *better* than `text` ever did, because it stays truthful for a kind that
    is not prose at all, where `text` only ever worked for `confirmation`.
  - **`ConfirmationPayload` gains `body` (required) and `title` (optional, conditional row).** `body` carries
    the question that used to live in `text`. Both land in `A5.1a`/`M5.1a`, not `A5.1`/`M5.1` — the ruling
    arrived after those slices shipped.
- **All blocks share one base envelope — `{kind, state, payload}`, `payload` discriminated on `kind`** *(the
  user's call, and taken now rather than at the second renderer, to avoid drifting from the context that
  designed it)*. **The envelope later gained a fourth field, `summary`** (required on every kind — see the
  reversal above, and `A5.1a`); the three consequences below predate that addition and are unaffected by it.
  Three consequences worth holding onto:
  - **`state` is `str | null` on the base, and the vocabulary is the payload's business.** The generic
    mechanisms only ever need *resolved or not*, so `state is not None` is a staleness test valid for every
    kind that will ever exist — which closes the hole where `card` and `form` carried no `state` and could
    therefore never be re-validated. Per-kind narrowing keeps the strictness (A5.1).
  - **No `id` on the base.** It would be a field nothing reads: the at-most-one-interactive-block rule already
    makes `{message_id, action_id}` unambiguous. If that rule is ever dropped, `id` arrives with it — §7c
    keeps that free.
  - **`payload`, not `values`.** `values` is already the action payload's name for submitted form data, and
    two `values` meaning different things is a collision worth not shipping *(agreed with the user)*.
- ~~**The client composes `text` and the block into one surface**~~ *(the user's proposal, taken — then
  overridden by his own later ruling)*. Originally: the question stayed in `text` on the wire, and the
  *renderer* bound it to the block — a confirmation container whose body was the message's markdown, with the
  buttons attached — rather than a paragraph with buttons floating below it. No contract change was needed,
  since §5 already says render order is not contract; it removed the one real objection to
  prose-outside-block, that the binding between question and buttons was implicit. **Reversed by the same
  payload-contains-everything ruling above:** the question now lives in the block's own `body`, so there is
  nothing left in `text` to bind — the block renders as an **independent stacked element** instead, the same
  way multiple attachments already render as separate things that need not relate to each other. **What
  `M5.2` must state now, replacing the old rules this bullet gave it:** the block renders on its own whether
  or not `text` is present; `title`/`body` come from its own payload, never from `text`; `text` + attachments
  + a block render as independent elements, stacked (this is also the answer to *Open questions* #2 below,
  resolved rather than carried); long-press selection still acts on whole messages (M3.2), so Copy/Share are
  unaffected, and the selection tint covers each element it always covered — there is no shared container left
  to extend it over, which removes a device-found detail the old design needed rather than adding one.
- **At most one interactive block per message, validated inbound.** *(Its justification narrows here, but the
  rule itself does not change — do not conflate the two.)* It no longer also underwrites the composition rule
  above, which needed exactly one block for `text` to bind to and no longer binds to anything. It stands on
  the addressing argument alone, which was always sufficient on its own: making it a hub rule **dissolves the
  block-addressing problem** — `{message_id, action_id}` becomes unambiguous, so no `block_id` is invented and
  three existing models keep their shape. **Cost:** a message cannot carry a card *and* a confirmation. B4's
  workout card is a single card, so it costs nothing above the line, and §7c keeps it revisitable.
- **A confirmation tap posts a reserved `action_id` — `"confirm"` or `"cancel"`.** `card` and `buttons` have N
  affordances the agent declares, so their taps name a declared `action_id`; `confirmation` has exactly two
  outcomes implicit in the kind, and nothing declares them. Giving `ConfirmationBlock` its own `Action`s was
  the alternative and was declined: the agent would author ids for two fixed outcomes — more rope, no gain.
  **This closes the third open hole found while drawing the data flow.**
- **Expiry stays with the agent** *(decided by the user)*, which leaves §10 D13 intact and takes a contract
  change, a hub clock and a wire deadline out of this phase. It holds on **one** addition, and the whole
  decision rests on it: **an action naming a `callback_id` the agent's store does not know must be answered
  by PATCHing the block to `expired`.** An unknown `callback_id` *means* expired — the decision being tracked
  is gone — so the tap gets a truthful answer and the block locks. Without it, `store.resolve()` is a silent
  no-op and a confirmation orphaned by an agent restart can be tapped forever with no effect, which is §7b.
  This is a **B2 requirement**; A5.6 demonstrates it in `fake_agent` so B2 cannot be written without it.
  **Accepted risk:** until it is tapped, an orphaned confirmation still *looks* live. Far weaker than a
  button that never works — the affordance tells the truth the moment it is used.
- **The build order interleaves the hub and client halves** *(with the user, replacing a contiguous
  hub-then-client order)*. Reasoning is at the head of *Slices*: the only unproven thing in this phase is the
  client's rendering of the confirmation, so it reaches glass as early as the contract allows, against the
  PATCH route that already exists, rather than sitting behind slices of well-understood plumbing. The
  checklist encodes build order by position above the MVP line, so Stage 5's A and M items interleave there —
  **which is the established convention rather than a departure from it**, Stage 4 having already run
  `A3 → M3.2 → M4 → B1.6`. An earlier draft of this bullet claimed the opposite; it was simply wrong, and
  checkable.
- **Glass moved from slice four to slice six, and that is a cost of the ruling, not a re-opening of the
  ordering question.** `M5.2` cannot render `title`/`body` before the envelope carries them end to end, so
  `Slice 0.2 → A5.1a → M5.1a` has to precede it — there is no way to front-load `M5.2` ahead of the fields it
  reads. The run from the catch-up through `M5.2` is still unbroken and still first, which is the part of the
  original argument that actually mattered; only the slice count changed, not the shape of the argument.
- **The catch-up is three slices, not one, and keeps the phase's A/M split** rather than a single cross-stack
  commit *(this plan's own call — see the catch-up's head note, above, for the full reasoning)*. Each half's
  `Done-when` is independently provable exactly as `A5.1`/`M5.1`'s were, so bundling them would trade a real,
  already-established convention for a smaller diff count with no reviewability gain. The doc reconciliation
  is the one genuinely single thing here and stays one slice, `Slice 0.2`, ahead of both — the same shape
  `Slice 0 → A5.1 → M5.1` already used once, not a new pattern.
- **`summary` does not violate the never-carry-a-field-nothing-reads rule, even though a `confirmation`'s own
  `summary` has no reader inside this phase.** Worth settling deliberately, because the phase gate will ask.
  Two arguments, and either alone would carry it: first, `summary` lives on `BlockBase`, not per-kind — it is
  *one* field shared structurally by all four kinds, the same way `state` already is, and `M5.5`'s chip reads
  it this phase for the three kinds that produce an unrendered block (`card` concretely, via `fake_agent`).
  Making it optional, or omitting it from `confirmation` specifically, would mean either reopening the
  four-disjoint-models shape `A5.1` already closed, or a field that is required for some kinds and not others
  on one shared base — worse than a temporarily quiet field on the one kind that happens to render itself.
  Second, `confirmation`'s `summary` is not merely declared and unread: `A5.1a`/`M5.1a` both test it directly
  (a 422 when it's missing, a decode assertion that it round-trips) — the rule's harshest form targets a field
  with *no* test and *no* planned reader anywhere, and this field has a real test now and two named, already-
  planned MVP readers (Stage 6's push notification fallback, M6's search index), not speculative ones. The
  alternative — holding `summary` back until Stage 6 or M6 actually reads it — would require inventing a
  second, later contract change to add what the user has already ruled is required now, which is a worse
  shape than one field sitting quietly on one kind for a few slices.
- **A superseded §10 deferral is deleted, not struck through and kept — corrected before it shipped, not
  after.** `D45` (title, declined) is exactly this case: its premise is gone because the thing it declined is
  now built. §10 is titled *Deferred — not planned*; a built thing is neither. Precedent already in this
  repo's own history at `M4.4c.5`: *"ARCH §10's entry deleted, not reworded."* The append-only rule that
  governs this file's codes protects against renumbering or reuse — it says nothing about keeping an entry's
  *prose* once its premise is gone, and conflating "don't reuse the code" with "don't delete the paragraph" is
  a misreading worth naming so it isn't repeated. `D46` is the adjacent, narrower case: its *decision* still
  holds (destructive styling stays dropped, reconfirmed by the user), but one clause inside it now names the
  wrong field (`text` instead of `body`) — fixed in place, not deleted, because nothing about the decision is
  superseded, only a sentence describing where the words live. Both land in `Slice 0.2`, above.
- **`docs/design/hub-foundations.md`'s two stale claims are both owned here, even though only one is caused by
  this ruling.** The confirmation-prose claim is this ruling's direct casualty and belongs in this catch-up on
  its own merits. The hub-side-leniency claim predates it entirely — it went stale at `A5.1` (`dcc2632`) when
  the lenient-read apparatus was deleted, and no review since caught it. Recorded as a real, separate finding
  rather than folded in silently: **it is owned here as a matter of practical sizing** (one small file, no
  other doc cites it, one person already in the file for the other reason), **not because this ruling caused
  it.** A future reader diffing this catch-up against its stated scope should find this bullet rather than
  wonder why an unrelated fix rode along.
- **The two halves of *resolved is terminal* refuse from different layers, and that is the plan's choice rather
  than drift.** `A5.4`'s client-facing half checks in `routes/actions.py`, matching every other `ApiException`
  raise in the repo — they all live in a route or a route-adjacent dependency, and every `db.py` returns rows
  or `None` for its caller to interpret. `A5.5`'s agent-facing half instead raises from inside
  `update_message_blocks`, because **the guard and the write must be one atomic read-compare-write** and that
  function *is* the single write path to the `blocks` column; hoisting the decision to the route would put the
  compare on one side of the call and the write on the other, which is the TOCTOU the transaction exists to
  close. The cost is a genuine inconsistency between two code paths of one named invariant, and a `db.py`
  module that no longer merely reads and writes rows — its docstring is corrected to say so. **Recorded because
  a future reader will otherwise read it as drift and "fix" it by moving the guard out**, which would quietly
  reopen the race.
- **A resolution PATCH carries `state` alone, superseding `A5.5`'s content comparison** *(decided with the
  user, after `A5.6` was built)*. `A5.5` required the PATCH to echo the stored block back unchanged except
  `state`, reasoning that this gave the guard a stable notion of *the same block*. That reasoning was sound
  and the conclusion was still wrong, because **it assumed the agent could supply the block** — and nothing
  gives it one: the action update carries no content, and the Bot API has no read. The failure is total in the
  expiry case, where the agent has forgotten the decision *and* its content in the same loss, so the tap the
  unknown-`callback_id` rule exists to answer is the one it could never answer. Only `fake_agent` was ever
  able to comply, by rebuilding a hardcoded constant — **the fixture's cheat is what hid the hole**, and it
  surfaced only when a reviewer asked what a real agent would do instead. The fix is on the wire rather than
  in the agent's store: a store that retains block content still cannot help the case that lost it. What
  `A5.5` keeps is everything else — terminality, the refusal and its `detail`, the transaction. **Recorded so
  the reversal reads as a phase learning something, not as two slices disagreeing**; and `§7c` is what makes
  it free, one hub deploy and no migration.

## Deferrals raised

Each needs a code and an ARCH §9 entry **before the slice that defers it lands** — Slice 0 carries them.

- The `card` renderer, the `buttons` renderer, and the `form` renderer + its field taxonomy + local drafts.
- ~~A `title` on the `confirmation` block.~~ **No longer deferred — it ships in this phase.** The
  payload-contains-everything ruling (see *Decisions taken*) added `title` to `ConfirmationPayload` directly,
  landing in `A5.1a`/`M5.1a`. Left struck rather than removed **here** — this plan doc's own convention is to
  keep superseded reasoning visible, per the brief that opened this catch-up. **This is not the same rule as
  ARCH §10's, and the two must not be conflated:** the corresponding `D45` entry in `ARCHITECTURE.md` §10 is
  **deleted outright**, not struck through — see *Decisions taken*, below, for why a live doc's decision log
  and this phase's own working notes take different treatment of a superseded entry.
- `destructive` styling — dropped rather than binned; recorded above with its reasoning.

**Found while building A5.1 and *not* deferred — it became A5.R above** *(the user's call)*. Recorded here
because the reasoning that moved it out of this section is worth keeping: diagnosis showed a defect in
production code rather than a test artifact, with a small scoped fix, so neither a §9 code nor a §10 accepted
risk fitted — §10's entries are all deliberate scope cuts with named reversal triggers, and *"we know how to fix
this crash but won't"* is not one.

**Still open, and genuinely deferred — the intermittent hang.** Distinct from the segfault and *not* caused by
it or by A5.R: measured at **`1/20`** on `563fdfe` with no fix applied. Three worker threads park past 45s —
two inside the raw `sqlite3.connect()` C call at `db.py:20` and one inside `conn.close()` — and every stuck
thread's last trace is *before any pragma runs on that connection*, which rules out `journal_mode=WAL`
contention as literally stated. Best-supported read, explicitly **not** confirmed: an opening and a closing
connection contending inside SQLite's WAL shared-memory bookkeeping, which `busy_timeout` never sees — the only
clean explanation for a 45s park under a 5000ms timeout. Pinning it needs `strace`/`gdb` into the C library.
Filed as **`P22.1`** in ARCH §9, Stage 22 — Hub reliability, a new backend/test-infra bin rather than a
force-fit into the client-surface Stage 15–21 bins.

**One claim made here was false, and it is worth knowing which:** that the crash could mask a real failure in
CI. `.github/workflows/ci.yml:39` is a plain `pytest` step and a segfault exits 139, so the build already goes
red — there was never a silent green. The real residual risk is narrower and human: no pytest summary on a
crash, so once this is a *known* flake the reflex is *"re-run, it's the segfault"* without checking whether a
genuine failure also appeared in that run. **`pytest-forked` would fix that localisation** and is noted rather
than taken: it is a new dependency (stop-and-ask), and fixing the root cause makes it buy nothing.

**To `APP_CHANNEL_PLAN.md`, before this phase closes** — two requirements on B2, from *Decisions taken* and
A5.5. The receiving doc gets them before the slice that depends on them lands.

- B2 must PATCH `expired` on a `callback_id` it has **never seen**, and must distinguish that from one it has
  **already resolved** — conflating them is what produces a false `expired`.
- **A PATCH can now legitimately be rejected**, which it never could before: the losing side of a
  broadcast race gets a refusal, and that is the correct outcome, not an error to surface or retry.

## Open questions

Slice 0 settles this one, because it is a §7b compliance question rather than copy:

1. **The two chip strings** (built at M5.5) — one for a kind the hub knows and this app deliberately does not
   render, one for a genuinely unrecognised kind. §5 specified only the second.

Decided inside the slices that own them:

2. ~~**Whether attachments sit inside the confirmation container or above it** (M5.2) — the composition rule's
   one unresolved case.~~ **Resolved, not open** — the composition rule it depended on is reversed (see
   *Decisions taken*); there is no container left to be inside, so attachments render alongside, as their own
   element, like everything else.
3. **The awaiting timeout's length and copy** (M5.3). Long enough not to cut off an agent mid-turn.

Genuinely blocked on external input, not decided inside a slice:

4. **The `awaiting` and `locked` visual states** (M5.2) — not mocked; only `live` exists in the design, which
   is being drawn in parallel with this catch-up. `M5.2` needs, per state: for `awaiting`, whether both
   buttons disable or only the tapped one, whether the tapped button carries its own visual change or the
   whole card dims, and whether `title`/`body` stay as-is; for `locked`, whether the buttons stay visible with
   one marked selected or the card collapses to a single outcome line, whether an icon or a colour change
   marks the resolved side, and whether the copy changes at all. Do not guess at these — `M5.2`'s own section
   states this is a stop-and-ask blocker (`CLAUDE.md`), not a detail to fill in during the build.

## Review

Reviewed blind at `96b7b0b` against the authorities and the code. Six findings; five taken, one taken in
part. Recorded because the reasoning matters more than the outcome:

- **The chip's wording was a §7b violation filed as a copy question** — the finding was that the *altitude*
  was wrong, not the observation. Now Slice 0's, above.
- **The confirmation-broadcast race could overwrite a correct `confirmed` with `expired`.** Real, and the fix
  moved from B2's store semantics to a hub invariant — see A5.5.
- **`state: str | None` on the base needed its enforcement mechanism named.** Inheritance with per-kind
  narrowing, not a `model_validator` — see A5.1.
- **`GET /v1/messages/{id}` was unnecessary and the plan claimed no alternative existed.** Wrong; a slice was
  deleted — see M5.4.
- **A5.3 bundled four things behind a *cannot split* argument covering two.** The one-block validator moved out
  — first into A5.1, on a *"same file anyway"* justification a later pass correctly called the same weak
  argument in reverse, and finally into **A5.2** of its own, beside the consumer that needs it.
- **Taken in part:** that base `state` on `card`/`form` is a field nothing reads. It is read — the generic
  re-validation reads `.state` for every kind on one path, which is the base's whole purpose, and applying the
  rule per-kind rather than per-shape would forbid any base class. **Withdrawn on re-review**, with a further
  argument in support: `FormBlock.state` is not someday-symmetry either — a submitted form locking against
  resubmission is the same *resolved* concept `confirmation` and `buttons` already have. The finding's sharper
  half stands and is recorded at A5.1: `form`'s payload churns again when its taxonomy is decided.
- **Verified sound:** every other file:line citation in the plan, the Done-when patterns, the SALVAGE orphan
  enumeration, and the reconnect bug itself.

A second pass reviewed the fold-in, since the write-once invariant was new design nobody had checked. It
found the invariant's direction right and closed two implementation gaps that would have made it unsound in
practice — a naive read-then-write guard, and a PATCH with no defined notion of *the same block*; both are now
in A5.5. It also **ran** the two things this plan had asserted from reasoning alone: Pydantic's enforcement of
a narrowed subclass field, and that `before_id=<id + 1>&limit=1` returns exactly one row including at the
newest-message boundary and under concurrent inserts. Both hold.

**Reordered after both reviews**, on the user's question of whether the ordering was right — the interleave,
the A5.4/A5.5 split, and the sweep folding into A5.1. A third pass reviewed the new order against the code and
**confirmed it**: the interleave's load-bearing claim holds (`routes/bot.py:156-176` PATCHes and publishes
`message_updated` today, so M5.2 demonstrates a lock with no action-endpoint code), and there is no
stale-shape window between the halves — verified three ways, including that `ChatEventHandler` decodes SSE
through the *same* blind `MessageDto.serializer()` as the history fetch, so both routes into the client share
one blind spot rather than two behaviours. It also found the one-block validator riding in A5.1 on the weak
argument this plan had already rejected once, and corrected a claim in this doc that was simply false. Both
are fixed above.
