# SALVAGE — the v2/v1 delta list

**What this doc is:** the authoritative account of how the planned system (v2, this repo's four
docs) differs from the built one (v1, the `jarvis_app` repo, ~19k lines / 85 commits). It exists
to be used as a **veto lens**: a later pass classifies v1's code TAKE / ADAPT / DROP / READ, and
this document is what makes those calls objective. A missed delta means broken code gets
salvaged; a phantom delta means good code gets needlessly rewritten.

**Evidence standard.** Every claim cites v2 by doc+section and v1 by **file:line in code**.
Where v1's docs and v1's code disagree, **the code wins** — several v1 docs describe things that
were specified and never built, and one (`docs/11-BACKEND-REDESIGN.md`) is an uncommitted
proposal that anticipates much of v2 but has **no code behind it**. Doc-only v1 material is
labelled as such and never used to establish a delta on its own.

**Citations are repo-relative.** v1 paths are relative to the `jarvis_app` checkout, v2 paths to
this one.

---

## §0. Corrections — these override everything below

Six errors, five raised by the inventory pass itself. **Where §0 and the rest of this file
disagree, §0 wins.**

**C1 — D7's veto is too wide. `ids.py` is ADAPT, not DROP.** D7 retires the *message* ULID
(`msg_`) in favour of the server-monotonic integer, and it is right to. But `ids.py` also mints
**`d_` (device)**, `med_`, `conf_` and `run_` ids — and v2 says nothing about those. Deleting the
package wholesale silently breaks `create_device`. Two subsystems hit this independently.
**Keep the generator; delete only the `msg_` path.**

**C2 — D3: the Android `SseParser` is DROP, not "survives as a shape".** Phantom salvage. `IMPL
M2` builds the client stream on **`okhttp-eventsource`** — we are not writing an SSE parser, so
v1's will never be compiled. Keeping it is the exact failure this exercise exists to prevent:
retaining good code because it exists.

**C3 — D5 misses the `destructive` concept entirely.** v1's `Action{id, label, destructive, link}`
carries a **`destructive` flag on card actions**, and `ConfirmationPayload.destructive` defaults
to **`True`** — assume dangerous unless told otherwise. v2 has dropped the whole idea, silently,
without ever deciding to. This is **READ**, and the question it raises — *what fields does a
`confirmation` actually need?* — is deliberately **not answered here**. It is answered when that
block is designed (`IMPL M5`, open decisions), and it is recorded there so the design starts from
prior art rather than a blank page.

**C4 — `schema_guard` is DROP, along with `adopt_unstamped`.** Not a migration tool: it stamps a
schema version and refuses to start on a mismatch, naming the file to delete. But a hand-bumped
version constant is precisely the ceremony `ARCH §7c` exists to avoid. **A schema change is a
wipe-and-recreate, full stop** — no stamp table, no version to bump, nothing to remember. (What
this costs, honestly: a forgotten wipe surfaces as a confusing `no such column` at runtime
instead of a clear "delete this file". Accepted.) `adopt_unstamped` was doubly dead anyway — a
one-time bridge for an already-deployed database, and in v2 no database has ever been deployed.

**C5 — `expires_at` is DROP, and so is the check that reads it.** `auth/db.py` carries
`expires_at TEXT -- always NULL in v1; forward-compat for guest mode`, and `dependencies.py`
branches on it for every authenticated request — a branch that can never fire. A column that is
never written, for a feature that does not exist. This is the same claim-we-cannot-cash that
removed `meta.turn_id`, attachment `url`, block `v` and `role: "system"` from v2. Device tokens
do not expire; they are revoked by CLI.

**C6 — strip host identifiers on the way across.** At least one v1 source comment names a
container ID. It is harmless in a private repo and travels badly. **Any imported file is scrubbed
of hostnames, IPs, container IDs and usernames as part of the import**, not afterwards.

---

## §1. Deltas

### D1 — The agent boundary is inverted: the hub is *polled*, and never dials out

**v2.** The agent connects **out** to the hub and long-polls it, Telegram-bot-style. The hub
never holds an agent address, never initiates a connection, and never knows an agent URL —
`ARCH §2` ("jarvis-agent is the 'bot' that connects **out** to the hub via long-poll"), the Bot
API in `ARCH §5` (`GET /bot/v1/updates?offset=&timeout=25`, ack-by-offset), and `IMPL A2`
(hanging `GET` on an `asyncio.Condition`).

**v1.** The backend is an HTTP **client of the agent**. It holds the agent's `base_url` and a
`shared_secret` in config and calls out to it:

- `backend/jarvis_app_backend/config.py:25-31` — `AgentConfig{id, name, base_url, shared_secret}`.
- `backend/jarvis_app_backend/agent_client.py:51` — `GET {base_url}/agent/v1/info`.
- `backend/jarvis_app_backend/agent_client.py:65-73` — `POST {base_url}/agent/v1/run`, streaming the agent's SSE reply back.
- `backend/jarvis_app_backend/app.py:28` — one `AgentClient` per configured agent, built at startup.
- `backend/jarvis_app_backend/messages/relay.py:175` — `async for event in client.run(request)`: the backend drives the turn.
- `stub_agent/jarvis_stub_agent/agent.py:121,131,141,146` — the agent is a **FastAPI server** exposing `/agent/v1/info`, `/agent/v1/run`, `/agent/v1/runs/{id}/cancel`, `/agent/v1/confirmations/{id}/resolve`.

There is **no** long-poll, no `offset`, no `bot_updates` anywhere in v1 (grep for
`getUpdates|bot_updates|long.poll|offset` over `backend/` returns nothing).

**Blast radius.** `agent_client.py` (116 lines, whole file) · `stub_agent/` (whole package) ·
`spec/agent_protocol/` (whole package: `run.py`, `info.py`, `events.py`, `proactive.py`,
`confirmations.py`) · `config.py:25-31,51,86-91` · `app.py:28,51-52` · `relay.py` (whole module)
· `backend/tests/test_agent_client.py` (135 lines).

**Veto rule.** *Any v1 code that constructs an outbound HTTP call to an agent, reads
`AgentConfig.base_url` or `AgentConfig.shared_secret`, serves or defines an `/agent/v1/*` or
`/internal/agent/v1/*` route, or imports `jarvis_agent_protocol` → **DROP**.* The direction of
the arrow is the test; nothing that assumes the hub can reach the agent survives.

---

### D2 — The "run" is deleted: no turn lifecycle, no idempotency ledger, no retry, no replay

This is the **largest blast radius in the codebase** and the hypothesis did not name it.

**v2.** There is no run. A message from the phone becomes a row and a `bot_updates` entry; the
agent's next poll acks it by offset and the row is **deleted** (`ARCH §5` Bot API; `ARCH §4`
contract hygiene: "`bot_updates` rows deleted once acked by offset"). `IMPL A1`'s table list is
`users, devices, messages, messages_fts, bot_updates, attachments, push_registrations, apps` —
**no runs table, no idempotency table**. Idempotency is one column: `client_msg_id UNIQUE`, and
"idempotent replay returns the existing row" (`ARCH §5` Client API). Turn durability is pushed
onto the agent and explicitly accepted as lossy (`ARCH §7`).

**v1.** The run is the organising abstraction of the whole backend:

- `backend/jarvis_app_backend/messages/relay.py:125-295` — `_run_and_persist`: drives the agent, counts `produced`, tracks `failed` / `abandoned` / `agent_acted`, and writes a terminal run status.
- `backend/jarvis_app_backend/messages/relay.py:98` — `RUN_ABSOLUTE_TIMEOUT = 600`.
- `backend/jarvis_app_backend/messages/relay.py:280-288` — the four terminal states: `done` / `abandoned` / `failed`, ordered by the question "is it safe to run this command again?"
- `backend/jarvis_app_backend/messages/relay.py:349-377` — `replay_run`: re-emit what a run persisted, without re-running the agent.
- `backend/jarvis_app_backend/app.py:81` — `app.state.active_runs`, the in-process registry `is_retryable` consults before any clock.
- `backend/jarvis_app_backend/messages/db.py:100-130` — the `idempotency` table: `(client_request_id, thread_id)` PK, `run_id`, `user_message_id`, `created_at`, `started_at`, `status`.
- `backend/jarvis_app_backend/messages/db.py:45,51` — `IDEMPOTENCY_TTL = 24h`, `RUN_STALE_AFTER = 5min`.
- `backend/jarvis_app_backend/messages/db.py:67` — `messages.run_id`.
- `backend/jarvis_app_backend/routes/messages.py:84-203` — the four-branch send path (replay / retry / orphan-recovery / fresh) that exists only to make runs idempotent.

**Blast radius.** `messages/relay.py` (377 lines, whole file) · `routes/messages.py:84-244` (the
entire send path) · `messages/db.py` — the `idempotency` table and every function over it
(`find_idempotent`, `record_idempotent`, `is_retryable`, `mark_retried`, `count_run_replies`,
`purge_expired_idempotency`, `messages_for_run`, `set_run_status`) · `app.py:32-49,81` ·
`backend/tests/test_messages.py` (1357 lines — the single largest test file in the repo, and
overwhelmingly run-lifecycle tests).

**Veto rule.** *Any v1 code that references `run_id`, run status (`in_flight`/`done`/`failed`/
`abandoned`), the `idempotency` table, run retryability/staleness, `active_runs`, or run replay →
**DROP**.* v2 has no concept for any of it. **Exception — READ, do not port:** `relay.py`'s
module docstring (lines 1-63) and the abandoned-vs-failed reasoning (lines 199-234, 254-288) are
a hard-won analysis of *double-execution hazard when a turn is cut off mid-tool-call*. v2 accepts
a **different** trade (`ARCH §7`: lose the message rather than replay it) and so needs none of the
machinery — but the analysis is the best account in either repo of why that trade is the one to
take, and it should be read before anyone "improves" `ARCH §7`.

---

### D3 — Send stops being a streaming RPC; a standing SSE stream appears

**v2.** `POST /v1/messages` returns the created row. A **separate, standing** `GET /v1/events`
SSE connection carries `message_created` / `message_updated` (persistent) and
`tool_call_started` / `tool_call_result` / `agent_stream_delta` / `agent_message_final`
(ephemeral) — `ARCH §5` (Client API + SSE event catalog); `IMPL A1` ("SSE hub: per-connection
asyncio queues, 15 s keepalive").

**v1.** `POST /v1/messages` **is** the stream: it returns a `StreamingResponse` whose body is the
agent's SSE for that one run.

- `backend/jarvis_app_backend/routes/messages.py:43-51` — the handler's return type is `StreamingResponse`.
- `backend/jarvis_app_backend/routes/messages.py:240-244` — the response is `relay.stream_queue(queue)`.
- `backend/jarvis_app_backend/app.py:88-91` — the complete route table: health, auth, messages, read. **There is no `/v1/events` endpoint.**
- v1's SSE event names are `status | tool_call | tool_result | message | done | error` (`spec/agent_protocol/jarvis_agent_protocol/events.py:1-5,57-64`) — **none of v2's four persistent/ephemeral names exist**.
- Client side: `android/.../data/chat/MessagesApi.kt:76-113` opens the SSE by POSTing the message and reading the response body.

**The consequence is structural, not cosmetic:** v1 has **no server-push path at all**. Nothing
the agent produces outside a user-initiated run can reach the app. This is why v1's proactive
support is spec-only (`spec/agent_protocol/jarvis_agent_protocol/proactive.py:32`, a
`/internal/agent/v1/proactive` route that **the backend never implements**) — and it is exactly
what v2's heartbeat/reminder fan-out (`APP_CHANNEL_PLAN` B3) depends on.

**Blast radius.** `routes/messages.py:43-244` · `relay.py:101-107,335-347` (SSE framing +
`stream_queue`) · `android/.../data/chat/MessagesApi.kt` (148 lines) ·
`android/.../data/chat/ChatEvent.kt` · `android/.../data/chat/SseParser.kt` (the parser survives
as a *shape*; see §2) · `backend/tests/test_messages.py` (SSE assertions throughout).

**Veto rule.** *Any v1 code that treats the send response as an event stream, or that names the
SSE events `status`/`tool_call`/`tool_result`/`message`/`done`/`error`, or that carries a
`run_id` SSE comment line → **DROP**.* The send is now a plain POST; the stream is a separate,
long-lived, agent-independent connection.

---

### D4 — Message shape: one typed widget → `text` + `attachments[]` + `blocks[]`

**v2.** A message carries three optional parts, **at least one of which must be present** — that
is the one composition rule the hub validates (`ARCH §5` *Composing a message*; `IMPL A1`
*Contract note — composition*). Shape: `{id, client_msg_id, role, text, blocks[], attachments[],
meta, client_ts, delivered_at, created_at, updated_at}` (`ARCH §5`).

**v1.** A message is **exactly one widget**, and says so:

- `spec/app_protocol/jarvis_app_protocol/widgets.py:3-4` — *"Each chat message is exactly one widget: no composition, no nesting. Longer replies are multiple messages grouped by run on the client."*
- `spec/app_protocol/jarvis_app_protocol/messages.py:43-48,67` — envelope is `{id, role, thread_id, agent_id, created_at, schema_version, client_request_id}` + `kind` + `payload` (single, not a list).
- `backend/jarvis_app_backend/messages/db.py:62-64` — the table stores `kind TEXT` + `payload_json TEXT`, one of each.

**Absent from v1 entirely:** no top-level `text`, no `blocks` list, no `attachments` field, no
`meta`, no `client_ts`, no `delivered_at`, no `updated_at`.

**Blast radius.** `spec/app_protocol/jarvis_app_protocol/messages.py` (171 lines) ·
`widgets.py` (181 lines) · `messages/db.py` schema + every read/write over `kind`/`payload_json`
· `android/.../data/model/Message.kt` · `android/.../data/model/MessageCodec.kt` ·
`android/.../data/cache/CachedMessage.kt` · every `spec/app_protocol/examples/messages/*.json`.

**Veto rule.** *Any v1 code that assumes `message.kind` + `message.payload` (one widget per
message), or that persists/serialises a message as a `kind`+`payload_json` pair → **DROP or
ADAPT**.* A message is now a container of three optional parts, not a tagged union of one.

---

### D5 — Block taxonomy: 9 widget kinds → 4, and the affordance kinds lose their prose

**v2.** Exactly four block kinds — **`card` / `form` / `buttons` / `confirmation`** (`ARCH §5`
*Blocks*; `IMPL A1` *Contract note — the taxonomy*). Everything presentational is markdown in
`text`; bytes are attachments. And the load-bearing rule: **`buttons` and `confirmation` carry no
prose fields at all** — no `title`, no `prompt`, no `body`, no `description` — so a question has
exactly one place to live and cannot be asked twice (`ARCH §5`: *"The schema simply cannot
express the bad state"*).

**v1.** Nine kinds, and the affordance kinds **do** carry prose:

- `spec/app_protocol/jarvis_app_protocol/widgets.py:17-27,29-39,171-181` — `text, image, audio, file, card, list, form, choice, confirmation`.
- `widgets.py:164-167` — `ConfirmationPayload{callback_id, description: str, destructive: bool = True}`. **`description` is required.** This is precisely the field v2 deletes.
- `widgets.py:158-161` — `ChoicePayload{question, options, multi_select}` — `question` is the prose v2 forbids on `buttons`.
- `widgets.py:113-115` — `ListPayload` (`list` has **no v2 counterpart at all**).
- `widgets.py:42-49` — every payload inherits `sensitive: bool = False` (dropped in v2 — `ARCH §10`).
- `widgets.py:82` — `AudioPayload.waveform` (dropped — `ARCH §10`, explicitly).
- `widgets.py:83` — `AudioPayload.transcript` (no v2 counterpart).
- `widgets.py:52-65` — `Action{id, label, destructive, link}` — the `link` deep-link field is deferred in v2 (`ARCH §10`).

**Mapping:** `text` → markdown in `text` · `image`/`audio`/`file` → `attachments[]` (D14) ·
`list`, `table`, `code` → markdown · `choice` → absorbed by `buttons` (`ARCH §5`: *"`buttons`
absorbs what a separate `choice` kind would do"*) · `card`, `form` survive with their prose ·
`confirmation` survives **stripped of `description` and `destructive`**.

**Blast radius — much smaller on the client than it looks.** `widgets.py` (181 lines) ·
`spec/export_schemas.py:47-48` (the 9-kind export loop) · `spec/tests/test_examples.py:46-56`
(asserts every one of the 9 kinds has an example) · `backend/routes/health.py:50` (`MESSAGE_KINDS`
as capability advertisement). **On Android the cost is near zero**, because the client never
implemented the other eight: `android/.../data/model/MessageCodec.kt:21` — `private val
knownKinds = setOf("text")`; everything else decodes to `UnknownPayload` and renders as
`"[unsupported message: $kind]"` (`android/.../ui/chat/ChatViewModel.kt:216-221`).

**Veto rule.** *Any v1 code naming the kinds `image`, `audio`, `file`, `list`, `choice`, or
reading `ConfirmationPayload.description`, `WidgetPayload.sensitive`, `AudioPayload.waveform`,
`AudioPayload.transcript`, or `Action.link` → **DROP**.* Any v1 `card` / `form` payload model →
**ADAPT** (they keep their prose; they gain a per-block `v` — D6). Any v1 code that puts prose on
a `confirmation` or `choice` → **DROP**: that field does not exist in v2 and re-adding it
reintroduces the double-asked-question bug the schema is shaped to prevent.

---

### D6 — Versioning: message-level `schema_version` + capability negotiation → per-block `v` + a client-side degradation chip

**v2.** `v` lives on **each block**, so an unrenderable block degrades to a *"Update the app to
see this"* chip **alone**, and the rest of the message still renders (`ARCH §5`: *"A
message-level `v` would do the opposite: one new block kind would put the whole message out of an
old client's reach"*; `IMPL A1`: *"No `v` column on `messages`"*). Strictness is **asymmetric**:
the hub rejects unknown kinds (422), the client degrades them (`ARCH §5` *Blocks*). There is **no
capability negotiation** — the hub never asks the agent what it supports.

**v1.** The opposite on both axes:

- `spec/app_protocol/jarvis_app_protocol/messages.py:37,48` — `SCHEMA_VERSION = "1.0"`, `schema_version: str` on the **envelope**. No per-payload version field exists anywhere in `widgets.py`.
- `backend/jarvis_app_backend/messages/db.py:66` — `schema_version TEXT NOT NULL` as a message column.
- `backend/jarvis_app_backend/routes/health.py:50-54` — the hub **calls the agent** for `supported_kinds` and reports them, *"so a client never renders a widget kind the agent will never send"*. Capability negotiation, and it depends on D1's inverted arrow.
- Forward-compat is `extra="ignore"` on payloads (`widgets.py:45`) plus a `LenientMessageAdapter` that maps an unknown `kind` to `UnknownMessage` so one bad row doesn't sink a history page (`spec/tests/test_app_protocol.py:45-51,61-72`).

**Blast radius.** `messages.py:37,48` · `messages/db.py:66` · `routes/health.py:50-54` ·
`spec/app_protocol/jarvis_app_protocol/__init__.py` (`SPEC_VERSION` export) · `config.py:22`
(`MIN_CLIENT_VERSION`).

**Veto rule.** *Any v1 code that reads or writes a message-level `schema_version`, or that fetches
/ reports / branches on an agent's `supported_kinds` → **DROP**.* The **lenient-decode pattern**
(unknown kind → a placeholder object that still parses, so one unknown item cannot fail the whole
page) is the exception: v2 wants exactly this behaviour at *block* granularity, so
`LenientMessageAdapter` and `MessageCodec`'s unknown-kind fallback are **ADAPT**, re-aimed from
message level to block level.

---

### D7 — Message identity: prefixed ULID → server-monotonic integer

**v2.** *"server-monotonic message `id` as the sync cursor"* (`ARCH §3`), `messages(id
AUTOINCREMENT …)` (`IMPL A1`), SSE `id:` = message id (`ARCH §5`), and every cursor is
`since_id` / `before_id`.

**v1.** The wire id is a **prefixed ULID string** — and v1 discovered the hard way that it does
not sort:

- `spec/app_protocol/jarvis_app_protocol/ids.py:23-27,41-56` — `msg_`/`run_`/`conf_`/`med_`/`d_` Crockford-base32 ULIDs, with an explicit warning that they are **not** chronologically sortable within a millisecond.
- `backend/jarvis_app_backend/messages/db.py:11-23` — *"Ordering is by `seq`, never by `message_id`… two ids sort by coin flip (measured: 49.7% inversions on same-millisecond pairs)"*.
- `backend/jarvis_app_backend/messages/db.py:57-59` — `seq INTEGER PRIMARY KEY AUTOINCREMENT` alongside `message_id TEXT NOT NULL UNIQUE`.

**Worth seeing clearly: v2's design *is* v1's fix, promoted.** v1 already keeps a monotonic
integer (`seq`) as the real ordering key and resolves client-supplied ULID anchors to it. v2
deletes the ULID and puts `seq` on the wire. So this delta **retires a whole class of v1 bug**
(`spec/tests/test_app_protocol.py:109-156` exists solely to pin the non-sortability) rather than
trading it for a new one.

**Blast radius.** `spec/app_protocol/jarvis_app_protocol/ids.py` · `messages/db.py` (every cursor
resolution: `get_page`, `UnknownCursorError`, `last_message_id`, `set_read_mark`) ·
`routes/messages.py:247-295` (`since=`/`before=` are ULID anchors) ·
`android/.../data/model/Message.kt:45` (`id: String`) ·
`android/.../data/cache/CachedMessage.kt` (`serverId: String`) ·
`android/.../data/chat/HistoryApi.kt:54-60`.

**Veto rule.** *Any v1 code that mints, parses, validates or persists a prefixed ULID as a message
/ run / media / confirmation id, or that types a message id as `String` → **DROP or ADAPT**.* Ids
are integers now. The **`seq`-not-`message_id` ordering discipline** (`db.py:11-23`) is **READ**:
v2 makes it structural, and the docstring explains why it must stay that way.

---

### D8 — Delivery state: none → `client_ts` + `delivered_at` + a real third tick

**v2.** Three send states, WhatsApp-shaped: clock (queued on device, no server `id`) → ✓ (hub
accepted: `id`, no `delivered_at`) → ✓✓ (**the agent has it**: `delivered_at` set, arriving via
`message_updated`) — `ARCH §4` (*Offline sends*), `ARCH §5` (*Delivery state*), `IMPL M2`. The
third tick is **real, not inferred**: the bot API's `offset` ack is what stamps `delivered_at`
(`IMPL A2`), and it means *received*, not *processed*.

**v1.** Neither field exists on the wire or in the database:

- `spec/app_protocol/jarvis_app_protocol/messages.py:43-67` — no `client_ts`, no `delivered_at`.
- `backend/jarvis_app_backend/messages/db.py:54-77` — the `messages` table has neither column.
- The client *does* have three states — but they are **not v2's three**: `android/.../data/cache/CachedMessage.kt:67-91` — `enum class SendState { SENDING, SENT, FAILED }`. The third is *failure*, not *delivery*; there is no agent-received signal anywhere, because (D1) the hub never learns when the agent got anything.

**On `client_ts` specifically:** v1 deliberately refuses to let the phone's clock into the record
— `android/.../data/cache/MessageCache.kt:119-127`: the staged row's local `createdAt` is
*"provisional and overwritten… the phone's clock never becomes the record of when anything
happened."* v2 keeps that rule for `created_at` **and adds a second, explicitly agent-facing
field** for the phone's clock (`ARCH §5`: *"`client_ts` is agent-facing, not user-facing… It is a
hint, not a fact"*). These are compatible, but the v1 code as written has nowhere to put it.

**Blast radius.** `spec/.../messages.py` · `messages/db.py` schema ·
`android/.../data/cache/CachedMessage.kt:67-91` · `android/.../data/cache/MessageCache.kt` ·
`android/.../ui/chat/ChatComponents.kt:270-291` (the failure footer is the only send-state UI
that exists).

**Veto rule.** *Any v1 `SendState` enum, tick rendering, or send-state persistence → **ADAPT**,
never TAKE.* The state count coincides at three; the *meanings* do not. v1 has no concept
answering "the agent has your message", and any code that maps `SENT` → ✓✓ is wrong.

---

### D9 — Offline sends: **fail fast** → **durable queue** (and this reverses a v1 decision made deliberately)

This is the most consequential *reversal* in the list, and the hypothesis did not name it.

**v2.** *"Offline sends | **Queue, with three-state delivery.**"* (`ARCH §4`). The client stamps
`client_ts` at compose time, the hub passes it through, and **the agent decides what an old
message means** — *"No expiry, no dropped sends"* (`ARCH §4`, *Stale queued sends*). `IMPL M2`
builds a **WorkManager outbox**.

**v1.** The exact opposite, reached on purpose after reversing an earlier decision to queue:

- `docs/DECISIONS.md` Topic 9 (*doc*, but the code implements it): *"**Offline = the send fails, immediately and visibly** ('Not delivered · Tap to retry')"* · *"Retry is **user-initiated only** — no background retry, no backoff schedule"* · rationale: *"A message to an agent is a **command**, not a chat line… Send 'remind me to water the plants at 6' four hours late and the agent … **acted**, on your behalf, at a moment you did not choose."*
- The code, which is what settles it: `android/.../data/chat/MessagesApi.kt:54-61` — a pre-flight `if (!connectivity.isOnline())` that emits `TransportFailed(Offline)` and **never touches the network**.
- `android/.../data/chat/ChatRepository.kt:248` — `if (!reachedServer) cache.markFailed(requestId)`.
- `android/.../ui/chat/ChatComponents.kt:276-291` — *"There is **no automatic retry** behind this, deliberately… it waits for a tap."*
- No `androidx.work` dependency exists anywhere in the Android tree.

**How v2 answers v1's objection** — and a classifier should know this, because it is what makes
the reversal legitimate rather than an oversight: v2 does not claim a late command is harmless. It
moves the judgement to the agent by putting `client_ts` on the wire (`ARCH §4`). And it **keeps
v1's fail-fast rule for widget actions** — *"Offline widget actions | Fail fast + retry affordance
(no action outbox)"* — with the asymmetry spelled out (`ARCH §4`: a stale *action* is invalid; a
stale *message* is merely old).

**Blast radius.** `android/.../data/chat/MessagesApi.kt:48-114` ·
`android/.../data/chat/ChatRepository.kt:219-249` · `android/.../ui/chat/ChatComponents.kt:270-291`
· `android/.../ui/chat/ChatViewModel.kt:130-134` · `android/.../data/cache/CachedMessage.kt:76-86`
(FAILED rows carved out of every wipe path).

**Veto rule.** *Any v1 code implementing an online pre-flight check that refuses to send, or a
`FAILED`-terminal send with no queue behind it → **DROP** for the message path.* But the same
code shape is **exactly right for the action path** (`ARCH §4`) — so classify per *surface*, not
per file: v1's fail-fast machinery is a DROP where it guards `POST /v1/messages` and a **TAKE
(pattern)** where M5 needs it for `POST /v1/actions`.

---

### D10 — Read state: server-side per-user cursor → client-local, and nothing on the wire

**v2.** *"Read/unread state | **Client-local (Room/DataStore)**; a per-device `last_read_id`
endpoint is a later additive option if a second device ever appears"* (`ARCH §4`). `ARCH §6c`:
*"`last_read_id` in Room is **the only source of truth**."* And `ARCH §10` explicitly **defers**
the server-side cursor.

**v1.** A real, built, server-side read marker:

- `backend/jarvis_app_backend/routes/read.py:36-70` — `POST /v1/me/read` and `GET /v1/me/read`.
- `backend/jarvis_app_backend/messages/db.py:132-139` — the `read_marks` table, *"Per **user**, not per device… reading on the phone clears the badge on the tablet."*
- `backend/jarvis_app_backend/app.py:91` — the router is mounted.
- `android/.../data/chat/ChatRepository.kt:184-208` — `markRead()` POSTs to it.
- `backend/tests/test_read.py` (227 lines).

**Blast radius.** `routes/read.py` (71 lines, whole file) · `messages/db.py:132-139` +
`set_read_mark` / `get_read_mark` · `spec/app_protocol` `ReadMark` / `ReadMarkRequest` ·
`backend/tests/test_read.py` (227 lines) · `android/.../data/chat/ChatRepository.kt:184-208`.

**Veto rule.** *Any v1 code that reads or writes a server-side read marker (`/v1/me/read`,
`read_marks`, `ReadMark`) → **DROP**.* **READ, though:** v1's monotonicity rule and its reasoning
(`routes/read.py:42-49` — *"the marker never moves backwards… a device that lost the race learns
where the marker really is"*, and `messages/db.py:20-23` — comparing the marker as a *string*
looks monotonic and isn't) are the same rules v2 restates in `ARCH §6c` (*"Writes are monotonic:
`last_read_id = max(last_read_id, id)`"*). The storage location moved; the invariant did not.

---

### D11 — Multi-agent and multi-thread scaffolding is deleted: no `agent_id`, no `thread_id`

**v2.** *"Agent-agnostic | **Swappable, not simultaneous.** One agent at a time… **No `agent_id`,
no switcher, no multi-connection data layer.**"* (`ARCH §4`). One user, one transcript: `IMPL
A1`'s `messages` table has **neither** an `agent_id` nor a `thread_id` column. The QR carries
*"`base_url` and nothing else"* (`ARCH §4`; `IMPL M1`: *"no agent identity on the wire or in the
QR"*), and even the agent's display name on `/v1/health` is **deferred** (`ARCH §10`).

**v1.** Multi-agent capability is designed in at the data and protocol layers, and `agent_id` /
`thread_id` are threaded through everything:

- `backend/jarvis_app_backend/config.py:6-7` — *"The backend is multi-connection capable from day one (Topic 5d): `agents` is a **list**."*
- `backend/jarvis_app_backend/config.py:51,77-91` — `agents: list[AgentConfig]`, `_unique_ids`, `default_agent`, `agent(agent_id)`.
- `backend/jarvis_app_backend/app.py:28` — a dict of `AgentClient` keyed by agent id.
- `spec/app_protocol/jarvis_app_protocol/messages.py:45-46` — `thread_id` **and** `agent_id`, both required, on every message.
- `backend/jarvis_app_backend/messages/db.py:60-61,79` — both are columns; the primary index is `(agent_id, thread_id, seq DESC)`.
- `backend/jarvis_app_backend/pairing.py:16-29` — the QR/deep-link payload is `{base_url, **agent_id**, **agent_name**}`, and the module warns these query keys are contract-locked.
- `backend/jarvis_app_backend/routes/auth.py:138-145` — `SignInResponse` returns `agent_id` + `agent_name`.
- `backend/jarvis_app_backend/routes/health.py:59-60` — so does `HealthResponse`.
- `spec/app_protocol/jarvis_app_protocol/fcm.py:17,23` — so does the FCM payload, and the deep link (`jarvisapp://chat?agent=…`).
- `android/.../data/session/ConnectionStore.kt:12-19` — the client persists `agentId` / `agentName` per connection.
- `spec/app_protocol/jarvis_app_protocol/ids.py:32` — `ThreadId` is pattern-validated `^app_\S+$`.

**Blast radius.** Wide but shallow — a field threaded through ~10 files rather than a subsystem:
`config.py` · `pairing.py` · `routes/auth.py` · `routes/health.py` · `messages/db.py` (schema +
every query's scoping) · `spec/app_protocol/{messages,endpoints,fcm,ids}.py` ·
`android/.../data/session/{ConnectionStore,SessionRepository}.kt` ·
`android/.../data/connect/ConnectPayload.kt`.

**Veto rule.** *Any v1 code that stores, transmits, indexes on, scopes a query by, or displays an
`agent_id` / `agent_name` / `thread_id` → **ADAPT** (strip the field) **or DROP** (if the field is
the code's entire reason to exist, as in `config.agents` and `ConnectPayload`'s agent params).*
Note the trap: `thread_id` **survives on the agent side** as the LangGraph thread `app_<user_id>`
(`APP_CHANNEL_PLAN` B1) — but that is Track B's internal concept and it is **not on the hub's
wire**. Do not salvage v1's `thread_id` on the strength of it.

---

### D12 — Interactions: three typed per-message endpoints → one flat `/v1/actions` with hub re-validation

**v2.** One endpoint for every interactive kind: `POST /v1/actions {message_id, action_id,
values?}` (`ARCH §5`). The hub **re-validates the action against the current block state**
(expired/stale → structured error + current state, so the app can re-render) and **stamps
`block_kind` on the bot update** from the same lookup, so the agent routes with a typed switch
rather than payload-sniffing (`ARCH §5`; `IMPL A5`; `APP_CHANNEL_PLAN` B2).

**v1.** A different endpoint shape and a strict three-kind union, with **no state re-validation**
(there is no block state to validate against — the widget is immutable once sent):

- `spec/app_protocol/jarvis_app_protocol/interactions.py:3` — `POST /v1/messages/{message_id}/interactions`.
- `interactions.py` — a discriminated union of `card_action{action_id}` / `choice_select{selected: list[str]}` / `form_submit{<field_id>: value}`, all `extra="forbid"` — *"server is strict here; leniency is only for server→client traffic"* (`interactions.py:7-9`).
- **The route is never implemented.** `backend/jarvis_app_backend/app.py:88-91` mounts only health/auth/messages/read. The interaction reaches the agent instead as `RunInteraction` inside a `RunRequest` (`spec/agent_protocol/jarvis_agent_protocol/run.py:32-67`) — i.e. an interaction **starts a run** (D2).

**Blast radius.** `spec/app_protocol/jarvis_app_protocol/interactions.py` ·
`spec/agent_protocol/jarvis_agent_protocol/run.py:32-67` (`RunInteraction`) ·
`spec/app_protocol/examples/interactions/*.json` · `spec/tests/test_agent_protocol.py:62-100`.
**Zero Android blast radius** — no client code posts an interaction (the client knows only `text`,
D5).

**Veto rule.** *Any v1 code that posts or models an interaction as `card_action` /
`choice_select` / `form_submit`, or that routes an interaction through a run → **DROP**.* v2 has
one action shape, one endpoint, and a `block_kind` stamped by the hub. The **strict-inbound
principle** (`interactions.py:7-9` — strict from the client, lenient to the client) is **READ**:
it is the same asymmetry `ARCH §5` states as *"The hub is strict… The client is lenient."*

---

### D13 — Confirmations: a bespoke agent-callback subsystem → an ordinary block with a `state`

**v2.** `confirmation` is just a block kind carrying `{callback_id, state: null|confirmed|
cancelled|expired}` and nothing else (`ARCH §5`). Resolution is generic: the agent **PATCHes the
message** (`blocks[].state`) → `message_updated` → the widget re-renders locked
(`ARCH §5` *Widget resolution*). The tap itself goes through the one `POST /v1/actions`. There is
**no confirmation endpoint** on either API.

**v1.** A dedicated, bidirectional protocol with its own ids, callback URL, and TTL:

- `spec/app_protocol/jarvis_app_protocol/endpoints.py:136` — `POST /v1/confirmations/{id}` (`ConfirmationDecision`).
- `spec/agent_protocol/jarvis_agent_protocol/confirmations.py:14-22` — `ConfirmationRequest{agent_id, thread_id, description, destructive, **callback_url**, **expires_in_seconds = 300**}`, agent → backend.
- `confirmations.py:25-37` — `ConfirmationCreated{confirmation_id}`, `ConfirmationResolution{outcome}`.
- `stub_agent/jarvis_stub_agent/agent.py:146-153` — backend → agent: `POST /agent/v1/confirmations/{id}/resolve`.
- `spec/app_protocol/jarvis_app_protocol/ids.py:23-27` — a dedicated `conf_` ULID namespace.
- **Never implemented on the backend** (no route in `app.py:88-91`).

**Blast radius.** `spec/agent_protocol/jarvis_agent_protocol/confirmations.py` (whole file) ·
`endpoints.py:132-140` · `ids.py` (`ConfirmationId`) · `stub_agent/agent.py:146-153`.

**Veto rule.** *Any v1 code that models a confirmation as a first-class resource with its own id
namespace, callback URL, or expiry, or that resolves one through a dedicated endpoint → **DROP**.*
In v2 a confirmation is a block; its resolution is a PATCH; its transport is the same
`/v1/actions` every other kind uses. Carrying v1's shape forward would rebuild the special case v2
exists to delete. (Note the TTL question this leaves open — §3.4.)

---

### D14 — Attachments: url-bearing widget kinds → first-class uploaded bytes referenced by id

**v2.** Bytes are **attachments, never blocks** (`ARCH §5`: *"there is no `document` kind, and no
`image`/`audio`/`file` kind, because a file arriving two different ways would leave the agent with
no rule for choosing"*). Upload → `POST /v1/attachments` (multipart), reference by
`attachment_ids`, fetch by `GET /v1/attachments/{id}`; the message carries
`attachments: [{id, kind, mime_type, size, duration_ms?}]` (`ARCH §5`; `IMPL A3`). **There is no
`url` on the wire** — the client builds it from `base_url` (`IMPL M4`).

**v1.** Media is three *widget kinds* that each carry a **server-rendered `url`**:

- `spec/app_protocol/jarvis_app_protocol/widgets.py:73-92` — `ImagePayload{url, caption, alt}`, `AudioPayload{url, duration_ms, waveform, transcript, caption}`, `FilePayload{url, name, mime_type, size_bytes, caption}`.
- `spec/app_protocol/examples/messages/audio.json:10` — `"url": "/v1/media/med_…"`.
- Inbound: attachments are raw multipart parts on `POST /v1/messages` (`spec/.../endpoints.py:3-7,80-93`), with caps `MAX_ATTACHMENTS_PER_MESSAGE = 10`, `MAX_ATTACHMENT_BYTES = 50MB`, `MAX_REQUEST_BYTES = 100MB`, and a mime allowlist (`endpoints.py:19-35`).
- **And the backend refuses them outright:** `backend/jarvis_app_backend/routes/messages.py:52-57` — `if attachment: raise ApiException(400, "bad_request", "Attachments are not supported yet (M3).")`. There is **no** `/v1/media` route, no attachments table, no disk store.
- Android: no attachment or voice UI at all (`android/.../ui/chat/ChatInputBar.kt:44-53` — *"no `+` and no mic… this project does not ship affordances that do nothing"*).

**So this is mostly *absence*, not conflict** — but the *shape* genuinely conflicts, and that is
what a classifier needs: the one thing v1 built here is the **caps and the mime allowlist**, and
they are constants, not code.

**Blast radius.** `spec/.../widgets.py:73-92` · `spec/.../endpoints.py:19-35,80-93` ·
`routes/messages.py:46-57` · `spec/agent_protocol/.../run.py:17-29` (`Attachment` pointing at
`/internal/agent/v1/media/…`) · `proactive.py:41-59` (`MediaUploadFields`/`MediaUploadResponse`).

**Veto rule.** *Any v1 code that models media as a **message kind** carrying a `url` → **DROP**.*
Attachments are ids now, and the client forms the URL. The **caps and mime allowlist**
(`endpoints.py:19-35`) are **TAKE (values)**: v2 independently lands on the same 50 MB cap and the
same allowlist family (`ARCH §4`), so these are settled numbers, not open questions — with the
count/total caps flagged in §3.5.

---

### D15 — Error envelope: flat `ApiError` + a 422→400 remap → nested `{"error": {…}}` + field-level 422s

**v2.** *"Every non-2xx response is `{"error": {"code", "message", "retry_after_s"?}}`"* (`ARCH
§5` *Conventions*) — the payload is **nested under an `error` key**, and `retry_after_s` is **in
the body** (it drives the 429 countdown UI — `ARCH §5` Client API). Validation failures are
**field-level 422s**, and that is load-bearing: *"a typo (`"crad"`) would silently degrade to
plain text instead of raising a **422**, gutting the one place agent bugs get caught"* (`ARCH §5`;
`ARCH §4` *Contract enforcement*; `IMPL A1`).

**v1.** Flat, and it **deliberately remaps 422 to 400**:

- `spec/app_protocol/jarvis_app_protocol/endpoints.py:162-169` — `ApiError{code, message, detail}`, at the **top level** of the body.
- `backend/jarvis_app_backend/errors.py:86-92` — `_validation_handler` turns `RequestValidationError` into **`HTTP_400_BAD_REQUEST`**, with the module docstring saying so outright (`errors.py:3-6`).
- `backend/jarvis_app_backend/routes/auth.py:58` — `retry_after` goes out as a **`Retry-After` header**, not a body field.

**Blast radius.** `errors.py` (102 lines) · `spec/.../endpoints.py:162-169` · every `ApiException`
call site (~12 across `routes/`) · `android/.../data/chat/MessagesApi.kt` and `AuthApi.kt` error
decoding · `backend/tests/test_errors.py`.

**Veto rule.** *Any v1 code that emits or parses a **top-level** `{code, message, detail}` error
body, or that maps a validation failure to **400** → **ADAPT**.* The status code and the nesting
both change. **TAKE the machinery, though** — `install_error_handlers` / `ApiException` /
`_error_response` (`errors.py:32-102`) is the right structure, and one rule in it is
non-negotiable and easy to lose in a rewrite: `errors.py:79-83,87` strips Pydantic's `input` key
from error details, *"which echo the **submitted value** back — for a 'missing field' error that
is the ENTIRE request body, **password included**."* v2's field-level 422s make this **more**
exposed, not less.

---

### D16 — `/v1/health`: agent-aware, optional-auth, capability-negotiating → unauthenticated + `contract_version`

**v2.** *"`GET /v1/health` — **unauthenticated**, identifiable shape (onboarding 'verify server'
step); reports **`contract_version`**"* (`ARCH §5` Client API). Its purpose is skew detection: the
*agent* reads it at startup and warns on mismatch (`ARCH §5`; `APP_CHANNEL_PLAN` B0). The agent's
display name on health is **deferred** (`ARCH §10`).

**v1.** Health is an agent-aware, auth-optional, cache-anchor endpoint that **calls out to the
agent on every request**:

- `backend/jarvis_app_backend/routes/health.py:27-32` — `Depends(optional_device)`: auth is optional, and a revoked device still gets a 200 (`health.py:33-41` explains why).
- `backend/jarvis_app_backend/routes/health.py:50-54` — `info = await state.agent_clients[…].info()` — a live call to the agent (D1), to report `supported_kinds` and an `ok` liveness flag.
- `backend/jarvis_app_backend/routes/health.py:57-69` — returns `{ok, agent_id, agent_name, protocol_version, supported_kinds, min_client_version, server_time, last_message_id}`.
- `android/.../data/chat/HistoryApi.kt:127-146` — the client uses `last_message_id` as its **cache-staleness anchor**: if it matches the newest local row, sync fetches nothing (`ChatRepository.kt:62-103`).

**Note the `last_message_id` loss.** v2's client syncs with `GET /v1/messages?since_id=<last local
row>` (`ARCH §5` *Reconnect contract*) — which is correct, but it is a **fetch**, where v1's
anchor let the common case cost **zero rows**. Not a delta to fix; a cheap optimisation v2 has no
field for, and worth knowing before someone "rediscovers" it.

**Blast radius.** `routes/health.py` (70 lines, whole file) · `spec/.../endpoints.py:146-158`
(`HealthResponse`) · `config.py:22` (`MIN_CLIENT_VERSION`) ·
`android/.../data/chat/HistoryApi.kt:127-146` · `android/.../data/chat/ChatRepository.kt:62-103`
· `android/.../ui/onboarding/connect/ConnectVerifyScreen.kt`.

**Veto rule.** *Any v1 health code that requires/consults auth, calls the agent, or reports
`agent_id` / `agent_name` / `supported_kinds` / `min_client_version` / `last_message_id` →
**DROP or ADAPT**.* The endpoint survives in **name and role** (the onboarding "verify server"
probe — `IMPL M1`), so the client's `ConnectVerifyScreen` + error taxonomy is **ADAPT**, not DROP.

---

### D17 — Auth surface: `signin`/`signout` + `fcm_token` at sign-in → `login`/`logout` + a separate push registration

**v2.** `POST /v1/auth/login` / `POST /v1/auth/logout` (`ARCH §5`), and push registration is its
**own endpoint** — `POST /v1/push/register {platform, token_or_topic}` — backed by a
`push_registrations` table that hangs off `devices` **with a cascading delete**, so *"logout and
`revoke-device` clean up on their own — no unregister endpoint"* (`IMPL A1`, `IMPL A4`).

**v1.** Different names, and the FCM token rides in on the sign-in body:

- `backend/jarvis_app_backend/routes/auth.py:27,148` — `POST /v1/auth/signin`, `POST /v1/auth/signout`.
- `backend/jarvis_app_backend/routes/auth.py:135` — `create_device(…, fcm_token=body.fcm_token)`.
- `backend/jarvis_app_backend/auth/db.py:41` — `fcm_token TEXT,  -- NULL until M5` — a **column on `devices`**, not a table.
- `spec/.../endpoints.py:69` — a `POST /v1/devices/{device_id}/fcm-token` update endpoint, **never implemented**.
- `android/.../data/auth/AuthModels.kt:10-11,18` — `SignInRequest.fcmToken` exists and is **always null in this build**.

**Blast radius.** `routes/auth.py:27,135,148` · `auth/db.py:41,159-165` ·
`spec/.../endpoints.py:40-75` · `android/.../data/auth/{AuthApi,AuthModels}.kt`. Small.

**Veto rule.** *Any v1 code that routes `/v1/auth/signin|signout`, or that stores an FCM token as a
column on `devices` → **ADAPT**.* Rename the routes; move push registration to its own table with
`ON DELETE CASCADE`. This is a rename plus a normalisation, not a rewrite — **the auth logic
underneath is a no-delta zone (see §2.1).**

---

### D18 — Client persistence: a disposable Room *cache* → Room as the *source of truth*, with Paging 3 and an outbox

**v2.** *"Room as source of truth + Paging 3. WorkManager outbox."* (`IMPL M2`), plus
`last_read_id` living in Room as the only read-state store (`ARCH §6c`, D10), plus form drafts
kept in Room until submitted (`ARCH §4`).

**v1.** Room exists, but with the **opposite contract** — it is an explicitly disposable cache
over a server that is the sole source of truth:

- `android/.../data/cache/ChatDatabase.kt:14-17` — the cache is *"disposable"*; the server is the source of truth.
- `android/.../data/cache/ChatDatabase.kt:39-90` — `fallbackToDestructiveMigration(dropAllTables = true)`, and *"there are no migrations here, and there never will be"* (`ChatDatabase.kt:19`).
- `android/.../data/cache/MessageCache.kt:291-295` — a 5000-row ceiling with a 500-row trim slack.
- **No Paging 3** — no `androidx.paging` dependency anywhere; pagination is hand-rolled via a scroll-proximity threshold (`android/.../ui/chat/ChatScreen.kt:57`) and `ChatRepository.loadOlder()` (`ChatRepository.kt:162-179`).
- **No WorkManager** — no `androidx.work` dependency anywhere (this is D9's other half).

**Blast radius.** `android/.../data/cache/` (`ChatDatabase.kt`, `CachedMessage.kt`,
`MessageDao.kt`, `MessageCache.kt` — ~300 lines + 275 lines of tests) ·
`android/.../data/chat/ChatRepository.kt` (262 lines) · `android/.../ui/chat/ChatScreen.kt:57` ·
`android/.../ui/chat/ChatViewModel.kt`.

**Veto rule.** *Any v1 client code that treats the local store as an evictable cache — a row
ceiling, a destructive-migration fallback, or a "wipe and refetch" recovery path → **ADAPT**.* In
v2 the local store is the source of truth for read state and drafts, and Paging 3 replaces the
hand-rolled scroll paging. The **reconciliation logic keyed on `client_msg_id`**
(`MessageCache.kt:235-263`, `adoptLocked`) is the part that survives — see §2.6.

---

### D19 — Markdown: a declared-but-unrendered field → a first-class renderer every surface calls

**v2.** *"Every message's `text` renders as markdown"* — bold/italic/strike, inline code, fenced
blocks with a language hint and copy affordance, lists, headings, blockquotes, links (scheme
**allowlisted to `http`/`https` only**), GFM tables (`ARCH §4`, *`text` is markdown*; `ARCH §5`
*Text*). It is built **once**, as the component every later milestone calls — card bodies, form
labels, search snippets (`IMPL M2.5`). Two hard constraints: **bidi-aware**, and **tolerant of
incomplete input** (so streaming doesn't force a rewrite). And the notification body is derived
here, and only here, by stripping markdown to plain text client-side (`ARCH §5`).

**v1.** The field is declared and **not rendered**:

- `spec/app_protocol/jarvis_app_protocol/widgets.py:70` — `TextPayload.format: Literal["markdown"] = "markdown"`.
- `android/.../ui/richtext/RichText.kt:46` — renders with a **plain Compose `Text(...)`**. Its own docstring (`RichText.kt:19-27`) says the markdown renderer is future work.
- **No markdown library is a dependency** — no `markdown` / `commonmark` / `Markwon` in `app/build.gradle.kts` or `gradle/libs.versions.toml`.

**Also gone: the `format` discriminator itself.** `ARCH §4` — *"**No `format` discriminator**:
plain text is a subset of markdown, and the escape hatch for literal content is a code fence"*
(and `ARCH §10` defers `format: "plain"` as purely additive).

**Blast radius.** `android/.../ui/richtext/RichText.kt` · `spec/.../widgets.py:70` ·
`android/.../data/model/Message.kt:23-27`. Small — because nothing was built.

**Veto rule.** *Any v1 code that reads or writes `TextPayload.format` → **DROP** (the field is
gone). `RichText.kt`'s body → **DROP** (it is a `Text()` call standing where a renderer goes).*
But `RichText.kt`'s **role** — one component, called by everything, resolving direction before
rendering — is exactly v2's M2.5 shape, and `MessageDirection.kt` beneath it is a **TAKE** (§2.7).

---

### D20 — Reconnect: a 5-minute mid-stream resume buffer → refetch-then-attach, never resume

**v2.** *"refetch-not-resume for dropped streams"* (`ARCH §3`); *"reconnect = refetch-then-attach,
never mid-stream resume"* (`ARCH §4`, *SSE posture*); *"Reconnect contract: refetch `GET
/v1/messages?since_id=<last local row>` then attach the stream"* (`ARCH §5`).

**v1.** A ring-buffer resume was **decided and never built**:

- `docs/DECISIONS.md` Topic 9 — *"Mid-stream SSE resume via 5-min ring buffer"* (doc).
- `backend/jarvis_app_backend/messages/db.py:49-51` — `RUN_STALE_AFTER = 5 min`, sized to match it: *"The window matches the 5-minute SSE-resume ring buffer in docs/02: a run nobody can resume is over."*
- `android/.../data/chat/ChatEvent.kt:24-29` — the client parses the `run_id` and holds it **unused**: *"it is the handle `GET /v1/runs/<id>/resume` needs in M4."*
- No resume endpoint and no ring buffer exist in `backend/` (grep for `ring buffer|Last-Event-ID|resume` finds only these references-to-a-plan).

**So there is nothing to drop but a plan and a dead field** — which is precisely why this must be
in the list: the `run_id` in `ChatEvent` and the 5-minute constant *look* like working machinery,
and both are load-bearing for nothing.

**Blast radius.** `android/.../data/chat/ChatEvent.kt:24-29` · `messages/db.py:49-51`. Tiny.

**Veto rule.** *Any v1 code that retains a `run_id` for resume, or any constant sized to the
resume window → **DROP**.* v2's reconnect is a cursor refetch; there is no stream to resume and no
run to resume it into (D2).

---

### D21 — Whole hub surfaces with **no v1 counterpart at all**

Not conflicts — **absences**. A classifier needs them enumerated so it does not go looking for
salvage that isn't there, and so "v1 already had X" is never asserted from a v1 *doc*.

| v2 surface | v2 cite | v1 status (code) |
|---|---|---|
| Bot API (`/bot/v1/updates`, `messages`, `attachments`, `events`, `commands`, `apps`) | `ARCH §5`; `IMPL A2` | **Nothing.** No long-poll, no `offset`, no `bot_updates`. |
| FTS5 search + `GET /v1/search` | `ARCH §5`; `IMPL A1`, `M6` | **Nothing.** No FTS5, no `MATCH`, no search route (grep over `backend/`). Deliberate: `ui/chat/ChatComponents.kt:171-173`. |
| Slash menu: `GET /v1/commands` / `POST /bot/v1/commands` | `ARCH §5`; `IMPL M3` | **Nothing.** Deliberate: `ui/chat/ChatInputBar.kt:52-53`. |
| Push: `PushSender`, `push_registrations`, data-only tickle | `IMPL A4`, `M-push` | **Nothing sends.** Only a `devices.fcm_token` column (`auth/db.py:41`) and spec models (`spec/.../fcm.py`). No Firebase dependency in the APK at all. |
| Attachments store (`POST/GET /v1/attachments`) | `IMPL A3` | **Nothing.** Explicitly 400'd (`routes/messages.py:52-57`). |
| Actions (`POST /v1/actions`) | `IMPL A5` | **Nothing.** Route never mounted (`app.py:88-91`). |
| Apps registry (`/v1/apps`, `app_query`) | `IMPL A6`, `M8` | **Nothing.** `spec/data_apis/` is empty by design. |
| `message_created` / `message_updated` / PATCH-driven widget resolution | `ARCH §5` | **Nothing.** No PATCH route, no update event, no mutable message. |

**Veto rule.** *For every row above: there is **no v1 code to classify**. Any claim that v1
"already has" one of these is a doc citation, not a code citation, and must be rejected.* Note in
particular that v2's **push payload is not v1's**: v2 sends a **data-only** `{"type": "sync"}`
tickle and derives the notification body client-side (`ARCH §4`; `ARCH §5` *Text*), whereas v1's
spec'd `FcmData` carries `preview`, `kind`, `deep_link`, `agent_id` and an optional
`FcmNotification{title, body}` (`spec/.../fcm.py:14-38`) — a content-bearing push. So even the
unbuilt spec is a **DROP**, not a starting point.

---

### D22 — Deployment: two co-tenant loopback services → the hub in its **own** container

**v2.** The hub gets a **new sibling LXC**, and the reason is stated as a security boundary:
*"The hub is the only internet-facing process in the system, and it holds the password hash, every
device token, and the whole transcript. That is why it gets its own container rather than sharing
the agent's: a compromise of the public surface must not also hand over the agent's API keys"*
(`ARCH §6`).

**v1.** Backend and agent are **co-tenant on one box**, both bound to loopback, and the security
model leans on that co-tenancy — `docs/DEPLOYMENT.md:60-71` shows both services on the same host
behind Funnel, and `backend/jarvis_app_backend/routes/auth.py:40-42` makes the dependency
explicit: forged `X-Forwarded-For` from loopback is *"acceptable only because **nothing untrusted
is co-tenant here** (the same premise that keeps the shared secret sufficient)."*

**Veto rule.** *Any v1 code or config whose correctness argument rests on the agent and the hub
sharing a host → **re-derive, do not assume**.* This is the one delta that is mostly *config*, but
it invalidates a stated premise in live auth code, so it is listed rather than folded into §2.8.

---

## §2. No-delta zones — the prime salvage candidates

Same evidence standard. These are the subsystems where v2 and v1 **agree**, and in several cases
v2's docs describe as new work something v1 has already built.

### §2.1 — Auth: argon2id, rate limiting, and the hash-concurrency bound *(strongest salvage in the repo)*

`IMPL A1` spends its longest passage specifying login, and **v1 already implements every clause**:

| `IMPL A1` requirement | v1 code |
|---|---|
| "Rate-limit **before** the hash, never after. A rejected attempt must cost nothing." | `routes/auth.py:49-59` — both limiters gate entry before any hashing. |
| "**Hash off the loop, with bounded concurrency** … behind a **small semaphore**. Not the default pool: anyio's is 40 threads, and at argon2's default 64 MiB per hash that is 2.5 GB of RAM the LXC does not have." | `auth/throttle.py:1-56` — `HashThrottle`, a `BoundedSemaphore`, `MAX_CONCURRENT_HASHES = 2`, 503 on acquire timeout. Its docstring makes **the identical argument**, with the identical arithmetic: *"Starlette runs sync handlers in a 40-thread pool, so 40 simultaneous sign-ins would allocate ~2.5 GiB — enough to OOM the LXC."* |
| "**Pin the argon2 parameters explicitly**, and size them against the box." | `auth/passwords.py:24-30` — `time_cost=3, memory_cost=64MiB, parallelism=4`, RFC 9106 profile 2, pinned. |
| 429 + `retry_after_s` for the countdown UI (`ARCH §5`) | `auth/ratelimit.py:72-80` — `retry_after(key)` returns the seconds. (The *transport* of that number changes — D15.) |
| 401 generic ("username or password incorrect") | `routes/auth.py:24,71,86,90` — one `_INVALID` string for every failure. |
| Hashed device tokens, long-lived bearer, QR-provisioned (`ARCH §3`) | `auth/tokens.py:19-34` — 256-bit `secrets.token_bytes`, BLAKE2b at rest, `secrets.compare_digest`. The docstring's reasoning (fast hash for a uniform-random secret, no pepper) is correct and worth keeping. |

**And two things v1 does that v2's plan never mentions but would regret losing:**
`auth/passwords.py:65-80` — `verify_dummy()`, burning one argon2 verify on an unknown username so
sign-in is not a **username oracle** (~0 ms vs ~75 ms is measurable over a network); and
`auth/passwords.py:57-62` + `routes/auth.py:120-127` — transparent hash upgrade on successful
sign-in, with policy deliberately not enforced on the rehash so tightening the policy cannot lock
out an existing account.

**Verdict: TAKE** — `auth/passwords.py`, `auth/tokens.py`, `auth/throttle.py`, `auth/ratelimit.py`,
`auth/dependencies.py` are near-verbatim salvage, with tests (`backend/tests/test_auth.py`, 499
lines; `test_passwords.py`).

**Two caveats, both ADAPT-not-DROP:**

1. **Client-IP derivation.** v1 trusts `X-Forwarded-For` from a loopback peer, pinned via
   `uvicorn --forwarded-allow-ips` (`docs/DEPLOYMENT.md:163-166`; reasoning at `routes/auth.py:36-44`).
   v2 mandates a **different** rule: trust XFF *only* when the request carries
   `tailscale-funnel-request: ?1`, and otherwise use the peer address, because the tailnet path
   carries **no XFF at all** (`ARCH §6`; `IMPL A1`). v1's per-IP limiter is otherwise reusable —
   only the key-derivation function changes.
2. **Sync vs async handler.** v1's `signin` is a **`def`**, not `async def` (`routes/auth.py:28`),
   so Starlette runs it in a threadpool and the event loop is never blocked — which satisfies
   `ARCH §4`'s one-worker rule by a different route than `IMPL A1`'s `run_in_threadpool`. Both are
   correct; a classifier should not read `def signin` as a bug.

### §2.2 — `schema_guard.py`: refuse to boot on a database you did not write

`backend/jarvis_app_backend/schema_guard.py` (171 lines) is generic, contract-independent, and
solves a problem v2 still has: `CREATE TABLE IF NOT EXISTS` silently no-ops against a stale table,
so a schema change goes **undetected** until a query dies far from the cause (`schema_guard.py:1-16`).
It stamps `PRAGMA user_version` and refuses to start on a mismatch, naming the file to delete. It
takes the schema-create and the version-stamp **under one write lock** — added after a real bug
where two booting workers raced and the guard *itself* told the operator to delete their database
(`schema_guard.py:140-148`).

**Verdict: TAKE.** Nothing in it touches the contract. (But see **§3.1** — v2's retention policy
may have outgrown the wipe-and-recreate policy this guard enforces.)

### §2.3 — SQLite discipline

`ARCH §4` says "SQLite (WAL)" and stops. v1 has the details, each with the bug that caused it:

- `messages/db.py:168-169` and `auth/db.py:69-71` — `PRAGMA busy_timeout=5000` **before** `journal_mode=WAL`, and the order is load-bearing: *switching to WAL takes a brief EXCLUSIVE lock*, so without the timeout first, a racing boot dies on it (observed for real — `messages/db.py:159-167`).
- `auth/db.py:71` — `PRAGMA foreign_keys=ON`. **v2 needs this**: `IMPL A1`'s `push_registrations` relies on `ON DELETE CASCADE`, which SQLite **silently ignores** unless this pragma is set per-connection.
- `messages/db.py:181-184` — `BEGIN IMMEDIATE` to take the write lock up front, so the loser of a race waits instead of dying mid-transaction.
- Two databases, not one — `auth.sqlite` and `messages.sqlite`, *"different lifetimes, different backup policies, and different blast radii"* (`messages/db.py:1-4`).

**Verdict: TAKE** (the `connect()` functions and the transaction helper). The *schema* they open is
a total rewrite (D2, D4, D7); the connection discipline is not.

### §2.4 — Pydantic-first contract + JSON-Schema export + a CI drift check

`IMPL A1`: *"The Pydantic models are the contract, and `docs/CONTRACT.md` is generated from them
— JSON Schema plus the endpoint list, emitted by a script in this phase and regenerated on every
change. It is a build artifact: **never hand-edited**."* v1 built exactly this mechanism:

- `spec/export_schemas.py:22-65,74-104` — renders every model to JSON Schema, with a `--check` mode that fails on drift **and** flags stale committed schema files no longer exported.
- `.github/workflows/ci.yml:42-43` — `python spec/export_schemas.py --check`, with the rationale in the comment above it: *"Pydantic models are the source of truth. If the committed schemas don't match what the models export, the Kotlin side is reading a stale contract."*

**Verdict: TAKE (the mechanism), DROP (the models it exports).** The models are D4/D5/D11; the
generator, the `--check` drift gate, and the CI wiring are directly reusable and are the exact
answer to v2's *"this is what keeps the contract in one place instead of three."*

### §2.5 — The admin CLI

`IMPL A1` asks for `create-user` / `print-qr` / `list-devices` / `revoke-device`. v1's
`backend/jarvis_app_backend/cli.py` (246 lines) already ships `init`, `user create`, `user list`,
`user reset-password`, `user disable`, `device list`, `device revoke` (+ `--all-for-user`), and
`info qr` (QR to the terminal via `segno`, plus the URL). It also gets a detail right that is easy
to lose: passwords are **prompted, never taken from `argv`**, because *"a password on the command
line lands in shell history and, while the process runs, in `ps` output"* (`cli.py:5-9,37-57`), with
`--password` surviving as an explicit, warned opt-in.

**Verdict: TAKE**, with one ADAPT: `info qr` builds its payload from `pairing.py:16-29`, which
carries `agent_id` and `agent_name` — both **must go** (D11). v2's QR carries `base_url` and
nothing else.

### §2.6 — Client-minted idempotency key, and send-reconciliation

The **concept is identical**; only the name changes (`client_request_id` → `client_msg_id`).
Both are client-minted UUIDv4s, globally UNIQUE, echoed back on the envelope, used purely to
reconcile an optimistic local row onto a server row.

- `ARCH §5` *Conventions*: *"`client_msg_id` = client-generated UUIDv4, global UNIQUE — a reconciliation key only… History rows carry `client_msg_id` so replays reconcile onto existing rows, never duplicate."*
- v1: `spec/.../ids.py:35-38` (UUIDv4 pattern) · `messages/db.py:96-98` (a **partial** UNIQUE index on `(thread_id, client_request_id) WHERE … IS NOT NULL`) · `messages/db.py:70-76` (why it is a column and not a join — the message outlives the idempotency row) · `android/.../data/cache/MessageCache.kt:235-263` (`adoptLocked`: match on the key, stamp the server id, never insert a duplicate).

`ARCH §5`'s *Send-reconciliation* paragraph describes `adoptLocked` almost line for line.

**Verdict: ADAPT (rename), and READ `messages/db.py:82-98`** — it records *why* the uniqueness must
be a database **constraint** and not a convention: v1 shipped it as a convention, and a 24-hour
TTL purge let a next-day retry persist the user's words a second time under one key, *"which
breaks the rule every client reconciles on, and breaks it forever."* v2's retention-forever +
`client_msg_id UNIQUE` (`IMPL A1`) structurally dissolves that whole bug — but only if the UNIQUE
constraint is actually there.

### §2.7 — Bidi / RTL: `MessageDirection.kt`

`IMPL M2.5` says it outright: *"`MessageDirection.kt` from the existing app already does this and
is kept."* The code backs the claim — `android/.../ui/richtext/MessageDirection.kt:29-54` resolves
per-message direction by the Unicode **first-strong-character** rule, iterating **code points, not
UTF-16 chars**, so surrogate-pair emoji don't derail the scan; and it correctly scopes itself to
*content* direction, leaving app chrome LTR and bubble alignment independent of script
(`MessageDirection.kt:20-27`).

v2 asks for slightly more (`ARCH §5` *Text*: code blocks always LTR, table cells **per-cell**) —
so this is a **TAKE** that gets *extended*, not rewritten.

### §2.8 — Tailscale Funnel, loopback binding, and the two-path DNS trap *(hypothesis (f) confirmed — and stronger than stated)*

v2's `ARCH §4` / `§6` and `IMPL A-deploy` are not merely *compatible* with v1's deployment — they
**rest on measurements v1 performed**. `docs/DEPLOYMENT.md:14-41` records a disposable probe
deployed behind Funnel and hit from off-tailnet on 2026-07-10:

1. **Funnel does not buffer SSE** (`DEPLOYMENT.md:20`) — events arrived ~929 ms apart. This is the
   single assumption the entire v2 design would collapse without, and `IMPL A-deploy` still lists
   re-verifying it as *the* check that matters.
2. **Funnel overwrites a forged `X-Forwarded-For`** (`DEPLOYMENT.md:23-26`) — which is why v2 can
   say the header is trustworthy *on that path*.
3. **One hostname resolves two ways** — public DNS → the Funnel edge; MagicDNS on a tailnet device
   → the node's tailnet IP, direct over WireGuard — and **the client IP and the headers differ by
   path** (`DEPLOYMENT.md:30-41`, naming `tailscale-funnel-request: ?1`).

`ARCH §6` restates all three as its own reasoning, including the rate-limiter trap. Also aligned:
uvicorn binds **loopback only** with Funnel as the sole public surface (`DEPLOYMENT.md:71`), a
hardened systemd unit (`DEPLOYMENT.md:150-175`: `NoNewPrivileges`, `PrivateTmp`, `ProtectSystem=strict`,
`ProtectHome`, non-root user), and **one uvicorn worker** — v1 pins no `--workers` flag, so it
defaults to 1, which is what `ARCH §4` now makes a hard rule.

**Verdict: READ (the measurements) / TAKE (the systemd unit and the Funnel setup).** Two things
change: the hub moves to its **own** LXC (D22), and the **bot API is now public over the same
Funnel port** — a new exposure v1 never had, which `ARCH §7` accepts and `ARCH §10` proposes closing
with the `tailscale-funnel-request` header check. That check is a **direct application of v1's own
measurement #3.**

### §2.9 — The Android UI / design layer

`ARCH §4`: *"Existing Kotlin app | **Keep UI/design layer**; rebuild data/network from scratch."*
`IMPL M0` is exactly this cut. The layer is real and is not a sketch:

- **Theme tokens through a composition-local, as `ARCH §9` requires.** `ui/theme/Theme.kt:20-45,74` — a `JarvisColors` data class exposed via `staticCompositionLocalOf`, for the tokens Material3 has no slot for (success/warning/borders/chips), alongside `MaterialTheme.colorScheme`. `ARCH §9` names this mechanism by name and makes using it non-negotiable ("all colour goes through theme tokens, never hardcoded") precisely so M9's dark palette is a swap. **The mechanism exists; the discipline is what M0 must audit.**
- **Typography** — `ui/theme/Type.kt:36-87`, a bundled variable font, `Typography()`-based.
- **Dark theme is an explicit placeholder, not a palette** — `Theme.kt:87-94`: *"Deliberately not hand-tuned — do not treat these values as the dark palette."* Consistent with v2 shipping it at M9.
- **Screens and components** — chat (`ChatScreen`, `ChatComponents`, `ChatInputBar`, `ThreadRows` day-dividers, `MessageTime`), onboarding (welcome / connect-url / connect-verify / connect-confirm / sign-in), the menu panel with sign-out and an Apps empty state, the splash `MarkFlight` animation, and a component gallery.
- **`ui/menu/AppsEmptyState.kt`** — v2's §7b cites *"why an empty Apps section renders rather than hides"* as an example of the honest-UX principle; this is the file that does it.

**Verdict: TAKE**, with everything below it (`data/`) classified per §1.

### §2.10 — Onboarding security posture: Keystore, no in-app scanner, `allowBackup=false` *(hypothesis correction — v2 plans this as new work; it exists)*

`IMPL M1` specifies the token store as if from scratch: *"The device token is wrapped with an
Android Keystore key, and the app sets `allowBackup=false`. `EncryptedSharedPreferences` is
deprecated… So: Keystore-wrapped ciphertext in DataStore (~40 lines, no new dependency)."*

**v1 already built precisely that**, and for the same stated reason:

- `android/.../data/session/SecureTokenStore.kt:19-99` — `KeystoreTokenStore`: a 256-bit AES-GCM key in `AndroidKeyStore`, IV + ciphertext persisted (Base64) in a `preferencesDataStore`. Its docstring: *"Deliberately NOT EncryptedSharedPreferences (deprecated) and NOT androidx.security-crypto."* A decrypt failure (Keystore wiped by a factory reset) resolves to `null` → "sign in again", never a crash (`SecureTokenStore.kt:25-27,50-61`).
- `android/app/src/main/AndroidManifest.xml:9` — `allowBackup="false"`.
- **No in-app QR scanner** — `ui/navigation/JarvisNavHost.kt:87-89`: the phone's own camera scans the code and the deep link lands on the confirm screen. This is `IMPL M1`'s *"No in-app QR scanner: the phone's own camera app is the scanner"*, already decided and already built.
- **The `jarvisapp://` intent filter + `singleTask`** — `AndroidManifest.xml:23,34-39`. `ARCH §10` explicitly notes this salvage: *"The old app already carries the fiddly half — a `jarvisapp://connect` intent filter, a hand-rolled parser, and `singleTask` launch."*
- **Release builds are TLS-only** — the main manifest carries no `networkSecurityConfig`; a cleartext exception exists **only in the debug manifest**, scoped to loopback and the emulator host (`app/src/debug/res/xml/network_security_config.xml`). `ARCH §4` requires exactly this of the release build.
- **A mandatory confirm screen before any credential entry** — `ui/onboarding/connect/ConnectConfirmScreen.kt:36-53`, because *"a payload can name ANY host."* v2's `IMPL M1` has a "/v1/health verify" step but does not name this check; it is a genuine security property worth keeping deliberately rather than by accident.

**Verdict: TAKE.** `SecureTokenStore.kt`, the manifest posture, and the connect/confirm flow are
salvage. **ADAPT** `data/connect/ConnectPayload.kt` — it parses `agent_id` and `agent_name` out of
the deep link, and both are gone (D11).

### §2.11 — The standing principle

`ARCH §7b` adopts v1's rule by name — *"**Honest UX** — never ship a feature that has to lie about
its own limitations"* — and says it is *"Inherited from the previous attempt, where it appears
throughout the docs and **is followed by the code**."* That is verifiable, and it is why so many v2
"absences" in D21 have a v1 comment explaining the deliberate omission rather than a half-built
feature: no `/` hint until slash commands work (`ChatInputBar.kt:52-53`), no search box over a
partial index (`ChatComponents.kt:171-173`), no `+`/mic until attachments exist
(`ChatInputBar.kt:44-53`), no auto-retry pretending a queue exists (`ChatComponents.kt:276-291`).

**Verdict: READ.** It is the reason v1's absences are trustworthy — an unbuilt feature in v1 is
usually a *decision*, not an omission, and the comment says which.

---

## §3. v2 is silent

Places where **v1 made a real decision** and v2's plan says nothing. These are neither deltas nor
agreements — they are **holes in the v2 plan** that this exercise happened to surface. Flagged, not
resolved: each needs a human decision.

### §3.1 — Schema migrations, against a store that is now permanent

**v1 decided:** wipe-and-recreate, enforced by `schema_guard.py`, with an explicit graduation
trigger — *"**Graduate to real ordered migrations** the first time a database holds something Roi
would be upset to lose. That day has not come."* (`schema_guard.py:30-33`). And on the client, the
same call: `fallbackToDestructiveMigration(dropAllTables = true)`, *"there are no migrations here,
and there never will be"* (`android/.../data/cache/ChatDatabase.kt:19,39-90`) — safe **only**
because the server was the source of truth.

**v2 changes both premises and addresses neither.** The hub's store is now the **only** copy of the
app transcript (`ARCH §4`: *"Hub store scope | App-channel transcript **only** — no Telegram
mirroring, no historical backfill"*), retention is **forever** (`ARCH §4`), it gets a backup job and
a restore drill (`ARCH §4`, `IMPL A-deploy`) — and on the client, Room becomes the **source of
truth** for read state and drafts (`ARCH §6c`, `IMPL M2`), so destructive migration would now
silently discard the only copy of what you have read.

**v1's own graduation trigger is met on day one of v2, and no v2 doc mentions a migration story.**
Someone must decide: ordered migrations from A1, or keep wipe-and-recreate and accept that a schema
change costs the transcript.

### §3.2 — Forced client upgrade: `min_client_version` has no v2 successor

**v1 decided:** the hub tells the client when it is too old to be trusted —
`backend/jarvis_app_backend/config.py:22` (`MIN_CLIENT_VERSION = "1.0.0"`, *"Bumped only when this
backend's client-facing contract changes"*), surfaced on `GET /v1/health`
(`routes/health.py:63`).

**v2 has no equivalent.** `contract_version` on `/v1/health` is aimed at the **agent**, which logs
a warning and does not hard-fail (`ARCH §5`; `APP_CHANNEL_PLAN` B0). The client's forward-compat
story is the **unknown-block chip** — but that covers a *block*, not a breaking change to the
message envelope, the auth flow, or the cursor semantics (`ARCH §5`). Since `ARCH §5` also says the
phone *"updates on its own schedule"*, there is currently **no way for the hub to tell an old APK
to stop**. Decide whether that is acceptable or whether `min_client_version` should be carried
forward.

### §3.3 — The `form` block has no field taxonomy

**v1 decided one**, noting that its own docs had left it unspecified:
`spec/.../widgets.py:125-155` — `FormFieldType = Literal["text","number","select","toggle","date","time"]`;
`FormField{id, label, type, required, placeholder, options, default}`; `options` required for
`select` and meaningless otherwise; `default: Any` deliberately untyped, its runtime type following
`type`, with renderers coercing per type (`widgets.py:129-138`).

**v2 says only** *"`form` | labelled fields + submit | **yes** — its own labels"* (`ARCH §5`) and
*"form → inline edit, then submit"* (`IMPL M5`). No field types, no validation, no defaults, no
`options`. M5 cannot be built without inventing this, and v1's version is a considered answer
sitting right there — but adopting it is a contract decision, not a rendering detail.

### §3.4 — `confirmation`: who expires it, after how long — and where `destructive` went

Two v1 decisions with no v2 counterpart, both on the surface `ARCH §7` singles out as the phishing
target:

- **Expiry.** v1: `ConfirmationRequest.expires_in_seconds: int = 300` (`spec/agent_protocol/.../confirmations.py:22`) — the agent sets a TTL, and expiry is a first-class outcome (`ConfirmationResolution{outcome: "confirmed"|"cancelled"|"expired"}`, `confirmations.py:31-37`). v2 has `expired` as a **`state` value** (`ARCH §5`) and has the hub reject a stale action against it (`IMPL A5`) — but **nothing says who sets it, or after how long.** `APP_CHANNEL_PLAN` B2 implies the agent's store sweeps on TTL and PATCHes, which is coherent — but no TTL is specified anywhere, and the hub's re-validation depends on it.
- **`destructive`.** v1: `Action.destructive: bool = False` (`widgets.py:64`) and `ConfirmationPayload.destructive: bool = True` (`widgets.py:167`) — the flag that makes a *delete* button read as a delete button. v2's `confirmation` carries *"`callback_id`, `state`, optional button labels"* and **no danger affordance at all** (`ARCH §5`). Given `ARCH §7`'s threat (*"Post as Jarvis, `confirmation` blocks included — phishing you from inside the one channel you trust"*), whether the destructive-styling signal is dropped or restored deserves to be a decision rather than an omission.

### §3.5 — Attachment count and request-size caps

**v1 decided:** `MAX_ATTACHMENTS_PER_MESSAGE = 10`, `MAX_ATTACHMENT_BYTES = 50 MB`,
`MAX_REQUEST_BYTES = 100 MB`, plus a mime allowlist — all enforced **all-or-nothing**
(`spec/.../endpoints.py:19-35`).

**v2 carries two of the four.** `ARCH §4` fixes the **per-attachment 50 MB cap** and the mime
allowlist (matching v1), and `IMPL M4` says *"up to 10 attachments"* — but that is stated as a
**client-side** composer limit. The **hub-side** count cap and the **total request size** cap are
unstated, and `IMPL A3` only says "50 MB cap and mime allowlist enforced server-side." Ten 50 MB
attachments is a 500 MB request against a single-worker hub (`ARCH §4`). Decide the server-side
bound.

### §3.6 — `role: "system"` has no producer and no renderer

**v1 decided** the role enum is `user | assistant` and nothing else
(`spec/.../messages.py:35`; `backend/.../messages/db.py:62` — `role TEXT NOT NULL, -- "user" | "assistant"`).

**v2 widens it to `user|assistant|system`** (`ARCH §5`) — and then never mentions `system` again.
Nothing in `ARCH`, `IMPL`, `CHECKLIST` or `APP_CHANNEL_PLAN` says what emits a system message, what
it renders as, whether it is pushed, whether it counts as unread, or whether it is a bot-API
capability at all. By `ARCH §5`'s own standard — *"a field nothing reads is a claim the system can't
cash"* (said of `meta.turn_id`, which was deliberately **excluded** for exactly this reason) — this
one is on the wrong side of the line. Either give it a producer or cut it.

---

## §4. Inventory — the per-file verdicts

**What this section is:** the output of a classification pass over every tracked file in v1, run as
seven parallel subsystem passes against §1's deltas and §2's no-delta zones. §1–§3 are the *lens*;
this is the *result*. Where a file's verdict and a delta appear to disagree, the delta wins and the
disagreement is recorded in §4.9 rather than resolved silently.

**Evidence standard.** Every subsystem ran its tests. **Backend: 180 tests green** (auth 43,
messages/history/read 78, infra 59, agent-protocol/agent-client 21). **Android: 131 tests green
across 19 suites** (one Gradle module, so this run covers both the data and UI passes). No verdict
below rests on reading alone. v1 was not edited; `git status` is clean.

**Verdict meanings.** TAKE = comes across essentially as-is · ADAPT = survives, but a named delta
changes it · DROP = a delta vetoes it, or v2 has no place for it · READ = do not port, but read
before writing the replacement, because it encodes a lesson that cost someone real thought.

### §4.0 Summary

**Counts.** ~170 classified units across ~150 files (several files split — `db.py`, `widgets.py`,
`dependencies.py` and `JsonHttp.kt` each hold parts with different fates, and are counted per part):

| Verdict | Count | Share |
|---|---|---|
| TAKE | ~62 | 36% |
| ADAPT | ~60 | 35% |
| DROP | ~60 | 35% |
| READ | ~22 | (overlaps — a DROP'd file can still be a READ) |

**The largest TAKEs, in order of what they save:**

1. **`auth/` — six files verbatim** (`passwords.py`, `tokens.py`, `throttle.py`, `ratelimit.py`,
   `__init__.py`, `test_passwords.py`), backed by 43 green tests over code no delta touches. §2.1
   holds: this is the strongest salvage in the repo. The argon2 sizing, the bounded-hash semaphore,
   the username-oracle defence and the constant-time token compare are all pieces of reasoning a
   fresh build would rediscover by making the same mistakes first.
2. **`spec/export_schemas.py` + the CI drift gate** (§2.4) — the exact mechanism `IMPL A1` asks for
   by name ("CONTRACT.md is generated… never hand-edited"). Verified live: a tampered schema file
   was caught by `--check` (exit 1), restored, clean (exit 0). It doesn't care what models it points
   at, so it is a straight TAKE on day one of A1.
3. **`schema_guard.py`** (§2.2) — 171 lines, contract-independent, minus one trim (§4.9-E4).
4. **The deployment layer** (§2.8) — the hardened systemd unit, loopback bind, Funnel publish flow,
   and the three off-tailnet measurements. `A-deploy` re-verifies these rather than re-earns them.
5. **`ui/` — ~30 files** (§2.9), including `MessageDirection.kt` (§2.7, surrogate-pair-safe bidi,
   8 green tests) and `SecureTokenStore.kt` (§2.10, Keystore-wrapped token — already built, though
   `IMPL M1` specifies it as if from scratch).

**The largest DROPs:**

- **The agent boundary — 14 files, zero survivors.** `agent_client.py`, all of `stub_agent/`, all of
  `spec/agent_protocol/`. Not because it is broken (21 tests pass) but because **D1 inverts the
  direction the entire subsystem assumes.**
- **The run — `relay.py` entire, `routes/messages.py`'s send path, the `idempotency` table and every
  function over it.** D2. Measured: **~33 of `test_messages.py`'s 45 tests (73%) are run-lifecycle
  tests.** That fraction *is* D2's blast radius, quantified.
- **`spec/app_protocol`'s models** — the 9-kind envelope union, the ULID id namespaces, `fcm.py`,
  the interactions union, `ReadMark`. D4/D5/D7/D10/D12/D21.
- **`data/chat/`** — `MessagesApi`, `ChatEvent`, `SseParser`. D3: the send is no longer a stream.

**Revised effort per v2 phase.** This is the estimate the plan should be rewritten from.

| Phase | Salvage | Revised cost |
|---|---|---|
| **A1** | **Large.** Auth verbatim; `schema_guard`, `errors`, `cli`, `export_schemas` near-verbatim; `get_page` + the SQLite connect/transaction discipline transfer with mechanical edits | **~40% of fresh.** The "boring but easy to get subtly wrong" 60% of the phase is already written. The *models* save nothing — build them fresh. `app.py` and `routes/health.py` are cheaper to rewrite than to edit down |
| **A2** | **None.** No long-poll, no `offset`, no `bot_updates` anywhere in v1 | **100% of fresh**, plus net-new work the plan hasn't costed: `AGENT_TOKEN` generation (32 random bytes, never logged) is a **new CLI subcommand** — v1's `shared_secret` was operator-typed into a YAML file. `fake_agent.py` inherits **no code** from `stub_agent/`, only three design ideas (chief: the `STUB_THINK_DELAY` knob, which is already `IMPL A2`'s required slow-turn mode) |
| **A3** | **Values only** — the 50 MB cap and the mime allowlist are settled numbers (D14) | ~90% of fresh. See §4.9-E7: the *total-request* cap is missing from v2 entirely |
| **A4** | **None** (D21 — nothing in v1 sends a push) | 100% of fresh |
| **A5** | **None** — but §3.4's prior art is real (see §4.9-E8) | 100% of fresh |
| **A6** | **None** (`spec/data_apis/` is empty by design) | 100% of fresh |
| **A-deploy** | **Near-total.** Unit, Funnel flow, and the three measurements | **~20% of fresh** — re-verify, re-point at a split topology (D22), delete the co-tenant stub-agent unit |
| **M0** | Real work, but bounded | **~1 day.** `AppContainer.kt` is deleted wholesale; only **5 of ~40 UI files** need logic surgery (`ChatViewModel`, `Destinations`, `JarvisNavHost`, `ConnectViewModel`, `ConnectVerifyScreen`) |
| **M1** | **Close to free** — the biggest Android win | **~25% of fresh.** `SecureTokenStore` is correct and untouched by any delta; the whole onboarding flow (welcome → URL → confirm → verify → sign-in) is TAKE or field-strip-only; `SessionRepository`'s write-new-before-revoke-old ordering arrives with a 5-case test suite |
| **M2** | **The costliest phase.** D2/D3/D7/D8/D9/D18 all land on `data/chat/` and `data/cache/` at once | **~85% of fresh.** Nothing in `data/chat/` survives as code. Paging 3 and the WorkManager outbox are both net-new dependencies. What survives is *design certainty*: `MessageCache.adoptLocked` is ARCH §5's *Send-reconciliation* paragraph, already built and tested against adversarial non-sorting ids |
| **M2.5** | **Design, not code** | **~60% of fresh.** `MessageDirection.kt` is free and hard to rewrite. `RichText.kt`'s **body** is a DROP (it is a bare `Text()`); its **role** — one component every block's prose routes through — is M2.5's architecture, already wired at every call site |
| **M3** | **Less than the plan assumes** | **~90% of fresh.** ⚠️ **v1 has no unread UI at all** — no divider, no jump-FAB, no `last_read_id`. ARCH §6c is a **new build**, not a salvage. Day pills and `ThreadRows` are TAKE |
| **M4 / M5 / M6 / M-push** | **None** (D21) | 100% of fresh |
| **M9** | **Dark palette is a swap, not a refactor** | Confirmed by audit: **0 hardcoded-colour violations** across the whole UI tree |

**Quality-bar audit** (`IMPL`'s standing bars, which M0 is asked to enforce):

- **Hardcoded colour: 0 violations.** Every screen goes through `MaterialTheme.colorScheme` or
  `LocalJarvisColors`. **The bar is fully held**, which is what keeps M9 a swap.
- **Hardcoded `fontSize`: 42 violations across 17 files.** All are correctly in `sp`, so the
  accessibility failure the bar exists to prevent *does not currently occur* — but the literals sit
  in composables instead of `Typography`. The bar is not held on its letter.
- **Touch targets: 3 violations** — `ChatInputBar`'s send button (38 dp), `ChatComponents`'
  hamburger (42 dp), `MenuPanelScreen`'s back button (44 dp). All mechanical fixes.
- **StrictMode: absent.** A clean gap for M0 to fill.
- **Landscape: already handled deliberately**, not merely "doesn't crash".

### §4.1 — backend/ auth *(43 tests green)*

| File | Verdict | Justification | Feeds |
|---|---|---|---|
| `auth/passwords.py` | **TAKE** | §2.1. RFC 9106 profile-2 params pinned; `verify_dummy()` closes the username-oracle timing gap (~0 ms vs ~75 ms) | A1 |
| `auth/tokens.py` | **TAKE** | §2.1. 256-bit `secrets.token_bytes`, BLAKE2b at rest, `compare_digest` | A1 |
| `auth/throttle.py` | **TAKE** | §2.1. `IMPL A1`'s "small semaphore" almost word-for-word, incl. the identical 40-thread × 64 MiB → 2.5 GB arithmetic | A1 |
| `auth/ratelimit.py` | **TAKE** | §2.1. The limiter is IP-agnostic; only its *caller* changes (D22). Its docstring records why a global ceiling was tried and was wrong — one attacker could lock out every real user | A1 |
| `auth/dependencies.py` | **TAKE** (`require_device`, `AuthContext`, `auth_conn`) / **DROP** (`optional_device`) | §2.1 covers the bearer check. But `optional_device` exists *only* to serve v1's auth-optional health endpoint — **D16 deletes its only caller.** §2.1 blanket-TAKEs this file; that is slightly too generous | A1 |
| `auth/__init__.py` | **TAKE** | Trivial re-export | A1 |
| `auth/db.py` | **ADAPT** | **D17:** `fcm_token` is a *column on `devices`*; it becomes its own `push_registrations` table with `ON DELETE CASCADE`. **D7 (import breakage):** mints `device_id` via the dropped `jarvis_app_protocol.ids` — but see §4.9-E1, D7's veto does **not** actually reach device ids. Also §4.9-E5 | A1, A4 |
| `routes/auth.py` | **ADAPT** | Logic is §2.1's no-delta core, unchanged. **D17:** `signin`→`login`, `signout`→`logout`; `fcm_token` leaves the request body. **D11:** delete `agent_id`/`agent_name` from `SignInResponse`. **D22:** the client-IP derivation's stated premise ("acceptable only because nothing untrusted is co-tenant here") **dies with the split container** — trust XFF only when `tailscale-funnel-request: ?1` is present, else peer address. *Do not "fix"* `def signin` being sync — that is deliberate (§2.1 caveat 2) | A1 |
| `tests/test_auth.py` | **ADAPT** | Assertions transfer; endpoint paths, the agent fields, and the XFF fixture change | A1 |
| `tests/test_passwords.py` | **TAKE** | No delta touches `passwords.py` | A1 |

### §4.2 — backend/ messages + db + relay + read *(78 tests green; ~73% are run-lifecycle)*

| File | Verdict | Justification | Feeds |
|---|---|---|---|
| `messages/db.py:1-24` | **READ** | **The `seq`-not-`message_id` ordering rule**, with the measured number: 49.7% inversions on same-millisecond ULID pairs. D7 makes this structural; the docstring explains why it must stay that way | A1 |
| `db.py:53-140` (schema) | **DROP** | Every column vetoed: `idempotency` (D2), `kind`/`payload_json`/`schema_version` (D4/D6), `agent_id`/`thread_id` (D11), ULID `message_id` (D7), `read_marks` (D10) | — |
| `db.py:82-98` | **READ + ADAPT** | §2.6. Records *why* idempotency uniqueness must be a **database constraint**, not a convention: v1 shipped it as a convention, and a TTL purge let a next-day retry persist the user's words twice under one key | A1 |
| `db.py:151-170` `connect()` | **TAKE** | §2.3. `busy_timeout=5000` **before** `journal_mode=WAL` — the order is load-bearing and was learned from a real racing-boot failure | A1 |
| `db.py:173-190` `transaction()` | **TAKE** | §2.3. `BEGIN IMMEDIATE` — the loser of a write race waits instead of dying mid-transaction | A1 |
| `db.py:193-209` `init_db()` | **TAKE** | schema_guard integration pattern | A1 |
| `db.py:274-291` `find_message_by_client_request` | **ADAPT — promoted, not renamed** | In v1 this is the *fallback* once the 24 h idempotency row is purged. **D2 deletes everything stacked above it, so this becomes v2's entire idempotency mechanism** — ARCH §5's "idempotent replay returns the existing row" *is* this function, called directly. Not obvious as salvage until you see what D2 removes | A1 |
| `db.py:330-387` `get_page` | **ADAPT — best-preserved logic in the backend** | D7 strips the ULID-resolution step (cursors are already ints); D11 strips `agent_id` scoping. Everything else transfers: the `limit+1` probe for `has_more`, since/before mutual exclusion, and the non-obvious rule that **`has_more` means different things for `since` vs `before`** | A1 |
| `db.py:427-583` (idempotency fns) | **DROP** | D2 verbatim: `run_id`, run status, retryability, staleness | — |
| `db.py:491-557` `is_retryable` docstring | **READ** | The second half of the double-execution-hazard lesson: *why you must check `live` before consulting any clock* — "a run may legitimately still be thinking at minute six with nobody watching it" | informs ARCH §7 |
| `db.py:586-647` (`read_marks`) | **DROP** | D10 | — |
| `db.py:600-618` `set_read_mark` docstring | **READ** | The monotonicity rule, stated at the storage layer. v2 restates it in ARCH §6c for Room. The invariant moved location; it did not change | M3 |
| `db.py` — `insert_message`, `get_message_row`, `count_run_replies`, `UnknownCursorError`, `last_message_id`, `messages_for_run` | **DROP** | D2/D4/D6/D7/D11/D16 | — |
| `messages/relay.py` (377 lines, whole file) | **DROP** | D2 + D3 veto everything: `start_run`, `_run_and_persist`, `stream_queue`, `replay_run` | — |
| `relay.py:1-63` (module docstring) | **READ** | "The run is not the response" — cancelling the generator when the phone drops used to tear down the agent connection **mid-tool-call**. This is the argument for D1+D3 combined | informs ARCH §7 |
| `relay.py:199-234, 254-288` | **READ** | **`abandoned` vs `failed` vs `done`, ordered by "is it safe to run this command again?"** The best account in either repo of the double-execution hazard. ARCH §7 accepts a *different* trade — read this before anyone "improves" §7 | informs ARCH §7 |
| `routes/messages.py:35-40` | **TAKE** | Connection-per-request generator, schema-independent | A1 |
| `routes/messages.py:43-244` (send path) | **DROP** | D1, D2 (the four-branch replay/retry/orphan/fresh dispatch exists *only* to make runs idempotent), D3 (`StreamingResponse`), D4, D7, D11, D14 | — |
| `routes/messages.py:70-73` | **READ (concept)** | Direct ancestor of ARCH §5's "at least one of text/attachments/blocks must be present" | A1 |
| `routes/messages.py:247-295` `get_messages` | **ADAPT** | D7 (cursors are ints), D11 (no `agent_id` scoping). Handler shape maps directly onto `GET /v1/messages?since_id\|before_id&limit` | A1 |
| `routes/read.py` (71 lines) | **DROP** | D10 | — |
| `routes/read.py:42-49` | **READ** | "The marker never moves backwards… a device that lost the race learns where the marker really is" — ARCH §6c's `max(last_read_id, id)`, pre-argued | M3 |
| `tests/test_messages.py` (1357 lines) | **DROP** | ~33/45 tests are run-lifecycle. No target survives D2/D3 | — |
| `test_messages.py::test_history_order_survives_same_millisecond_ulids` | **READ** | The receipt for the ULID-inversion bug. Moot as a test (D7), load-bearing as evidence | A1 |
| `tests/test_history.py` (373 lines) | **ADAPT — best-preserved test file** | Cursor-pagination semantics are a direct template for A1's tests. 3 tests DROP (D16's lost `last_message_id` anchor) | A1 |
| `tests/test_read.py` | **DROP** (file), **READ** (3 tests) | The monotonicity invariant as executable examples — a good template for the Room DAO tests | M3 |

### §4.3 — the agent boundary *(21 tests green; 14 files, 14 DROPs)*

Every file is DROP under **D1**. Recorded individually so no one goes looking: `agent_client.py` ·
`stub_agent/jarvis_stub_agent/{agent,__init__}.py` · `stub_agent/pyproject.toml` ·
`spec/agent_protocol/jarvis_agent_protocol/{__init__,confirmations,events,info,proactive,run}.py` ·
its `schemas/*.json` (8) and `examples/*.json` (5) · `spec/agent_protocol/pyproject.toml` ·
`spec/tests/test_agent_protocol.py` · `backend/tests/test_agent_client.py`.

Stacked vetoes worth noting: `events.py` also dies to D3 (wrong event names), D5 (9 message
variants) and D6 (`schema_version`); `run.py` also to D2 (`run_id`), D12 (`RunInteraction`) and D14
(`Attachment.url`); `info.py` also to D6 (`supported_kinds`).

**Never wired up — confirmed by reading `app.py` (mounts only health/auth/messages/read) and
grepping `backend/`:** `proactive.py` (specifies `/internal/agent/v1/proactive` — **zero route**),
`confirmations.py` (backend side **never implemented**), and the interactions route
(**never mounted**). A spec'd-but-unbuilt module is a DROP, not a starting point.

**`GET /v1/events` has no v1 counterpart — confirmed.** v1's only SSE is the *response body* of
`POST /v1/messages` (D3). There is no persistent, agent-independent stream anywhere in v1.
Collapsing v1's two chained SSE hops into v2's long-poll + independent stream **is not a refactor of
v1's code; it is a different graph.** Nobody should go looking for a starting point here.

**READ — the four lessons (the only value this subsystem carries):**

1. **`stub_agent`'s `STUB_THINK_DELAY` knob is already `IMPL A2`'s required slow-turn mode.** A2
   names the exact failure it solves ("an echo bot answers instantly, so ✓✓ and the reply arrive
   together *whether or not the code is correct*"). Copy the shape.
2. **The keyword-triggered demo-content pattern** (`agent.py:82-102`) — one small fixture exercising
   three code paths without branching sprawl. `fake_agent.py` needs exactly this bundle.
3. **`confirmations.py` holds v1's considered answer to the §3.4 hole** — see §4.9-E8.
4. **`events.py`'s "producer sends the minimum, receiver enriches"** independently validates v2's
   Bot API split (agent posts `{text, blocks?, …}`; hub stamps `id`/`created_at`/`delivered_at`).

**`fake_agent.py` inherits no code from `stub_agent/`** — transport, auth direction and framing are
all inverted (server → long-poll client). It inherits three design decisions and nothing else.

### §4.4 — backend/ infrastructure *(59 tests green)*

| File | Verdict | Justification | Feeds |
|---|---|---|---|
| `schema_guard.py` | **TAKE**, minus one trim | §2.2. Verified: `test_concurrent_processes_can_init_the_same_fresh_database` spawns 8 real processes over 6 rounds and pins that create-and-stamp must be **one `BEGIN IMMEDIATE` transaction** — because two workers booting together once made the guard refuse a *brand-new* database. Best-earned lesson in the subsystem. Trim: §4.9-E4 | A1 |
| `cli.py` (246 lines) | **TAKE**, one ADAPT | §2.5. Passwords prompted, never in `argv` ("a password on the command line lands in shell history and, while the process runs, in `ps` output"). ADAPT: `info qr` drops `agent_id`/`agent_name` and the `--agent` flag (D11). **Net-new, not a port:** `IMPL A2`'s `AGENT_TOKEN` generation | A1, A2 |
| `errors.py` | **ADAPT** | D15: TAKE `install_error_handlers`/`ApiException`/`_error_response`; body nests under `"error"`; `_validation_handler` stops remapping 422→400; `retry_after_s` moves from a header into the body. **Verified, and must not regress:** `_SAFE_ERROR_KEYS` strips Pydantic's `input` key — which echoes the *submitted value* back, and for a "missing field" error that is the entire request body, **password included.** v2's field-level 422s make this *more* exposed, not less | A1 |
| `config.py` | **ADAPT** | D1/D11: strip `AgentConfig` and the whole `agents` list. `MIN_CLIENT_VERSION` → §4.9-E6. Survives: the `extra="forbid"` discipline, the storage paths, a `public_base_url` for `print-qr` | A1 |
| `pairing.py` | **ADAPT** | D11 names this file: `pairing_url(base_url, agent_id, agent_name)` → `pairing_url(base_url)` | A1 |
| `app.py` | **DROP** | D1 (`agent_clients` dict), D2 (`active_runs` + the lifespan drain built around it), D11. What remains is boilerplate *shape*, not logic — cheaper to write fresh | A1 |
| `routes/health.py` | **DROP** | D16: `Depends(optional_device)`, a live agent call, and `agent_id`/`agent_name`/`supported_kinds`/`min_client_version`/`last_message_id` — every element individually vetoed. Endpoint name and role survive; no code does | A1 |
| `tests/conftest.py` | **DROP** | Every fixture that matters constructs an `AgentClient` / `AgentConfig(base_url, shared_secret)` — D1 verbatim. A new harness must be authored around v2's bot-API test double | A1 |
| `tests/test_health.py` | **DROP** | Asserts exactly the vetoed shape | — |
| `tests/test_cli.py` | **TAKE** | Doesn't touch `agents`/`AgentConfig` | A1 |
| `tests/test_schema_guard.py` | **TAKE**, minus 3 tests | The 3 dropped tests go with the `adopt_unstamped` trim (§4.9-E4) | A1 |
| `tests/test_errors.py` | **ADAPT** | Builds its own inline app; harness ports as-is. `test_validation_errors_never_echo_the_submitted_input` **must not lose fidelity** | A1 |
| `tests/{test_config,test_cli_info_qr,test_pairing}.py` | **ADAPT** | The agent-shaped half dies with `AgentConfig`; the rest ports | A1 |
| `backend/pyproject.toml` | **ADAPT** | Drop `jarvis-agent-protocol` (D1). Re-justify `httpx` as test-only — it was pulled in for `agent_client.py`'s outbound calls | A1 |
| `backend/config.{example,dev}.yaml` | **DROP** | 100% built around the `agents:` list (D1/D11) | A1 |
| `ruff.toml` | **TAKE** | Generic; only the isort first-party list changes | — |
| `.github/workflows/ci.yml` | **ADAPT** | §2.4 mechanism is TAKE (lint → schema-drift → pytest). The install step's `-e ./spec/agent_protocol -e ./stub_agent` lines go (D1) | A1 |
| `tools/make_pairing_qr.py` | **TAKE** | Verified: takes an **opaque URL string**, does *not* call `pairing.pairing_url()` — so D11 does not reach it | A1/M1 |
| `tools/{frame_stats,generate_icon_art,make_launcher_icon}.py` | **TAKE** | Orthogonal to every delta | — |
| `docs/DEPLOYMENT.md` — systemd unit + Funnel flow | **TAKE** | §2.8. Hardened unit (`NoNewPrivileges`, `PrivateTmp`, `ProtectSystem=strict`, `ProtectHome`), loopback bind, one worker | A-deploy |
| `docs/DEPLOYMENT.md` — the three measurements | **READ** | Funnel does not buffer SSE (~929 ms spacing, measured off-tailnet) · Funnel overwrites a forged XFF · one hostname resolves two ways with different headers per path. **The first is the single assumption v2's whole design collapses without.** D22: the co-tenant stub-agent unit disappears, and the runbook's prose explaining *why co-tenancy was safe* must be rewritten, not just its diagram | A-deploy |

### §4.5 — spec/ app_protocol + the export mechanism *(50 tests green; drift gate verified live)*

| File / model | Verdict | Justification | Feeds |
|---|---|---|---|
| `spec/export_schemas.py` | **TAKE** | §2.4. **Demonstrated, not asserted:** a tampered `widgets-text.schema.json` was caught by `--check` (exit 1); restored; clean (exit 0). Handles both drift *and* stale-schema detection. Zero contract-specific code | A1 |
| `messages.py:35` `Role = Literal["user","assistant"]` | **TAKE (value)** | §3.6 **resolved by deletion** — `system` is gone from v2, so v1's own two-value enum is now exactly right and needs no change at all | A1 |
| `endpoints.py:19-35` (caps + mime allowlist) | **TAKE (values)** | D14: "settled numbers, not open questions." But see §4.9-E7 | A3 |
| `endpoints.py` `UserInfo` | **TAKE** | No delta touches it | A1 |
| `ids.py` `DeviceId` + `new_ulid()` | **TAKE (pattern)** | **D7's veto does not reach device ids** — see §4.9-E1 | A1 |
| `messages.py` — the 9-way union, `SCHEMA_VERSION`, `thread_id`/`agent_id` | **DROP** | D4 (one widget per message), §7c (versioning), D11 | A1 |
| `messages.py` `LenientMessageAdapter` / `UnknownMessage` | **ADAPT (pattern, re-aimed)** | D6's explicit exception: a callable `Discriminator` routing an unrecognised tag to a `Tag`-annotated catch-all. v2 needs exactly this **at block level** for the unknown-kind chip. Tested and working (`test_one_unknown_kind_does_not_sink_a_history_page`) | A1, M5 |
| `widgets.py` `CardPayload` | **ADAPT** | D5: card keeps its prose (ARCH §5 matches v1's shape 1:1). `image_url` → an attachment id (D14). **It gains no `v`** — the SALVAGE text promising one is stale | M5 |
| `widgets.py` `FormFieldType`/`FormField`/`FormPayload` | **ADAPT — pending a human decision** | v1's full answer to the §3.3 hole — see §4.9-E9 | M5 |
| `widgets.py` `ConfirmationPayload` | **ADAPT** | `callback_id` survives verbatim. `description` and `destructive` are vetoed **by name** (D5). Gains `state: null\|confirmed\|cancelled\|expired`, which has no v1 model to adapt from (D13) | A1, M5 |
| `widgets.py` `ChoiceOption` | **ADAPT (absorbed)** | Becomes the element shape of `buttons.options`; `id` → `action_id` | M5 |
| `widgets.py` `Action` | **ADAPT** | `link` vetoed by name (D5, deep links deferred). `id` → `action_id`. **`destructive` is *not* vetoed on a card** — see §4.9-E3 | M5 |
| `widgets.py` — `WidgetPayload.sensitive`, `TextPayload`, `Image/Audio/File`, `ListPayload`, `ChoicePayload`, the 9-kind taxonomy | **DROP** | D5 (`sensitive`, `waveform`, `transcript` all named); D4/D19 (`format` discriminator gone); D14 (media is attachments); `list` has no counterpart; `choice`'s `question` is the prose v2 forbids | A1 |
| `interactions.py` (the union) | **DROP** | D12: three typed endpoints → one flat `/v1/actions` | A5 |
| `interactions.py:7-9` | **READ** | **Strict inbound, lenient outbound** — "server is strict here; leniency is only for server→client traffic." The same asymmetry ARCH §5 states independently | A1, A5 |
| `endpoints.py` `SignInRequest`/`SignInResponse` | **ADAPT** | D17 (rename, drop `fcm_token`), D11 (drop agent fields) | A1 |
| `endpoints.py` `SendMessageForm` | **ADAPT — bigger than a rename** | D4 (`client_request_id`→`client_msg_id`, add `client_ts`, `attachment_ids?`) **and D14 — the transport itself changes**, from a multipart form with inline attachment parts to a plain JSON POST referencing pre-uploaded ids | A1 |
| `endpoints.py` `MessagesPage` | **ADAPT** | `has_more` survives; cursors become ints (D7). The **lenient-page-parse principle** (one bad row must not sink 49 others) is worth restating for the new reader | A1 |
| `endpoints.py` `HealthResponse` | **ADAPT** | D16: drop five fields; `protocol_version` → `contract_version` (a tripwire, not a negotiation). `server_time` is **unmentioned either way in ARCH §5** — a small open call | A1 |
| `endpoints.py` `ApiError` | **ADAPT** | D15: flat → nested under `"error"`; `retry_after_s` moves header → body | A1 |
| `endpoints.py` `ReadMarkRequest`/`ReadMark`, `ConfirmationDecision`, `FcmTokenUpdateRequest` | **DROP** | D10, D13, D17 | — |
| `fcm.py` (whole file) | **DROP** | D21, explicitly *even as unbuilt spec*: v1's `FcmData` carries `agent_id`/`thread_id`/`kind`/`preview`/`deep_link` and a content-bearing `FcmNotification`. v2's push is a content-free `{"type":"sync"}` tickle | — |
| `ids.py` `MessageId`/`RunId`/`ConfirmationId`/`MediaId`, `ThreadId` | **DROP** | D7 (these become integers), D11 | A1 |
| `ids.py` `ClientRequestId` | **ADAPT (rename)** | §2.6 → `ClientMsgId`, same UUIDv4 pattern | A1 |
| `test_app_protocol.py:121-156` (the ULID sort tests) | **READ — highest-value item in this subsystem** | Pins, with a measured number and a *"do NOT fix this by adding a sleep"* comment on the negative assertion, the exact bug D7 retires. **Read before anyone re-adds a client-visible sortable string id anywhere in v2** | A1 |
| `spec/tests/test_examples.py` | **DROP** (tests) / **READ** (docstring) | Why `text_user.json` exists: **a user message is the only kind carrying a non-null `client_request_id`**, and the client's whole reconciliation rule turns on telling that apart from an assistant's explicit `null`. Load-bearing for M2 | M2 |
| `test_app_protocol.py` (union/kind tests), `examples/**`, `spec/app_protocol/__init__.py` | **DROP** | Fixtures and tests for dead shapes (D4/D5/D12/D21) | — |
| `spec/README.md` | **DROP** / **READ** (packaging sections) | The versioning prose is stale (§7c), but the packaging discipline — JSON Schema as the portable non-Python artifact — is worth restating | A1 |
| `spec/data_apis/README.md` | **READ** | Out of scope until A6/M8; ARCH §9 already says the sub-apps design is "worth reading rather than reinventing" when that stage arrives | A6/M8 |

### §4.6 — android/ data + network *(covered by the 131-test Android run)*

| File | Verdict | Justification | Feeds |
|---|---|---|---|
| `data/session/SecureTokenStore.kt` | **TAKE** | §2.10. Keystore AES-GCM key wraps the token; ciphertext + IV in DataStore; decrypt failure → `null`, never a crash. **`IMPL M1` specifies this as if from scratch — it is already built.** Note: no unit test exists (Keystore resists unit-testing), so this TAKE rests on §2.10 and code quality, not on test evidence | M1 |
| `domain/RetryCountdown.kt` | **TAKE** | No delta; v2 still wants the 429 countdown (ARCH §5) | M1 |
| `domain/UrlValidator.kt` | **TAKE** | No delta; manual URL entry remains the pairing fallback | M1 |
| `data/network/Connectivity.kt` | **TAKE** | Generic. Needed for the *kept* action-path preflight (D9's other half) | M1, M2 |
| `data/session/SessionRepository.kt` | **ADAPT** | D11 strips the agent fields. **The ordering logic is untouched and is the salvage**: write-new-before-revoke-old; only clear the cache on a genuine *identity* change, not on every re-auth; capture-previous-before-overwrite so a crash mid-swap cannot strand a half-state. Arrives with a 5-case suite incl. hostile-pairing-link protection | M1 |
| `data/session/ConnectionStore.kt` | **ADAPT** | D11: drop `agentId`/`agentName`; keep `baseUrl`/`userId`/`displayName`/`deviceId` | M1 |
| `data/connect/ConnectPayload.kt` | **ADAPT** | §2.10 / D11: strip the agent params from the deep link, keep `base_url` | M1 |
| `data/connect/ConnectResult.kt` | **ADAPT** | The `Ok`/`NotJarvis`/`Unreachable`/`Timeout`/`Offline` taxonomy survives. **`AgentDown` has no v2 counterpart** — D1 kills the hub→agent health call that produced it, and liveness detection is deferred (ARCH §10) | M1 |
| `data/connect/HealthApi.kt` | **ADAPT** | D16: the call shape survives; the type it decodes does not | M1 |
| `data/connect/HealthModels.kt` | **DROP** | D16: six of eight fields are vetoed by name | M1 |
| `data/auth/AuthApi.kt` | **ADAPT** | D17: route renames | M1 |
| `data/auth/AuthModels.kt` | **ADAPT** | D17 (`fcmToken` leaves `SignInRequest`), D11 (agent fields leave `SignInResponse`) | M1 |
| `data/auth/SignInResult.kt` | **ADAPT** | The mapping rules (generic 401, `account_disabled`, 429→countdown, 503→busy) match ARCH §5 closely and port near-verbatim — but **D15 moves `retry_after_s` from an HTTP header into the nested error body**, so the plumbing feeding it changes even though its own logic does not | M1 |
| `data/network/NetworkOutcome.kt` | **ADAPT** | The sealed hierarchy is untouched; `ApiError` nesting changes (D15) | M1, M2 |
| `data/network/JsonHttp.kt` | **ADAPT** (`JsonHttp`) / **TAKE** (`HttpClientFactory.create`) / **DROP** (`HttpClientFactory.streaming`) | The streaming variant exists solely to retime the client for a per-send SSE response (`callTimeout(0)`, 5-min read timeout sized to the old agent-turn timeout). **D3 kills it**, and `IMPL M2` uses `okhttp-eventsource` for the standing stream | M1, M2 |
| `data/model/Message.kt` | **ADAPT** | **`Role` (USER/ASSISTANT) is a TAKE-in-place** — with `system` gone from v2, v1's enum needs no change. Everything else changes: `id: String`→Int (D7), agent/thread stripped (D11), `schemaVersion` gone (D6), `kind`+`payload` → `text`+`blocks[]`+`attachments[]` (D4/D5) | M2 |
| `data/model/MessageCodec.kt` | **ADAPT** | D6 names its unknown-kind fallback as v2's wanted mechanism, **re-aimed from message to block level**. **READ the `strOrNull` docstring:** `JsonNull.content` is the 4-character *string* `"null"`, not Kotlin `null` — so every assistant reply once shared one `client_request_id` and silently merged into a single cache row. `MessageCodecContractTest` decodes the *spec's own* canonical examples, which is what caught it. **This bug class recurs the moment a block-level decoder is hand-written the same way** | M2, A1 |
| `data/cache/MessageCache.kt` | **ADAPT — the strongest single piece of client salvage** | §2.6 / D18 name `adoptLocked` by name. Its rule — *same client-minted id ⇒ same message; adopt the canonical id; never insert a duplicate* — **is ARCH §5's *Send-reconciliation* paragraph, already built and already tested against adversarial non-sorting ids** (13 cases). The one-Mutex-serializes-every-writer discipline and the FAILED-survives-every-wipe invariant carry forward. What changes: the rename, and **D7 retires the entire reason the `position`/arrival-order counter exists** — a genuine simplification, not just an edit. Paging 3 wants a `PagingSource`, not a hand-rolled window | M2 |
| `data/cache/MessageDao.kt` | **ADAPT** | Same fate: the discipline in its comments is right ("nothing here orders by serverId"), but it needs int ids, a now-valid `ORDER BY id` (D7), and a `PagingSource`-shaped query set | M2 |
| `data/cache/CachedMessage.kt` | **ADAPT** | D7 (`serverId` → Int), D4 (`payloadJson` → text/blocks/attachments), **D8 — and this is a meaning change, not a rename**: v1's third state is *failure*; v2's is *delivery*. `FAILED` survives only for hub **rejections**, not for offline (D9 now queues) | M2 |
| `data/cache/ChatDatabase.kt` | **ADAPT** | D18: `fallbackToDestructiveMigration(dropAllTables = true)` must go — Room is now the source of truth. **This runs straight into the §3.1 hole (§4.9-E10).** READ regardless: the `PRAGMA incremental_vacuum` bug (`execSQL` throws on any statement returning rows) bricked the app silently until the first bulk delete, then permanently on every cold start | M2, §3.1 |
| `data/chat/ChatRepository.kt` | **READ** (+ two DROP carve-outs) | **The highest-value READ on the client, and easy to skip because the file looks like an obvious rewrite target.** `sync()`/`catchUp()`/`loadOlder()`/`recoverFromLostAnchor()` are a fully-worked, 18-test answer to a problem **v2 still has**: telling "nothing happened since last look" apart from "the server's history was rebuilt out from under us" — which both read as a null anchor and *were once conflated*. **Read before designing M2's Paging-3 `RemoteMediator`.** DROP: `send()` (D3) and `markRead()` (D10) | M2 |
| `data/chat/HistoryApi.kt` | **ADAPT** | `page()` survives with int cursors (D7). **`anchor()` is DROP** — D16 removes the `last_message_id` field it reads. Worth knowing: this made the common sync case cost **zero rows**, and v2 has no field for it (D16 flags this as an accepted regression, not a bug) | M2 |
| `data/chat/MessagesApi.kt` | **DROP** | D3: its entire job is reading SSE frames off the send response. **But its offline preflight is D9's TAKE-as-pattern half** — point whoever builds M5's `POST /v1/actions` client at this file | M2 (DROP); pattern → M5 |
| `data/chat/ChatEvent.kt` | **DROP** | D3 (v1's six event names exist nowhere in v2's catalog) + D20 (`RunStarted(runId)` is parsed and **never consumed** — the handle for a resume endpoint that was never built and that v2 explicitly rejects) | M2 |
| `data/chat/SseParser.kt` | **DROP** | D3 — **and this contradicts SALVAGE's own text.** See §4.9-E2 | M2 |

### §4.7 — android/ UI + theme *(131 tests green across 19 suites)*

**TAKE (~30 files), no delta touches them.** `ui/components/*` (all 9) · `ui/menu/{AppsEmptyState,
MenuPanelScreen,MenuViewModel}.kt` · `ui/onboarding/connect/{ConnectConfirmScreen,
ConnectConfirmViewModel,ConnectUrlScreen}.kt` · `ui/onboarding/signin/{SignInScreen,SignInViewModel}.kt`
· `ui/onboarding/welcome/WelcomeScreen.kt` · `ui/chat/{MessageTime,ThreadRows}.kt` ·
`ui/richtext/MessageDirection.kt` · `ui/splash/MarkFlight.kt` · `ui/theme/{Color,Theme,Type}.kt` ·
both manifests + `network_security_config.xml` · `res/values/*` · the mipmaps · the root Gradle files.

**Two priors the audit overturned, both by reading the field lists rather than trusting the doc:**
`MenuViewModel` has **zero** agent-id knowledge (its `displayName` comes from the session), and
`StatusChip`/`ConnectConfirmScreen` are **already D11-clean**. §2.9 is confirmed, not merely assumed.

| File | Verdict | Justification | Feeds |
|---|---|---|---|
| `ui/chat/ChatViewModel.kt` | **ADAPT — heaviest file in the subsystem** | `dispatch()`/`Transient.reduce(ChatEvent)` drives a per-send SSE stream — **pure D2/D3, gone entirely.** `renderable()`'s `"[unsupported message: $kind]"` is **D5/D6's chip in embryo**: DROP as written (message-level `kind` is gone, D4), **READ as a pattern** — re-aim it to block level for M5. `onNewestSeen()`→`markRead()` is a server POST D10 kills. `retry()` reusing the client id is D9's *action*-path survivor, DROP on the message path (the outbox retries). `sendState` is D8 — **a different third state, not a rename** | M2, M5 |
| `ui/chat/ChatScreen.kt` | **ADAPT** | Reverse-layout / sticky-pill / landscape-keyboard logic is real engineering and is TAKE. But the hand-rolled scroll-threshold pagination is what Paging 3 replaces (D18), and `onNewestSeen()` posts to the endpoint D10 deletes. ⚠️ **v1 has no unread-divider UI at all** — ARCH §6c's pinned divider and jump-FAB are **new work** | M2, M3 |
| `ui/chat/ChatComponents.kt` | **ADAPT** | Top bar / MessageRow / DayDivider are §2.9 keeps. `SendFailedFooter`'s "no retry, ever" is D9's *message* side, which v2 reverses. `WorkingChip`'s **visual** is TAKE-the-shape for M7; its **plumbing** (a per-send stream) is DROP | M2, M7 |
| `ui/chat/ChatInputBar.kt` | **ADAPT** | §2.11's honest-UX exemplar (no `/` hint, no `+`/mic until they do something). No protocol coupling. Carries one quality-bar defect: a 38 dp send button | M2 |
| `ui/richtext/RichText.kt` | **DROP** (body) / **READ** (role) | D19: the body is a bare `Text()` and its KDoc references the dead `format` field. **Its role — one component, every block's prose routes through it, direction resolved before rendering — is precisely M2.5's architecture, and every call site already routes through it.** That is the salvage | M2.5 |
| `ui/navigation/{Destinations,JarvisNavHost}.kt` | **ADAPT** | D11: `agentId`/`agentName` are threaded through three `navigate()` calls and three destinations. The route *graph* is exactly `IMPL M1`'s flow — TAKE the shape | M1 |
| `ui/onboarding/connect/ConnectVerifyScreen.kt` | **ADAPT** | D16, as D16 itself rules ("survives in name and role… ADAPT, not DROP"). The 4-way error taxonomy + tailored copy is a strong TAKE-the-shape; the `AgentDown` branch is **DROP** (D1 — no "agent down but hub up" state can exist any more) | M1 |
| `ui/onboarding/connect/ConnectViewModel.kt` | **ADAPT** | D16+D11: the verify/retry/hold-across-rotation control flow is TAKE; `verified()`'s mapping off the agent fields is gutted. `Verified` shrinks to `{baseUrl}` (the app hardcodes "Jarvis") | M1 |
| `MainActivity.kt` | **ADAPT** | Splash-gating, singleTask pairing-link consumption, mark-flight orchestration — all TAKE, zero protocol coupling. ADAPT only for mechanical retyping against the rebuilt container | M0, M1 |
| `AppContainer.kt` | **DROP** (content) / **READ** (pattern) | **This is the file `IMPL M0`'s "delete networking + old backend bindings" targets.** Every type it wires is rebuilt by D1–D18; zero surviving lines. The `by lazy` DI-bag-over-Hilt idiom is worth keeping as an idiom | M0 |
| `app/build.gradle.kts`, `gradle/libs.versions.toml` | **ADAPT** | Existing wiring is TAKE. **Confirmed absent by grep and all net-new:** WorkManager (D9/D18), Paging 3 (D18), a markdown library (D19), Firebase (A4), Coil (M4), `okhttp-eventsource` (D3) | M2, M2.5, M4, M-push |
| `test/.../{StartDestinationTest,ConnectViewModelTest}.kt` | **ADAPT** | Assert the doomed agent fields (D11/D16); the fake-API-and-assert-transition pattern survives | M1 |
| `test/.../{MessageTimeTest,ThreadRowsTest,SignInViewModelTest,MessageDirectionTest}.kt` | **TAKE** | No assertion touches an agent field | M1, M2, M2.5, M3 |

### §4.8 — Cross-subsystem reconciliation

Two files were claimed by two subagents. Both resolved without conflict:

- **`.github/workflows/ci.yml`** — the spec pass called it TAKE (judging the schema-drift *step*, §2.4);
  the infra pass called it ADAPT (judging the *whole file*, which also installs
  `./spec/agent_protocol` and `./stub_agent`, two packages D1 deletes). **ADAPT is the correct
  granularity and subsumes the TAKE.**
- **`ConnectPayload.kt` / `ChatViewModel.kt`** — sit on the data/UI seam. Both passes agreed
  (ADAPT / ADAPT), for the same deltas (D11 / D2+D3+D5+D8+D10).

### §4.9 — Escalations: where the delta list may be wrong, and what it does not cover

**These are surfaced, not resolved.** The delta list may well have errors, and quietly working
around one is the worst outcome available. Each of these needs a human ruling.

**E1 — D7's veto does not reach `DeviceId`, and two subsystems hit this independently.**
D7's rule names *"a message / run / media / confirmation id"* — all four of which need sort or
cursor semantics. A **device id has neither**: it never orders, never paginates, never appears in a
cursor. Nothing in ARCH or IMPL says device ids become integers. But `auth/db.py` mints
`device_id = new_ulid("d_")` from the package D1 drops, so **"the ULID package is dropped" would
silently break `create_device`.** Both the auth and spec passes flagged this rather than dropping by
association. *Ruling needed: keep a prefixed-ULID device id (and give it a home), or make it an
integer too?*

**E2 — D3 says `SseParser.kt` "survives as a *shape*." It does not.**
`IMPL M2` names **`okhttp-eventsource`** as the SSE client for the standing `/v1/events` connection —
a maintained library, not a hand-rolled parser. So there is no v2 role for the parser to be adapted
*into*. Its generic SSE-grammar knowledge (blank-line dispatch, multi-line data joins, CRLF
stripping) is real and correct — and is exactly what the library exists to get right. **This is a
phantom-salvage claim: small, but the kind that has someone porting a file into a slot that does not
exist.** *Recommend: strike the "survives as a shape" note from D3's blast radius.*

**E3 — D5's veto does not reach `Action.destructive` on a `card`.**
D5 kills prose on `confirmation`/`buttons`, because prose there lets a question be asked twice. But
on a **card action**, `destructive` is a *styling* flag, not a place a question can live — and v2's
`card` spec does not forbid it. The veto, read literally, does not reach it. *Ruling needed.*

**E4 — a §7c violation the delta list does not cover: `schema_guard.py`'s `adopt_unstamped`.**
§2.2 blanket-TAKEs the file. But `adopt_unstamped` (plus 3 tests) exists **solely** to onboard a
*pre-guard* v1 database that predates the module. v2 ships the guard from A1 commit one, so no v2
database can ever be "tables present, version 0." **Carrying it forward is dead code on arrival —
exactly what §7c vetoes** ("no dead code preserving an option we no longer use"). *Recommend: trim it.*

**E5 — a second §7c candidate with no delta ID: `auth/db.py`'s `expires_at`.**
`expires_at TEXT, -- always NULL in v1; forward-compat for guest mode`. **No guest mode is planned
anywhere in v2.** By §7c's own standard — *"every field is one somebody currently reads"* — this is
on the wrong side of the line. But **no delta covers it**, and the auth pass declined to invent one.
*Ruling needed: drop the column?*

**E6 — `MIN_CLIENT_VERSION` was resolved as DROP, but §3.2 parks it as a human decision.**
The infra pass reasoned that §7c blesses *tripwires* (`contract_version`) but not *negotiation*, and
`MIN_CLIENT_VERSION` is negotiation — so, DROP. **That reasoning is sound**, and the pass flagged
that it was pre-making a call that §3.2 explicitly reserves for a human. The open question §3.2
raises stands: **there is currently no way for the hub to tell an old APK to stop.** The unknown-block
chip covers a *block*, not a breaking change to the envelope, the auth flow, or the cursor semantics.
*Ruling needed.*

**E7 — §3.5, sharpened: the missing cap is the one the single-worker hub most needs.**
v1 enforced four numbers. v2 carries two: the per-attachment **50 MB** cap and the mime allowlist
(ARCH §4, matching v1). `IMPL M4`'s "up to 10 attachments" is stated as a **client-side composer**
limit. So the **hub-side count cap** and — the important one — **`MAX_REQUEST_BYTES` (v1: 100 MB)**
are unstated. **Ten 50 MB attachments is a 500 MB request against a hub that runs one uvicorn
worker**, where ARCH §4 says the event loop *is* the server. *Decide the server-side bound.*

**E8 — §3.4 has real prior art, and it is in a file that is otherwise a DROP.**
`spec/agent_protocol/.../confirmations.py` holds v1's considered answers: **`expires_in_seconds: int
= 300`** (agent-set TTL, `gt=0`), **`outcome: Literal["confirmed","cancelled","expired"]`** (expiry
is a first-class outcome, not inferred), and — the other half — **`ConfirmationPayload.destructive:
bool = True`** (assume dangerous unless told otherwise) against `Action.destructive: bool = False`.
v2's `confirmation` block currently carries **neither a TTL nor a danger flag**, and ARCH §7 names
this exact surface as the phishing target (*"Post as Jarvis, `confirmation` blocks included"*).
*Losing the destructive-styling signal deserves to be a decision, not an omission.*

**E9 — §3.3: v1's `form` taxonomy is complete, tested, and sitting right there.**
`FormFieldType = Literal["text","number","select","toggle","date","time"]`; `FormField{id, label,
type, required, placeholder, options, default}`; `options` required for `select` and meaningless
otherwise; `default: Any` deliberately untyped, its runtime type following `type`, with renderers
coercing. Verified against a real example (a "log a workout set" form). **M5 cannot be built without
inventing this**, and adopting it is a *contract* decision, not a rendering detail.

**E10 — §3.1 is not a deferred hole any more; it blocks M2 and A1.**
v1's own graduation trigger — *"graduate to real ordered migrations the first time a database holds
something you would be upset to lose"* — **is met on day one of v2, on both sides at once.** The hub
is now the *sole* store of the transcript (ARCH §4: no Telegram mirroring, no backfill), and Room is
now the *source of truth* for read state and drafts (ARCH §6c) — so `fallbackToDestructiveMigration`
would silently discard the only copy of what you have read. **`ChatDatabase.kt` cannot be written at
M2 without this decision, and no v2 doc names a migration story.** ARCH §10 defers migrations with a
trigger; **the trigger has already fired.**

---

## Appendix — a note on v1's own diagnosis

`jarvis_app/docs/11-BACKEND-REDESIGN.md` ("the backend is a channel, not a runtime") independently
reaches a large part of v2's design: it proposes **demoting the run**, moving to **proactive-first
delivery**, and it specifies *"the send contract: three states, and the two ticks"* — D2, D3 and D8
of this list. It also records that **the nine widget kinds have no producer** and that **Jarvis does
not stream and never has** — which is why v1's client only ever implemented `text` (D5).

It is **an uncommitted file with no code behind it** (`git status` reports it staged-and-modified;
`git log -- docs/11-BACKEND-REDESIGN.md` is empty; every backend module still drives runs). It
establishes **no deltas** and is cited nowhere above as evidence. It is listed here for one reason:
**v2 is not a repudiation of v1 — it is the design v1 had already talked itself into, built on a
transport that makes it possible.** A classifier reading v1's code will meet a lot of very
carefully-reasoned run machinery, and should know that v1's own authors had already concluded it
was the wrong shape.
