# Blocks and actions — invariants

What Stage 5 established: the interactive-block mechanism and the action path that resolves it, end
to end. Written as the rules a later change must not quietly break — a constraint, why it holds, and
**what breaks if you change it**. Not a code walkthrough; the code is in
`backend/jarvis_app_backend/messages/models.py`, `routes/actions.py`, `routes/bot.py`,
`messages/db.py`, `scripts/fake_agent.py`, and Android's `ui/chat/blocks/` and `ui/chat/ChatViewModel.kt`,
and its commit history is the record.

**This doc is general over every block kind.** `confirmation` is the one kind wired to a live handler
in MVP, so it is the running example — but every rule here is about *blocks*, not confirmations.
`card`, `form` and `buttons` inherit all of it; their renderers are the only thing deferred (post-MVP
Stage 21). Read a rule that says "a block" as meaning any kind, present or future.

---

## Blocks are interaction; attachments are bytes

A block is something you **tap**. An image, a voice note, a PDF is an **attachment**, rendered inline
(architecture §5). The split is not stylistic: a thing that could arrive as either would leave the
agent with no rule for choosing, so there is no `image`/`file` block kind and no `document`
attachment-that-is-really-a-widget. *Break it* — add a block kind that carries bytes, or an
attachment that carries an action — and the agent gains an ambiguous choice the taxonomy exists to
deny it.

## One envelope, `{kind, summary, state, payload}`

Every kind is the same four fields: `kind` selects the payload's shape, `summary` is the block's
plain-text representation, `state` is the resolution, `payload` carries what is specific to the kind.
`payload` is a union **discriminated on `kind`** — a tagged union, never an open bag.

**`summary` is required on every kind, and it is the field that lets a block degrade.** It is the one
thing any block can be reduced to *wherever the block itself cannot be shown* — an old client's chip,
a notification body, a search snippet. Putting it on the base rather than per-payload is what makes
that a structural guarantee instead of four separate promises: a kind that carries no prose of its own
(a `buttons`) still has a `summary`, so the notification chain and the search index read one field for
every kind. *Break it* — make `summary` optional, or derive it per-kind — and a new kind can ship a
block that a notification or the search index cannot represent at all.

**`state` sits on the envelope, not inside each kind, and that is the load-bearing choice.** The
generic mechanisms below (is this resolved? may this action still land?) are written **once**, over
`state`, and hold for kinds that do not exist yet. So `state` is declared wide on the base
(`str | null`) — wide enough for generic code to read `state is not None` without knowing the kind —
and **narrowed by the kinds that have a vocabulary** (a `confirmation` to `confirmed|cancelled|expired`).
Both halves matter: wide on the base is what lets one re-validation serve every kind; narrow on the
subclass is what keeps the schema refusing a nonsense value, with **no validator switching on `kind`**
— a `model_validator` would move a guarantee the type system already makes into code that has to be
right. *Break it* — collapse `state` into each kind's payload — and every generic mechanism becomes a
per-kind branch that a new kind must remember to join.

**Why not an opaque `payload` bag.** Because the hub's strictness (below) is the one place an agent's
typo is caught. A bag would wave `{callbck_id: …}` through to the phone to fail at render — the worst
place. The tagged union with `extra="forbid"` per payload keeps a typo *inside* a known kind a 422,
just as an unknown `kind` is.

## A block carries its own content; `buttons` is the one exception

`card`, `form` and `confirmation` carry their own prose in the payload — a `card`'s title/body, a
`form`'s field labels, a `confirmation`'s **required `body`** (the question) and optional `title`. They
render as **independent stacked elements** (the default order is `text` → `attachments` → `blocks`,
and render order is not contract), so a block is self-contained: everything needed to draw it lives on
the block.

**`buttons` alone carries no prose** — it is options and nothing else — so a `buttons` block's question
has exactly one home, the message's own `text`. That is a schema making a bad state unrepresentable:
if `buttons` also had a text field, an agent could fill both and the question would render twice, and
*"don't fill both"* is a convention the LLM, Track B, and we all forget. This is Telegram's
`sendMessage(text, reply_markup=…)`.

**An earlier design put every confirmation's question in `text` too, and it was reversed** — the ruling
is *a block's payload should contain everything needed to render that block*. The two things the old
shape bought are now bought by `summary`, and better: the **notification body** and **search** both
read `summary`, which is truthful even for a kind that is not prose at all, where a question stuffed
into `text` only ever worked for `confirmation`. Do not reintroduce prose-in-`text` for a
non-`buttons` kind — `summary` is the general answer to the same need.

## Strict hub, lenient client — the asymmetry is deliberate and one-directional

**The hub is strict.** An unrecognised `kind`, and an unrecognised field inside a recognised one, are
both validation errors on the way in. This is the one place agent bugs get caught loudly rather than
degrading to a silent plain message. The cost is that a genuinely new kind needs a hub deploy before
the agent can use it — hub and agent are both ours, one deploy.

**The client is lenient.** A kind it cannot render degrades to a quiet chip **drawn from the block's
`summary`**; the rest of the message still renders. This is what lets an old APK survive a kind newer
than it, and it is why `summary` is required: the chip has something true to show.

**The chip has two causes, and one string cannot serve both** (§7b). *Version skew* — a kind newer
than the APK — is honestly answered by "update the app." But a kind the **hub knows and this build
deliberately does not render** (a `card` today) is not skew: no update will show it, so that string
would be a lie. The client tells them apart because it knows which kinds exist versus which it has a
renderer for. *Break it* — make the hub lenient, or the client strict — and you either lose the place
bugs are caught or the property that lets an old phone survive a new kind.

The hub's read path decodes blocks against the **same strict union** as the write path, and that is
safe rather than optimistic: every stored block was validated on the way in, so a row cannot hold a
`kind` or field the models do not know. The leniency that matters lives on the **client**, the only
side that can actually meet a block it cannot handle.

## At most one interactive block per message

Validated inbound — and since every kind is interactive, it is a **length check on `blocks`**, not a
kind filter. It is what makes `{message_id, action_id}` an **unambiguous address** for an action — so
no per-block id is invented, and none is needed. A message that would carry two blocks sends two
messages. *Break it* — allow two — and either an action needs a block id or "which block does this tap
name?" has no answer.

## The action path — one endpoint, typed routing

A tap is `POST /v1/actions {message_id, action_id}`. **One endpoint for every kind**, present and
future — a new kind inherits it for free. `action_id` names one of the block's declared affordances;
`confirmation` declares none (it has exactly two outcomes), so its taps carry the reserved
`"confirm"` / `"cancel"`.

The hub enqueues a `bot_updates` row of `type: "action"` and stamps it, from the same current-block
lookup it does for re-validation, with the block's **`block_kind` and its `callback_id`**. The
`block_kind` lets the agent route with a typed switch instead of sniffing the payload; the
`callback_id` lets it resolve the right pending decision without keeping a `message_id`→handle map
that a restart would lose. *Break it* — drop the `callback_id` stamp — and the agent must keep that
map, and lose it on every deploy.

The tap is **online-only, never queued** (architecture §4). A message send queues; an action does
not, because an action is bound to a block state the hub re-validates — a stale action is *invalid*,
not merely old. The client's offline pre-flight refuses the tap before it leaves the device. This is
the deliberate asymmetry with the message path, and it is the one client pattern the old app's
composer pre-flight survives into.

## Resolution — the agent PATCHes, the hub relays, the row remembers

Widget resolution is: the agent **PATCHes** the message's `blocks[].state` → the hub emits
`message_updated` → the client re-renders locked. The state lives in the **message row**, so a
resolved widget survives an app restart with no extra machinery. **The hub never resolves a block** —
it validates the transition and relays it; deciding the outcome is the agent's alone. That is why
there is no confirm/cancel logic hub-side.

**The PATCH carries `state` and nothing else** — `BotPatchRequest` is `{state}`. It is revalidated
against the stored block's kind, since the body no longer names one and a bad `state` would otherwise
commit and break every later read. The tap and the answer travel by **different routes** — the tap out
through `/v1/actions` and the queue, the answer back over the SSE stream — and nothing about the POST
carries the outcome, because at POST time nothing has decided it. See the client render rule below for
the consequence.

## A resolution is terminal

Once `state` is non-null the hub **refuses a PATCH that would change it** — re-sending the same value
is a harmless no-op, a different value is rejected. Two reasons, and the first is not hypothetical:
a `confirmation` fans out to every channel with first-resolve-wins, so without this the losing
channel's late PATCH overwrites a real outcome with a wrong one, and the UI reports a decision that
did not happen. And `PATCH` has no compare-and-set, so **no agent can express "resolve only if still
live"** — the invariant has to be the hub's. **This is validation, not resolution** — the hub still
decides nothing.

The guard is **read-compare-write and runs inside a transaction** (`BEGIN IMMEDIATE`): a read added
in autocommit is a TOCTOU where two near-simultaneous PATCHes both read `state = null` and both
believe their write legal. *Break the transaction* — do the read and write as two statements — and
the broadcast race the guard exists to close reopens.

## Expiry belongs to the agent, not the hub

The hub holds **no clock** over a block and no TTL: a `confirmation` with `state: null` is live as far
as it knows, and the only thing that writes `expired` is the agent, whose store sweeps on its own TTL.
The consequence to be clear-eyed about: that store is in memory, so an agent restart — a deploy, the
most frequent restart there is — forgets what was pending and stops expiring those blocks on a timer.
What closes that is a rule on the agent, not a field on the wire: **an action naming a `callback_id`
the store has never seen is answered by PATCHing `expired`** — an unknown handle *means* the decision
is gone. It must be told apart from a `callback_id` already **resolved**, which must not be re-expired
over its real outcome. The residual cost, accepted: an orphaned confirmation still *looks* live until
it is tapped; the tap then tells the truth, which is the difference between this and a button that
never works.

## Reconnect reconciles a resolution the client never saw

`GET /v1/messages?since_id=` selects on `id`, and a resolution bumps `updated_at`, never `id` — so a
block resolved while the phone was offline sits **below** the reconnect cursor and is never refetched
by catch-up alone. On reconnect and cold start the client re-reads the messages it holds that still
carry an unresolved interactive block (there are normally zero or one), composing `before_id` rather
than adding an endpoint. This is an **honesty fix, not a correctness one** — the hub's re-validation
already makes a stale tap *safe*; what was wrong was only that the app kept *drawing* a live button
that wasn't. The same route covers a missed expiry PATCH.

## The client render — three states, because the POST cannot carry the outcome

An interactive block draws **live → awaiting → locked**, not two states: the `202` only says
*accepted*, and the outcome returns later over SSE. The **awaiting state is never persisted** — on
restart the truthful render is the hub's own `state`, which reconciliation corrects — and a timed-out
await must not offer a retry, because the tap is durable in `bot_updates` and a re-tap would send a
second action.

**When to *show* awaiting is a timing question, and it is not fully settled.** A `confirmation`
resolves fast (the agent answers below the LLM, no turn), so showing "waiting" the instant the tap is
accepted flashes it for milliseconds. The shipped rule: on tap the buttons **commit immediately**
(inert, no layout change, no second action), and the waiting indicator appears only if the answer has
not arrived within a short grace — a fast resolution goes straight to locked, the indicator never
shown. A resolution landing just *past* the grace still flashes briefly; narrowing that boundary was
deliberately left open (**P17.7**, architecture §9), with no committed approach — so treat the grace
as the current answer, not a fixed invariant.

## MVP scope

MVP renders **`confirmation` only** — the one kind a real agent sends, since it routes below the LLM.
The hub accepts and validates all four kinds, so `card`/`form`/`buttons` round-trip and reach the
phone, where they render the chip until their renderers land (Stage 21). A `values` field on
`/v1/actions`, for submitted form data, arrives with the `form` renderer that would read it — not
before (a field nothing reads is one the taxonomy refuses). None of this is a special case for
`confirmation`: it is the general mechanism with one kind's renderer built and the rest deferred.
