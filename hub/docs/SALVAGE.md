# SALVAGE — the v1 delta list and the per-phase import sheet

**What this doc is:** the authoritative account of how the planned system (v2, this repo's four docs)
differs from the built one (v1, the `jarvis_app` repo, ~19k lines / 85 commits), and what each phase
of v2 therefore imports from it. §1–§3 are the **lens** — the deltas that make an import decision
objective. §4 is the **sheet** — what a phase actually takes, adapts, writes fresh, and reads first.

A missed delta means broken code gets salvaged; a phantom delta means good code gets needlessly
rewritten. Roughly a third of v1 survives: of ~170 classified units across ~150 files, ~36% TAKE,
~35% ADAPT, ~35% DROP, with ~22 READ-only lessons overlapping those (a DROP'd file can still be a
READ).

**Evidence standard.** Every claim cites v2 by doc+section and v1 by **file:line in code**. Where
v1's docs and v1's code disagree, **the code wins** — several v1 docs describe things that were
specified and never built, and one (`docs/11-BACKEND-REDESIGN.md`) is an uncommitted proposal that
anticipates much of v2 but has **no code behind it** (see the Appendix). Doc-only v1 material is
labelled as such and never used to establish a delta on its own.

The verdicts below rest on a classification pass that **ran v1's tests**, not on reading alone:
**backend 180 green** (auth 43 · messages/history/read 78 · infra 59 · agent-protocol/agent-client
21) and **Android 131 green across 19 suites**. v1 was not edited.

**Verdict meanings.** TAKE = comes across essentially as-is · ADAPT = survives, but a named delta
changes it · DROP = a delta vetoes it, or v2 has no place for it · READ = do not port, but read
before writing the replacement, because it encodes a lesson that cost someone real thought.

**Citations are repo-relative.** v1 paths are relative to the `jarvis_app` checkout, v2 paths to this
one.

**Every imported file is scrubbed of host identifiers on the way across** — hostnames, IPs, container
IDs, usernames. At least one v1 source comment names a container ID, and v1's `applicationId` embeds
a username (`com.‹username›.jarvis`). This is CLAUDE.md's standing rule; it is repeated here because
the import is exactly when it bites, and scrubbing afterwards is too late.

**This doc is scaffolding.** It lives until the last import lands (M5), then it is deleted — which is
why every phase in `JARVIS_APP_IMPL.md` carries the *substance* of its provenance rather than a
citation to this file. The old repo stays as an archive, so a *"read first"* pointer stays live.

---

## §1. Deltas

### D1 — The agent boundary is inverted: the hub is *polled*, and never dials out

**v2.** The agent connects **out** to the hub and long-polls it, Telegram-bot-style. The hub never
holds an agent address, never initiates a connection, and never knows an agent URL — `ARCH §2`
("jarvis-agent is the 'bot' that connects **out** to the hub via long-poll"), the Bot API in `ARCH §5`
(`GET /bot/v1/updates?offset=&timeout=25`, ack-by-offset), and `IMPL A2` (hanging `GET` on an
`asyncio.Condition`).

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
`confirmations.py`) · `config.py:25-31,51,86-91` · `app.py:28,51-52` · `relay.py` (whole module) ·
`backend/tests/test_agent_client.py` (135 lines).

**Veto rule.** *Any v1 code that constructs an outbound HTTP call to an agent, reads
`AgentConfig.base_url` or `AgentConfig.shared_secret`, serves or defines an `/agent/v1/*` or
`/internal/agent/v1/*` route, or imports `jarvis_agent_protocol` → **DROP**.* The direction of the
arrow is the test; nothing that assumes the hub can reach the agent survives.

---

### D2 — The "run" is deleted: no turn lifecycle, no idempotency ledger, no retry, no replay

This is the **largest blast radius in the codebase**.

**v2.** There is no run. A message from the phone becomes a row and a `bot_updates` entry; the agent's
next poll acks it by offset and the row is **deleted** (`ARCH §5` Bot API; `ARCH §4` contract hygiene:
"`bot_updates` rows deleted once acked by offset"). `IMPL A1`'s table list is `users, devices,
messages, messages_fts, bot_updates, attachments, push_registrations, apps` — **no runs table, no
idempotency table**. Idempotency is one column: `client_msg_id UNIQUE`, and "idempotent replay returns
the existing row" (`ARCH §5` Client API). Turn durability is pushed onto the agent and explicitly
accepted as lossy (`ARCH §7`).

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

**Blast radius.** `messages/relay.py` (377 lines, whole file) · `routes/messages.py:84-244` (the entire
send path) · `messages/db.py` — the `idempotency` table and every function over it (`find_idempotent`,
`record_idempotent`, `is_retryable`, `mark_retried`, `count_run_replies`, `purge_expired_idempotency`,
`messages_for_run`, `set_run_status`) · `app.py:32-49,81` · `backend/tests/test_messages.py` (1357
lines — the single largest test file in the repo, and **~33 of its 45 tests (73%) are run-lifecycle
tests**. That fraction *is* D2's blast radius, quantified).

**Veto rule.** *Any v1 code that references `run_id`, run status
(`in_flight`/`done`/`failed`/`abandoned`), the `idempotency` table, run retryability/staleness,
`active_runs`, or run replay → **DROP**.* v2 has no concept for any of it. **Exception — READ, do not
port:** `relay.py`'s module docstring (lines 1-63) and the abandoned-vs-failed reasoning (lines
199-234, 254-288), plus `db.py:491-557`'s `is_retryable` docstring (*why you must check `live` before
consulting any clock* — "a run may legitimately still be thinking at minute six with nobody watching
it"), are a hard-won analysis of *double-execution hazard when a turn is cut off mid-tool-call*. v2
accepts a **different** trade (`ARCH §7`: lose the message rather than replay it) and so needs none of
the machinery — but the analysis is the best account in either repo of why that trade is the one to
take, and it should be read before anyone "improves" `ARCH §7`.

---

### D3 — Send stops being a streaming RPC; a standing SSE stream appears

**v2.** `POST /v1/messages` returns the created row. A **separate, standing** `GET /v1/events` SSE
connection carries `message_created` / `message_updated` (persistent) and `tool_call_started` /
`tool_call_result` / `agent_stream_delta` / `agent_message_final` (ephemeral) — `ARCH §5` (Client API +
SSE event catalog); `IMPL A1` ("SSE hub: per-connection asyncio queues, 15 s keepalive").

**v1.** `POST /v1/messages` **is** the stream: it returns a `StreamingResponse` whose body is the
agent's SSE for that one run.

- `backend/jarvis_app_backend/routes/messages.py:43-51` — the handler's return type is `StreamingResponse`.
- `backend/jarvis_app_backend/routes/messages.py:240-244` — the response is `relay.stream_queue(queue)`.
- `backend/jarvis_app_backend/app.py:88-91` — the complete route table: health, auth, messages, read. **There is no `/v1/events` endpoint.**
- v1's SSE event names are `status | tool_call | tool_result | message | done | error` (`spec/agent_protocol/jarvis_agent_protocol/events.py:1-5,57-64`) — **none of v2's four persistent/ephemeral names exist**.
- Client side: `android/.../data/chat/MessagesApi.kt:76-113` opens the SSE by POSTing the message and reading the response body.

**The consequence is structural, not cosmetic:** v1 has **no server-push path at all**. Nothing the
agent produces outside a user-initiated run can reach the app. This is why v1's proactive support is
spec-only (`spec/agent_protocol/jarvis_agent_protocol/proactive.py:32`, a `/internal/agent/v1/proactive`
route that **the backend never implements**) — and it is exactly what v2's heartbeat/reminder fan-out
(`APP_CHANNEL_PLAN` B3) depends on.

**Blast radius.** `routes/messages.py:43-244` · `relay.py:101-107,335-347` (SSE framing +
`stream_queue`) · `android/.../data/chat/MessagesApi.kt` (148 lines) ·
`android/.../data/chat/ChatEvent.kt` · `android/.../data/chat/SseParser.kt` ·
`android/.../data/network/JsonHttp.kt`'s `HttpClientFactory.streaming` (it exists solely to retime the
client for a per-send SSE response: `callTimeout(0)`, a 5-min read timeout sized to the old agent-turn
timeout) · `backend/tests/test_messages.py` (SSE assertions throughout).

**`SseParser.kt` is a DROP, and it is worth saying why explicitly**, because it is the shape of
phantom salvage: `IMPL M2` builds the client stream on **`okhttp-eventsource`**, a maintained library.
We are not writing an SSE parser, so v1's will never be compiled and there is no v2 role to adapt it
*into*. Its generic SSE-grammar knowledge (blank-line dispatch, multi-line data joins, CRLF stripping)
is real, correct, and exactly what the library exists to get right. Keeping it would be retaining good
code because it exists.

**Veto rule.** *Any v1 code that treats the send response as an event stream, or that names the SSE
events `status`/`tool_call`/`tool_result`/`message`/`done`/`error`, or that carries a `run_id` SSE
comment line, or that hand-parses SSE frames → **DROP**.* The send is now a plain POST; the stream is
a separate, long-lived, agent-independent connection built on a library.

---

### D4 — Message shape: one typed widget → `text` + `attachments[]` + `blocks[]`

**v2.** A message carries three optional parts, **at least one of which must be present** — that is the
one composition rule the hub validates (`ARCH §5` *Composing a message*; `IMPL A1` *Contract note —
composition*). Shape: `{id, client_msg_id, role, text, blocks[], attachments[], meta, client_ts,
delivered_at, created_at, updated_at}` (`ARCH §5`).

**v1.** A message is **exactly one widget**, and says so:

- `spec/app_protocol/jarvis_app_protocol/widgets.py:3-4` — *"Each chat message is exactly one widget: no composition, no nesting. Longer replies are multiple messages grouped by run on the client."*
- `spec/app_protocol/jarvis_app_protocol/messages.py:43-48,67` — envelope is `{id, role, thread_id, agent_id, created_at, schema_version, client_request_id}` + `kind` + `payload` (single, not a list).
- `backend/jarvis_app_backend/messages/db.py:62-64` — the table stores `kind TEXT` + `payload_json TEXT`, one of each.

**Absent from v1 entirely:** no top-level `text`, no `blocks` list, no `attachments` field, no `meta`,
no `client_ts`, no `delivered_at`, no `updated_at`.

**Blast radius.** `spec/app_protocol/jarvis_app_protocol/messages.py` (171 lines) · `widgets.py` (181
lines) · `messages/db.py` schema + every read/write over `kind`/`payload_json` ·
`android/.../data/model/Message.kt` · `android/.../data/model/MessageCodec.kt` ·
`android/.../data/cache/CachedMessage.kt` · every `spec/app_protocol/examples/messages/*.json`.

**Veto rule.** *Any v1 code that assumes `message.kind` + `message.payload` (one widget per message),
or that persists/serialises a message as a `kind`+`payload_json` pair → **DROP or ADAPT**.* A message
is now a container of three optional parts, not a tagged union of one.

---

### D5 — Block taxonomy: 9 widget kinds → 4, and the affordance kinds lose their prose

**v2.** Exactly four block kinds — **`card` / `form` / `buttons` / `confirmation`** (`ARCH §5` *Blocks*;
`IMPL A1` *Contract note — the taxonomy*). Everything presentational is markdown in `text`; bytes are
attachments. And the load-bearing rule: **`buttons` and `confirmation` carry no prose fields at all** —
no `title`, no `prompt`, no `body`, no `description` — so a question has exactly one place to live and
cannot be asked twice (`ARCH §5`: *"The schema simply cannot express the bad state"*).

**v1.** Nine kinds, and the affordance kinds **do** carry prose:

- `spec/app_protocol/jarvis_app_protocol/widgets.py:17-27,29-39,171-181` — `text, image, audio, file, card, list, form, choice, confirmation`.
- `widgets.py:164-167` — `ConfirmationPayload{callback_id, description: str, destructive: bool = True}`. **`description` is required.** This is precisely the field v2 deletes.
- `widgets.py:158-161` — `ChoicePayload{question, options, multi_select}` — `question` is the prose v2 forbids on `buttons`.
- `widgets.py:113-115` — `ListPayload` (`list` has **no v2 counterpart at all**).
- `widgets.py:42-49` — every payload inherits `sensitive: bool = False` (dropped in v2 — `ARCH §10`).
- `widgets.py:82` — `AudioPayload.waveform` (dropped — `ARCH §10`, explicitly).
- `widgets.py:83` — `AudioPayload.transcript` (no v2 counterpart).
- `widgets.py:52-65` — `Action{id, label, destructive, link}` — the `link` deep-link field is deferred in v2 (`ARCH §10`).

**Mapping:** `text` → markdown in `text` · `image`/`audio`/`file` → `attachments[]` (D14) · `list`,
`table`, `code` → markdown · `choice` → absorbed by `buttons` (`ARCH §5`: *"`buttons` absorbs what a
separate `choice` kind would do"*) · `card`, `form` survive with their prose · `confirmation` survives
**stripped of `description`**.

**The `destructive` concept is not a delta — it is an absence, and it is READ.** v1 carries a
`destructive` flag on **both** a card's `Action` (`widgets.py:64`, default `False`) and on the
confirmation payload (`widgets.py:167`, default **`True`** — assume dangerous unless told otherwise).
v2 has no danger affordance anywhere, and that fell out of the taxonomy narrowing rather than being
decided. Note what the veto below does and does not reach: prose on a `confirmation` is banned because
prose is where a question can be asked twice — but `destructive` is a **styling** flag, not a place a
question can live, so the rule does not reach it on its own terms. The question *what fields does a
`confirmation` actually need* is deliberately **not answered here**. It is answered when that block is
designed, and `IMPL M5` owns it as an explicit open decision, with v1's default of `True` recorded
there as the prior art to start from rather than a blank page.

**Blast radius — much smaller on the client than it looks.** `widgets.py` (181 lines) ·
`spec/export_schemas.py:47-48` (the 9-kind export loop) · `spec/tests/test_examples.py:46-56` (asserts
every one of the 9 kinds has an example) · `backend/routes/health.py:50` (`MESSAGE_KINDS` as capability
advertisement). **On Android the cost is near zero**, because the client never implemented the other
eight: `android/.../data/model/MessageCodec.kt:21` — `private val knownKinds = setOf("text")`;
everything else decodes to `UnknownPayload` and renders as `"[unsupported message: $kind]"`
(`android/.../ui/chat/ChatViewModel.kt:216-221`).

**Veto rule.** *Any v1 code naming the kinds `image`, `audio`, `file`, `list`, `choice`, or reading
`ConfirmationPayload.description`, `WidgetPayload.sensitive`, `AudioPayload.waveform`,
`AudioPayload.transcript`, or `Action.link` → **DROP**.* Any v1 `card` / `form` payload model →
**ADAPT** (they keep their prose, and gain no version field — D6). Any v1 code that puts **prose** on a
`confirmation` or `choice` → **DROP**: that field does not exist in v2 and re-adding it reintroduces
the double-asked-question bug the schema is shaped to prevent. `destructive` is **not** vetoed — it is
READ, pending M5's decision.

---

### D6 — Versioning: message-level `schema_version` + capability negotiation → **no version field at all**, and degradation on an unknown `kind`

**v2.** There is **no `v`, on the block or the message** (`ARCH §5`: *"Versioning a block schema would
only pay off if we shipped two versions of it at once, and §7c says we never do — so a `v` would be a
field nothing reads"*; `IMPL A1`: *"No version field on either"*). The degradation path survives on a
narrower and more honest trigger: an **unknown block `kind`** degrades to a *"Update the app to see
this"* chip **alone**, and the rest of the message still renders. Strictness is **asymmetric**: the hub
rejects unknown kinds (422), the client degrades them (`ARCH §5` *Blocks*). There is **no capability
negotiation** — the hub never asks the agent what it supports. `contract_version` on `/v1/health` is a
**tripwire, not a negotiation** (`ARCH §7c`; `IMPL A1`): the agent compares at startup and logs, and
nothing branches on it.

**v1.** The opposite on both axes:

- `spec/app_protocol/jarvis_app_protocol/messages.py:37,48` — `SCHEMA_VERSION = "1.0"`, `schema_version: str` on the **envelope**. No per-payload version field exists anywhere in `widgets.py`.
- `backend/jarvis_app_backend/messages/db.py:66` — `schema_version TEXT NOT NULL` as a message column.
- `backend/jarvis_app_backend/routes/health.py:50-54` — the hub **calls the agent** for `supported_kinds` and reports them, *"so a client never renders a widget kind the agent will never send"*. Capability negotiation, and it depends on D1's inverted arrow.
- Forward-compat is `extra="ignore"` on payloads (`widgets.py:45`) plus a `LenientMessageAdapter` that maps an unknown `kind` to `UnknownMessage` so one bad row doesn't sink a history page (`spec/tests/test_app_protocol.py:45-51,61-72`).

**Blast radius.** `messages.py:37,48` · `messages/db.py:66` · `routes/health.py:50-54` ·
`spec/app_protocol/jarvis_app_protocol/__init__.py` (`SPEC_VERSION` export) · `config.py:22`
(`MIN_CLIENT_VERSION` — and see §3, which is what that field's absence leaves open).

**Veto rule.** *Any v1 code that reads or writes a message-level `schema_version`, or that fetches /
reports / branches on an agent's `supported_kinds` → **DROP**. Any v1 code that would add a `v` to a
block or a message → **do not write it**: v2 has no version field, and adding one is a field nothing
reads.* This is a decision, not an omission — and it stays cheap to revisit, because a version field
is purely **additive** on the day something actually reads one. The **lenient-decode pattern** is the
exception: unknown kind → a placeholder object that still
parses, so one unknown item cannot fail the whole page. v2 wants exactly this behaviour at *block*
granularity, so `LenientMessageAdapter` and `MessageCodec`'s unknown-kind fallback are **ADAPT**,
re-aimed from message level to block level.

---

### D7 — Message identity: prefixed ULID → server-monotonic integer

**v2.** *"server-monotonic message `id` as the sync cursor"* (`ARCH §3`), `messages(id AUTOINCREMENT …)`
(`IMPL A1`), SSE `id:` = message id (`ARCH §5`), and every cursor is `since_id` / `before_id`.

**v1.** The wire id is a **prefixed ULID string** — and v1 discovered the hard way that it does not
sort:

- `spec/app_protocol/jarvis_app_protocol/ids.py:23-27,41-56` — `msg_`/`run_`/`conf_`/`med_`/`d_` Crockford-base32 ULIDs, with an explicit warning that they are **not** chronologically sortable within a millisecond.
- `backend/jarvis_app_backend/messages/db.py:11-23` — *"Ordering is by `seq`, never by `message_id`… two ids sort by coin flip (measured: 49.7% inversions on same-millisecond pairs)"*.
- `backend/jarvis_app_backend/messages/db.py:57-59` — `seq INTEGER PRIMARY KEY AUTOINCREMENT` alongside `message_id TEXT NOT NULL UNIQUE`.

**Worth seeing clearly: v2's design *is* v1's fix, promoted.** v1 already keeps a monotonic integer
(`seq`) as the real ordering key and resolves client-supplied ULID anchors to it. v2 deletes the ULID
and puts `seq` on the wire. So this delta **retires a whole class of v1 bug**
(`spec/tests/test_app_protocol.py:109-156` exists solely to pin the non-sortability) rather than trading
it for a new one.

**The veto stops at message, run, media and confirmation ids. It does not reach the device id.** All
four of those need sort or cursor semantics; a **device id has none** — it never orders, never
paginates, never appears in a cursor, and nothing in `ARCH` or `IMPL` says device ids become integers.
But `auth/db.py` mints `device_id = new_ulid("d_")` from `ids.py`, so deleting that package wholesale
would silently break `create_device`. **Keep the generator; delete only the `msg_` path.** `ids.py` is
ADAPT, not DROP, and `d_` device ids stay prefixed ULIDs.

**Blast radius.** `spec/app_protocol/jarvis_app_protocol/ids.py` (the `msg_`/`run_`/`conf_`/`med_`
namespaces; **not** `d_`, **not** `new_ulid` itself) · `messages/db.py` (every cursor resolution:
`get_page`, `UnknownCursorError`, `last_message_id`, `set_read_mark`) · `routes/messages.py:247-295`
(`since=`/`before=` are ULID anchors) · `android/.../data/model/Message.kt:45` (`id: String`) ·
`android/.../data/cache/CachedMessage.kt` (`serverId: String`) · `android/.../data/chat/HistoryApi.kt:54-60`.

**Veto rule.** *Any v1 code that mints, parses, validates or persists a prefixed ULID as a **message /
run / media / confirmation** id, or that types a *message* id as `String` → **DROP or ADAPT**.* Message
ids are integers now. The **`seq`-not-`message_id` ordering discipline** (`db.py:11-23`) is **READ**: v2
makes it structural, and the docstring explains why it must stay that way.

---

### D8 — Delivery state: none → `client_ts` + `delivered_at` + a real third tick

**v2.** Three send states, WhatsApp-shaped: clock (queued on device, no server `id`) → ✓ (hub accepted:
`id`, no `delivered_at`) → ✓✓ (**the agent has it**: `delivered_at` set, arriving via `message_updated`)
— `ARCH §4` (*Offline sends*), `ARCH §5` (*Delivery state*), `IMPL M2`. The third tick is **real, not
inferred**: the bot API's `offset` ack is what stamps `delivered_at` (`IMPL A2`), and it means
*received*, not *processed*.

**v1.** Neither field exists on the wire or in the database:

- `spec/app_protocol/jarvis_app_protocol/messages.py:43-67` — no `client_ts`, no `delivered_at`.
- `backend/jarvis_app_backend/messages/db.py:54-77` — the `messages` table has neither column.
- The client *does* have three states — but they are **not v2's three**: `android/.../data/cache/CachedMessage.kt:67-91` — `enum class SendState { SENDING, SENT, FAILED }`. The third is *failure*, not *delivery*; there is no agent-received signal anywhere, because (D1) the hub never learns when the agent got anything.

**On `client_ts` specifically:** v1 deliberately refuses to let the phone's clock into the record —
`android/.../data/cache/MessageCache.kt:119-127`: the staged row's local `createdAt` is *"provisional
and overwritten… the phone's clock never becomes the record of when anything happened."* v2 keeps that
rule for `created_at` **and adds a second, explicitly agent-facing field** for the phone's clock (`ARCH
§5`: *"`client_ts` is agent-facing, not user-facing… It is a hint, not a fact"*). These are compatible,
but the v1 code as written has nowhere to put it.

**Blast radius.** `spec/.../messages.py` · `messages/db.py` schema ·
`android/.../data/cache/CachedMessage.kt:67-91` · `android/.../data/cache/MessageCache.kt` ·
`android/.../ui/chat/ChatComponents.kt:270-291` (the failure footer is the only send-state UI that
exists).

**Veto rule.** *Any v1 `SendState` enum, tick rendering, or send-state persistence → **ADAPT**, never
TAKE.* The state count coincides at three; the *meanings* do not. v1 has no concept answering "the agent
has your message", and any code that maps `SENT` → ✓✓ is wrong.

---

### D9 — Offline sends: **fail fast** → **durable queue** (and this reverses a v1 decision made deliberately)

This is the most consequential *reversal* in the list.

**v2.** *"Offline sends | **Queue, with three-state delivery.**"* (`ARCH §4`). The client stamps
`client_ts` at compose time, the hub passes it through, and **the agent decides what an old message
means** — *"No expiry, no dropped sends"* (`ARCH §4`, *Stale queued sends*). `IMPL M2` builds a
**WorkManager outbox**.

**v1.** The exact opposite, reached on purpose after reversing an earlier decision to queue:

- `docs/DECISIONS.md` Topic 9 (*doc*, but the code implements it): *"**Offline = the send fails, immediately and visibly** ('Not delivered · Tap to retry')"* · *"Retry is **user-initiated only** — no background retry, no backoff schedule"* · rationale: *"A message to an agent is a **command**, not a chat line… Send 'remind me to water the plants at 6' four hours late and the agent … **acted**, on your behalf, at a moment you did not choose."*
- The code, which is what settles it: `android/.../data/chat/MessagesApi.kt:54-61` — a pre-flight `if (!connectivity.isOnline())` that emits `TransportFailed(Offline)` and **never touches the network**.
- `android/.../data/chat/ChatRepository.kt:248` — `if (!reachedServer) cache.markFailed(requestId)`.
- `android/.../ui/chat/ChatComponents.kt:276-291` — *"There is **no automatic retry** behind this, deliberately… it waits for a tap."*
- No `androidx.work` dependency exists anywhere in the Android tree.

**How v2 answers v1's objection** — and a classifier should know this, because it is what makes the
reversal legitimate rather than an oversight: v2 does not claim a late command is harmless. It moves the
judgement to the agent by putting `client_ts` on the wire (`ARCH §4`). And it **keeps v1's fail-fast
rule for widget actions** — *"Offline widget actions | Fail fast + retry affordance (no action
outbox)"* — with the asymmetry spelled out (`ARCH §4`: a stale *action* is invalid; a stale *message* is
merely old).

**Blast radius.** `android/.../data/chat/MessagesApi.kt:48-114` ·
`android/.../data/chat/ChatRepository.kt:219-249` · `android/.../ui/chat/ChatComponents.kt:270-291` ·
`android/.../ui/chat/ChatViewModel.kt:130-134` · `android/.../data/cache/CachedMessage.kt:76-86` (FAILED
rows carved out of every wipe path).

**Veto rule.** *Any v1 code implementing an online pre-flight check that refuses to send, or a
`FAILED`-terminal send with no queue behind it → **DROP** for the message path.* But the same code shape
is **exactly right for the action path** (`ARCH §4`) — so classify per *surface*, not per file: v1's
fail-fast machinery is a DROP where it guards `POST /v1/messages` and a **TAKE (pattern)** where M5 needs
it for `POST /v1/actions`.

---

### D10 — Read state: server-side per-user cursor → client-local, and nothing on the wire

**v2.** *"Read/unread state | **Client-local (Room/DataStore)**; a per-device `last_read_id` endpoint is a
later additive option if a second device ever appears"* (`ARCH §4`). `ARCH §6c`: *"`last_read_id` in Room
is **the only source of truth**."* And `ARCH §10` explicitly **defers** the server-side cursor.

**v1.** A real, built, server-side read marker:

- `backend/jarvis_app_backend/routes/read.py:36-70` — `POST /v1/me/read` and `GET /v1/me/read`.
- `backend/jarvis_app_backend/messages/db.py:132-139` — the `read_marks` table, *"Per **user**, not per device… reading on the phone clears the badge on the tablet."*
- `backend/jarvis_app_backend/app.py:91` — the router is mounted.
- `android/.../data/chat/ChatRepository.kt:184-208` — `markRead()` POSTs to it.
- `backend/tests/test_read.py` (227 lines).

**Blast radius.** `routes/read.py` (71 lines, whole file) · `messages/db.py:132-139` + `set_read_mark` /
`get_read_mark` · `spec/app_protocol` `ReadMark` / `ReadMarkRequest` · `backend/tests/test_read.py` (227
lines) · `android/.../data/chat/ChatRepository.kt:184-208`.

**Veto rule.** *Any v1 code that reads or writes a server-side read marker (`/v1/me/read`, `read_marks`,
`ReadMark`) → **DROP**.* **READ, though:** v1's monotonicity rule and its reasoning (`routes/read.py:42-49`
— *"the marker never moves backwards… a device that lost the race learns where the marker really is"*,
and `messages/db.py:20-23` — comparing the marker as a *string* looks monotonic and isn't) are the same
rules v2 restates in `ARCH §6c` (*"Writes are monotonic: `last_read_id = max(last_read_id, id)`"*). The
storage location moved; the invariant did not. `test_read.py` holds three of these as executable
examples — a good template for the Room DAO tests.

---

### D11 — Multi-agent and multi-thread scaffolding is deleted: no `agent_id`, no `thread_id`

**v2.** *"Agent-agnostic | **Swappable, not simultaneous.** One agent at a time… **No `agent_id`, no
switcher, no multi-connection data layer.**"* (`ARCH §4`). One user, one transcript: `IMPL A1`'s `messages`
table has **neither** an `agent_id` nor a `thread_id` column. The QR carries *"`base_url` and nothing
else"* (`ARCH §4`; `IMPL M1`: *"no agent identity on the wire or in the QR"*), and even the agent's display
name on `/v1/health` is **deferred** (`ARCH §10`).

**v1.** Multi-agent capability is designed in at the data and protocol layers, and `agent_id` / `thread_id`
are threaded through everything:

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
`config.py` · `pairing.py` · `routes/auth.py` · `routes/health.py` · `messages/db.py` (schema + every
query's scoping) · `spec/app_protocol/{messages,endpoints,fcm,ids}.py` ·
`android/.../data/session/{ConnectionStore,SessionRepository}.kt` · `android/.../data/connect/ConnectPayload.kt`
· `android/.../ui/navigation/{Destinations,JarvisNavHost}.kt`.

**Veto rule.** *Any v1 code that stores, transmits, indexes on, scopes a query by, or displays an
`agent_id` / `agent_name` / `thread_id` → **ADAPT** (strip the field) **or DROP** (if the field is the
code's entire reason to exist, as in `config.agents` and `ConnectPayload`'s agent params).* Note the trap:
`thread_id` **survives on the agent side** as the LangGraph thread `app_<user_id>` (`APP_CHANNEL_PLAN` B1) —
but that is Track B's internal concept and it is **not on the hub's wire**. Do not salvage v1's `thread_id`
on the strength of it.

---

### D12 — Interactions: three typed per-message endpoints → one flat `/v1/actions` with hub re-validation

**v2.** One endpoint for every interactive kind: `POST /v1/actions {message_id, action_id, values?}` (`ARCH
§5`). The hub **re-validates the action against the current block state** (expired/stale → structured error
+ current state, so the app can re-render) and **stamps `block_kind` on the bot update** from the same
lookup, so the agent routes with a typed switch rather than payload-sniffing (`ARCH §5`; `IMPL A5`;
`APP_CHANNEL_PLAN` B2).

**v1.** A different endpoint shape and a strict three-kind union, with **no state re-validation** (there is
no block state to validate against — the widget is immutable once sent):

- `spec/app_protocol/jarvis_app_protocol/interactions.py:3` — `POST /v1/messages/{message_id}/interactions`.
- `interactions.py` — a discriminated union of `card_action{action_id}` / `choice_select{selected: list[str]}` / `form_submit{<field_id>: value}`, all `extra="forbid"` — *"server is strict here; leniency is only for server→client traffic"* (`interactions.py:7-9`).
- **The route is never implemented.** `backend/jarvis_app_backend/app.py:88-91` mounts only health/auth/messages/read. The interaction reaches the agent instead as `RunInteraction` inside a `RunRequest` (`spec/agent_protocol/jarvis_agent_protocol/run.py:32-67`) — i.e. an interaction **starts a run** (D2).

**Blast radius.** `spec/app_protocol/jarvis_app_protocol/interactions.py` ·
`spec/agent_protocol/jarvis_agent_protocol/run.py:32-67` (`RunInteraction`) ·
`spec/app_protocol/examples/interactions/*.json` · `spec/tests/test_agent_protocol.py:62-100`. **Zero
Android blast radius** — no client code posts an interaction (the client knows only `text`, D5).

**Veto rule.** *Any v1 code that posts or models an interaction as `card_action` / `choice_select` /
`form_submit`, or that routes an interaction through a run → **DROP**.* v2 has one action shape, one
endpoint, and a `block_kind` stamped by the hub. The **strict-inbound principle** (`interactions.py:7-9` —
strict from the client, lenient to the client) is **READ**: it is the same asymmetry `ARCH §5` states as
*"The hub is strict… The client is lenient."*

---

### D13 — Confirmations: a bespoke agent-callback subsystem → an ordinary block with a `state`

**v2.** `confirmation` is just a block kind carrying `{callback_id, state: null|confirmed|cancelled|expired}`
and nothing else (`ARCH §5`). Resolution is generic: the agent **PATCHes the message** (`blocks[].state`) →
`message_updated` → the widget re-renders locked (`ARCH §5` *Widget resolution*). The tap itself goes through
the one `POST /v1/actions`. There is **no confirmation endpoint** on either API. Expiry is the agent's:
Track B's confirmation store already sweeps on TTL and calls `ui.expire` (`APP_CHANNEL_PLAN` B2), which is
what PATCHes the block to `expired`; the hub only re-validates against the state it finds (`IMPL A5`).

**v1.** A dedicated, bidirectional protocol with its own ids, callback URL, and TTL:

- `spec/app_protocol/jarvis_app_protocol/endpoints.py:136` — `POST /v1/confirmations/{id}` (`ConfirmationDecision`).
- `spec/agent_protocol/jarvis_agent_protocol/confirmations.py:14-22` — `ConfirmationRequest{agent_id, thread_id, description, destructive, **callback_url**, **expires_in_seconds = 300**}`, agent → backend.
- `confirmations.py:25-37` — `ConfirmationCreated{confirmation_id}`, `ConfirmationResolution{outcome: "confirmed"|"cancelled"|"expired"}` — expiry is a first-class *outcome*, not an inference.
- `stub_agent/jarvis_stub_agent/agent.py:146-153` — backend → agent: `POST /agent/v1/confirmations/{id}/resolve`.
- `spec/app_protocol/jarvis_app_protocol/ids.py:23-27` — a dedicated `conf_` ULID namespace.
- **Never implemented on the backend** (no route in `app.py:88-91`).

**Blast radius.** `spec/agent_protocol/jarvis_agent_protocol/confirmations.py` (whole file) ·
`endpoints.py:132-140` · `ids.py` (`ConfirmationId`) · `stub_agent/agent.py:146-153`.

**Veto rule.** *Any v1 code that models a confirmation as a first-class resource with its own id namespace,
callback URL, or expiry, or that resolves one through a dedicated endpoint → **DROP**.* In v2 a confirmation
is a block; its resolution is a PATCH; its transport is the same `/v1/actions` every other kind uses.
Carrying v1's shape forward would rebuild the special case v2 exists to delete. **READ the file anyway**
before M5 designs the block: its `expires_in_seconds = 300` and its `destructive` defaults are v1's
considered answers to questions v2's `confirmation` has not yet answered (D5).

---

### D14 — Attachments: url-bearing widget kinds → first-class uploaded bytes referenced by id

**v2.** Bytes are **attachments, never blocks** (`ARCH §5`: *"there is no `document` kind, and no
`image`/`audio`/`file` kind, because a file arriving two different ways would leave the agent with no rule
for choosing"*). Upload → `POST /v1/attachments` (multipart), reference by `attachment_ids`, fetch by `GET
/v1/attachments/{id}`; the message carries `attachments: [{id, kind, mime_type, size, duration_ms?}]` (`ARCH
§5`; `IMPL A3`). **There is no `url` on the wire** — the client builds it from `base_url` (`IMPL M4`).

**v1.** Media is three *widget kinds* that each carry a **server-rendered `url`**:

- `spec/app_protocol/jarvis_app_protocol/widgets.py:73-92` — `ImagePayload{url, caption, alt}`, `AudioPayload{url, duration_ms, waveform, transcript, caption}`, `FilePayload{url, name, mime_type, size_bytes, caption}`.
- `spec/app_protocol/examples/messages/audio.json:10` — `"url": "/v1/media/med_…"`.
- Inbound: attachments are raw multipart parts on `POST /v1/messages` (`spec/.../endpoints.py:3-7,80-93`), with caps `MAX_ATTACHMENTS_PER_MESSAGE = 10`, `MAX_ATTACHMENT_BYTES = 50MB`, `MAX_REQUEST_BYTES = 100MB`, and a mime allowlist (`endpoints.py:19-35`).
- **And the backend refuses them outright:** `backend/jarvis_app_backend/routes/messages.py:52-57` — `if attachment: raise ApiException(400, "bad_request", "Attachments are not supported yet (M3).")`. There is **no** `/v1/media` route, no attachments table, no disk store.
- Android: no attachment or voice UI at all (`android/.../ui/chat/ChatInputBar.kt:44-53` — *"no `+` and no mic… this project does not ship affordances that do nothing"*).

**So this is mostly *absence*, not conflict** — but the *shape* genuinely conflicts, and that is what a
classifier needs: the one thing v1 built here is the **caps and the mime allowlist**, and they are
constants, not code.

**Blast radius.** `spec/.../widgets.py:73-92` · `spec/.../endpoints.py:19-35,80-93` ·
`routes/messages.py:46-57` · `spec/agent_protocol/.../run.py:17-29` (`Attachment` pointing at
`/internal/agent/v1/media/…`) · `proactive.py:41-59` (`MediaUploadFields`/`MediaUploadResponse`).

**Veto rule.** *Any v1 code that models media as a **message kind** carrying a `url` → **DROP**.*
Attachments are ids now, and the client forms the URL. The **caps and mime allowlist**
(`endpoints.py:19-35`) are **TAKE (values)**: v2 independently lands on the same 50 MB per-attachment cap
and the same allowlist family (`ARCH §4`), so these are settled numbers, not open questions. v1's other two
numbers now have v2 homes too, reached independently: the hub-side attachment **count** cap is `IMPL A3`'s
(*"the hub bounds the attachment count too, not just the client"*), and the total-body ceiling is `IMPL
A1`'s `MAX_REQUEST_BYTES` — *a safety valve set just above the attachment cap*, which is a different
posture from v1's flat 100 MB and should be sized to v2's rule, not copied.

---

### D15 — Error envelope: flat `ApiError` + a 422→400 remap → nested `{"error": {…}}` + field-level 422s

**v2.** *"Every non-2xx response is `{"error": {"code", "message", "retry_after_s"?}}`"* (`ARCH §5`
*Conventions*) — the payload is **nested under an `error` key**, and `retry_after_s` is **in the body** (it
drives the 429 countdown UI — `ARCH §5` Client API). Validation failures are **field-level 422s**, and that
is load-bearing: *"a typo (`"crad"`) would silently degrade to plain text instead of raising a **422**,
gutting the one place agent bugs get caught"* (`ARCH §5`; `ARCH §4` *Contract enforcement*; `IMPL A1`).

**v1.** Flat, and it **deliberately remaps 422 to 400**:

- `spec/app_protocol/jarvis_app_protocol/endpoints.py:162-169` — `ApiError{code, message, detail}`, at the **top level** of the body.
- `backend/jarvis_app_backend/errors.py:86-92` — `_validation_handler` turns `RequestValidationError` into **`HTTP_400_BAD_REQUEST`**, with the module docstring saying so outright (`errors.py:3-6`).
- `backend/jarvis_app_backend/routes/auth.py:58` — `retry_after` goes out as a **`Retry-After` header**, not a body field.

**Blast radius.** `errors.py` (102 lines) · `spec/.../endpoints.py:162-169` · every `ApiException` call site
(~12 across `routes/`) · `android/.../data/chat/MessagesApi.kt` and `AuthApi.kt` error decoding ·
`android/.../data/network/NetworkOutcome.kt` · `backend/tests/test_errors.py`.

**Veto rule.** *Any v1 code that emits or parses a **top-level** `{code, message, detail}` error body, or
that maps a validation failure to **400** → **ADAPT**.* The status code and the nesting both change. **TAKE
the machinery, though** — `install_error_handlers` / `ApiException` / `_error_response` (`errors.py:32-102`)
is the right structure, and one rule in it is non-negotiable and easy to lose in a rewrite:
`errors.py:79-83,87` strips Pydantic's `input` key from error details, *"which echo the **submitted value**
back — for a 'missing field' error that is the ENTIRE request body, **password included**."* v2's field-level
422s make this **more** exposed, not less.

---

### D16 — `/v1/health`: agent-aware, optional-auth, capability-negotiating → unauthenticated + `contract_version`

**v2.** *"`GET /v1/health` — **unauthenticated**, identifiable shape (onboarding 'verify server' step);
reports **`contract_version`**"* (`ARCH §5` Client API). Its purpose is skew detection: the *agent* reads it
at startup and warns on mismatch (`ARCH §5`; `APP_CHANNEL_PLAN` B0). The agent's display name on health is
**deferred** (`ARCH §10`).

**v1.** Health is an agent-aware, auth-optional, cache-anchor endpoint that **calls out to the agent on
every request**:

- `backend/jarvis_app_backend/routes/health.py:27-32` — `Depends(optional_device)`: auth is optional, and a revoked device still gets a 200 (`health.py:33-41` explains why).
- `backend/jarvis_app_backend/routes/health.py:50-54` — `info = await state.agent_clients[…].info()` — a live call to the agent (D1), to report `supported_kinds` and an `ok` liveness flag.
- `backend/jarvis_app_backend/routes/health.py:57-69` — returns `{ok, agent_id, agent_name, protocol_version, supported_kinds, min_client_version, server_time, last_message_id}`.
- `android/.../data/chat/HistoryApi.kt:127-146` — the client uses `last_message_id` as its **cache-staleness anchor**: if it matches the newest local row, sync fetches nothing (`ChatRepository.kt:62-103`).

**Note the `last_message_id` loss.** v2's client syncs with `GET /v1/messages?since_id=<last local row>`
(`ARCH §5` *Reconnect contract*) — which is correct, but it is a **fetch**, where v1's anchor let the common
case cost **zero rows**. Not a delta to fix; an accepted regression, and worth knowing before someone
"rediscovers" it as a bug.

**Blast radius.** `routes/health.py` (70 lines, whole file) · `spec/.../endpoints.py:146-158`
(`HealthResponse`) · `config.py:22` (`MIN_CLIENT_VERSION`) · `auth/dependencies.py`'s `optional_device` (its
**only** caller is this endpoint) · `android/.../data/chat/HistoryApi.kt:127-146` ·
`android/.../data/chat/ChatRepository.kt:62-103` · `android/.../ui/onboarding/connect/ConnectVerifyScreen.kt`
· `android/.../data/connect/HealthModels.kt` (six of its eight fields are vetoed by name).

**Veto rule.** *Any v1 health code that requires/consults auth, calls the agent, or reports `agent_id` /
`agent_name` / `supported_kinds` / `min_client_version` / `last_message_id` → **DROP or ADAPT**.* The
endpoint survives in **name and role** (the onboarding "verify server" probe — `IMPL M1`), so the client's
`ConnectVerifyScreen` + error taxonomy is **ADAPT**, not DROP. `protocol_version` becomes
`contract_version` — a tripwire, not a negotiation (D6). `server_time` is unmentioned either way in `ARCH
§5`; carry it or drop it, but do not agonise.

---

### D17 — Auth surface: `signin`/`signout` + `fcm_token` at sign-in → `login`/`logout` + a separate push registration

**v2.** `POST /v1/auth/login` / `POST /v1/auth/logout` (`ARCH §5`), and push registration is its **own
endpoint** — `POST /v1/push/register {platform, token_or_topic}` — backed by a `push_registrations` table
that hangs off `devices` **with a cascading delete**, so *"logout and `revoke-device` clean up on their own
— no unregister endpoint"* (`IMPL A1`, `IMPL A4`).

**v1.** Different names, and the FCM token rides in on the sign-in body:

- `backend/jarvis_app_backend/routes/auth.py:27,148` — `POST /v1/auth/signin`, `POST /v1/auth/signout`.
- `backend/jarvis_app_backend/routes/auth.py:135` — `create_device(…, fcm_token=body.fcm_token)`.
- `backend/jarvis_app_backend/auth/db.py:41` — `fcm_token TEXT,  -- NULL until M5` — a **column on `devices`**, not a table.
- `spec/.../endpoints.py:69` — a `POST /v1/devices/{device_id}/fcm-token` update endpoint, **never implemented**.
- `android/.../data/auth/AuthModels.kt:10-11,18` — `SignInRequest.fcmToken` exists and is **always null in this build**.

**Blast radius.** `routes/auth.py:27,135,148` · `auth/db.py:41,159-165` · `spec/.../endpoints.py:40-75` ·
`android/.../data/auth/{AuthApi,AuthModels}.kt`. Small.

**Veto rule.** *Any v1 code that routes `/v1/auth/signin|signout`, or that stores an FCM token as a column on
`devices` → **ADAPT**.* Rename the routes; move push registration to its own table with `ON DELETE CASCADE`.
This is a rename plus a normalisation, not a rewrite — **the auth logic underneath is a no-delta zone (see
§2.1).**

---

### D18 — Client persistence: a disposable Room *cache* → Room as the *source of truth*, with Paging 3 and an outbox

**v2.** *"Room as source of truth + Paging 3. WorkManager outbox."* (`IMPL M2`), plus `last_read_id` living in
Room as the only read-state store (`ARCH §6c`, D10), plus form drafts kept in Room until submitted (`ARCH
§4`).

**Careful — "source of truth" is scoped, and the scope is the whole point.** Room is the *only* store for
read state and drafts; for **messages** it remains a cache of hub state, re-synced by cursor. That is why
`ARCH §7c` can say **"Room never gets migrations, in development or after"** while the hub gets them at A7:
a client wipe costs `last_read_id` (everything reads unread once) and, in a window seconds wide, an
unflushed queued send — named and accepted, not engineered around. So `fallbackToDestructiveMigration`
**survives** in v2, and it survives for a *stated* reason rather than an inherited one.

**v1.** Room exists, but with the **opposite contract** — it is an explicitly disposable cache over a server
that is the sole source of truth:

- `android/.../data/cache/ChatDatabase.kt:14-17` — the cache is *"disposable"*; the server is the source of truth.
- `android/.../data/cache/ChatDatabase.kt:39-90` — `fallbackToDestructiveMigration(dropAllTables = true)`, and *"there are no migrations here, and there never will be"* (`ChatDatabase.kt:19`).
- `android/.../data/cache/MessageCache.kt:291-295` — a 5000-row ceiling with a 500-row trim slack.
- **No Paging 3** — no `androidx.paging` dependency anywhere; pagination is hand-rolled via a scroll-proximity threshold (`android/.../ui/chat/ChatScreen.kt:57`) and `ChatRepository.loadOlder()` (`ChatRepository.kt:162-179`).
- **No WorkManager** — no `androidx.work` dependency anywhere (this is D9's other half).

**Blast radius.** `android/.../data/cache/` (`ChatDatabase.kt`, `CachedMessage.kt`, `MessageDao.kt`,
`MessageCache.kt` — ~300 lines + 275 lines of tests) · `android/.../data/chat/ChatRepository.kt` (262 lines)
· `android/.../ui/chat/ChatScreen.kt:57` · `android/.../ui/chat/ChatViewModel.kt`.

**Veto rule.** *Any v1 client code that treats the local store as an evictable cache of **read state or
drafts** → **ADAPT**: those now live in Room and nowhere else. The row ceiling and the hand-rolled scroll
paging → **DROP**, superseded by Paging 3.* The destructive-migration fallback is **TAKE** — but take the
`ARCH §7c` reasoning with it, not v1's. The **reconciliation logic keyed on `client_msg_id`**
(`MessageCache.kt:235-263`, `adoptLocked`) is the part that survives outright — see §2.5.

---

### D19 — Markdown: a declared-but-unrendered field → a first-class renderer every surface calls

**v2.** *"Every message's `text` renders as markdown"* — bold/italic/strike, inline code, fenced blocks with
a language hint and copy affordance, lists, headings, blockquotes, links (scheme **allowlisted to
`http`/`https` only**), GFM tables (`ARCH §4`, *`text` is markdown*; `ARCH §5` *Text*). It is built **once**,
as the component every later milestone calls — card bodies, form labels, search snippets (`IMPL M2.5`). Two
hard constraints: **bidi-aware**, and **tolerant of incomplete input** (so streaming doesn't force a
rewrite). And the notification body is derived here, and only here, by stripping markdown to plain text
client-side (`ARCH §5`).

**v1.** The field is declared and **not rendered**:

- `spec/app_protocol/jarvis_app_protocol/widgets.py:70` — `TextPayload.format: Literal["markdown"] = "markdown"`.
- `android/.../ui/richtext/RichText.kt:46` — renders with a **plain Compose `Text(...)`**. Its own docstring (`RichText.kt:19-27`) says the markdown renderer is future work.
- **No markdown library is a dependency** — no `markdown` / `commonmark` / `Markwon` in `app/build.gradle.kts` or `gradle/libs.versions.toml`.

**Also gone: the `format` discriminator itself.** `ARCH §4` — *"**No `format` discriminator**: plain text is a
subset of markdown, and the escape hatch for literal content is a code fence"* (and `ARCH §10` defers
`format: "plain"` as purely additive).

**Blast radius.** `android/.../ui/richtext/RichText.kt` · `spec/.../widgets.py:70` ·
`android/.../data/model/Message.kt:23-27`. Small — because nothing was built.

**Veto rule.** *Any v1 code that reads or writes `TextPayload.format` → **DROP** (the field is gone).
`RichText.kt`'s body → **DROP** (it is a `Text()` call standing where a renderer goes).* But `RichText.kt`'s
**role** — one component, called by everything, resolving direction before rendering — is exactly v2's M2.5
shape, and `MessageDirection.kt` beneath it is a **TAKE** (§2.6).

---

### D20 — Reconnect: a 5-minute mid-stream resume buffer → refetch-then-attach, never resume

**v2.** *"refetch-not-resume for dropped streams"* (`ARCH §3`); *"reconnect = refetch-then-attach, never
mid-stream resume"* (`ARCH §4`, *SSE posture*); *"Reconnect contract: refetch `GET /v1/messages?since_id=<last
local row>` then attach the stream"* (`ARCH §5`).

**v1.** A ring-buffer resume was **decided and never built**:

- `docs/DECISIONS.md` Topic 9 — *"Mid-stream SSE resume via 5-min ring buffer"* (doc).
- `backend/jarvis_app_backend/messages/db.py:49-51` — `RUN_STALE_AFTER = 5 min`, sized to match it: *"The window matches the 5-minute SSE-resume ring buffer in docs/02: a run nobody can resume is over."*
- `android/.../data/chat/ChatEvent.kt:24-29` — the client parses the `run_id` and holds it **unused**: *"it is the handle `GET /v1/runs/<id>/resume` needs in M4."*
- No resume endpoint and no ring buffer exist in `backend/` (grep for `ring buffer|Last-Event-ID|resume` finds only these references-to-a-plan).

**So there is nothing to drop but a plan and a dead field** — which is precisely why this must be in the
list: the `run_id` in `ChatEvent` and the 5-minute constant *look* like working machinery, and both are
load-bearing for nothing.

**Blast radius.** `android/.../data/chat/ChatEvent.kt:24-29` · `messages/db.py:49-51`. Tiny.

**Veto rule.** *Any v1 code that retains a `run_id` for resume, or any constant sized to the resume window →
**DROP**.* v2's reconnect is a cursor refetch; there is no stream to resume and no run to resume it into (D2).

---

### D21 — Whole hub surfaces with **no v1 counterpart at all**

Not conflicts — **absences**. A classifier needs them enumerated so it does not go looking for salvage that
isn't there, and so "v1 already had X" is never asserted from a v1 *doc*.

| v2 surface | v2 cite | v1 status (code) |
|---|---|---|
| Bot API (`/bot/v1/updates`, `messages`, `attachments`, `events`, `commands`, `apps`) | `ARCH §5`; `IMPL A2` | **Nothing.** No long-poll, no `offset`, no `bot_updates`. |
| FTS5 search + `GET /v1/search` | `ARCH §5`; `IMPL M6` | **Nothing.** No FTS5, no `MATCH`, no search route (grep over `backend/`). Deliberate: `ui/chat/ChatComponents.kt:171-173`. |
| Slash menu: `GET /v1/commands` / `POST /bot/v1/commands` | `ARCH §5`; `IMPL M3` | **Nothing.** Deliberate: `ui/chat/ChatInputBar.kt:52-53`. |
| Push: `PushSender`, `push_registrations`, data-only tickle | `IMPL A4`, `M-push` | **Nothing sends.** Only a `devices.fcm_token` column (`auth/db.py:41`) and spec models (`spec/.../fcm.py`). No Firebase dependency in the APK at all. |
| Attachments store (`POST/GET /v1/attachments`) | `IMPL A3` | **Nothing.** Explicitly 400'd (`routes/messages.py:52-57`). |
| Actions (`POST /v1/actions`) | `IMPL A5` | **Nothing.** Route never mounted (`app.py:88-91`). |
| Apps registry (`/v1/apps`, `app_query`) | `IMPL A6`, `M8` | **Nothing.** `spec/data_apis/` is empty by design. |
| `message_created` / `message_updated` / PATCH-driven widget resolution | `ARCH §5` | **Nothing.** No PATCH route, no update event, no mutable message. |
| Hub migrations | `IMPL A7` | **Nothing.** v1's whole story was wipe-and-recreate. |
| One-command redeploy of hub + agent | `IMPL A7` | **Nothing.** v1 was never deployed. |
| The unread model (`last_read_id` in Room, divider, jump-FAB) | `ARCH §6c`; `IMPL M3` | **Nothing on the client.** v1's read marker is server-side (D10) and has no UI at all. |
| Long-press message menu (Copy / Share) | `IMPL M3` | **Nothing.** Confirmed by grep: no `combinedClickable` / `DropdownMenu` on any message row. |
| Settings screen; starred messages; share target; QS tile | `IMPL M6`, `M9`, `M11` | **Nothing**, in each case. |

**Veto rule.** *For every row above: there is **no v1 code to classify**. Any claim that v1 "already has" one
of these is a doc citation, not a code citation, and must be rejected.* Note in particular that v2's **push
payload is not v1's**: v2 sends a **data-only** `{"type": "sync"}` tickle and derives the notification body
client-side (`ARCH §4`; `ARCH §5` *Text*), whereas v1's spec'd `FcmData` carries `preview`, `kind`,
`deep_link`, `agent_id` and an optional `FcmNotification{title, body}` (`spec/.../fcm.py:14-38`) — a
content-bearing push. So even the unbuilt spec is a **DROP**, not a starting point.

---

### D22 — Deployment: two co-tenant loopback services → the hub in its **own** container

**v2.** The hub gets a **new sibling LXC**, and the reason is stated as a security boundary: *"The hub is the
only internet-facing process in the system, and it holds the password hash, every device token, and the whole
transcript. That is why it gets its own container rather than sharing the agent's: a compromise of the public
surface must not also hand over the agent's API keys"* (`ARCH §6`).

**v1.** Backend and agent are **co-tenant on one box**, both bound to loopback, and the security model leans
on that co-tenancy — `docs/DEPLOYMENT.md:60-71` shows both services on the same host behind Funnel, and
`backend/jarvis_app_backend/routes/auth.py:40-42` makes the dependency explicit: forged `X-Forwarded-For` from
loopback is *"acceptable only because **nothing untrusted is co-tenant here** (the same premise that keeps the
shared secret sufficient)."*

**Veto rule.** *Any v1 code or config whose correctness argument rests on the agent and the hub sharing a host
→ **re-derive, do not assume**.* This is the one delta that is mostly *config*, but it invalidates a stated
premise in live auth code, so it is listed rather than folded into §2.7. Concretely: the client-IP derivation
must become *trust XFF only when `tailscale-funnel-request: ?1` is present, else the peer address* (`ARCH §6`;
`IMPL A1`).

---

## §2. No-delta zones — the prime salvage candidates

Same evidence standard. These are the subsystems where v2 and v1 **agree**, and in several cases v2's docs
describe as new work something v1 has already built.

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

**And two things v1 does that v2's plan never mentions but would regret losing:** `auth/passwords.py:65-80` —
`verify_dummy()`, burning one argon2 verify on an unknown username so sign-in is not a **username oracle**
(~0 ms vs ~75 ms is measurable over a network); and `auth/passwords.py:57-62` + `routes/auth.py:120-127` —
transparent hash upgrade on successful sign-in, with policy deliberately not enforced on the rehash so
tightening the policy cannot lock out an existing account. `auth/ratelimit.py`'s docstring also records why a
*global* ceiling was tried and was wrong: one attacker could lock out every real user.

**Verdict: TAKE** — `auth/passwords.py`, `auth/tokens.py`, `auth/throttle.py`, `auth/ratelimit.py`,
`auth/__init__.py` are near-verbatim salvage, with tests (`backend/tests/test_auth.py`, 499 lines;
`test_passwords.py`).

**Three caveats:**

1. **`auth/dependencies.py` splits.** `require_device` / `AuthContext` / `auth_conn` are TAKE.
   **`optional_device` is DROP** — it exists *only* to serve v1's auth-optional health endpoint, and D16
   deletes its only caller.
2. **Client-IP derivation is ADAPT, not TAKE.** v1 trusts `X-Forwarded-For` from a loopback peer, pinned via
   `uvicorn --forwarded-allow-ips` (`docs/DEPLOYMENT.md:163-166`; reasoning at `routes/auth.py:36-44`). v2
   mandates a **different** rule (D22). The per-IP limiter itself is reusable — only the key-derivation
   function changes.
3. **Sync vs async handler.** v1's `signin` is a **`def`**, not `async def` (`routes/auth.py:28`), so
   Starlette runs it in a threadpool and the event loop is never blocked — which satisfies `ARCH §4`'s
   one-worker rule by a different route than `IMPL A1`'s `run_in_threadpool`. Both are correct; **do not "fix"
   it.**

Two fields on `auth/db.py` do not survive on `ARCH §7c` grounds ("never carry a field nothing reads"), and a
third does not survive on a separate ground — a decision reopened, not an oversight — all three **DROP**:

- **`fcm_token`** — a column on `devices`, which D17 normalises into its own table.
- **`expires_at`** (`auth/db.py`: *"always NULL in v1; forward-compat for guest mode"*) — **and the check
  that reads it**: `dependencies.py` branches on it for every authenticated request, a branch that can never
  fire. No guest mode is planned anywhere in v2. Device tokens do not expire; they are revoked by CLI.
- **`disabled_at`** (on `users`) — v1's `set_user_disabled()` and its `user disable` CLI command are
  **multi-user machinery**: account disable/enable is deferred, not merely unbuilt (`ARCH §10`) — this hub
  is single-user, so there is nobody to disable. Drop the column, `set_user_disabled()`, the
  `disabled_at is not None` guard in `routes/auth.py` and `auth/dependencies.py`, and the `account_disabled`
  error code. Device-level cutoff still exists via `revoke-device`.

### §2.2 — SQLite discipline

`ARCH §4` says "SQLite (WAL)" and stops. v1 has the details, each with the bug that caused it:

- `messages/db.py:168-169` and `auth/db.py:69-71` — `PRAGMA busy_timeout=5000` **before** `journal_mode=WAL`, and the order is load-bearing: *switching to WAL takes a brief EXCLUSIVE lock*, so without the timeout first, a racing boot dies on it (observed for real — `messages/db.py:159-167`).
- `auth/db.py:71` — `PRAGMA foreign_keys=ON`. **v2 needs this**: `IMPL A4`'s `push_registrations` relies on `ON DELETE CASCADE`, which SQLite **silently ignores** unless this pragma is set per-connection. The pragma is part of A1's connect discipline; the table that depends on it arrives at A4, which is therefore the first phase where a test of it can fail.
- `messages/db.py:181-184` — `BEGIN IMMEDIATE` to take the write lock up front, so the loser of a race waits instead of dying mid-transaction.
- Two databases, not one — `auth.sqlite` and `messages.sqlite`, *"different lifetimes, different backup policies, and different blast radii"* (`messages/db.py:1-4`).

**Verdict: TAKE** (`connect()`, `transaction()`, `init_db()`). The *schema* they open is a total rewrite (D2,
D4, D7); the connection discipline is not.

**`schema_guard.py` is NOT part of this, and it is a DROP.** It is not a migration tool: it stamps a schema
version and refuses to start on a mismatch, naming the file to delete. But a hand-bumped version constant is
precisely the ceremony `ARCH §7c` exists to avoid. **A schema change is a wipe-and-recreate, full stop** — no
stamp table, no version to bump, nothing to remember (`IMPL A1`: *"No `schema_guard`"*). What this costs,
honestly: a forgotten wipe surfaces as a confusing `no such column` at runtime instead of a clear "delete this
file". Accepted, and written down in `IMPL A1` rather than assumed. Its `adopt_unstamped` function is doubly
dead — a one-time bridge for an already-deployed *pre-guard* database, and in v2 no database has ever been
deployed.

**But one lesson inside it is real, and A7 needs it — READ:** `schema_guard.py:140-148` takes the
schema-create and the version-stamp **under one write lock**, added after a real bug where two booting workers
raced and the guard *itself* told the operator to delete their database.
`test_concurrent_processes_can_init_the_same_fresh_database` spawns 8 real processes over 6 rounds to pin it.
Apply-and-record-a-migration is the same shape: **one `BEGIN IMMEDIATE` transaction, or two booting processes
corrupt the record of what has been applied.**

### §2.3 — Pydantic-first contract + JSON-Schema export + a CI drift check

`IMPL A1`: *"The Pydantic models are the contract, and `docs/CONTRACT.md` is generated from them — JSON Schema
plus the endpoint list, emitted by a script in this phase and regenerated on every change. It is a build
artifact: **never hand-edited**."* v1 built exactly this mechanism:

- `spec/export_schemas.py:22-65,74-104` — renders every model to JSON Schema, with a `--check` mode that fails on drift **and** flags stale committed schema files no longer exported.
- `.github/workflows/ci.yml:42-43` — `python spec/export_schemas.py --check`, with the rationale in the comment above it: *"Pydantic models are the source of truth. If the committed schemas don't match what the models export, the Kotlin side is reading a stale contract."*

**Demonstrated, not asserted:** a tampered `widgets-text.schema.json` was caught by `--check` (exit 1);
restored; clean (exit 0).

**Verdict: TAKE (the mechanism), DROP (the models it exports).** The models are D4/D5/D11; the generator, the
`--check` drift gate, and the CI wiring are directly reusable, contain zero contract-specific code, and are the
exact answer to v2's *"this is what keeps the contract in one place instead of three."*

### §2.4 — The admin CLI

`IMPL A1` asks for `create-user` / `print-qr` / `list-devices` / `revoke-device`. v1's
`backend/jarvis_app_backend/cli.py` (246 lines) already ships `init`, `user create`, `user list`, `user
reset-password`, `user disable`, `device list`, `device revoke` (+ `--all-for-user`), and `info qr` (QR to the
terminal via `segno`, plus the URL). It also gets a detail right that is easy to lose: passwords are
**prompted, never taken from `argv`**, because *"a password on the command line lands in shell history and,
while the process runs, in `ps` output"* (`cli.py:5-9,37-57`), with `--password` surviving as an explicit,
warned opt-in.

**Verdict: TAKE the commands `IMPL A1` actually asks for**, with one ADAPT: `info qr` builds its payload from
`pairing.py:16-29`, which carries `agent_id` and `agent_name` — both **must go** (D11). v2's QR carries
`base_url` and nothing else.

**`user disable` is DROP, not TAKE — correcting this section's own earlier verdict.** It reads as included
above only because v1 has it and nothing here carved it out; it does not come across. Account disable/enable
is deferred (`ARCH §10`): this hub is single-user, so there is nobody to disable. Neither `set_user_disabled()`
nor the `disabled_at` column it writes belongs in v2 (§2.1).

**`user reset-password` is DEFERRED too, not TAKE — same kind of correction.** A1.3d ships only
`list-devices` / `revoke-device` / `print-qr`; no CLI command sets a password. It is the *intended*
recovery channel (`ARCH §10`), just not built yet: until it exists, a forgotten password is recovered
by recreating the account, which `ARCH §10` and `IMPL` had previously (and wrongly) implied was
already covered by "the admin CLI."

**Not a port, and easy to mistake for one:** `IMPL A2`'s `AGENT_TOKEN` generation. v1's `shared_secret` was
operator-typed into a YAML file; v2's is 32 random bytes the CLI mints and never logs. Different threat model,
new subcommand, no v1 body behind it.

### §2.5 — Client-minted idempotency key, and send-reconciliation

The **concept is identical**; only the name changes (`client_request_id` → `client_msg_id`). Both are
client-minted UUIDv4s, globally UNIQUE, echoed back on the envelope, used purely to reconcile an optimistic
local row onto a server row.

- `ARCH §5` *Conventions*: *"`client_msg_id` = client-generated UUIDv4, global UNIQUE — a reconciliation key only… History rows carry `client_msg_id` so replays reconcile onto existing rows, never duplicate."*
- v1: `spec/.../ids.py:35-38` (UUIDv4 pattern) · `messages/db.py:96-98` (a **partial** UNIQUE index on `(thread_id, client_request_id) WHERE … IS NOT NULL`) · `messages/db.py:70-76` (why it is a column and not a join — the message outlives the idempotency row) · `android/.../data/cache/MessageCache.kt:235-263` (`adoptLocked`: match on the key, stamp the server id, never insert a duplicate).

`ARCH §5`'s *Send-reconciliation* paragraph describes `adoptLocked` almost line for line, and it arrives with
13 test cases built against adversarial non-sorting ids.

**Also here, and it becomes more important than it looks in v1:** `messages/db.py:274-291`
`find_message_by_client_request`. In v1 this is the *fallback* once the 24 h idempotency row is purged. **D2
deletes everything stacked above it, so it becomes v2's entire idempotency mechanism** — `ARCH §5`'s
"idempotent replay returns the existing row" *is* this function, called directly.

**Verdict: ADAPT (rename), and READ `messages/db.py:82-98`** — it records *why* the uniqueness must be a
database **constraint** and not a convention: v1 shipped it as a convention, and a 24-hour TTL purge let a
next-day retry persist the user's words a second time under one key, *"which breaks the rule every client
reconciles on, and breaks it forever."* v2's retention-forever + `client_msg_id UNIQUE` (`IMPL A1`)
structurally dissolves that whole bug — but only if the UNIQUE constraint is actually there.

### §2.6 — Bidi / RTL: `MessageDirection.kt`

`IMPL M2.5` says it outright: *"`MessageDirection.kt` from the existing app already does this and is kept."*
The code backs the claim — `android/.../ui/richtext/MessageDirection.kt:29-54` resolves per-message direction
by the Unicode **first-strong-character** rule, iterating **code points, not UTF-16 chars**, so surrogate-pair
emoji don't derail the scan; and it correctly scopes itself to *content* direction, leaving app chrome LTR and
bubble alignment independent of script (`MessageDirection.kt:20-27`). 8 green tests.

v2 asks for slightly more (`ARCH §5` *Text*: code blocks always LTR, table cells **per-cell**) — so this is a
**TAKE** that gets *extended*, not rewritten.

### §2.7 — Tailscale Funnel, loopback binding, and the two-path DNS trap

v2's `ARCH §4` / `§6` and `IMPL A-deploy` are not merely *compatible* with v1's deployment — they **rest on
measurements v1 performed**. `docs/DEPLOYMENT.md:14-41` records a disposable probe deployed behind Funnel and
hit from off-tailnet on 2026-07-10:

1. **Funnel does not buffer SSE** (`DEPLOYMENT.md:20`) — events arrived ~929 ms apart. This is the single
   assumption the entire v2 design would collapse without, and `IMPL A-deploy` still lists re-verifying it as
   *the* check that matters.
2. **Funnel overwrites a forged `X-Forwarded-For`** (`DEPLOYMENT.md:23-26`) — which is why v2 can say the
   header is trustworthy *on that path*.
3. **One hostname resolves two ways** — public DNS → the Funnel edge; MagicDNS on a tailnet device → the
   node's tailnet IP, direct over WireGuard — and **the client IP and the headers differ by path**
   (`DEPLOYMENT.md:30-41`, naming `tailscale-funnel-request: ?1`).

`ARCH §6` restates all three as its own reasoning, including the rate-limiter trap. Also aligned: uvicorn binds
**loopback only** with Funnel as the sole public surface (`DEPLOYMENT.md:71`), a hardened systemd unit
(`DEPLOYMENT.md:150-175`: `NoNewPrivileges`, `PrivateTmp`, `ProtectSystem=strict`, `ProtectHome`, non-root
user), and **one uvicorn worker** — v1 pins no `--workers` flag, so it defaults to 1, which is what `ARCH §4`
now makes a hard rule.

**Verdict: READ (the measurements) / TAKE (the systemd unit and the Funnel setup).** Two things change: the hub
moves to its **own** LXC (D22), and the **bot API is now public over the same Funnel port** — a new exposure v1
never had, which `ARCH §7` accepts and `ARCH §10` proposes closing with the `tailscale-funnel-request` header
check. That check is a **direct application of v1's own measurement #3.** Re-verify measurement #1 on the new
split topology; do not assume it carries.

**A third thing changes, and it is a REJECT, not a TAKE: the `--forwarded-allow-ips 127.0.0.1` flag on the
unit's `ExecStart` line does not transfer.** V1 pinned it deliberately (`DEPLOYMENT.md:163-167`) so uvicorn's
own proxy-header rewrite would supply the client IP, on the premise that "nothing untrusted is co-tenant" made
trusting the loopback peer safe. D22 kills that premise, and v2 inverts the mechanism to match: the app itself
(`routes/auth.py`'s `_client_ip()`, A1.3c) decides XFF trust by checking `tailscale-funnel-request: ?1`, and it
can only be the sole authority if uvicorn's own rewrite is off. Carrying v1's flag forward verbatim would
silently hand uvicorn back the decision the A1.3c limiter exists to take away from it, on every request,
Funnel-fronted or not — the exact forgery the slice closes. `ARCH §6` now records this as the sole-authority
rule, and `IMPL A-deploy` owns the corrected unit (proxy-header trust off) and the against-a-real-server verify.

### §2.8 — The Android UI / design layer

`ARCH §4`: *"Existing Kotlin app | **Keep UI/design layer**; rebuild data/network from scratch."* The layer is
real and is not a sketch:

- **Theme tokens through a composition-local, as `ARCH §9` requires.** `ui/theme/Theme.kt:20-45,74` — a `JarvisColors` data class exposed via `staticCompositionLocalOf`, for the tokens Material3 has no slot for (success/warning/borders/chips), alongside `MaterialTheme.colorScheme`. `ARCH §9` names this mechanism by name and makes using it non-negotiable ("all colour goes through theme tokens, never hardcoded") precisely so M9's dark palette is a swap.
- **Typography** — `ui/theme/Type.kt:36-87`, a bundled variable font, `Typography()`-based.
- **Dark theme is an explicit placeholder, not a palette** — `Theme.kt:87-94`: *"Deliberately not hand-tuned — do not treat these values as the dark palette."* Consistent with v2 shipping it at M9: there is no dark-palette design to recover, only a stand-in to replace.
- **Screens and components** — chat (`ChatScreen`, `ChatComponents`, `ChatInputBar`, `ThreadRows` day-dividers, `MessageTime`), onboarding (welcome / connect-url / connect-verify / connect-confirm / sign-in), the menu panel with sign-out and an Apps empty state, the splash `MarkFlight` animation, and a component gallery.
- **`ui/menu/AppsEmptyState.kt`** — v2's §7b cites *"why an empty Apps section renders rather than hides"* as an example of the honest-UX principle; this is the file that does it.

**Verdict: TAKE** (~30 files), with everything below it (`data/`) classified per §1. Two priors the audit
overturned by reading the field lists rather than trusting the docs: **`MenuViewModel` has zero agent-id
knowledge** (its `displayName` comes from the session), and **`StatusChip` / `ConnectConfirmScreen` are already
D11-clean.** So D11's Android blast radius is smaller than the field-grep suggests.

**Quality-bar audit** (the standing bars in `IMPL`, applied to each file as it is imported):

- **Hardcoded colour: 0 violations.** Every screen goes through `MaterialTheme.colorScheme` or `LocalJarvisColors`. **The bar is fully held**, which is what keeps M9 a swap.
- **Hardcoded `fontSize`: 42 violations across 17 files.** All are correctly in `sp`, so the accessibility failure the bar exists to prevent *does not currently occur* — but the literals sit in composables instead of `Typography`. Cosmetic; not a blocker for any milestone.
- **Touch targets: 3 violations** — `ChatInputBar`'s send button (38 dp), `ChatComponents`' hamburger (42 dp), `MenuPanelScreen`'s back button (44 dp). All mechanical, all fixed as those files land.
- **StrictMode: absent.** A clean gap, filled at Stage 0.
- **Landscape: already handled deliberately**, not merely "doesn't crash".

### §2.9 — Onboarding security posture: Keystore, no in-app scanner, `allowBackup=false`

`IMPL M1` specifies the token store as if from scratch: *"The device token is wrapped with an Android Keystore
key, and the app sets `allowBackup=false`. `EncryptedSharedPreferences` is deprecated… So: Keystore-wrapped
ciphertext in DataStore (~40 lines, no new dependency)."*

**v1 already built precisely that**, and for the same stated reason:

- `android/.../data/session/SecureTokenStore.kt:19-99` — `KeystoreTokenStore`: a 256-bit AES-GCM key in `AndroidKeyStore`, IV + ciphertext persisted (Base64) in a `preferencesDataStore`. Its docstring: *"Deliberately NOT EncryptedSharedPreferences (deprecated) and NOT androidx.security-crypto."* A decrypt failure (Keystore wiped by a factory reset) resolves to `null` → "sign in again", never a crash (`SecureTokenStore.kt:25-27,50-61`).
- `android/app/src/main/AndroidManifest.xml:9` — `allowBackup="false"`.
- **No in-app QR scanner** — `ui/navigation/JarvisNavHost.kt:87-89`: the phone's own camera scans the code and the deep link lands on the confirm screen. This is `IMPL M1`'s *"No in-app QR scanner: the phone's own camera app is the scanner"*, already decided and already built.
- **The `jarvisapp://` intent filter + `singleTask`** — `AndroidManifest.xml:23,34-39`. `ARCH §10` explicitly notes this salvage: *"The old app already carries the fiddly half."*
- **Release builds are TLS-only** — the main manifest carries no `networkSecurityConfig`; a cleartext exception exists **only in the debug manifest**, scoped to loopback and the emulator host (`app/src/debug/res/xml/network_security_config.xml`). `ARCH §4` requires exactly this of the release build.
- **A mandatory confirm screen before any credential entry** — `ui/onboarding/connect/ConnectConfirmScreen.kt:36-53`, because *"a payload can name ANY host."* v2's `IMPL M1` has a "/v1/health verify" step but does not name this check; it is a genuine security property worth keeping deliberately rather than by accident.

**Verdict: TAKE.** `SecureTokenStore.kt`, the manifest posture, and the connect/confirm flow are salvage.
**ADAPT** `data/connect/ConnectPayload.kt` — it parses `agent_id` and `agent_name` out of the deep link, and
both are gone (D11). One honest caveat: **`SecureTokenStore` has no unit test** (Keystore resists
unit-testing), so this TAKE rests on the code and the reasoning, not on test evidence.

### §2.10 — The standing principle

`ARCH §7b` adopts v1's rule by name — *"**Honest UX** — never ship a feature that has to lie about its own
limitations"* — and says it is *"Inherited from the previous attempt, where it appears throughout the docs and
**is followed by the code**."* That is verifiable, and it is why so many v2 "absences" in D21 have a v1 comment
explaining the deliberate omission rather than a half-built feature: no `/` hint until slash commands work
(`ChatInputBar.kt:52-53`), no search box over a partial index (`ChatComponents.kt:171-173`), no `+`/mic until
attachments exist (`ChatInputBar.kt:44-53`), no auto-retry pretending a queue exists
(`ChatComponents.kt:276-291`).

**Verdict: READ.** It is the reason v1's absences are trustworthy — an unbuilt feature in v1 is usually a
*decision*, not an omission, and the comment says which.

---

## §3. Holes — all closed

This exercise surfaced places where the old app had made a real decision and the new plan said
nothing. Every one has since been answered and written into the plan, which is where they now live:

- **Hub migrations** → `ARCH §7c` + phase **A7**, with Room explicitly never getting them.
- **Attachment count cap and total-body ceiling** → `IMPL A3` and `IMPL A1`'s `MAX_REQUEST_BYTES`.
- **`role: "system"`** → cut from `ARCH §5` outright, so the old app's `user|assistant` enum turned out
  to be exactly right.
- **The `form` field taxonomy** and **the `destructive` flag** → `IMPL M5`'s two open decisions, with
  the old app's prior art recorded there rather than left to be reinvented.
- **Confirmation expiry** → Track B's confirmation store, which already sweeps on TTL (`APP_CHANNEL_PLAN` B2).
- **Forced client upgrade** (`min_client_version`) → **A7**. The hub publishes `contract_version` (a hash
  of the generated contract) on `/v1/health`; the client compares it against what it was built with and
  says *"Update the app"*. No `min_client_version` successor: that one required the **hub** to know about
  client release numbers, and this one requires it to know only about itself.

Nothing is open. This section stays only so that a reader who remembers a hole can see where it went.

## §4. The per-phase import sheet

For each phase of `JARVIS_APP_IMPL.md`: what it **imports**, what it **adapts** (naming the delta and what
specifically changes), what is **fresh**, what to **read first**, and its effort against a from-scratch build.
Phases whose honest answer is *"nothing survives; this is all new"* are listed anyway — that is a real and
useful answer, and it stops someone going to look.

**A file arrives in the phase that runs it.** An import no phase in flight can execute is not salvage, it is
ballast — a half-wired blob nothing tests, which is how salvaged code rots into a new design unnoticed.

---

### Stage 0 — Scaffold *(precedes A1)*

**Scope, per `IMPL`:** the repo builds and both test harnesses run. Nothing else. Half a day.

**Import (backend):** none. Nothing v1 has can be *run* by a scaffold. `ruff.toml` is generic (TAKE) and comes
with the isort `known-first-party` list shrunk — the three v1 packages it names (`jarvis_app_protocol`,
`jarvis_agent_protocol`, `jarvis_stub_agent`) are all D1 casualties or have no v2 counterpart. The three
orthogonal `tools/` scripts (`frame_stats`, `generate_icon_art`, `make_launcher_icon`) are untouched by every
delta and come whenever they are wanted.

**Import (Android) — theme and assets, the one exception `IMPL` grants.** They are needed by whichever screen
lands first, they couple to nothing, and they give the app its own face on day one:
- `ui/theme/{Color,Theme,Type}.kt` — the `JarvisColors` composition-local (`ARCH §9` names this mechanism and makes it binding), the light scheme, the `sp` type scale over the bundled variable font (§2.8).
- `res/values/{colors,themes}.xml`, `res/font/nunito_sans.ttf`, the mipmaps. **`themes.xml` arrives minus its launch theme**, which needs `core-splashscreen` and the startup routing that calls it → M1. `res/values/strings.xml` does **not** come at all: it is 60-odd strings of onboarding and sign-in copy, which lands with the screens (M1).
- Both manifests + `debug/res/xml/network_security_config.xml` (cleartext to loopback, debug only — release stays TLS-only, `ARCH §4`; §2.9).
- The root Gradle files. `gradle/libs.versions.toml` carries **only what Stage 0 compiles** — Room, okhttp, nav, DataStore, serialization and their test doubles re-enter with the milestone that references them. (WorkManager, Paging 3, a markdown library, Coil, Firebase and `okhttp-eventsource` exist in **neither** repo — confirmed by grep — and arrive with M2/M2.5/M4/A4.)

**Adapt**
- `.github/workflows/ci.yml` — the lint → test shape is TAKE. The install lines lose `-e ./spec/agent_protocol -e ./stub_agent` (D1), and **the schema-drift step does not come yet**: it has nothing to export until A1 supplies models. The Android job likewise drops `assembleRelease` — R8 has nothing to shrink in an empty app.
- `applicationId` / `namespace` — v1's embeds a username (`com.‹username›.jarvis`), which never goes into git. Renamed to a neutral reverse-DNS on the way across; free now, an uninstall-and-reinstall once the app is on a phone.
- `MainActivity.kt` — v1's is splash-gating, `singleTask` pairing-link consumption and mark-flight orchestration over a live `AppContainer`, none of which exists yet. Stage 0's is an empty themed activity plus **StrictMode in debug** (the one quality-bar gap the audit found). The real one lands at M1.

**Fresh**
- `backend/` package skeleton and `pyproject.toml`. **Not** an adaptation of v1's: `httpx` was pulled in for `agent_client.py`'s outbound calls (D1) and does not survive as a runtime dependency; both protocol packages are gone. `backend/config.{example,dev}.yaml` are 100% built around the `agents:` list and do not come either.
- A real `conftest.py`. v1's is 100% DROP — every fixture that matters builds an `AgentClient` / `AgentConfig(base_url, shared_secret)`, which is the boundary v2 inverts. Only the *shape* carries over (temp SQLite per test, isolated app instance); the fixtures are authored new. This is the "test harness runs" half of Stage 0's bar.

**There is no strip.** M0's *"delete the data layer"* presupposed an in-place refactor. This is a fresh repo:
nothing is ever deleted, only *chosen*. `AppContainer.kt` is not deleted — it simply never arrives; its `by
lazy` DI-bag-over-Hilt idiom is worth re-creating at M1, and nothing else in it survives.

**Read first:** nothing. The reads that matter belong to the phases that write the code they warn about.

**Effort:** half a day, and honest about being half a day.

---

### A1 — Core store + client API + SSE

**Import**
- `auth/{passwords,tokens,throttle,ratelimit,__init__}.py` + `backend/tests/test_passwords.py` — **verbatim** (§2.1). argon2id params pinned (`time_cost=3, memory_cost=64MiB, parallelism=4`), the bounded-hash semaphore (`MAX_CONCURRENT_HASHES=2`) with its 40-thread × 64 MiB → 2.5 GB arithmetic already in its comments, `verify_dummy()` (closes the username-oracle timing gap), transparent hash upgrade on sign-in, 256-bit token + BLAKE2b-at-rest + `compare_digest`. 43 green tests.
- `auth/dependencies.py` — `require_device` / `AuthContext` / `auth_conn` **only**. Not `optional_device`: its only caller is the auth-optional health endpoint D16 kills.
- `messages/db.py:151-190` — `connect()` / `transaction()` / `init_db()` SQLite discipline (§2.2): `busy_timeout=5000` set **before** `journal_mode=WAL` (the order is load-bearing — switching to WAL takes a brief EXCLUSIVE lock, and a racing boot dies without the timeout already in place), `foreign_keys=ON` (A4's `ON DELETE CASCADE` needs it), `BEGIN IMMEDIATE` for writers. Schema-independent, and A1 is the first phase with a database to open.
- `errors.py` — `install_error_handlers` / `ApiException` / `_error_response`, and specifically `_SAFE_ERROR_KEYS` stripping Pydantic's `input` key (D15).
- `messages/db.py:274-291` `find_message_by_client_request` — in v1 a fallback once the 24 h idempotency row expires; **D2 deletes everything stacked above it, so this function *becomes* the entire idempotency mechanism** (§2.5).
- `messages/db.py:330-387` `get_page` — the `limit+1` has-more probe, since/before mutual exclusion, and the non-obvious rule that **`has_more` means different things for `since` vs `before`**. The best-preserved logic in the backend (ADAPT below).
- `routes/messages.py:35-40` — connection-per-request generator, schema-independent.
- `cli.py` — **the whole thing lands here**, shell and commands together (§2.4). A CLI with no commands is a shell nothing can run.
- `spec/export_schemas.py` + its CI `--check` drift gate (§2.3) — A1 is where models first exist to export.
- `spec/.../endpoints.py` `UserInfo`; `spec/.../messages.py:35` `Role = Literal["user","assistant"]` — **TAKE as values.** With `system` cut from v2, v1's two-value enum is now exactly right and needs no change.
- `spec/.../ids.py` `new_ulid()` + the `d_` `DeviceId` pattern — D7's veto **does not reach device ids**; keep the generator, delete only the `msg_` path.
- Tests: `tests/test_cli.py` (TAKE — doesn't touch `agents`/`AgentConfig`). `tests/test_history.py` (373 lines) is the **best-preserved test file in the repo** — its cursor-pagination semantics are a direct template for A1's tests; 3 tests DROP with D16's lost `last_message_id` anchor.
- **Not `schema_guard.py`** (§2.2) — dropped outright. A schema change is a wipe-and-recreate; there is no version to stamp and nothing to bump. Its concurrency lesson goes to A7, not here.

**Adapt**
- `auth/db.py` — `fcm_token` moves out entirely to A4's `push_registrations` table (D17). **`expires_at` is dropped, and so is the branch in `dependencies.py` that reads it** (§2.1 — a column never written, for a feature that does not exist). **`disabled_at` and `set_user_disabled()` are dropped too** — account disable/enable is deferred, not merely unbuilt (`ARCH §10`); this hub is single-user, so there is nobody to disable, and device-level cutoff still exists via `revoke-device`. Device-id minting stays a prefixed ULID (D7).
- `routes/auth.py` — `signin`→`login`, `signout`→`logout` (D17); drop `agent_id`/`agent_name` from `SignInResponse` (D11); drop `fcm_token` from the request body (D17). Client-IP derivation changes premise (D22): trust `X-Forwarded-For` **only** when `tailscale-funnel-request: ?1` is present, else the peer address — v1's "nothing untrusted is co-tenant" justification dies with the split container. **Do not "fix"** `def signin` being sync (§2.1 caveat 3). **Drop the `disabled_at` check and the `account_disabled` error** — same deferral (`ARCH §10`).
- `config.py` — keep the skeleton (`extra="forbid"` discipline, storage-path pattern, `public_base_url` for `print-qr`); strip `AgentConfig` and the whole `agents` list on the way in (D1/D11) rather than importing and later deleting. `MIN_CLIENT_VERSION` does not come — DROP as code, and see §3 for the question that leaves open.
- `errors.py` — nest the body under `"error"`, stop the 422→400 remap (v2 wants field-level 422s), move `retry_after_s` from a header into the body (D15). `tests/test_errors.py` builds its own inline app and ports as-is; **`test_validation_errors_never_echo_the_submitted_input` must not lose fidelity.**
- `messages/db.py:330-387` `get_page` — strip ULID resolution (D7: cursors are already ints), strip `agent_id` scoping (D11).
- `routes/messages.py:247-295` `get_messages` — same two strips. The handler shape maps directly onto `GET /v1/messages?since_id|before_id&limit`.
- `pairing.py` — `pairing_url(base_url, agent_id, agent_name)` → `pairing_url(base_url)` (D11). `tests/{test_config,test_cli_info_qr,test_pairing}.py` — the agent-shaped half dies with `AgentConfig`; the rest ports. **Not imported: `tools/make_pairing_qr.py`** — verified to take an opaque URL string, not to call `pairing.pairing_url()`, so D11 does not reach it either way, but it does not come across regardless: it is the branded/printed-card PNG tool (opencv-python + numpy + Pillow, plus a hand-drawn emblem asset that never crossed to v2), deferred (`ARCH §10`). `print-qr`'s scannable QR renders via `segno` instead, and that part does ship at A1.3d.
- `backend/pyproject.toml` — drop `jarvis-agent-protocol` (D1); re-justify `httpx` as test-only.
- `.github/workflows/ci.yml` — the schema-drift step joins the pipeline here.
- Contract models, in `spec/.../`: `SignInRequest`/`SignInResponse` (D17 rename + D11 field drop) · `SendMessageForm` (**bigger than a rename** — D4 renames `client_request_id`→`client_msg_id` and adds `client_ts`, and **D14 changes the transport itself**, from a multipart form with inline attachment parts to a plain JSON POST. The `attachment_ids` field D14 replaces it with does **not** arrive here: it lands at A3 with the `attachments` table and the upload endpoints, since a hub with nowhere to put the bytes can only refuse the id — `IMPL A3`) · `MessagesPage` (`has_more` survives; cursors become ints — D7) · `HealthResponse` (D16: drop five fields; `protocol_version`→`contract_version`) · `ApiError` (D15: nest under `"error"`) · `ids.py` `ClientRequestId`→`ClientMsgId`, same UUIDv4 pattern (§2.5).
- `spec/.../messages.py` `LenientMessageAdapter` / `UnknownMessage` — D6's named exception: a callable `Discriminator` routing an unrecognised tag to a `Tag`-annotated catch-all. **Re-aimed from message-level to block-level** for the unknown-block chip. Tested and working (`test_one_unknown_kind_does_not_sink_a_history_page`).

**Fresh**
- The tables A1 actually reads: `users`, `devices`, `messages` (D2/D4/D6/D7/D10/D11/D21). The rest of `IMPL:47`'s old list now lands with the phase that reads it — `bot_updates` → A2, `attachments` → A3, `push_registrations` → A4, `apps` → A6, `messages_fts` → M6.
- The SSE hub: per-connection asyncio queues, 15 s keepalive, `GET /v1/events`. v1's only SSE is the *response body* of `POST /v1/messages` (D3); there is no standing, agent-independent stream to adapt from, and `message_created` / `message_updated` have no v1 counterpart at all (D21). **Collapsing v1's two chained SSE hops into v2's long-poll + independent stream is not a refactor of v1's code; it is a different graph.**
- `POST /v1/messages` as a plain POST returning the created row (D3's transport flip).
- `app.py` — cheaper to write fresh than edit down: everything it wires (`agent_clients` dict, `active_runs`, the lifespan drain built around it) is D1/D2 dead weight.
- `routes/health.py` — every field it returns is individually vetoed (D16). Endpoint name and role survive; no code does.
- The contract **models** as shapes. Only field-level facts survive (the caps, the `Role` enum, the lenient-decode pattern) — not the shapes.
- `MAX_REQUEST_BYTES` as a safety valve above the attachment cap (`IMPL A1`). v1's flat 100 MB is a *different* posture, not a value to copy.

**Read first — one of these is a bug the new code can inherit**
- `messages/db.py:82-98` — idempotency uniqueness must be a **database constraint, not a convention**: v1 shipped it as a convention with a 24 h TTL purge, and a next-day retry duplicated a message under one key. `client_msg_id UNIQUE` + retention-forever closes it structurally — *only if the constraint is actually declared*.
- `messages/db.py:1-24` — the `seq`-not-`message_id` ordering discipline, with the measured number: **49.7% inversions on same-millisecond ULID pairs**. D7 makes this structural; the docstring explains why it must stay that way.
- `spec/tests/test_app_protocol.py:109-156` — the ULID-non-sortability pin, with a *"do NOT fix this by adding a sleep"* comment on the negative assertion. Read before anyone re-adds a client-visible sortable string id anywhere in v2.
- `errors.py:79-83,87` — the `input`-key strip, and why field-level 422s make it matter more, not less.
- `routes/messages.py:70-73` — the direct ancestor of *"at least one of text/attachments/blocks must be present"*. The check was already fought for once.
- `interactions.py:7-9` — **strict inbound, lenient outbound.** The same asymmetry `ARCH §5` states independently.

**Effort: ~40% of fresh.** The "boring but easy to get subtly wrong" majority of the phase is already written,
and this number now has to cover the shared backend infrastructure too (SQLite discipline, the `errors`
machinery, `export_schemas`, the CLI, the `config` skeleton) — all of which is import-and-wire rather than
design. A1's own remaining work is auth wiring (imported, low-risk), every contract model (fresh), and the SSE
hub (fresh).

---

### A2 — Bot API + fake agent

**Import / Adapt: none.** Confirmed: no long-poll, no `offset`, no `bot_updates` anywhere in v1 (grep over
`backend/` returns nothing). D1 inverts the whole direction this phase assumes.

The agent boundary is **14 files, zero survivors**, recorded individually so nobody goes looking:
`agent_client.py` · `stub_agent/jarvis_stub_agent/{agent,__init__}.py` · `stub_agent/pyproject.toml` ·
`spec/agent_protocol/jarvis_agent_protocol/{__init__,confirmations,events,info,proactive,run}.py` · its
`schemas/*.json` (8) and `examples/*.json` (5) · `spec/agent_protocol/pyproject.toml` ·
`spec/tests/test_agent_protocol.py` · `backend/tests/test_agent_client.py`. Not because it is broken (21 tests
pass) but because D1 inverts the direction the entire subsystem assumes. `proactive.py`, `confirmations.py` and
the interactions route were **never wired up at all** — a spec'd-but-unbuilt module is a DROP, not a starting
point.

**Fresh:** the `bot_updates` table (created here — A1 no longer carries it), hanging `GET /bot/v1/updates`
(`asyncio.Condition`), ack-by-offset (acked rows deleted), bot send +
PATCH, `/bot/v1/events` relay, `/bot/v1/commands`, `AGENT_TOKEN` generation (32 random bytes, CLI-minted, never
logged — §2.4), and `scripts/fake_agent.py` in full (echo, demo confirmation, tool chips, slow-turn mode,
markdown torture-test message, command declarations).

**`fake_agent.py` inherits no code from `stub_agent/`** — transport, auth direction and framing are all inverted
(server → long-poll client). It inherits three design decisions and nothing else:

**Read first**
- `stub_agent/.../agent.py`'s **`STUB_THINK_DELAY` knob** — already `IMPL A2`'s required slow-turn mode. An instant echo bot answers before the ✓✓ can be distinguished from the reply, so concurrency bugs are invisible and the tick test passes vacuously. Copy the shape, not the code.
- `agent.py:82-102` — the **keyword-triggered demo-content pattern**: one small fixture exercising several code paths without branching sprawl. Model `fake_agent`'s bundle on this.
- `spec/agent_protocol/.../events.py`'s **"producer sends the minimum, receiver enriches"** split — it independently validates the Bot API design (agent posts `{text, blocks?}`; the hub stamps `id` / `created_at` / `delivered_at`).

**Effort: 100% of fresh** — and undercosted at a glance: `AGENT_TOKEN` generation is net-new CLI work, not a
port of v1's config-file secret.

---

### A3 — Attachments + voice

**Import (values only):** `spec/.../endpoints.py:19-35` — `MAX_ATTACHMENT_BYTES = 50 MB` and the **mime
allowlist**. v2 reached both independently (`ARCH §4`), so they are settled numbers rather than open questions
(D14). Note the two that do **not** transfer as values: v1's `MAX_ATTACHMENTS_PER_MESSAGE = 10` is a hub-side
count cap that `IMPL A3` now requires on its own terms, and v1's flat `MAX_REQUEST_BYTES = 100 MB` is a
*different posture* from `IMPL A1`'s safety valve sized just above the attachment cap. Take the numbers as
corroboration, not as configuration.

**Adapt:** none. The multipart-with-inline-attachment-parts transport (`endpoints.py:80-93`) is replaced
outright by pre-upload-then-reference; no shape survives.

**Fresh:** the `attachments` table and the contract's `attachment_ids` / `attachments[]` fields (both created
here, not at A1 — a hub with nowhere to store bytes could only refuse the id it was handed).
`POST /v1/attachments` streaming straight to disk (never buffered — this is the phase the
single-worker rule was written for), `GET /v1/attachments/{id}` with device-token auth, the disk-store layout,
`duration_ms` passthrough.

**Read first:** `routes/messages.py:52-57` — the literal `400 "Attachments are not supported yet (M3)."` stub.
It confirms attachments were designed for and never built; there is no partial implementation to find.

**Effort: ~90% of fresh.** Only values survive; every line of upload and fetch code is new.

---

### A4 — Push

**Import / Adapt: none.** Confirmed: no Firebase dependency anywhere in the v1 APK. The only traces are a
`devices.fcm_token TEXT -- NULL until M5` column that is never written to (D17), and spec'd-but-unbuilt
`FcmData` models that are the **wrong shape even as a starting point** (D21: v1's push is content-bearing —
`preview` / `kind` / `deep_link` / `agent_id`, plus an optional `FcmNotification{title, body}` — where v2's is
a data-only `{"type": "sync"}` tickle whose body is derived client-side).

**Fresh:** the `PushSender` interface, `NoopSender` / `FcmSender` / `NtfySender`, the Firebase project setup
itself (an afternoon of external-console work, not code), the `push_registrations` table with `ON DELETE
CASCADE` off `devices`, the `message_created`-but-not-`role:"user"` filter, high-priority delivery.

**Read first:** `spec/.../fcm.py`, as a **negative** example — its content-bearing shape is exactly what not to
reach for when the data-only tickle feels under-specified.

**Effort: 100% of fresh, confirmed.**

---

### A5 — Actions

**Import / Adapt: none as code.** `POST /v1/messages/{id}/interactions` was never mounted in `app.py` (D12), and
the interaction-as-run-start design (`RunInteraction`) exists only inside the D2 machinery this plan deletes.

**Fresh:** `POST /v1/actions`, hub re-validation against the *current* block state (stale/expired → error
envelope + current state, so the app can re-render), `block_kind` stamping on the bot update.

**Read first**
- `spec/.../interactions.py:7-9` — *"server is strict here; leniency is only for server→client traffic,"* the same strict-inbound / lenient-outbound asymmetry `ARCH §5` restates independently. Confirms the design instinct; supplies no code.
- `spec/agent_protocol/.../confirmations.py` — v1's considered answers on the surface `ARCH §7` names as the phishing target: `expires_in_seconds: int = 300` (an agent-set TTL) and expiry as a **first-class outcome** rather than an inference. v2 puts expiry in Track B's store (D13), so this is prior art for *how long*, not *who*. The rest of the file is DROP.

**Effort: 100% of fresh for the code.** The design conversation has real precedent; the build does not.

---

### A6 — Apps registry + query relay

**Import / Adapt: none.** `spec/data_apis/` is empty by design — one `README.md`, no implementation.

**Fresh:** everything — the `apps` table (created here), `app_query` enqueue,
`/bot/v1/apps/{id}/results` await-with-timeout, the manifest registration surface.

**Read first:** `spec/data_apis/README.md` — not a spec but a forward pointer (`ARCH §9` already says the
sub-apps design is *"worth reading rather than reinventing"* when this stage arrives). It defers itself; there
is nothing to extract yet.

**Effort: 100% of fresh, confirmed.**

---

### A7 — Ready for continuous development *(gates MVP-done)*

**Import / Adapt: none directly usable.** `schema_guard.py` is the closest relative and it solves a *different*
problem — refuse to boot on a mismatch, rather than carry a schema forward — and it is a DROP (§2.2). Its one
migration-shaped function, `adopt_unstamped`, is a bridge for a pre-guard v1 database; no v2 database can ever
be in that state, so carrying it forward would be dead code on arrival, which is exactly what `ARCH §7c`
forbids.

v1's `MIN_CLIENT_VERSION` (`config.py:22`, surfaced on `/v1/health`) is the closest relative of this phase's
*staleness tripwire*, and it is a **DROP for a structural reason worth keeping**: it made the **hub** track
client release numbers. v2's hash of the generated contract makes the hub publish a fact about *itself* only,
and — having no ordering — cannot be turned into the compatibility ramp `ARCH §7c` forbids.

**Fresh:** the migration tool, baselined against whatever A1–A6 have accumulated by the time this phase runs
(per `IMPL`: *"nothing accrues in the meantime"*); the client-side comparison of `contract_version`; and a
one-command redeploy of hub and agent together.

**Read first:** `schema_guard.py:140-148` and
`test_concurrent_processes_can_init_the_same_fresh_database` — 8 real processes over 6 rounds, pinning that
create-and-stamp must happen inside **one `BEGIN IMMEDIATE` transaction**, learned from a real race where two
booting workers made the guard refuse a brand-new database. **Apply-and-record-a-migration is the same shape.**
It is the best-earned lesson in the backend, and it is the only thing that survives the file.

**Effort: 100% of fresh.** No v1 migration tool ever existed; v1's whole story was wipe-and-recreate, which is
the posture this phase exists to retire.

---

### A-deploy *(runs in parallel with the phases above)*

**Import:** `docs/DEPLOYMENT.md`'s **systemd unit** — `NoNewPrivileges`, `PrivateTmp`, `ProtectSystem=strict`,
`ProtectHome`, non-root user — the loopback bind, the Funnel publish flow, and the implicit one-worker default
(v1 pins no `--workers` flag). TAKE: re-verify, don't re-earn (§2.7). **Do not carry `--forwarded-allow-ips
127.0.0.1`** — v1 pinned it so uvicorn would supply the client IP from a trusted loopback peer; v2 needs the
opposite (uvicorn's proxy-header trust OFF), because the app itself must be the sole authority deciding when
`X-Forwarded-For` is trustworthy (`ARCH §6`; A1.3c's rate limiter is defeated otherwise). REJECT that one flag,
TAKE the rest.

**Adapt:** the **topology itself**. The hub moves to its own sibling LXC (D22) rather than sharing the agent's
host, so the runbook's prose arguing that co-tenancy was safe has to be **rewritten, not just its diagram** —
the premise (`routes/auth.py:40-42`'s *"nothing untrusted is co-tenant here"*) no longer holds, and it is load-
bearing in live auth code. The co-tenant stub-agent unit disappears. And the **Bot API is now public over the
same Funnel port** — an exposure v1 never had (`ARCH §7` accepts it; `ARCH §10` proposes closing it).

**Fresh:** the vzdump backup-job entry and the restore drill for the new split LXC.

**Read first:** `docs/DEPLOYMENT.md:14-41` — the **three off-tailnet measurements** (§2.7). Funnel does not
buffer SSE (~929 ms event spacing, measured); Funnel overwrites a forged `X-Forwarded-For`; one hostname
resolves two ways with different headers per path. **The first is the single assumption v2's whole design
collapses without — re-verify it on the new split topology rather than assuming it carries.**

**Effort: ~20% of fresh.** The unit file and the Funnel mechanics transfer almost verbatim; the new work is the
split-container security argument and a fresh backup/restore drill.

---

### M1 — Onboarding + account surface

**Import**
- `data/session/SecureTokenStore.kt` — `KeystoreTokenStore`: a 256-bit AES-GCM key in `AndroidKeyStore`, IV + ciphertext in DataStore, a decrypt failure resolving to `null` rather than a crash (§2.9). **`IMPL M1` specifies this as if from scratch — it is already built**, correctly, with the same stated rationale. No unit test exists (Keystore resists unit-testing), so hold it to a read rather than to a green suite.
- The onboarding flow shape (welcome → connect-url → confirm → verify → sign-in), and the **mandatory confirm-before-credential-entry screen** — *"a payload can name ANY host"* — a real security property `IMPL`'s own text does not name. Keep it deliberately, not by accident.
- No in-app QR scanner (`JarvisNavHost.kt:87-89` — the phone's own camera scans; the deep link lands on confirm) and the `jarvisapp://` intent filter + `singleTask` launch — already built exactly as `IMPL M1` asks.
- `domain/RetryCountdown.kt` (v2 still wants the 429 countdown — `ARCH §5`), `domain/UrlValidator.kt` (manual URL entry remains the pairing fallback), `data/network/Connectivity.kt` (generic; its real consumer is M5's action-path preflight — D9). All zero-delta TAKEs.
- The screens: `ui/components/*` · `ui/menu/{AppsEmptyState,MenuPanelScreen,MenuViewModel}.kt` · `ui/onboarding/connect/{ConnectConfirmScreen,ConnectConfirmViewModel,ConnectUrlScreen}.kt` · `ui/onboarding/signin/{SignInScreen,SignInViewModel}.kt` · `ui/onboarding/welcome/WelcomeScreen.kt` · `res/values/strings.xml`. **`MenuViewModel` and `ConnectConfirmScreen` are already D11-clean** — the audit checked the field lists rather than trusting the grep (§2.8). (Actual landing distributed the components across slices by first-consumer, and split `strings.xml` per screen; the sheet's phase-level list is the *what*, not the ordering — that lives in `IMPL`/`docs/plans/m1.md`.) **`ui/splash/MarkFlight.kt` does NOT land in M1 → M2** (the flight has no chat top bar to fly into; M1.5's splash-gating uses only `installSplashScreen()` + the static mark).
- Tests: `SignInViewModelTest.kt` — no assertion touches an agent field. (**`MessageTimeTest` is NOT M1** — the `MessageTime` util it exercises is a chat-surface concern → M2.)
- `AppContainer.kt`'s `by lazy` DI-bag-over-Hilt **idiom** (not its content: every type it wires is rebuilt by D1–D18, zero surviving lines).

**Adapt**
- `data/session/SessionRepository.kt` — **the ordering logic is the salvage**: write-new-before-revoke-old; clear the cache only on a genuine *identity* change, not on every re-auth; capture-previous-before-overwrite so a crash mid-swap cannot strand a half-state. Arrives with a 5-case suite including hostile-pairing-link protection. Strip `agentId`/`agentName` (D11).
- `data/session/ConnectionStore.kt` — drop `agentId`/`agentName`; keep `baseUrl`/`userId`/`displayName`/`deviceId` (D11).
- `data/connect/ConnectPayload.kt` — strip the agent params from the deep link, keep `base_url` (D11).
- `data/connect/ConnectResult.kt` — the `Ok`/`NotJarvis`/`Unreachable`/`Timeout`/`Offline` taxonomy survives. **`AgentDown` has no v2 counterpart** — D1 kills the hub→agent health call that produced it, so "hub up, agent down" is not a state the client can observe (liveness is deferred, `ARCH §10`).
- `data/connect/HealthApi.kt` — the call shape survives; the type it decodes does not (D16). `data/connect/HealthModels.kt` is a **DROP**: six of its eight fields are vetoed by name.
- `data/auth/{AuthApi,AuthModels}.kt` — route renames (D17); `fcmToken` leaves the request, agent fields leave the response (D11).
- `data/auth/SignInResult.kt` — the mapping rules (generic 401, 429→countdown, 503→busy) match `ARCH §5` closely and port near-verbatim in logic — but **D15 moves `retry_after_s` from an HTTP header into the nested error body**, so the plumbing feeding it changes. **Drop the `account_disabled` branch** — account disable/enable is deferred (`ARCH §10`), the hub never produces that error code, and the client has nothing to map it from.
- `data/network/{NetworkOutcome,JsonHttp}.kt` — the sealed outcome hierarchy is untouched; `ApiError` nesting changes (D15). `JsonHttp` and `HttpClientFactory.create` are TAKE; **`HttpClientFactory.streaming` is DROP** (D3 kills the reason it exists — M2 uses `okhttp-eventsource`).
- `ui/onboarding/connect/ConnectVerifyScreen.kt` — D16 rules this ADAPT, not DROP: the endpoint survives in name and role. The 4-way error taxonomy + tailored copy is a strong TAKE-the-shape; the `AgentDown` branch is DROP.
- `ui/onboarding/connect/ConnectViewModel.kt` — the verify/retry/hold-across-rotation control flow is TAKE; `verified()`'s mapping off the agent fields is gutted, and `Verified` shrinks to `{baseUrl}` (the app hardcodes "Jarvis"). Its test, and `StartDestinationTest`, assert the doomed agent fields (D11/D16) — the fake-API-and-assert-transition *pattern* survives.
- `ui/navigation/{Destinations,JarvisNavHost}.kt` — `agentId`/`agentName` are threaded through three `navigate()` calls and three destinations (D11). The route **graph** is exactly `IMPL M1`'s flow — TAKE the shape.
- `MainActivity.kt` — splash-gating and `singleTask` pairing-link consumption: TAKE, zero protocol coupling; retyped against this milestone's container. **The mark-flight orchestration is stripped → M2** (no chat top bar to fly into); M1's `MainActivity` also gains a `runCatching` guard so a corrupt session store degrades to Welcome rather than crashing the first frame.
- `res/values/themes.xml`'s launch theme (`Theme.JarvisApp.Starting`) and the `androidx.core:core-splashscreen` dependency behind it — deliberately **not** taken at Stage 0, because `installSplashScreen()`'s only caller is the startup routing this milestone builds. Carry v1's two notes with it: never set `windowSplashScreenAnimatedIcon` (the platform default renders the mark on its 240 dp canvas, which the welcome screen matches), and the splash background must equal the Compose background or the cold start flashes.
- Quality bars, as these files land: `MenuPanelScreen`'s 44 dp back button → ≥ 48 dp (§2.8).

**Fresh:** nothing structural. This milestone is unusually salvage-heavy.

**Effort: ~25% of fresh — the biggest Android win in the plan.** `SecureTokenStore` is untouched by any delta;
the whole onboarding flow is TAKE-the-shape or field-strip-only.

---

### M2 — Plain chat

**Import: none as code.** D2/D3/D7/D8/D9/D18 land on `data/chat/` and `data/cache/` simultaneously, and nothing
in `data/chat/` survives. The chat **screen** comes over (below); the data layer beneath it does not.

**Adapt**
- `data/session/SessionRepository.kt` — **re-acquire the message cache here** (deferred from `IMPL M1.3`).
  M1.3 imported it *without* the `messageCache` constructor argument and *without* the identity-based
  cache-wipe (`sameIdentity` guard + `messageCache.clear()` on a sign-in switch, and `clear()` on
  sign-out) — there was no cache to clear before M2. Re-add both when `MessageCache` lands: signing in as
  a different `(server, account)` must wipe the previous thread, and sign-out must wipe everything
  including unsent rows. `SessionSwitchTest` asserted nothing about the cache, so this arrives untested
  from M1 — **add the cache-clear assertions with this change** (a different account → cache cleared; a
  re-sign-in as the same identity → cache kept).
- `data/cache/MessageCache.kt` — **the strongest single piece of client salvage** (§2.5 / D18). `adoptLocked`'s rule — *same client-minted id ⇒ same message; adopt the canonical id; never insert a duplicate* — **is `ARCH §5`'s *Send-reconciliation* paragraph, already built and already tested against 13 adversarial non-sorting-id cases.** The one-Mutex-serializes-every-writer discipline and the FAILED-survives-every-wipe invariant carry forward. **Delete the `position`/arrival-order counter entirely** — D7 retires the whole reason it exists, not merely its name. Rename `client_request_id`→`client_msg_id`. Feed it via a Paging 3 `PagingSource`, not the hand-rolled window.
- `data/cache/MessageDao.kt` — keep the *"nothing here orders by `serverId`"* discipline in its comments; it needs int ids, a now-valid `ORDER BY id` (D7), and a `PagingSource`-shaped query set.
- `data/cache/CachedMessage.kt` — `serverId` String→Int (D7); `payloadJson` → text/blocks/attachments (D4). **D8 is a meaning change, not a rename:** v1's third state is *failure*; v2's is *delivery*. `FAILED` survives only for hub **rejections** — offline now queues (D9).
- `data/cache/ChatDatabase.kt` — `fallbackToDestructiveMigration(dropAllTables = true)` **stays** (`ARCH §7c`: *"Room never gets migrations, in development or after"*), but its *justification* is rewritten: v1's was "the server is the source of truth"; v2's is "Room is the source of truth for read state and drafts, and a wipe costs `last_read_id` and a seconds-wide outbox window — named and accepted." Same code, different reason, and the reason is what a reader will check it against. Drop the 5000-row ceiling and 500-row trim (superseded by Paging 3).
- `data/chat/HistoryApi.kt` — `page()` survives with int cursors (D7). **`anchor()` is DROP** — D16 removes the `last_message_id` field it reads. Worth knowing this cost the common sync case its zero-row-fetch optimisation: an accepted regression (D16), not a bug to rediscover.
- `data/model/Message.kt` — **`Role` (USER/ASSISTANT) is a TAKE-in-place**: with `system` cut from v2, v1's enum needs no change. Everything else changes: `id` String→Int (D7), agent/thread stripped (D11), `schemaVersion` gone (D6), `kind`+`payload` → `text`+`blocks[]`+`attachments[]` (D4/D5).
- `data/model/MessageCodec.kt` — D6's unknown-kind fallback re-aimed from message to **block** level. It carries a **live landmine, not just a lesson** — see *Read first*.
- `ui/chat/ChatScreen.kt` — the reverse-layout / sticky-pill / landscape-keyboard logic is real engineering and is TAKE. The hand-rolled scroll-threshold pagination is what Paging 3 replaces (D18); `onNewestSeen()` posts to the endpoint D10 deletes.
- `ui/splash/MarkFlight.kt` — **lands here, not at M1.5** (deferred from `IMPL M1.5`): it is the flight
  of the splash mark into the chat top bar, and there is no chat top bar before M2. On the way in, **drop
  its `SPLASH_MARK_CANVAS` declaration** — M1.2 already extracted that constant to `ui/splash/SplashMark.kt`;
  reference the existing one rather than redeclaring it in the same package.
- `ui/chat/ChatComponents.kt` — top bar / `MessageRow` / `DayDivider` are §2.8 keeps. **Drop the
  `MARK_CANVAS` / `TOP_BAR_START_PADDING` / `TOP_BAR_TITLE_SIZE` declarations** — M1.4 extracted those to
  `ui/components/TopBarMetrics.kt` so the menu header and the chat top bar share one source; import them
  from there (the menu already does). `SendFailedFooter`'s *"no retry, ever"* is D9's *message* side, which v2 reverses: the footer's **logic** inverts, its **visual** survives. `WorkingChip`'s visual is TAKE-the-shape for M7; its plumbing (a per-send stream) is DROP.
- `ui/chat/ChatInputBar.kt` — §2.10's honest-UX exemplar, no protocol coupling. Fix its 38 dp send button on the way in.
- `ui/chat/ChatViewModel.kt` — **the heaviest file in the subsystem.** `dispatch()` / `Transient.reduce(ChatEvent)` drives a per-send SSE stream: pure D2/D3, gone entirely. `renderable()`'s `"[unsupported message: $kind]"` is **D6's chip in embryo** — DROP as written (message-level `kind` is gone, D4), READ as a pattern, re-aimed to block level for M5. `onNewestSeen()`→`markRead()` is a server POST D10 kills. `retry()` reusing the client id is D9's *action*-path survivor — DROP on the message path (the outbox retries). `sendState` is D8: a different third state, not a rename.
- Tests: `ThreadRowsTest` is a TAKE.

**Fresh:** Paging 3 wiring (`RemoteMediator` / `PagingSource`), the WorkManager outbox, an `okhttp-eventsource`
client for the standing `/v1/events` connection, and the three-tick delivery-state logic tied to
`message_updated`. All four are net-new dependencies or net-new mechanisms.

**Read first**
- `data/chat/ChatRepository.kt`'s `sync()` / `catchUp()` / `loadOlder()` / `recoverFromLostAnchor()` (18 tests) — **the highest-value READ on the client, and the easiest to skip**, because the file looks like an obvious rewrite target. It is a fully-worked answer to a problem **v2 still has**: telling *"nothing happened since I last looked"* apart from *"the server's history was rebuilt out from under me"* — which both read as a null anchor and **were once conflated**. Read it **before** designing M2's Paging 3 `RemoteMediator`, not after. (Its `send()` and `markRead()` are DROP — D3, D10.)
- `data/model/MessageCodec.kt`'s `strOrNull` docstring — **`JsonNull.content` is the 4-character *string* `"null"`, not Kotlin `null`**, so every assistant reply once shared one `client_request_id` and silently merged into a single cache row. `MessageCodecContractTest` decodes the *spec's own* canonical examples, which is what caught it. **This bug class recurs the moment a block-level decoder is hand-written the same way.**
- `data/cache/ChatDatabase.kt`'s `PRAGMA incremental_vacuum` bug — `execSQL` throws on any statement returning rows. It bricked the app silently until the first bulk delete, then permanently on every cold start.
- `spec/tests/test_examples.py`'s docstring — **a user message is the only kind carrying a non-null `client_request_id`**, and the client's whole reconciliation rule turns on telling that apart from an assistant's explicit `null`.

**Effort: ~85% of fresh — the costliest client milestone.** Nothing in `data/chat/` survives as code. What
transfers is *design certainty*: `adoptLocked` **is** `ARCH §5`'s send-reconciliation paragraph, already built
and tested.

---

### M2.5 — Rich text + bidi

**Import:** `ui/richtext/MessageDirection.kt` (§2.6) — per-message direction by the Unicode first-strong-character
rule, iterating **code points** rather than UTF-16 chars so surrogate-pair emoji don't derail it, scoped
correctly to *content* direction only. `IMPL M2.5` names it as a keep. v2 asks for slightly more (code blocks
always LTR, table cells per-cell) — a TAKE that gets **extended**, not rewritten. 8 green tests, and the kind of
code that is easy to get subtly wrong from scratch.

**Adapt:** none as code.

**Fresh:** the markdown renderer itself, in full. `ui/richtext/RichText.kt`'s **body** is a DROP — it is a bare
Compose `Text(...)` whose own KDoc says the renderer is future work, and no markdown library is a dependency in
v1 (grep confirms). What survives is `RichText.kt`'s **role**: one component every block's prose already routes
through, direction resolved before rendering. **That architecture is real, every v1 call site already uses it,
and this milestone writes the renderer into a socket that already exists.**

**Read first:** `RichText.kt`'s KDoc, which points at the dead `format` field (D19) — it confirms the renderer
was designed for and never built. Nothing partial to find.

**Effort: ~60% of fresh.** The bidi resolver is free; the renderer's *placement* is already correct; only the
body needs writing.

---

### M3 — Chat surface polish

**Import:** `ui/chat/{MessageTime,ThreadRows}.kt` (day pills) — **already imported in M2** alongside Paging 3, not here; the zero-delta TAKE happened early, with `ThreadRowsTest` and `MessageTimeTest`. Listed here only to record that M3 no longer owns it.

**Adapt**
- `ui/chat/ChatScreen.kt` (M3.1) — this phase adds `before_id` backfill triggers on top of M2's Paging 3. `onNewestSeen()`'s POST to the server read-marker is DROP (D10 deletes the endpoint it posts to); it is re-aimed at the Room write.
- `ui/chat/ChatComponents.kt`'s hamburger (M3.2) — 42 dp → ≥ 48 dp (§2.8).

**Fresh**
- **The entire unread model** (`ARCH §6c`, M3.1) — `last_read_id` in Room, the divider snapshotted on entering the chat, the jump-FAB with its unread count, never-auto-scroll-past-unread. **v1 has zero unread UI**: no divider, no jump-FAB, no `last_read_id` anywhere on the client (D21) — confirmed by reading the chat UI tree. This is a new build, not a salvage, despite day pills sitting right next to it, and it is the single biggest item in the phase.
- **The `/` slash menu** (M3.2), populated from `GET /v1/commands` — v1 deliberately never built it (`ChatInputBar.kt:52-53`).
- **The long-press message menu** (Copy + Share, M3.2) — confirmed absent by grep: no `combinedClickable` / `DropdownMenu` / `ContextMenu` on any message row.

**Read first**
- `routes/read.py:42-49` and `messages/db.py:600-618` — the read-marker **monotonicity rule** (*"the marker never moves backwards… a device that lost the race learns where the marker really is"*), which `ARCH §6c` restates as `max(last_read_id, id)` for Room. **The invariant moved storage location; it did not change.** `backend/tests/test_read.py` holds three of these as executable examples — a good template for the Room DAO tests (D10).
- `ChatInputBar.kt:52-53` — the same honest-UX discipline that deferred the slash menu in v1 should govern `IMPL M3`'s own open question (when does the menu refresh after the agent re-declares its commands?).

**Effort: ~90% of fresh** — not the ~100% a glance suggests. Day pills and `ThreadRows` are a genuine
zero-delta TAKE; everything else here is new.

---

### M4 — Attachments + voice (client)

**Import / Adapt: none.** v1 shipped **zero** attachment or voice UI, deliberately — `ChatInputBar.kt:44-53`:
*"no `+` and no mic… this project does not ship affordances that do nothing."*

**Fresh:** everything — Coil with an auth interceptor, MediaRecorder OGG/Opus, Media3 playback, inline-by-kind
rendering (image / audio player / file chip), the `+` sheet (Photo Picker / SAF / camera capture),
tap-to-record voice notes, Save to device, the fullscreen image viewer.

**Read first:** `ChatInputBar.kt:44-53`'s *"no affordances that do nothing"* rule (§2.10) — **the same
discipline governs this milestone's own open decision** (what the client does with the bytes: cache policy,
streaming vs download-before-view, offline viewability). A tap that appears to do nothing while a 40 MB file
downloads is exactly the failure that rule exists to prevent.

**Effort: 100% of fresh, confirmed.** The only prior art (caps and mime) already landed at A3.

---

### M5 — Widgets

**Import: none as code.** The interaction route was never mounted (D12), and confirmation resolution was a
dedicated bidirectional protocol with no PATCH-shaped analogue (D13).

**Adapt**
- `spec/.../widgets.py` `CardPayload` — a near-1:1 prose match to v2's `card` block (`ARCH §5`). `image_url` becomes an attachment id (D14). It gains **no version field** (D6).
- `Action` / `ChoiceOption` — `id`→`action_id`; `link` vetoed (D5, deep links deferred). `ChoiceOption` becomes the element shape of `buttons.options`. **`destructive` is not vetoed** — it is one of this milestone's two open decisions (below).
- `ConfirmationPayload` — `callback_id` survives verbatim; `description` is vetoed by name (D5). It gains `state: null|confirmed|cancelled|expired`, which has **no v1 model to adapt from** (D13).
- `ui/chat/ChatViewModel.kt`'s `renderable()` → `"[unsupported message: $kind]"` fallback — DROP as written (message-level `kind` is gone), but its **pattern is exactly D6's "Update the app to see this" chip**, re-aimed to block level.
- `data/chat/MessagesApi.kt`'s offline connectivity preflight (`if (!connectivity.isOnline())`, never touching the network) — DROP on the message path (D9 reverses it to a queue), **TAKE as pattern** for the action path, which keeps v1's fail-fast rule exactly. This is `ARCH §4`'s asymmetry, and v1 already wrote the half that survives.

**Fresh:** the blocks renderer (routing every block's prose through M2.5's text renderer), the action-POST
client, local form-draft persistence until submit, and the whole `message_updated` → selected-and-locked
re-render mechanism.

**The two open contract decisions this phase forces** (`IMPL M5` owns them; this is the prior art, not the
answer):
- **`form`'s field taxonomy.** v1 has a complete one, and it is tested: `spec/.../widgets.py:125-155` — `FormFieldType = Literal["text","number","select","toggle","date","time"]`; `FormField{id, label, type, required, placeholder, options, default}`; `options` required for `select` and meaningless otherwise; `default: Any` deliberately untyped, its runtime type following `type`, with renderers coercing per type. Verified against a real *"log a workout set"* example. **M5 cannot build the renderer without inventing something — read this before inventing it blind.**
- **The destructive-styling signal.** v1: `Action.destructive: bool = False` (`widgets.py:64`) and `ConfirmationPayload.destructive: bool = True` (`widgets.py:167`) — *assume dangerous unless told otherwise.* **That default is an argument, not just a value:** it says the failure of forgetting the flag should be an over-warning, never an under-warning. v2 currently carries no danger affordance at all, and `ARCH §7` names this exact surface as the phishing target.

**Read first:** `spec/.../interactions.py:7-9` — strict inbound, lenient outbound (same note as A5).

**Effort: 100% of fresh for the renderer code.** Both open decisions have considered v1 precedent, which
shortens the design conversation without shortening the build.

---

### M-push *(after A4, last MVP milestone)*

**Import / Adapt: none.** Confirmed by grep: no notification code anywhere in v1 beyond a single comment
referring to *"the FCM that never arrived."* Designed for, never touched.

**Fresh:** everything — the `POST_NOTIFICATIONS` request flow, the one `messages` channel, `setGroup`
collapsing, in-app suppression, and the notification body built via M2.5's markdown-to-plain-text strip.

**Read first:** nothing v1-specific — and that is worth saying plainly rather than leaving someone to look. The
one governing rule (*notifications never write read state*) is `ARCH §6c`'s own, not a v1 lesson.

**Effort: 100% of fresh, confirmed.**

---

### Post-MVP — M6, M7, M8, M9, M10, M11, M12, M13

| Milestone | Salvage | Read first | Effort |
|---|---|---|---|
| **M6 — Search + starred** | **None.** No FTS5, no `MATCH`, no search route in `backend/`; no starred concept in the Android tree (D21). **This milestone now builds the hub half too** — the `messages_fts` table, its triggers, and `GET /v1/search` (`IMPL M6`), which A1 no longer carries | `ChatComponents.kt:171-173` — v1 explicitly declines to show a search box over a partial index. An honest-UX absence (§2.10), not an oversight | 100% fresh, **plus a migration**: M6 is post-A7, so creating the index is a migration + a one-time FTS5 `rebuild` to backfill the messages A1–A6 accumulated |
| **M7 — Streaming chips** | `ChatComponents.kt`'s **`WorkingChip`**: its **visual** (shape, animation) is TAKE-the-shape; its **plumbing** is DROP — it was built around a per-send stream (D3) and must be re-wired to the ephemeral events on the standing `/v1/events` | v1's SSE handling in `ChatViewModel` — event names `status\|tool_call\|tool_result\|message\|done\|error`, **none of which exist in v2's catalog**. Useful only as *"what a chip-driving reducer looks like in shape"*; nothing transfers by name | Mostly fresh; the chip's visual is the one carryover. The *"Jarvis is thinking"* indicator is a design conversation as much as a build (`IMPL M7`) |
| **M8 — Apps** | **None.** `spec/data_apis/` is empty by design | `ui/menu/AppsEmptyState.kt` (imported at M1) as the honest-UX template for what this replaces; `spec/data_apis/README.md` as a forward pointer with nothing to extract yet | 100% fresh |
| **M9 — Settings + dark theme** | The theming **mechanism** — `JarvisColors` via `staticCompositionLocalOf`, imported at Stage 0 — is a genuine **swap target**, and it is one *specifically because* the quality-bar audit found **0 hardcoded-colour violations** across the whole UI tree (§2.8). The dark **values** are not salvage | `Theme.kt:87-94` — *"deliberately not hand-tuned — do not treat these values as the dark palette."* There is no dark-palette design to recover, only a stand-in to replace | Mostly fresh (the Settings screen; v1 has none). The theme swap is close to free, and MVP is what paid for it |
| **M10 — Notification polish** | **None** — no notification code exists in v1 | Nothing v1-specific | 100% fresh |
| **M11 — OS integrations** | **None** — confirmed by grep: no `ACTION_SEND`, no `TileService`, no `RemoteInput` anywhere | Nothing v1-specific | 100% fresh |
| **M12 — Video playback** | **None** — v1 never rendered any media inline (D21); the file-chip fallback it would replace is itself M4's fresh work | Nothing v1-specific | 100% fresh |
| **M13 — Message provenance** | **None.** v1's `role` enum (`user\|assistant`) and the total absence of any automated-vs-authored distinction on either channel confirm there is nothing to adapt from — **this is new ground in both repos**, not just v2 | Nothing v1-specific | 100% fresh |

---

## Appendix — a note on v1's own diagnosis

`jarvis_app/docs/11-BACKEND-REDESIGN.md` ("the backend is a channel, not a runtime") independently reaches a
large part of v2's design: it proposes **demoting the run**, moving to **proactive-first delivery**, and it
specifies *"the send contract: three states, and the two ticks"* — D2, D3 and D8 of this list. It also records
that **the nine widget kinds have no producer** and that **Jarvis does not stream and never has** — which is why
v1's client only ever implemented `text` (D5).

It is **an uncommitted file with no code behind it** (`git status` reports it staged-and-modified; `git log --
docs/11-BACKEND-REDESIGN.md` is empty; every backend module still drives runs). It establishes **no deltas** and
is cited nowhere above as evidence. It is listed here for one reason: **v2 is not a repudiation of v1 — it is
the design v1 had already talked itself into, built on a transport that makes it possible.** Anyone reading v1's
code will meet a lot of very carefully-reasoned run machinery, and should know that v1's own authors had already
concluded it was the wrong shape.
