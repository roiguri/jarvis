# Hub foundations — invariants

Core invariants of the hub (`hub/jarvis_app_backend/`), written as the rules a later change must not
quietly break. Not a code walkthrough — the code and its commit history are the record. Each item is
a constraint, why it holds, and **what breaks if you change it**.

The single fact under most of these: **one uvicorn worker, so the event loop *is* the server**
([ARCHITECTURE.md](../system/ARCHITECTURE.md)). Nothing blocking or CPU-bound may run on it, because
a single stall stalls every SSE stream, every send, and every bot long-poll at once — they are all
parked on the same loop.

---

## Store scope & identity

**App-channel transcript only — no Telegram mirroring and no historical backfill.** FTS5 search
covers app history only; a fresh install starts empty. The hub never imports or addresses Telegram
or `agent/`.

**The message `id` is the cursor, and it is a server-monotonic integer — never a sortable string.**
Every ordering, every page, every SSE `id:` is this integer. The old app used a ULID and measured a
**49.7% inversion rate on same-millisecond pairs** — the low bits are random, so two ids minted in
the same millisecond sort by coin flip. *Break it* — reintroduce a client-visible sortable string id
anywhere ordered — and history pagination and stream ordering corrupt silently, passing every test
that doesn't happen to mint two ids in one millisecond. Device ids stay prefixed ULIDs on purpose:
they never order, never paginate, never appear in a cursor, so the argument does not reach them.

**`client_msg_id` is an opaque reconciliation key, not a parsed value.** It is validated for UUID
*shape*, not version — nothing reads the version nibble, so requiring one would be a claim nothing
cashes. Its only jobs are to be unique and to match a replay onto the row it already produced.

**`client_ts` is a compose-time staleness hint passed through untouched.** An offline message can
flush hours after it was written; the client stamps `client_ts` at compose time, the hub carries it
through to the agent untouched (never branching on it), and the **agent** decides what an old
message means. The UI displays `created_at` (server timeline order), not `client_ts`.

## Idempotency

**`client_msg_id UNIQUE` is the entire idempotency mechanism — a database constraint, not a
convention.** There is no idempotency ledger, no TTL, no retry table (all deleted with the run
abstraction). A replay returns the existing row. `BEGIN IMMEDIATE` serialises writers so the
check-then-insert cannot race — a 25-way concurrent POST of one key produces exactly one row — and
the UNIQUE constraint is the structural backstop underneath. *Break it* — make idempotency a
convention with a purge, as the old app did — and a next-day retry duplicates a message under the
same key, which is the exact bug this closes.

## Pagination

**`has_more` is directional — it means a different thing each way, and that is not a bug to
"simplify" away.** Paging forward (`since_id`): "you are still behind, there is newer history above
you." Paging back (`before_id`): "there is older history below." The `before_id` and no-cursor paths
fetch newest-first and **drop the `limit+1` probe row *before* reversing** — reverse first and the
slice keeps the probe and discards a real row instead. `since_id` and `before_id` together is a 422:
combining them would need the two cursors to agree which end `limit` counts from, and nothing needs a
second set of semantics to get right. The limit is capped; an oversized request is clamped, not
refused (the cap is the hub's protection, not a rule the caller broke).

## The contract

**The hub is strict both ways; leniency is the client's job alone.** Inbound (`POST /v1/messages` and
`POST /bot/v1/messages`) an unrecognised block `kind` is a **422**: agent bugs surface loudly rather than
degrading to plain text, which is the one place they get caught. There is no lenient read path hub-side —
`A5.1` deleted the placeholder-decode apparatus this line used to describe, because it was unreachable: a
block that fails the strict inbound gate never reaches a reader that could fall back on the way out.
Leniency belongs to the client, the only side that can actually meet a version skew — a kind it cannot
render is replaced by its own chip, so one new kind cannot blank an old client's whole message
(architecture §5).

**`buttons` alone is affordance-only — structurally, not by rule.** `buttons` has no
`title`/`prompt`/`body` field and sets `extra="forbid"`, so its question has exactly one home (the
message's `text`) and *cannot* be asked twice — a schema making a bad state unrepresentable rather than
a convention the agent is trusted to follow. `card`, `form` and `confirmation` carry their own prose in
the payload (a `confirmation`'s question is a required `body`, with an optional `title` above it), so
there is nothing for `text` to duplicate. What every block can be reduced to *wherever the block itself
cannot be shown* — an old client's chip, a notification, a search snippet — is the required `summary`
on the envelope, not prose in `text` (invariants in [`blocks.md`](../system/blocks.md)).

**At least one of `text` / `blocks` must be present**, and empty string / empty list count as absent.
`attachments` is not in the contract yet — a hub with nowhere to store bytes could only refuse an
attachment id, so the field and its third composition branch arrive with the attachments table.

**No version field, on the message or any block.** Versioning pays off only if two versions ship at
once, and nothing here does. The degradation path rides on the narrower, honest trigger — an unknown
`kind` — which is physics (a phone cannot update in the same instant as the server), not a
compatibility hedge.

**Uniform error envelope on every non-2xx response:**
`{"error": {"code", "message", "retry_after_s"?, "detail"?}}`. `detail` is a code-specific
structured payload (omitted when absent) that clients branch on — e.g. a refused tap on an
already-resolved block returns `{"state": ...}` so Android locks to the settled outcome without
refetching. Because clients branch on it, a code's `detail` shape is part of the contract (adding a
key is additive; changing one is breaking).

**Two structural contract hashes (`contract_version` + `bot_contract_version`), and nobody bumps
them by hand.** `contract_version` hashes the `/v1/*` client contract generated into
[`docs/contracts/CLIENT_CONTRACT.md`](../contracts/CLIENT_CONTRACT.md) (and `client_contract_version.txt`);
`bot_contract_version` hashes the `/bot/v1/*` contract owned by `packages/bot-contract/` and exported
to [`docs/contracts/BOT_CONTRACT.md`](../contracts/BOT_CONTRACT.md). Both strip docstrings before
hashing (`strip_schema_docs()`), so prose-only edits never shift a hash, and both have no ordering —
making a compatibility ramp (`if version < 3`) unwriteable rather than merely forbidden. `GET /v1/health`
exposes both hashes, and CI drift gates regenerate and fail if the checked-in copies disagree. The
exporters **raise** rather than emitting an empty contract if no endpoints are found.

## Keeping the loop free

**argon2 never runs on the event loop, and the rate limiter runs before it.** Login is expensive by
design, so a synchronous verify on the loop would let an unauthenticated caller freeze every stream by
guessing passwords. The hash runs off the loop (a sync handler in the threadpool, or
`run_in_threadpool`) behind a **bounded** semaphore — `memory_cost × max concurrent hashes` is RAM the
box must own, so the bound does not move. The limiter refuses **before** any hash, so a rejected
attempt costs nothing; that is what turns a flood from slower into pointless. A successful login resets
the per-username bucket but **never** the per-IP one, so an attacker holding one valid account cannot
clear their own spray counter.

**The client IP the limiter keys on is derived, and the derivation has a deployment precondition the
app cannot enforce alone.** Trust `X-Forwarded-For` only behind the `tailscale-funnel-request: ?1`
header, and read the **rightmost** entry (the only one a client cannot forge with one trusted proxy in
front) — correct whether Funnel appends or overwrites. But uvicorn's own `proxy_headers` default
rewrites `request.client` from XFF *before the app runs*, and Funnel proxies from loopback, so that
default silently pre-empts the whole derivation. **Production uvicorn must run with proxy-header trust
off** — recorded in the archived IMPL's A-deploy phase, verified against the real edge there, because `ASGITransport` has
no uvicorn layer to catch it.

**The SSE fan-out evicts, it never back-pressures.** `publish` pushes with `put_nowait` and, on a full
bounded queue, drops that subscriber rather than awaiting it — one client that stopped reading costs
itself its stream, not every other stream waiting on the publisher to return. A subscriber's queue is
always freed on disconnect (removed in a `finally`, cancellation included), or the fan-out feeds a
leaked queue forever. The send publishes `message_created` only **after** its threadpool write returns
— back on the loop, the one place an asyncio queue may be touched — and only for a genuinely new row,
so a replay is one event, not two.

**The stream is standing, agent-independent, foreground-only, and never resumes mid-stream.** Reconnect
is refetch-then-attach (architecture §6): a dropped stream is gone, not indexed for `Last-Event-ID`
replay. This is a different graph from the old app, whose only SSE was the response body of a send.

## What A1 defines but does not yet produce

**`delivered_at` and `message_updated` are in the contract, written by A2.** The column and the field
exist, and the client will read them for the ✓✓ receipt, but the thing that stamps `delivered_at` is
the agent's ack off `/bot/v1/updates` — the bot API, which A1 does not build. The ack means
*received, not processed* (architecture §5), and the reasoning for that lives with the bot API when it
lands. A1 established the shape; it did not wire the producer.

**Four tables are deliberately absent.** `bot_updates` (A2), `attachments` (A3), `push_registrations`
(A4), `messages_fts` (M6) each arrive with the phase that reads them — a table nothing
reads is the schema's version of a field nothing reads. The one foreign key A1 *does* have
(`devices.user_id → users ON DELETE CASCADE`) is what proves `foreign_keys=ON` bites, since SQLite
ignores the cascade in silence without it.

**An `apps` table was the fifth, and A6 did not build it** — the rule above is why. The registry
lives in memory on `app.state` beside the command registry: the agent re-declares on every connect,
so persistence would buy nothing a restart does not immediately rebuild (architecture §9, Stage 25).
The entry is kept rather than deleted because *"a table nothing reads"* is easier to recognise in a
case where the schema was already drafted and still refused.
