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
**A5.1 → M5.1 → M5.2 reaches glass at slice four**, using the `PATCH /bot/v1/messages/{id}` that already
exists and the `CONFIRM_BLOCK` `fake_agent` already sends, with no action endpoint in play at all. If the
design does not survive contact with the device, that is known before the hub is built around it. It is the
same instinct as IMPL's *"a file arrives in the phase that consumes it"* — applied to a hub surface nothing
calls yet.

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

### M5.2 — a confirmation renders, and locks when resolved

**Goal.** The block draws in the message container, and a resolution locks it live. **The phase's first glass
moment, and the only slice carrying unproven design.**

Buttons are **inert** — no POST yet, and no action endpoint exists at this point. Resolution is demonstrated
with a curl'd `PATCH /bot/v1/messages/{id}`, which already exists and already publishes `message_updated`.
`confirm_label`/`cancel_label` drive the wording, with the client supplying the defaults when they are null.

**This is where the composition rule is proven or found wanting** — `text` and the block rendered as one
surface rather than a paragraph with buttons beneath it (see *Decisions taken*). It is the phase's only
genuinely new design, which is why it lands before the hub is built around it.

**Files.** new `ui/chat/blocks/` (the slot + the confirmation renderer) · `ui/chat/ChatComponents.kt`
(the container gains its third slot) · `ui/chat/ChatViewModel.kt`.

**Needs the design project** — the confirmation section of `Jarvis Chat - Content Types.dc.html` is the
authority. Map its values onto `LocalJarvisColors`; never its hex.

**Done-when.** No Compose harness in this repo, so the covered part is the state→render decision as a pure
function; the composable itself is verified on glass.
**Observable.** `/confirm` shows buttons; a curl'd PATCH locks them while you watch.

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
rule; and M5.2's composition rule, which has no meaning unless exactly one block exists for the text to bind
to. M5.2 renders correctly without the *enforcement* — nothing produces a two-block message today — so this
lands here rather than earlier.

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

**Two causes, two messages — and this is a §7b requirement, not copy polish.** ARCH §5 designed the chip for
**version skew** only: *"a phone cannot update in the same instant as the server"*, explicitly not a
compatibility hedge. Under this phase's scope a `card` is not skew — the hub accepts it, and **no** version of
the app renders it, by choice, indefinitely. So *"Update the app to see this"* would state something updating
will not achieve, which §7b forbids outright. The client can tell the two apart because it knows which kinds
exist but have no renderer: a **hub-known, deliberately unrendered** kind says the app does not show that kind
yet; a **genuinely unrecognised** kind keeps the skew wording. Slice 0 settles both strings; this slice builds
them.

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
  A `title` on the block was considered and declined: with the question in `text`, a title is the
  asked-twice problem in miniature. Additive later under §7c.
- **The question stays in `text` — but §5's stated reason is not the reason.** Challenged by the user and
  re-examined rather than defended. §5 argues *"don't fill both is a convention the LLM forgets"*, and that
  does not survive contact with `APP_CHANNEL_PLAN` B4: **block payloads are never LLM-generated JSON** — tool
  code builds the dict, and the LLM only decides to call the tool. Two unwritten reasons carry it instead,
  and Slice 0 records them:
  - **The notification body is derived from `text`** (§5 *Text*). A message with none falls back to a
    synthesised stub — *"Jarvis needs your confirmation"*. Prose in the block means `text` goes null, so every
    confirmation reaches the lock screen saying nothing about what is being asked — the one surface where a
    confirmation most needs to be actionable without opening the app.
  - **Search.** M6 indexes messages and returns a snippet; prose inside a JSON blob column is not in that
    index without a separate decision nobody has made. In `text` it is findable later; in the block it is
    invisible to search permanently.
- **All blocks share one base envelope — `{kind, state, payload}`, `payload` discriminated on `kind`** *(the
  user's call, and taken now rather than at the second renderer, to avoid drifting from the context that
  designed it)*. Three consequences worth holding onto:
  - **`state` is `str | null` on the base, and the vocabulary is the payload's business.** The generic
    mechanisms only ever need *resolved or not*, so `state is not None` is a staleness test valid for every
    kind that will ever exist — which closes the hole where `card` and `form` carried no `state` and could
    therefore never be re-validated. Per-kind narrowing keeps the strictness (A5.1).
  - **No `id` on the base.** It would be a field nothing reads: the at-most-one-interactive-block rule already
    makes `{message_id, action_id}` unambiguous. If that rule is ever dropped, `id` arrives with it — §7c
    keeps that free.
  - **`payload`, not `values`.** `values` is already the action payload's name for submitted form data, and
    two `values` meaning different things is a collision worth not shipping *(agreed with the user)*.
- **The client composes `text` and the block into one surface** *(the user's proposal, taken)*. The question
  stays in `text` on the wire, and the *renderer* binds it to the block — a confirmation container whose body
  is the message's markdown, with the buttons attached — rather than a paragraph with buttons floating below
  it. **No contract change:** §5 already says render order is not contract, *"purely how the client stacks
  three things it already holds."* This is what answers *"how do we control what is visible"* — the
  composition rule is ours, in one client file. It also removes the one real objection to prose-outside-block,
  that the binding between question and buttons was implicit. **Rules M5.2 must state:** no `text` → buttons
  only (legal, and the notification falls back to the synthesised stub); `text` + attachments + a block →
  decide whether the attachments sit inside the container or above it; long-press selection still acts on
  whole messages (M3.2), so Copy/Share are unaffected, but the selection tint now covers a container — a
  device-found detail.
- **At most one interactive block per message, validated inbound.** The composition rule above only has a
  meaning if there is exactly one block for the text to bind to — otherwise *"which question does the text
  belong to?"* has no answer. Making it a hub rule also **dissolves the block-addressing problem**:
  `{message_id, action_id}` becomes unambiguous, so no `block_id` is invented and three existing models keep
  their shape. **Cost:** a message cannot carry a card *and* a confirmation. B4's workout card is a single
  card, so it costs nothing above the line, and §7c keeps it revisitable.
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
  client's composition rule, so it reaches glass at slice four against the PATCH route that already exists,
  rather than sitting behind four slices of well-understood plumbing. The checklist encodes build order by
  position above the MVP line, so Stage 5's A and M items interleave there — **which is the established
  convention rather than a departure from it**, Stage 4 having already run `A3 → M3.2 → M4 → B1.6`. An earlier
  draft of this bullet claimed the opposite; it was simply wrong, and checkable.

## Deferrals raised

Each needs a code and an ARCH §9 entry **before the slice that defers it lands** — Slice 0 carries them.

- The `card` renderer, the `buttons` renderer, and the `form` renderer + its field taxonomy + local drafts.
- A `title` on the `confirmation` block.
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

2. **Whether attachments sit inside the confirmation container or above it** (M5.2) — the composition rule's
   one unresolved case.
3. **The awaiting timeout's length and copy** (M5.3). Long enough not to cut off an agent mid-turn.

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
