# PROVENANCE_DRAFT — per-phase "Starts from" for the v2 build

**What this is.** SALVAGE.md turned into build instructions: for every phase in JARVIS_APP_IMPL.md
(plus the new Stage 0), what to import from v1 (`jarvis_app`), what to adapt and how, what has to
be written from nothing, what to read first, and a rough effort fraction. Verdicts below inherit
SALVAGE.md's TAKE/ADAPT/DROP/READ calls; §0's corrections and the D1–D22 veto rules are load-bearing
and cited by number. Where SALVAGE and a fresh read of v1 code disagreed, it's flagged inline.

**Reading order note.** Stage 0 now exists as a phase in JARVIS_APP_IMPL.md, and **IMPL's Stage 0
is the one that governs** — it is the build spec; this file is scaffolding (CLAUDE.md's authority
table). This section was written against an earlier, much larger Stage 0 and has been cut back to
match: IMPL shrank it to *a scaffold and nothing else*, on the rule that **nothing is imported into
a phase that the phase cannot immediately run**. M0 ("Audit & strip") is still dissolved — but into
the *milestones*, not into Stage 0; see the M0 section for the line-by-line accounting.

**No host identifiers appear below** (C6) — v1's config/deployment paths are named, not their values.

---

## Stage 0 — Scaffold *(precedes A1)*

**Scope, per IMPL:** the repo builds and both test harnesses run. Nothing else. Half a day.

The earlier draft of this section imported the SQLite discipline, `errors.py`, `config.py`, the
`cli.py` shell, `export_schemas.py`, `schema_guard.py` and the whole ~30-file Android UI layer here.
**That is no longer the plan, and the reason is the point:** an import that no phase in flight can
run is not salvage, it is ballast — a large, half-wired blob nothing tests, which is precisely how
salvaged code rots into a new design unnoticed. Every one of those files has now been moved to *the
phase that consumes it* (A1 for the backend infrastructure, M1/M2/M3 for the screens), where someone
is actually looking at it and running it. `schema_guard.py` is not moved but **dropped** — C4.

**A file arrives in the phase that runs it.** That is the whole rule this section now obeys.

### Backend

**Import:** none. Nothing v1 has can be *run* by a scaffold.

**Adapt**
- `ruff.toml` — generic (TAKE); only the isort `known-first-party` list changes, and it shrinks: the
  three v1 packages it names (`jarvis_app_protocol`, `jarvis_agent_protocol`, `jarvis_stub_agent`)
  are all D1 casualties or have no v2 counterpart.
- `.github/workflows/ci.yml` — the lint → test shape is TAKE. The install lines lose
  `-e ./spec/agent_protocol -e ./stub_agent` (D1), and **the schema-drift step does not come yet**:
  it has nothing to export until A1 supplies models, and IMPL puts the exporter and its `--check`
  gate in that phase for exactly that reason. The Android job likewise drops `assembleRelease` here
  — R8 has nothing to shrink in an empty app, and a release build that proves nothing is ceremony.

**Fresh**
- `backend/` package skeleton and `pyproject.toml`. Not an adaptation of v1's: `httpx` was pulled in
  for `agent_client.py`'s **outbound** calls (D1) and does not survive as a runtime dependency, and
  both protocol packages are gone.
- A real `conftest.py`. v1's is 100% DROP — every fixture that matters builds an
  `AgentClient`/`AgentConfig(base_url, shared_secret)`, which is the boundary v2 inverts. The
  *shape* (temp SQLite per test, isolated app instance) is the only thing that carries over, and the
  fixtures are authored new. This is the "test harness runs" half of Stage 0's bar, and the one
  backend item with no v1 body behind it.

**Read first:** nothing. The reads that matter (`db.py`'s ordering discipline, `errors.py`'s
`input`-key strip, `schema_guard`'s one-transaction race) belong to the phases that write the code
they warn about — A1 and A7.

### Android

**There is no strip.** M0's "delete the data layer" instruction presupposed an in-place refactor of
v1. This is a fresh repo: nothing is ever deleted here, only *chosen*. The strip is a non-event, and
the audit that came with it is re-homed onto the files themselves, as they land (below).

**Import — theme and assets, the one exception IMPL grants.** They are needed by whichever screen
lands first, they couple to nothing, and they give the app its own face on day one:
- `ui/theme/{Color,Theme,Type}.kt` — the `JarvisColors` composition-local (`ARCH §9` names this
  mechanism and makes it binding), the light scheme, the `sp` type scale over the bundled variable
  font.
- `res/values/{colors,themes}.xml`, `res/font/nunito_sans.ttf`, the mipmaps — the window background
  and the launcher icon. **`themes.xml` arrives minus its launch theme**, which needs
  `core-splashscreen` and the startup routing that calls it → M1. `res/values/strings.xml` does
  **not** come at all: it is 60-odd strings of onboarding and sign-in copy, which is screen copy,
  not theme. It lands with the screens (M1).
- Both manifests + `debug/res/xml/network_security_config.xml` (cleartext to loopback, debug only —
  release stays TLS-only, `ARCH §4`).
- The root Gradle files. `gradle/libs.versions.toml` carries **only what Stage 0 compiles** — Room,
  okhttp, nav, DataStore, serialization and their test doubles re-enter with the milestone that
  references them. (And, per IMPL: WorkManager, Paging 3, a markdown library, Coil, Firebase and
  `okhttp-eventsource` exist in neither repo and arrive with M2/M2.5/M4/A4.)

**Adapt**
- `applicationId` / `namespace` — v1's embeds a username (`com.‹username›.jarvis`), which never goes
  into git (C6, and the global rule). Renamed to a neutral reverse-DNS on the way across; free now,
  an uninstall-and-reinstall once the app is on a phone.
- `MainActivity.kt` — v1's is splash-gating, `singleTask` pairing-link consumption and mark-flight
  orchestration over a live `AppContainer`, none of which exists yet. Stage 0's is an empty themed
  activity plus StrictMode in debug. **The real one is imported at M1**, with the session repository
  and nav graph that give it something to gate on.

**Fresh:** nothing structural. An empty activity and a StrictMode block.

**Deferred out of here, deliberately** — each to the milestone that first renders it, which is when
the quality bars are actually checkable against a running screen:
- `ui/navigation/{Destinations,JarvisNavHost}.kt` (agent-field strip, D11), `ui/components/*`,
  `ui/onboarding/*`, `ui/menu/*`, `ui/splash/MarkFlight.kt`, `domain/{RetryCountdown,UrlValidator}.kt`,
  `AppContainer.kt`'s `by lazy` DI idiom → **M1**.
- `ui/chat/*`, `data/network/Connectivity.kt` → **M2** (and Connectivity's real consumer is M5's
  action-path preflight — D9).
- `ui/richtext/MessageDirection.kt` → **M2.5**.
- The audit's three touch-target violations (`ChatInputBar`'s 38 dp send button, `ChatComponents`'
  42 dp hamburger, `MenuPanelScreen`'s 44 dp back button) → fixed **as those files land**, per IMPL's
  *"the bars apply to imported files at the moment they are imported"*. The 42 hardcoded-`fontSize`
  uses across 17 files are correctly in `sp` (cosmetic, not an accessibility bug) and are not a
  blocker for any milestone.

**Effort:** half a day, and honest about being half a day.

---

## Backend phases

### A1 — Core store + client API + SSE

**Import**
- `backend/jarvis_app_backend/auth/{passwords.py,tokens.py,throttle.py,ratelimit.py,__init__.py}` +
  `backend/tests/test_passwords.py` — verbatim (§2.1). argon2id params pinned (`time_cost=3,
  memory_cost=64MiB, parallelism=4`), the bounded-hash semaphore (`MAX_CONCURRENT_HASHES=2`) with
  its 40-thread×64MiB→2.5GB arithmetic, `verify_dummy()` (closes the username-oracle timing gap),
  transparent hash upgrade on sign-in, 256-bit token + BLAKE2b-at-rest + `compare_digest`. These are
  single-phase (A1 only per SALVAGE's own "Feeds" column) so they're imported here, not in Stage 0.
- `auth/dependencies.py` — `require_device`/`AuthContext`/`auth_conn` only. **Not** `optional_device`
  — its only caller is the auth-optional health endpoint D16 kills.
- `messages/db.py:330-387` `get_page` — the `limit+1` has-more probe, since/before mutual exclusion,
  and the asymmetric has-more-means-different-things-for-since-vs-before rule (ADAPT, see below).
- `messages/db.py:274-291` `find_message_by_client_request` — in v1 this is a fallback once the 24h
  idempotency row expires; D2 deletes everything stacked above it, so this function **becomes** the
  entire idempotency mechanism — ARCH §5's "idempotent replay returns the existing row" is a direct
  call to it (§2.6).
- `routes/messages.py:35-40` — connection-per-request generator, schema-independent.
- `tools/make_pairing_qr.py` — verified to take an opaque URL string, not call `pairing.pairing_url()`
  directly, so D11 doesn't reach it.
- `cli.py` — **the whole thing lands here**, shell and commands together: the entry-point/subcommand
  dispatch skeleton, the password-**prompted**-never-`argv` discipline ("a password on the command
  line lands in shell history and, while the process runs, in `ps` output"), and the domain
  subcommands `user create`/`user list`/`user reset-password`/`user disable`/`device list`/
  `device revoke --all-for-user`/`info qr`. The shell was going to be staged at Stage 0; it isn't —
  a CLI with no commands is a shell nothing can run.
- `messages/db.py:151-190` — `connect()`/`transaction()`/`init_db()` SQLite discipline:
  `busy_timeout=5000` set **before** `journal_mode=WAL` (the order is load-bearing — switching to WAL
  takes a brief EXCLUSIVE lock, and a racing boot dies without the timeout already in place),
  `foreign_keys=ON` (A4's `ON DELETE CASCADE` needs it), `BEGIN IMMEDIATE` for writers.
  Schema-independent, and A1 is the first phase with a database to open.
- `errors.py` — `install_error_handlers`/`ApiException`/`_error_response`, and specifically
  `_SAFE_ERROR_KEYS` stripping Pydantic's `input` key (D15: it echoes the submitted value — for a
  "missing field" error that is the whole request body, password included).
- `spec/export_schemas.py`'s mechanism + its CI `--check` drift gate (§2.4) — A1 is where models
  first exist to export, which is why IMPL puts the exporter and the gate in this phase.
- **Not `schema_guard.py`** — dropped outright (C4). A schema change is a wipe-and-recreate; there is
  no version to stamp and nothing to bump.

**Adapt**
- `auth/db.py` — `fcm_token` column moves out entirely to A4's `push_registrations` table (D17).
  `expires_at` column dropped (C5 — dead field, no guest mode planned). Device-id minting is an open
  call: v1 mints `device_id = new_ulid("d_")` from the package D1 drops wholesale, but §4.9-E1
  argues D7's veto doesn't reach device ids (they never sort or paginate) — decide whether to keep a
  prefixed-ULID device id (`ids.py`'s `DeviceId`/`new_ulid` pattern, TAKE) or make it an integer too.
- `routes/auth.py` — `signin`→`login`, `signout`→`logout`; drop `agent_id`/`agent_name` from
  `SignInResponse` (D11); drop `fcm_token` from the request body (D17). Client-IP derivation changes
  premise (D22): trust `X-Forwarded-For` only when `tailscale-funnel-request: ?1` is present, else
  peer address — v1's "nothing untrusted is co-tenant" justification dies with the split container.
  **Do not** "fix" `def signin` being sync — deliberate (§2.1 caveat 2), Starlette threadpools it.
- `config.py` — the skeleton (`extra="forbid"` discipline, storage-path pattern, `public_base_url`),
  with `AgentConfig` and the `agents` list stripped on the way in (D1/D11) rather than imported and
  later deleted. `MIN_CLIENT_VERSION` is left out pending §3.2/§4.9-E6's ruling.
- `errors.py` — nest the body under `"error"`, stop the
  422→400 remap (v2 wants field-level 422s), move `retry_after_s` from a header into the body (D15).
- `messages/db.py:330-387` `get_page` — strip ULID resolution (D7: cursors are already ints), strip
  `agent_id` scoping (D11).
- `routes/messages.py:247-295` `get_messages` handler — same two strips.
- `pairing.py` — `pairing_url(base_url, agent_id, agent_name)` → `pairing_url(base_url)` (D11).
- `spec/.../endpoints.py` models: `SignInRequest`/`SignInResponse` (rename + drop agent fields),
  `SendMessageForm` (bigger than a rename — D4 renames `client_request_id`→`client_msg_id`, adds
  `client_ts`, and D14 changes the transport from multipart-with-inline-attachments to plain JSON
  referencing pre-uploaded `attachment_ids`), `MessagesPage` (cursors become ints), `HealthResponse`
  (drop 5 fields, `protocol_version`→`contract_version`), `ApiError` (nest under `"error"`).
- `spec/.../messages.py` `LenientMessageAdapter`/`UnknownMessage` pattern (D6's named exception) —
  re-aimed from message-level unknown-`kind` fallback to **block**-level for the unknown-block chip.
- `spec/.../widgets.py` `CardPayload` — keeps its prose 1:1 (D5); `image_url` becomes an attachment
  id (D14); it gains **no** per-block `v` (the SALVAGE text implying one is stale, per the inventory).
- `spec/.../widgets.py` `ConfirmationPayload` — `callback_id` survives verbatim; `description` and
  `destructive` are vetoed by name (D5); gains `state: null|confirmed|cancelled|expired`, which has
  no v1 model (D13).
- `spec/.../widgets.py` `Action`/`ChoiceOption` — `id`→`action_id`; `link` vetoed (D5, deep links
  deferred); `destructive` is **not** vetoed on a card action per §4.9-E3 (open ruling — a styling
  flag, not a place a question can live).
- `spec/.../ids.py` `ClientRequestId` → `ClientMsgId`, same UUIDv4 pattern (§2.6 rename).

**Fresh**
- `messages`, `messages_fts` (FTS5 triggers), `bot_updates`, `attachments`, `push_registrations`,
  `apps` tables — none of these exist in v1 (D2/D4/D6/D7/D10/D11/D21).
- SSE hub: per-connection asyncio queues, 15s keepalive, `GET /v1/events` — v1's only SSE is the
  *response body* of `POST /v1/messages` (D3); there is no standing, agent-independent stream to
  adapt from. `message_created`/`message_updated` events have no v1 counterpart at all (D21).
- `POST /v1/messages` as a plain POST returning the created row (D3's transport flip).
- `app.py` — cheaper to write fresh than edit down; everything it wires (`agent_clients` dict,
  `active_runs`) is D1/D2 dead weight (explicit call in SALVAGE §4.4).
- `routes/health.py` — DROP as code (every field individually vetoed by D16); unauthenticated,
  `contract_version`-reporting, no agent call.
- The `role` enum's `system` value — v1's is `user|assistant` only (TAKE-in-place per §3.6, since
  v2 dropping `system` would make it exactly right); ARCH §5 currently widens it to add `system`
  with no stated producer (§3.6 flags this as an unresolved hole inherited into this phase).

**Read first**
- `messages/db.py:1-24` — the `seq`-not-`message_id` ordering discipline, with the measured number
  (49.7% inversions on same-millisecond ULID pairs). D7 makes this structural; read why it must stay
  that way even though the ULID is gone.
- `messages/db.py:82-98` — idempotency uniqueness must be a **database constraint**, not a
  convention: v1 shipped it as a convention and a 24h TTL purge let a next-day retry duplicate a
  message under one key. `client_msg_id UNIQUE` + retention-forever structurally closes this, but
  only if the constraint is actually declared.
- `errors.py:79-83,87` — the `input`-key strip, and why it matters more, not less, once 422s carry
  field-level detail.
- `routes/messages.py:70-73` — direct ancestor of "at least one of text/attachments/blocks must be
  present"; the check was already fought for once.
- `spec/tests/test_app_protocol.py:109-156` — the ULID-non-sortability pin, with a "do NOT fix this
  by adding a sleep" comment on the negative assertion. Read before anyone re-adds a client-visible
  sortable string id anywhere in v2.

**Effort:** ~40% of fresh, per SALVAGE's own count — and that number now has to cover the shared
backend infrastructure too (SQLite discipline, `errors` machinery, `export_schemas`, the CLI, the
`config` skeleton), which an earlier draft staged at Stage 0 and IMPL moved here: this is the first
phase that can *run* any of it. All of it is import-and-wire rather than design. A1's own remaining
work is auth wiring (imported, low-risk) plus every contract model (100% fresh — the
model *shapes* save nothing, only field-level facts like caps and the `LenientMessageAdapter`
pattern do) plus the SSE hub and bot-adjacent plumbing (fresh). `app.py` and `routes/health.py` are
cheaper to write than edit down.

---

### A2 — Bot API + fake agent

**Import:** none. Confirmed: no long-poll, no `offset`, no `bot_updates` anywhere in v1 (grep over
`backend/` returns nothing) — D1 inverts the whole direction this phase assumes.

**Adapt:** none — `cli.py`'s shell (imported at A1) gets a new `AGENT_TOKEN` subcommand, but the
command itself is new content on old plumbing, not an adaptation of an existing command.

**Fresh:** hanging `GET /bot/v1/updates` (asyncio.Condition), ack-by-offset (acked rows deleted),
bot send + PATCH, `/bot/v1/events` relay, `/bot/v1/commands`, `AGENT_TOKEN` generation (32 random
bytes, CLI-generated, never logged — v1's `shared_secret` was operator-typed into YAML, a materially
different threat model), `scripts/fake_agent.py` in full (echo, demo confirmation, tool chips,
slow-turn mode, markdown torture-test message, command declarations).

**Read first**
- `stub_agent/jarvis_stub_agent/agent.py`'s `STUB_THINK_DELAY` knob — an instant echo bot makes
  ✓✓-vs-reply concurrency bugs invisible; A2's slow-turn mode is this idea, not this code.
- `agent.py:82-102` — the keyword-triggered demo-content pattern: one small fixture exercising
  several code paths without branching sprawl. Model `fake_agent.py`'s bundle on this shape.
- `spec/agent_protocol/jarvis_agent_protocol/events.py`'s "producer sends the minimum, receiver
  enriches" split — independently validates the Bot API design (agent posts `{text, blocks?}`, hub
  stamps `id`/`created_at`/`delivered_at`).

**Effort:** 100% of fresh, confirmed — and undercosted in the plan as written: `AGENT_TOKEN`
generation is net-new CLI work the plan doesn't call out separately, not a port of v1's config-file
secret.

---

### A3 — Attachments + voice

**Import (values only):** `spec/.../endpoints.py:19-35` — `MAX_ATTACHMENT_BYTES = 50 MB` and the
mime allowlist match v2's independently-reached numbers (D14: "settled numbers, not open
questions"). **Not fully carried:** `MAX_ATTACHMENTS_PER_MESSAGE = 10` is stated in v2 only as a
*client-side* composer limit (`IMPL M4`), and `MAX_REQUEST_BYTES = 100 MB` has no v2 mention at
all — §4.9-E7 flags this as the missing hub-side bound, and it's the one a single-worker hub most
needs (ten 50 MB attachments is a 500 MB request).

**Adapt:** none — the multipart-with-inline-attachment-parts transport (`spec/.../endpoints.py:80-93`)
is replaced outright by pre-upload-then-reference; no shape survives.

**Fresh:** `POST /v1/attachments` streaming straight to disk (never buffered — this is the phase the
single-worker rule was written for), `GET /v1/attachments/{id}` fetch with device-token auth, disk
store layout, `duration_ms` passthrough.

**Read first:** `routes/messages.py:52-57` — the literal `400 "Attachments are not supported yet
(M3)."` stub. Confirms attachments were designed for but never built in v1; there is no partial
implementation to find.

**Effort:** ~90% of fresh. Only two of four v1 caps are settled numbers; every line of upload/fetch
code is new. The "100% fresh" framing in the milestone table undercounts the value-only salvage
(worth naming even though it barely moves the code-effort number) and misses that the **hub-side**
count and total-request caps still need deciding (§4.9-E7) — not just the client-side one IMPL M4
already states.

---

### A4 — Push

**Import / Adapt:** none. Confirmed: no Firebase dependency anywhere in the v1 APK; the only trace
is a `devices.fcm_token TEXT -- NULL until M5` column that's never written to, and spec'd-but-unbuilt
`FcmData` models that are the **wrong shape** even as a starting point (D21: v1's push is
content-bearing — `preview`/`kind`/`deep_link`/`agent_id` — where v2's is a data-only `{"type":
"sync"}` tickle).

**Fresh:** `PushSender` interface, `NoopSender`/`FcmSender`/`NtfySender`, the Firebase project setup
itself (an afternoon of external-console work, not code), `push_registrations` table with
`ON DELETE CASCADE` off `devices`, the `message_created`-but-not-`role:"user"` filter, high-priority
delivery.

**Read first:** `spec/.../fcm.py` — read as a **negative** example: its content-bearing shape is
exactly what not to reach for when the data-only tickle feels under-specified.

**Effort:** 100% of fresh, confirmed.

---

### A5 — Actions

**Import / Adapt:** none as code — `POST /v1/messages/{id}/interactions` was never mounted in
`app.py`, and the interaction-as-run-start design (`RunInteraction`) only existed inside the D2
machinery this plan already deletes.

**Fresh:** `POST /v1/actions`, hub re-validation against current block state (stale/expired → error
envelope + current state), `block_kind` stamping on the bot update.

**Read first**
- `spec/.../interactions.py:7-9` — "server is strict here; leniency is only for server→client
  traffic," the same strict-inbound/lenient-outbound asymmetry ARCH §5 restates independently.
  Confirms the design instinct; supplies no code.
- `spec/agent_protocol/.../confirmations.py` — v1's considered answer to the two questions §3.4/
  §4.9-E8 leave open for this surface: `expires_in_seconds: int = 300` (agent-set TTL) and
  `ConfirmationPayload.destructive: bool = True` (assume dangerous unless told otherwise, against
  `Action.destructive: bool = False`). Not portable code — the whole subsystem it lives in is DROP
  under D13 — but it's the prior art the open decision should start from.

**Effort:** 100% of fresh for the code. The design conversation for the two open fields (`form`
taxonomy is M5's problem, TTL/`destructive` is this phase's) has real precedent even though the
code doesn't.

---

### A6 — Apps registry + query relay

**Import / Adapt:** none. `spec/data_apis/` is empty by design (one `README.md`, no implementation).

**Fresh:** everything — `app_query` enqueue, `/bot/v1/apps/{id}/results` await-with-timeout, the
manifest registration surface.

**Read first:** `spec/data_apis/README.md` — not a spec, a forward pointer ("worth reading rather
than reinventing" when this stage arrives). It defers itself; nothing to extract from it yet.

**Effort:** 100% of fresh, confirmed.

---

### A7 — Hub migrations *(gates MVP-done)*

**Import / Adapt:** none directly usable. `schema_guard.py`'s stamping pattern is the closest
relative but solves a different problem (refuse to boot on a mismatch, not carry a schema forward),
and its one migration-shaped piece (`adopt_unstamped`) is dropped outright (C4/§4.9-E4) rather than
carried into this phase — it is a bridge for a pre-guard v1 database, and no v2 database can ever be
in that state.

**Fresh:** the migration tool itself, baselined against whatever A1–A6 have accumulated by the time
this phase runs (per IMPL: "nothing accrues in the meantime").

**Read first:** `schema_guard.py`'s 8-process/6-round concurrent-boot test — the lesson that
create-and-stamp (and by extension, apply-and-record-a-migration) must happen inside one
`BEGIN IMMEDIATE` transaction, learned from a real race between two booting workers.

**Effort:** 100% of fresh — no v1 migration tool ever existed; v1's whole story here was
wipe-and-recreate (C4), which is exactly the posture this phase exists to retire.

---

### A-deploy *(runs in parallel with the phases above)*

**Import:** `docs/DEPLOYMENT.md`'s systemd unit — `NoNewPrivileges`, `PrivateTmp`,
`ProtectSystem=strict`, `ProtectHome`, non-root user — loopback bind, Funnel publish flow, and the
implicit one-worker default (v1 pins no `--workers` flag). TAKE: re-verify, don't re-earn (§2.8).

**Adapt:** the topology itself. The hub moves to its **own** sibling LXC (D22) rather than sharing
the agent's host; the runbook prose arguing co-tenancy was safe has to be **rewritten**, not just
its diagram, because the premise (`routes/auth.py:40-42`'s "nothing untrusted is co-tenant here")
no longer holds. The Bot API is also now public over the same Funnel port — an exposure v1 never
had (§2.8, ARCH §7/§10).

**Fresh:** the vzdump backup-job entry and restore drill for the new (split) LXC.

**Read first:** `docs/DEPLOYMENT.md`'s three off-tailnet measurements — Funnel does not buffer SSE
(~929 ms event spacing, measured); Funnel overwrites a forged `X-Forwarded-For`; one hostname
resolves two ways with different headers per path. The first is the single assumption v2's whole
SSE design collapses without — re-verify it on the new split topology, don't assume it still holds.

**Effort:** ~20% of fresh — the unit file and Funnel mechanics transfer almost verbatim; the new
work is the split-container security argument and a fresh backup/restore drill.

---

## Android milestones

### M0 — dissolved into the milestones

M0's two stated actions were "inventory the existing app; keep theme/screens/components" and "delete
networking + old backend bindings". Both are gone as a *phase*, and not into Stage 0: **there is no
strip** (this is a fresh repo — nothing is deleted, only chosen), and the screens land with the
milestones that run them. What survives of M0 is its inventory, which is this document. Cross-check
against what M0 was scoped to find, to confirm nothing is lost:

| M0 finding | Where it landed |
|---|---|
| `AppContainer.kt` deleted wholesale | Nowhere — there is nothing to delete. Its `by lazy` DI-bag idiom is re-created at M1 |
| ~30 zero-delta UI/theme files (§2.9) | Split: theme + assets at Stage 0; every screen with the milestone that renders it (M1/M2/M2.5/M3) |
| `Destinations`/`JarvisNavHost` need a field-strip | **M1** — the strip is trivial, but a nav graph with no screens behind it runs nothing |
| `ConnectViewModel`/`ConnectVerifyScreen` need surgery | **M1** — needs its data layer to mean anything |
| `ChatViewModel` needs surgery | **M2** — needs Room/Paging 3/outbox |
| Quality-bar audit: 0 hardcoded-colour violations | Confirmed by the audit; nothing to fix, ever |
| Quality-bar audit: 42 hardcoded-`fontSize` violations/17 files | Flagged, not fixed — correctly in `sp`, so cosmetic, not an accessibility bug. Left to whichever milestone next touches each file |
| Quality-bar audit: 3 touch-target violations | Fixed **as those three files land** (M1's menu, M2's chat) — per IMPL, the bars apply to a file at the moment it is imported |
| StrictMode absent | **Stage 0** — wired into debug builds |
| Landscape already handled deliberately | Confirmed; nothing to do |

Nothing from the old M0 scope is unaccounted for. The change from the earlier draft is *when*, not
*whether*: the audit's fixes ride with the files rather than in a sweep of a phase that runs none of
them.

---

### M1 — Onboarding + account surface

**Import**
- `data/session/SecureTokenStore.kt` — `KeystoreTokenStore`: 256-bit AES-GCM key in
  `AndroidKeyStore`, IV+ciphertext in DataStore, decrypt failure → `null` (never a crash). §2.10:
  `IMPL M1` specifies this as if from scratch — it's already built, correctly, with the same
  stated rationale (not `EncryptedSharedPreferences`, not `androidx.security-crypto`).
- The onboarding flow shape (welcome → connect-url → confirm → verify → sign-in) and the mandatory
  confirm-before-credential-entry screen ("a payload can name ANY host") — a real security property
  IMPL's own text doesn't name explicitly; keep it deliberately, not by accident.
- No in-app QR scanner (`ui/navigation/JarvisNavHost.kt:87-89` — the phone's own camera scans; the
  deep link lands on confirm) and the `jarvisapp://` intent filter + `singleTask` launch — already
  built exactly as `IMPL M1` asks for it.

**Adapt**
- `data/session/SessionRepository.kt` — the ordering logic is the salvage: write-new-before-
  revoke-old, clear cache only on identity change (not every re-auth), capture-previous-before-
  overwrite. Strip `agentId`/`agentName` (D11). Arrives with a 5-case test suite incl.
  hostile-pairing-link protection.
- `data/session/ConnectionStore.kt` — drop `agentId`/`agentName`, keep `baseUrl`/`userId`/
  `displayName`/`deviceId` (D11).
- `data/connect/ConnectPayload.kt` — strip agent params from the deep link, keep `base_url` (D11).
- `data/connect/ConnectResult.kt` — the `Ok`/`NotJarvis`/`Unreachable`/`Timeout`/`Offline` taxonomy
  survives; `AgentDown` has **no** v2 counterpart (D1 kills the hub→agent health call that produced
  it — liveness detection is deferred, ARCH §10).
- `data/connect/HealthApi.kt` — call shape survives; the decoded type doesn't (D16).
- `data/auth/AuthApi.kt`/`AuthModels.kt` — route renames (D17: `signin`→`login`), drop `fcmToken`
  from the request and agent fields from the response (D11).
- `data/auth/SignInResult.kt` — the mapping rules (generic 401, `account_disabled`, 429→countdown,
  503→busy) transfer near-verbatim in logic; the plumbing changes because `retry_after_s` moves
  from an HTTP header into the nested error body (D15).
- `data/network/JsonHttp.kt` — `JsonHttp` and `HttpClientFactory.create` are TAKE;
  `HttpClientFactory.streaming` is DROP (it exists solely to retime the client for a per-send SSE
  response — D3 kills the reason it exists; M2 uses `okhttp-eventsource` instead).
- `ui/onboarding/connect/ConnectVerifyScreen.kt` — the 4-way error taxonomy + tailored copy is a
  strong TAKE-the-shape; the `AgentDown` branch is DROP (no "agent down but hub up" state can exist
  under D1).
- `ui/onboarding/connect/ConnectViewModel.kt` — verify/retry/hold-across-rotation control flow is
  TAKE; `verified()`'s mapping off agent fields is gutted, `Verified` shrinks to `{baseUrl}`.
- `res/values/themes.xml`'s launch theme (`Theme.JarvisApp.Starting`, parent `Theme.SplashScreen`)
  and the `androidx.core:core-splashscreen` dependency behind it — deliberately **not** taken at
  Stage 0, because `installSplashScreen()`'s only caller is the startup routing below, and a splash
  gated on a condition nothing computes is a dependency nothing exercises. Keep the old app's note
  with it: never set `windowSplashScreenAnimatedIcon` (the platform default renders the mark on its
  240 dp canvas, which the welcome screen matches), and the splash background must equal the Compose
  background or the cold start flashes.
- `MainActivity.kt` (splash-gating, `singleTask` pairing-link consumption, mark-flight
  orchestration — zero protocol coupling, retyped against this milestone's container) and
  `Destinations`/`JarvisNavHost` (strip the `agentId`/`agentName` params threaded through three
  `navigate()` calls — D11). Stage 0 leaves an empty activity behind, not a stub of these: they
  arrive **here**, with the session repository that gives them something to gate on.

**Fresh:** none structural — this milestone is unusually salvage-heavy.

**Read first:** nothing beyond what's folded into the Adapt notes — this milestone's salvage is
mostly direct enough not to need separate reading.

**Effort:** ~25% of fresh, per SALVAGE — the biggest Android win in the plan. `SecureTokenStore` is
untouched by any delta; the whole onboarding flow is TAKE-the-shape or field-strip-only.

---

### M2 — Plain chat

**Import:** none as code — D2/D3/D7/D8/D9/D18 land on `data/chat/` and `data/cache/` simultaneously,
and nothing in `data/chat/` survives.

**Adapt**
- `data/cache/MessageCache.kt` (§2.6/D18, the strongest single piece of client salvage) —
  `adoptLocked`'s rule (same client-minted id ⇒ same message; adopt the canonical id; never insert a
  duplicate), the one-Mutex-serializes-every-writer discipline, and the FAILED-survives-every-wipe
  invariant all carry forward, tested against 13 adversarial non-sorting-id cases. **Delete** the
  `position`/arrival-order counter entirely — D7 retires the whole reason it existed, not just its
  name. Rename `client_request_id`→`client_msg_id`. Feed it via a Paging 3 `PagingSource`, not the
  hand-rolled window.
- `data/cache/MessageDao.kt` — same fate: keep the "nothing here orders by `serverId`" discipline;
  needs int ids, a now-valid `ORDER BY id` (D7), `PagingSource`-shaped queries.
- `data/cache/CachedMessage.kt` — `serverId` String→Int (D7); `payloadJson`→text/blocks/attachments
  (D4). **Meaning change, not a rename** (D8): v1's third state is *failure*; v2's is *delivery*.
  `FAILED` survives only for hub **rejections**; offline now queues via the outbox instead of
  failing (D9).
- `data/cache/ChatDatabase.kt` — `fallbackToDestructiveMigration(dropAllTables=true)` must go; Room
  is now the source of truth for read state and drafts. **This runs directly into §3.1/§4.9-E10's
  open hole — the migration story for the client store isn't decided anywhere in v2, and this file
  can't be finished without that decision.**
- `data/chat/HistoryApi.kt` — `page()` survives with int cursors (D7); `anchor()` is DROP (D16 kills
  the `last_message_id` field it read — worth knowing this cost the common sync case its
  zero-row-fetch optimization, an accepted regression, not a bug to rediscover).
- `data/model/Message.kt` — `Role` (USER/ASSISTANT) is TAKE-in-place (with `system` gone, v1's
  two-value enum needs no change — modulo A1's open `system` question, §3.6). `id` String→Int (D7),
  agent/thread stripped (D11), `schemaVersion` gone (D6), `kind`+`payload`→`text`+`blocks[]`+
  `attachments[]` (D4/D5).
- `data/model/MessageCodec.kt` — D6's unknown-kind fallback pattern re-aimed from message to block
  level. **Carries a live landmine, not just a lesson:** its `strOrNull` handling of `JsonNull` was
  once wrong (`JsonNull.content` is the 4-character string `"null"`, not Kotlin `null`), and every
  assistant reply briefly shared one `client_request_id` and merged into a single cache row until a
  contract-example-driven test caught it.

**Fresh:** Paging 3 wiring (`RemoteMediator`/`PagingSource`), WorkManager outbox, an
`okhttp-eventsource` client for the standing `/v1/events` connection, the three-tick delivery-state
UI logic tied to `message_updated`.

**Read first**
- `data/chat/ChatRepository.kt`'s `sync()`/`catchUp()`/`loadOlder()`/`recoverFromLostAnchor()`
  (18 tests) — **the highest-value READ on the client**, easy to skip because the file looks like an
  obvious rewrite target. A fully-worked answer to telling "nothing happened since last look" apart
  from "the server's history was rebuilt out from under us" — read before designing the Paging-3
  `RemoteMediator`.
- `data/cache/ChatDatabase.kt`'s `PRAGMA incremental_vacuum` bug — `execSQL` throws on any statement
  returning rows; it bricked the app silently until the first bulk delete, then permanently on
  every cold start.
- `spec/tests/test_examples.py`'s docstring — a user message is the only kind carrying a non-null
  `client_request_id`; the client's whole reconciliation rule turns on telling that apart from an
  assistant's explicit `null`.

**Effort:** ~85% of fresh, per SALVAGE. Nothing in `data/chat/` survives as code; Paging 3 and the
WorkManager outbox are both net-new dependencies. What transfers is design certainty
(`adoptLocked` *is* ARCH §5's send-reconciliation paragraph, already built and tested) — and this
phase cannot fully close until §3.1/§4.9-E10's client-migration-story hole is resolved.

---

### M2.5 — Rich text + bidi

**Import:** `ui/richtext/MessageDirection.kt` — resolves per-message direction by Unicode
first-strong-character rule, iterating code points (not UTF-16 chars, so surrogate-pair emoji don't
derail it), scoped correctly to *content* direction only. §2.9/`IMPL M2.5` name this by name as a
keep. v2 asks for slightly more (code blocks always LTR, table cells per-cell) — a TAKE that gets
*extended*, not rewritten.

**Adapt:** none as code.

**Fresh:** the markdown renderer itself, in full. `ui/richtext/RichText.kt`'s **body** is DROP — it's
a bare Compose `Text(...)` call, and its own KDoc says the renderer is future work; no markdown
library is even a dependency in v1 (grep confirms). What survives is `RichText.kt`'s **role**: one
component every block's prose already routes through, direction resolved before rendering — that
architecture is real and every v1 call site already uses it, even though the body underneath it does
nothing.

**Read first:** `RichText.kt`'s own KDoc pointing at the dead `format` field — confirms the renderer
was designed for, never built; nothing partial to find here either.

**Effort:** ~60% of fresh, per SALVAGE. `MessageDirection.kt` is free and would be hard to get right
from scratch (the surrogate-pair handling is the kind of bug that's invisible until it isn't); the
renderer's *placement* (one shared component, wired everywhere) is already the correct shape and
doesn't need rediscovering — only its body needs writing.

---

### M3 — Chat surface polish

**Import:** `ui/chat/{MessageTime,ThreadRows}.kt` (day pills) — zero delta, imported here, where
they are first rendered.

**Adapt**
- `ui/chat/ChatScreen.kt` — reverse-layout/sticky-pill/landscape-keyboard logic is real engineering
  and TAKE. The hand-rolled scroll-threshold pagination is superseded by M2's Paging 3 (this phase
  just adds `before_id` backfill triggers on top). `onNewestSeen()`'s POST to the server read-marker
  is DROP (D10 deletes the endpoint it posts to).
- `ui/chat/ChatComponents.kt` — top bar / `MessageRow` / `DayDivider` are §2.9 keeps (already
  staged). `SendFailedFooter`'s "no retry, ever" behavior is D9's *message*-path reversal — v2
  queues instead of failing, so this footer's logic (not its visual) inverts.

**Fresh**
- **The entire unread model** (ARCH §6c) — `last_read_id` in Room, the divider snapshotted on
  entering the chat, the jump-FAB with unread count, never-auto-scroll-past-unread. **v1 has zero
  unread UI**: no divider, no jump-FAB, no `last_read_id` anywhere on the client — confirmed by
  reading the chat UI tree. This is a new build, not a salvage, despite day pills sitting right next
  to it.
- The `/` slash menu, populated from `GET /v1/commands` — v1 deliberately never built it
  (`ChatInputBar.kt:52-53`'s honest-UX no-hint-until-it-works comment).
- Long-press message menu (Copy + Share) — confirmed absent from v1 by grep (no `combinedClickable`/
  `DropdownMenu` on a message row anywhere).

**Read first**
- `routes/read.py:42-49` + `messages/db.py:600-618` — the read-marker monotonicity rule ("the marker
  never moves backwards… a device that lost the race learns where the marker really is"), restated
  by ARCH §6c as `max(last_read_id, id)` for Room. The invariant moved storage location; it didn't
  change.
- `ChatInputBar.kt:52-53` — the same honest-UX discipline that deferred the slash menu in v1 should
  govern IMPL's own open question here (when does the menu refresh after the agent redeclares
  commands?).

**Effort:** ~90% of fresh, per SALVAGE — **not** the ~100% the milestone table implies at a glance.
Day pills and `ThreadRows` are a genuine, already-staged TAKE; what's entirely new is the unread
model (the single biggest item in this phase), the slash menu, and the long-press menu.

---

### M4 — Attachments + voice (client)

**Import / Adapt:** none. v1 shipped **zero** attachment or voice UI, deliberately —
`ChatInputBar.kt:44-53`: "no `+` and no mic… this project does not ship affordances that do nothing."

**Fresh:** everything — Coil with an auth interceptor, MediaRecorder OGG/Opus, Media3 playback,
inline-by-kind rendering (image/audio/file chip), the `+` sheet (Photo Picker/SAF/camera capture),
tap-to-record voice notes, Save to device, fullscreen image viewer.

**Read first:** `ChatInputBar.kt:44-53`'s "no affordances that do nothing" rule — the same
discipline governs this milestone's own open decision (what the client does with the bytes: cache
policy, streaming vs. download-before-view, offline viewability). A tap that appears to do nothing
while a 40 MB file downloads is exactly the failure that rule exists to prevent.

**Effort:** 100% of fresh, confirmed. The only prior art (caps/mime) already landed at A3; nothing
further to salvage client-side.

---

### M5 — Widgets

**Import:** none as code — the interaction route was never mounted, and confirmation resolution was
a dedicated bidirectional protocol (D13) with no PATCH-shaped analogue.

**Adapt**
- `spec/.../widgets.py` `CardPayload` — near-1:1 prose match to v2's `card` block (D5).
- `Action`/`ChoiceOption` — `id`→`action_id`; `link` dropped (D5); `destructive` on a **card**
  action is not vetoed by D5's literal text (§4.9-E3) — if the open decision below keeps it, this
  is the field to adapt in.
- `ui/chat/ChatViewModel.kt`'s `renderable()` → `"[unsupported message: $kind]"` fallback — DROP as
  written (message-level `kind` is gone, D4), but its **pattern** is exactly D5/D6's "Update the app
  to see this" chip, re-aimed to block level.
- `data/chat/MessagesApi.kt`'s offline connectivity preflight (`if (!connectivity.isOnline())`,
  never touching the network) — DROP on the message path (D9 reverses it to a queue), **TAKE as
  pattern** for the action path, which keeps v1's fail-fast rule exactly (D9's asymmetry).

**Fresh:** the blocks renderer (routing `card`/`form`/`buttons`/`confirmation` prose through M2.5's
text renderer), the action-POST client, local form-draft persistence until submit, the whole
`message_updated`→selected-and-locked re-render mechanism (no v1 analogue — D13 replaced a
dedicated protocol with an ordinary PATCH).

**Two open contract decisions this phase forces (§3.3, §3.4/§4.9-E8/E9) — no code to port, but real
prior art to react to, not a blank page:**
- **`form`'s field taxonomy.** `spec/.../widgets.py` `FormFieldType = Literal["text","number",
  "select","toggle","date","time"]`, `FormField{id,label,type,required,placeholder,options,default}`
  — complete, tested (against a real "log a workout set" example), and sitting right there. M5
  can't build the renderer without inventing *something*; read this before inventing it blind.
- **The destructive-styling signal.** v1: `Action.destructive: bool = False`,
  `ConfirmationPayload.destructive: bool = True` — assume dangerous unless told otherwise. v2's
  `confirmation`/`card` currently carry no danger affordance at all, and ARCH §7 names this exact
  surface as the phishing target. Decide with the renderer in hand.

**Read first:** `spec/.../interactions.py:7-9` (strict-inbound/lenient-outbound, same note as A5).

**Effort:** 100% of fresh for the renderer code. The two open decisions both have real, considered
v1 precedent, which should shorten the design conversation even though it doesn't shorten the build.

---

### M-push *(after A4, last MVP milestone)*

**Import / Adapt:** none. Confirmed by grep: no notification code anywhere in v1 beyond a single
comment referencing "the FCM that never arrived" — the feature was designed for, never touched.

**Fresh:** everything — `POST_NOTIFICATIONS` request flow, the one `messages` channel, `setGroup`
collapsing, in-app suppression, the notification body built via M2.5's markdown-to-plain-text strip.

**Read first:** nothing v1-specific — say so plainly. The one governing rule (notifications never
write read state) is ARCH §6c's own, not a v1 lesson.

**Effort:** 100% of fresh, confirmed.

---

## Post-MVP (M6–M13)

### M6 — Search + starred messages

**Import / Adapt:** none. Confirmed: no FTS5, no `MATCH`, no search route anywhere in `backend/`;
no starred-message concept anywhere in the Android tree. `ChatComponents.kt:171-173` explicitly
declines to show a search box over a partial index — an honest-UX absence, not an oversight.

**Fresh:** everything — the server FTS overlay UI, starred messages (client-local vs. hub-side is an
open call per IMPL, with no v1 precedent either way).

**Read first:** `ChatComponents.kt:171-173` — same discipline as the slash-menu deferral; confirms
search was genuinely never attempted.

**Effort:** 100% of fresh, confirmed — the plan's own estimate holds for this phase specifically.

---

### M7 — Streaming chips + thinking indicator

**Import:** none directly — D3 killed the per-send-SSE transport the v1 chip logic rode on.

**Adapt:** `ChatComponents.kt`'s `WorkingChip` — its **visual** (chip shape/animation) is
TAKE-the-shape; its **plumbing** (built around a per-send stream) is DROP. Re-wire to the ephemeral
`tool_call_started`/`tool_call_result`/`agent_stream_delta`/`agent_message_final` events on the
standing `/v1/events` stream.

**Fresh:** the "Jarvis is thinking" indicator — IMPL states outright that how it's driven is
undecided; this is a design conversation as much as a build.

**Read first:** v1's SSE event handling in `ChatViewModel` (event names `status|tool_call|
tool_result|message|done|error`, none of which exist in v2's catalog) — useful only as "what a
chip-driving reducer looks like in shape," nothing transfers by name.

**Effort:** mostly fresh; the chip's visual is the one real carryover, its wiring is entirely new.

---

### M8 — Apps

**Import / Adapt:** none — `spec/data_apis/` is empty by design.

**Fresh:** everything — the Menu Apps section reading `/v1/apps`, first app views (memory browser,
fitness).

**Read first:** `ui/menu/AppsEmptyState.kt` (imported at M1, with the menu panel) as the honest-UX template
for what this milestone replaces; `spec/data_apis/README.md` as a forward pointer with nothing to
extract yet.

**Effort:** 100% of fresh, confirmed.

---

### M9 — Settings + dark theme

**Import / Adapt:** the theming **mechanism** — `JarvisColors` via `staticCompositionLocalOf`
(imported at Stage 0 — the one thing that was) — is a genuine swap target, not a refactor, because the quality-bar
audit found **0 hardcoded-colour violations** across the whole UI tree. The actual dark **values**
are ADAPT-not-TAKE: `Theme.kt:87-94` explicitly marks them "deliberately not hand-tuned — do not
treat these values as the dark palette," so this milestone has to design a palette, not lightly
edit one.

**Fresh:** the Settings screen itself (Appearance/Data/About) — v1 has no Settings screen at all.

**Read first:** `Theme.kt:87-94`'s placeholder comment — confirms there's no dark-palette design to
recover, only a stand-in to replace.

**Effort:** mostly fresh (the screen); the theming swap itself is close to free, and is close to
free *specifically because* MVP held the theme-token bar (v1's audit found 0 violations; each
milestone holds the bar on the files it imports, and M9 collects on it).

---

### M10 — Notification polish

**Import / Adapt:** none — no notification code exists in v1 to adapt from.

**Fresh:** inline reply (`RemoteInput`→`BroadcastReceiver`→`POST /v1/messages`), mark-read as a
local Room write from the receiver, the `confirmations` channel split.

**Read first:** nothing v1-specific.

**Effort:** 100% of fresh.

---

### M11 — OS integrations

**Import / Adapt:** none — confirmed by grep: no `ACTION_SEND`/`TileService`/`RemoteInput` anywhere
in v1.

**Fresh:** share target (`ACTION_SEND`/`SEND_MULTIPLE`), Quick Settings tile.

**Read first:** nothing v1-specific.

**Effort:** 100% of fresh.

---

### M12 — Video playback

**Import / Adapt:** none — v1 never rendered any media inline (D21); the file-chip fallback it
replaces is itself M4's fresh work, not v1's.

**Fresh:** inline video player, fullscreen viewer, and whatever the hub-side answer to the 50 MB cap
ends up being (raise it, transcode, or refuse with a clear message).

**Read first:** nothing v1-specific.

**Effort:** 100% of fresh.

---

### M13 — Message provenance

**Import / Adapt:** none. v1's `role` enum (`user|assistant` only) and the total absence of any
automated-vs-authored distinction on either the Telegram or app side confirm there's nothing to
adapt from — this is new ground in both repos, not just v2.

**Fresh:** the contract field (authorship, not `meta.source`'s trigger), the renderer, and the
prior §7b question of whether the UI should visibly distinguish at all.

**Read first:** nothing v1-specific.

**Effort:** 100% of fresh.

---

## Summary — where the plan's "~100% fresh" claims held and where they didn't

Verified against SALVAGE.md's file-level inventory and a fresh read of the v1 code, not assumed:

| Phase | Task's framing | What's actually true |
|---|---|---|
| A2, A4, A5, A6 | ~100% fresh | **Confirmed.** Zero v1 code; A5/M5 do have real *design* prior art (§3.4/§3.3) worth reading even though no code ports. |
| A3 | ~100% fresh | **Not quite.** Two of four v1 caps are settled, reusable values (50 MB cap, mime allowlist) — small, but real, and the plan's own effort table already says ~90%, not ~100%. |
| M3 | ~100% fresh | **Not quite.** Day pills / `ThreadRows` are a genuine, zero-delta TAKE. The unread model, slash menu, and long-press menu are the ~90% that's actually fresh. |
| M4, M6, M-push | ~100% fresh | **Confirmed**, independently, by grep — no partial implementation, no spec-only trace, in any of the three. |
| M5 | ~100% fresh | **Confirmed for code.** Two open contract decisions (`form` taxonomy, `destructive`) have real, considered v1 prior art — doesn't reduce the build, does shorten the design conversation. |

**One new finding not in the original salvage pass:** M3's long-press Copy+Share menu and the
`/`-command-refresh question both had no prior mention as "confirmed absent" — verified here by
grepping `ChatComponents.kt`/`ChatScreen.kt` for `combinedClickable`/`DropdownMenu`/`ContextMenu`,
none present.
