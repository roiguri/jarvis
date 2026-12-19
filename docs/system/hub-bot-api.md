# The bot API — invariants

The agent-facing surface of the hub (`/bot/v1/*`, wire models shared via `packages/bot-contract/`),
and the ✓✓ mechanism that rides on it. Written as the rules a later change must not quietly break —
a constraint, why it holds, and **what breaks if you change it**. Not a code walkthrough; the code
is in `packages/bot-contract/`, `hub/jarvis_app_backend/bot/`, `routes/bot.py`,
`routes/commands.py`, `commands.py`, and `hub/scripts/fake_agent.py`, and its commit history is the
record.

The fact under all of it: **one uvicorn worker, so the event loop *is* the server**
([ARCHITECTURE.md](ARCHITECTURE.md)). The bot long-poll parks on that loop next to every SSE stream
and every send. This is also a *public* surface — Funnel publishes a port, so `/bot/v1/*` is
internet-reachable.

---

## Why long-poll (not a hub→agent webhook or SSE)

The agent connects **out** to the hub via hanging long-poll (`GET /bot/v1/updates`), rather than
receiving inbound webhooks or holding a hub→agent SSE stream:

- **Zero inbound agent attack surface:** The agent runs an LLM with real account credentials and
  tools; opening an inbound port whose job is triggering agent turns is a surface worth not having
  (which is why the agent LXC's default-deny inbound firewall exists).
- **Hub stays dumb, agent stays smart:** A webhook would force the hub to own an agent URL, retry
  queue, backoff, and dead-letter handling when the agent is down. With long-poll, updates simply
  sit in SQLite until the agent collects them.
- **Structural symmetry with Telegram:** `python-telegram-bot` polls too, so both channel adapters
  share one inbound shape.
- **Free liveness + delivery receipt:** A parked poll every ≤25 s proves liveness, and its `offset`
  parameter acts simultaneously as the next-batch cursor and an explicit ack (driving ✓✓ and safe
  deletion of `bot_updates`). A hub→agent SSE stream has only `Last-Event-ID` (a resume cursor on
  reconnect, not a live ack), so the hub would never know when to stamp ✓✓ or delete an update.

## The ack protocol

**The offset is the whole ack protocol — there is no `acked` column.** A poll at `offset=N` deletes
`bot_updates` rows below N, stamps `delivered_at` on their messages, and emits `message_updated`;
then it returns the rows at or above N. The offset the agent polls with *is* the ack state, so a
persistent `acked` boolean would be a column that is never `TRUE` at rest (an acked row is already
deleted) — a field nothing reads, which the schema forbids, and the first step toward a durability
buffer §7 refuses. *Break it* — add the boolean, or ack without deleting — and either you carry dead
state or a re-poll re-delivers what was already handled.

**The durable receipt lives on `messages.delivered_at`, not in `bot_updates`.** That column *is*
read — the client renders it as ✓✓ — and it is monotonic (NULL → a timestamp, never re-stamped, so
`stamp_delivered` is idempotent and a re-poll at the same offset emits nothing). The transient ack
signal (the offset) and the durable receipt (`delivered_at`) are two different things living in two
different places on purpose; collapsing them is what the `acked`-column mistake would do.

**The ack means *received*, not *processed* (architecture §7).** It is the agent's next poll, which
goes out while the turn is still running, so the hub has already deleted the update by the time a
crash could take it. That loss is **accepted and unrecoverable** — the ticks read ✓✓ because the
update *was* acked. Nothing in the hub recovers it; the remedy is agent-side (a concurrent poll loop
that drains on SIGTERM, Track B). *Do not* try to make the hub durable here — persisting-before-ack
trades a lost message for a replayed one and serialises the poll, killing the tick.

**A message and its update commit together.** The client send inserts the message and its
`bot_updates` row inside one transaction — never a message the agent will never see, nor an update
pointing at a message that rolled back. Only `role="user"` sends enqueue; an assistant message is not
enqueued, because the agent authored it and does not poll for its own words. A replayed idempotent
send enqueues nothing new.

## The hang

**The long-poll waits on a real `await` over a shared `asyncio.Condition`, and a monotonic sequence
closes the lost-wakeup window.** The wait must yield the loop — a busy-wait would freeze every SSE
stream and every request at once (§4). The waiter is process-lifetime on `app.state`, like the
`EventHub`: one worker, one waiter, touched only from the loop (a poll awaits it; the send notifies
it *after* its threadpool write has committed and returned onto the loop). The poll reads the
notify sequence **before** its off-loop queue check, so a send that enqueues in the gap has already
moved the sequence and `wait` returns at once. *Break it* — drop the sequence — and a poll that just
missed an enqueue sleeps to the full timeout: a 25-second ✓✓ on a message that was sitting right
there. The total wait is bounded by a deadline across iterations; the ack (`fetch_and_ack`) runs
off-loop in a threadpool, and `message_updated` is published back on the loop.

## The bot write path

**A bot-authored message defaults to `role="assistant"`, and its `source` is narrowed so it cannot
claim to be a typed `"user"` message.** `BotSendRequest.meta` uses a five-value source (`agent`/
`heartbeat`/`reminder`/`notifier`/`live`), not the full `MessageMeta` — the incoherent
`assistant` + `source: "user"` row is unrepresentable, not merely discouraged. `role="user"` is
permitted **only** with `meta.source="live"` and no interactive blocks (for Live voice transcripts,
which may also link unlinked device-owned uploads and are stamped `delivered_at` immediately).
Blocks are **strict** on both send and patch (an unknown kind is a 422, never a degraded render —
A1's inbound invariant). Live messages (`meta.source="live"`) never trigger a push tickle.

**PATCH is scoped to assistant rows.** `update_message_blocks` runs `WHERE id=? AND role='assistant'`,
so a patch aimed at a user message misses and becomes a 404 — the agent resolves the blocks it
authored and can never corrupt a user's row. A patch bumps `updated_at` (the content changed); the
delivery stamp does not (it did not). Both send and patch publish on the loop, never enqueue, never
notify.

## A reply reaches the agent as `reply_to_message`, and `message.text` stays untouched

**A reply's queued `MessageUpdate` carries the original message in `reply_to_message` (one level
deep), while `message` itself stays byte-for-byte identical to the stored row.** The hub builds the
slim `meta.reply_to` snapshot when the client sends `reply_to` (for the phone's bubble), and
`enqueue_message_update` attaches the full original `Message` as `reply_to_message` on the bot
update. Non-reply updates carry `reply_to_message: null` (and `message` is unchanged for both).

- **The hub never writes prompt text.** Prompt framing, owner timezone conversion, and resolving
  `reply_to_message.attachments` into file-store handles belong to the agent, not the hub. Folding
  the quote into `update.message.text` was tried first and reversed once media replies showed that
  an agent needs the original's full attachment list (and full text, blocks and `meta.source`) to
  answer honestly.
- **One level deep.** `reply_to_message` is a `Message` (whose own `meta.reply_to`, if the original
  was itself a reply, is only the slim `ReplyQuote` snapshot — never another nested
  `reply_to_message`).
- **Read `reply_to_message`, not `message.meta.reply_to`.** `message.meta.reply_to` is present on
  `update.message` because both APIs share `Message`; an adapter must build its reply context from
  `reply_to_message` alone and never quote a second time from `meta.reply_to`.
- **A bot cannot set `reply_to`.** `BotMessageMeta` does not carry it (`extra="forbid"`): a quote is
  something the hub builds from the client's send, so a bot naming one is a 422, not a forged
  quote.
- **An unknown `reply_to` on the client send is a 422**, like an unknown attachment id. A replayed
  idempotent send returns the stored row, quote included, and enqueues nothing.

## The SSE frame, and ephemeral events

**The frame branches on whether the event carries an `id`.** A persistent event (`message_created`/
`message_updated`) carries the message id as the SSE `id:` — the resume cursor. An ephemeral event
(`tool_call_started`/`tool_call_result`/`agent_stream_delta`/`agent_message_final`/`agent_thinking`)
carries none and is framed without an `id:` line, because there is nothing to resume from — reconnect
is refetch-then-attach (§6), and an ephemeral event is never persisted, so it is simply gone. A nested
`id` inside `data` cannot be mistaken for the cursor: the frame inspects only the top-level dict.

**The relay accepts all five catalog types; `bot_updates.type` accepts only `"message"`. This
asymmetry is deliberate, and the axis is who produces the value.** `bot_updates.type` is *hub-set* —
the hub enqueues nothing but `"message"` today, so `action`/`app_query` would be values nothing
produces. The relay's `type` is *agent-chosen* from the documented §5 catalog, and each of the five
is a working end-to-end relay (a `curl -N` cashes any of them); the only thing absent for the stream
deltas is a producer and a renderer, not the mechanism — `agent_thinking` is the one exception, with
both a producer (`fake_agent`) and a renderer (the chat indicator) from the day it landed. Restricting
the relay would make it narrower than the contract it carries, for no honesty gain.

## Commands

**The slash menu lives in memory, not a table.** The agent re-declares its full command set on every
connect (`POST /bot/v1/commands` is a replace, not an append), so nothing needs to survive a hub
restart — an empty menu until the agent declares is the correct, honest state (§7b), not a loss. The
commands are the agent's; none are baked into the hub, so a swapped-in agent brings its own. `GET
/v1/commands` hands the client whatever was last declared. *Break it* — persist the menu in a table —
and a restart shows a stale menu the agent may no longer honour, which is worse than an empty one.

## The credential

**`AGENT_TOKEN` is 32 random bytes, minted by the CLI, never logged, and closed-by-default.** It is
the only guard on the public bot surface (§7), and the two conditions are part of the decision, not
hygiene: real entropy (not a chosen string) and no leak. There is **no rate limit** — a 2^256 space
cannot be walked, so a limiter would defend an attack that cannot happen while adding a way to lock
the one real agent out; brute force is not the threat, leak is. An **unset** token *closes* the
surface: with no configured credential every request is unauthorized, never accepted. It lives in
`config.yaml` (gitignored) in plaintext because the agent on the other machine needs the same value
verbatim.

## The agent's poll loop (the shape fake_agent sets for the real one)

**Fetch and turn are two tasks over a queue, and the fetcher advances the offset *before* the turn
runs.** One task polls, advances `offset` the instant a batch is in hand, and re-polls — that re-poll
is the ack, and it must go out while a turn is still running. A **single** consumer drains the queue
and runs turns serially (never a task per update, which would overlap same-user turns). *Break it* —
a serial `poll → turn → poll` — and the ack waits behind the turn, so ✓✓ collapses into the reply and
a whole class of concurrency bug becomes invisible; this is exactly why a turn carries a think-delay,
since against an instant echo the tick and the reply arrive together whether or not the hub is
correct. On SIGTERM the loop drains: stop fetching, finish what is queued, then exit. This lives in
`fake_agent` now and is the shape Track B's real adapter inherits (Track B's B1, archived at `docs/archive/APP_CHANNEL_PLAN.md`).

## Device Signals

**Devices are optional, opt-in publishers of typed state snapshots; the hub stays dumb and the agent degrades gracefully.**

- **Client write (`PUT` / `DELETE /v1/signals/{kind}`):** Device identity comes strictly from the bearer token, never the body. Upserts store the latest `(device_id, kind)` snapshot in `device_signals` (`ON DELETE CASCADE` on `devices`) and enqueue a `device_signal` row on `bot_updates` inside the same transaction — skipping the enqueue when the canonical payload is unchanged so periodic refreshes refresh `observed_at` without spamming the agent. `DELETE` removes the row and enqueues `DeviceSignalUpdate(signal=None)`.
- **Agent read & hydration (`GET /bot/v1/signals` + `/bot/v1/updates`):** The hub filters out revoked devices (`WHERE d.revoked_at IS NULL`). On startup and reconnect the agent hydrates its in-memory `SignalStore` from `GET /bot/v1/signals` (dropping signals from devices revoked/cleared while offline), and routes live `device_signal` updates on a dedicated fast queue so they never wait behind LLM turns.
- **Advisory only:** Every signal carries `observed_at` so agent-side gates (`signals/wake_up.py`) enforce staleness and fall back cleanly (Pixel Watch sleep → hard fallback) whenever no device publishes a fresh signal.
