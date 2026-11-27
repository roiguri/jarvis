# jarvis-app — Implementation plan (Track A)

**What this doc is:** the *how* — what each phase builds, in what order, and how each one is proven. Design rationale, the contract, and locked decisions live in **[JARVIS_APP_ARCHITECTURE.md](JARVIS_APP_ARCHITECTURE.md)** and are not restated here. Progress tracking lives in **[JARVIS_APP_CHECKLIST.md](JARVIS_APP_CHECKLIST.md)**.

**Status:** approved, reviewed, not started. The code is built **in this repo** — its history is the design record, and the four docs stay next to what they describe. (Renaming it is a five-second job for whenever the `-v2` suffix starts to grate.)

**Repo layout:**

```
backend/          FastAPI hub; systemd unit in a new sibling LXC
android/          single-module Kotlin/Compose
docs/CONTRACT.md  the wire contract — generated from the Pydantic models, never hand-edited
scripts/fake_agent.py   stand-in bot, so Android never waits on Track B
```

**Every phase says what it starts from.** A previous app was built and largely works; roughly a third of it survived the architecture change and the rest did not. `SALVAGE.md` held the file-level verdicts and the per-phase import sheet while imports were in flight; it was scaffolding, and it was deleted once the **last import landed** (M5) — every phase's provenance below already carried the *substance* rather than a citation to it, which is what made the deletion free: **what it imports, what it adapts and why, what is genuinely new, and what to read before rewriting.** The old repo has since been deleted, so no *"read first"* pointer resolves any more — every phase's provenance below is the whole record, and a claim about what the old app did is history rather than something to go and check.

The bias throughout is **import late**. A file arrives in the phase that consumes it, not in a staging area — because a large import nothing can run is how salvaged code rots into a new design unnoticed.

---

## Stage 0 — Scaffold

**The repo builds and both test harnesses run. Nothing else.** Half a day, and honest about being half a day.

- **Backend:** package skeleton, `pyproject.toml`, `ruff.toml`, the CI pipeline (lint → pytest), and a `conftest.py` fixture shape written fresh — every fixture in the old suite builds an agent client, which is the boundary this design inverts.
- **Android:** the Gradle project, the manifest, theme and resources, and a `MainActivity` that launches an empty app. StrictMode in debug builds.

**Nothing is imported here that a phase cannot immediately run.** Not the auth package, not the SQLite discipline, not a single screen. Theme and resources are the one exception — they are needed by whichever screen lands first, couple to nothing, and give the app its own face from day one.

**The splash is not part of that exception, and it goes to M1.** The old app's launch theme needs `androidx.core:core-splashscreen`, and the only thing that calls `installSplashScreen()` is the startup routing that reads the persisted session and decides which screen to open on — which is M1's, and does not exist before it. A splash held on a condition nothing computes is a dependency nothing exercises. Stage 0's window background is what keeps the cold start from flashing meanwhile.

**This is not a strip. There is nothing to strip.** The old plan's M0 said *"keep the UI, delete the data layer"* — an instruction that made sense only while the assumption was an in-place refactor of the old app. We are building in a **fresh repo**, so nothing is ever deleted; things are only *chosen*. M0 is gone, not moved.

**And a screen cannot arrive before its data layer.** Compose screens couple to view-models, which couple to repositories — so a screen imported early doesn't compile, and a screen imported early *against a stub* is worse: it compiles, runs nothing, is tested by nothing, and sits that way for two stages until someone finally wires it. That is exactly the large-import-nothing-can-run failure this plan warns about, and it is the reason the import is spread across the phases rather than pooled here.

**Add no dependencies.** WorkManager, Paging 3, a markdown library, Coil, Firebase, `okhttp-eventsource` — none exist in the old app, and each arrives with the milestone that needs it.

*Verify:* `pytest` runs clean (against nothing), Gradle builds, the app installs and opens to an empty screen. That is the whole bar.

---

## Backend phases

### A1 — Core store + client API + SSE

Tables: `users`, `devices(token_hash UNIQUE)`, `messages(id AUTOINCREMENT, client_msg_id UNIQUE, role, text, blocks JSON, meta JSON, client_ts, delivered_at, created_at, updated_at)`.

**A table arrives with the phase that reads it, and not before.** `bot_updates` is A2's, `attachments` A3's, `push_registrations` A4's, `apps` A6's, and `messages_fts` M6's — each named in its own phase below. §7c is what makes this free: before A7 a schema change is a wipe-and-recreate, so a table costs one line of DDL on the day something finally selects from it. A table nothing reads is the schema's version of a field nothing reads, and the reason to refuse it is the same one: it is a claim the system cannot cash, and it gets no test, because there is nothing to assert about it.

**This costs A1 nothing, including the `foreign_keys=ON` pragma.** A device belongs to a user and dies with it — `devices.user_id → users ON DELETE CASCADE` — so the cascade is real, and provable, from A1's own three tables. A4's `push_registrations` extends that chain off `devices` rather than introducing it. The pragma is load-bearing from the first table onward, because SQLite ignores `ON DELETE CASCADE` in **silence** without it: a test that deletes a user and finds its devices gone is what stands between that and a database quietly keeping rows nothing owns.

No version column anywhere, and `role` is `user|assistant` only (architecture §5, §7c). `messages.blocks` is a column, not a table, and it lands here **with the full block taxonomy** — see the contract note below; the models are the contract and A1 is where they are generated from.

**Through A1–A6 a schema change was a wipe-and-recreate** — no stamp table, no guard, nothing to remember (architecture §7c): delete the file, it is rebuilt on start. **A7 replaced that with forward migrations** (`migrations/NNNN`), so from A7 on the database is carried forward, not wiped — but for the build era this section describes, wipe-and-recreate was the model. The honest cost meanwhile: forget to delete it and you meet a confusing `no such column` rather than a clear instruction — accepted, and the reason the rule is written down here rather than assumed.

Endpoints: health, login/logout (argon2id, rate-limited), messages GET/POST with `client_msg_id` idempotency. SSE hub: per-connection asyncio queues, 15 s keepalive. CLI: `create-user` / `print-qr` / `list-devices` / `revoke-device`.

**The Pydantic models are the contract, and `docs/CONTRACT.md` is generated from them** — JSON Schema plus the endpoint list, emitted by a script in this phase and regenerated on every change. It is a build artifact: **never hand-edited**, and checked in so Track B can read it without running the hub. This is what keeps the contract in one place instead of three; the architecture doc holds the *reasoning*, the models hold the *shape* (architecture §5).

**`/v1/health` reports `contract_version` — a tripwire, not a version negotiation.** Nothing supports two versions of anything (architecture §7c). This exists so that a hub and an agent built against different contracts *say so* rather than failing mysteriously in three weeks: the agent compares at startup and logs loudly. It is the detector for the exact failure class that has already bitten this plan once.

**It is a hash of the generated contract, and nobody bumps it.** Derive it from `CONTRACT.md` as it is emitted — change a model, the contract regenerates, the hash moves. There is nothing to remember and nothing to forget, and it cannot drift from the models because it *is* them. A hand-bumped integer would be the same ceremony §7c refuses everywhere else, and it would be wrong the first time someone changed a model without touching it. The hash also has **no ordering**, which makes a compatibility ramp (`if version < 3 …`) unwriteable rather than merely forbidden.

The **client** reads the same field, but not yet — that comparison lands at A7, when the app becomes something you no longer rebuild by reflex.

**Contract note — the taxonomy.** `text` carries markdown with no `format` field. Block kinds are **`card` / `form` / `buttons` / `confirmation`**; the hub rejects unknown kinds rather than degrading them, so a typo is a 422 and not a silently plain message. No version field on either. Everything presentational is markdown; bytes are attachments. `fake_agent` doubles as the executable example set, which is why the taxonomy lands here rather than at a client milestone. *(The four kinds share one `{kind, summary, state, payload}` envelope, restructured onto a base at A5 when the first consumer of a generic `state` arrives, then caught up to carry `summary` at `A5.1a` — architecture §5. The taxonomy is the same; only its expression changed.)*

**Contract note — composition.** `text`, `attachments` and `blocks` are each optional; **at least one must be present** — validate it. **`attachments` joins the models at A3**, with the table and the upload endpoints: a hub that cannot store an attachment cannot check an `attachment_id` against anything, so carrying the field here would mean shipping one whose only possible behaviour is refusal. The rule is written now and gains its third branch then. `buttons` alone carries **no prose fields**, so a question has exactly one place to live (`text`) and cannot be asked twice; `card` and `form` keep their own content, and **so does `confirmation`, from `A5.1a`** — its own `payload` gains `title`/`body`, per the ruling that a block's payload must contain everything needed to render it (architecture §5). Render order is a client choice, not contract (architecture §5). `fake_agent`'s confirmation example is the executable spec Track B will copy, so it must model this.

**Single uvicorn worker only** — the in-memory SSE fan-out and the long-poll `Condition` both break under multiple workers. Which means the event loop is the whole server (architecture §4), and login is where that bites.

**Login must not block the loop.** argon2id is *meant* to be expensive — a synchronous verify inside an `async def` freezes every SSE stream and every hanging bot long-poll for the duration of the hash, so an unauthenticated caller can stall the entire hub just by guessing passwords. Three things, in this order:

- **Rate-limit before the hash, never after.** A rejected attempt must cost nothing. This is the one that turns the attack from *slower* into *pointless*. The hub is on the public internet (architecture §4), so this is the thing standing between a stranger and the message stream — not a precaution.
- **Derive the client IP correctly, or the limiter is decorative.** Trust `X-Forwarded-For` **only** when the request carries `tailscale-funnel-request: ?1` (the Funnel edge overwrites any client-supplied XFF, so on that path it is trustworthy). On the tailnet path there is no XFF at all — use the peer address. A limiter that trusts the header unconditionally is bypassed by forging it (architecture §6).
- **Hash off the loop, with bounded concurrency** — `run_in_threadpool` (argon2-cffi releases the GIL in its C extension, so this is real parallelism), behind a **small semaphore**. Not the default pool: anyio's is 40 threads, and at argon2's default 64 MiB per hash that is 2.5 GB of RAM the LXC does not have. The naive fix for the CPU problem is a memory problem.
- **Pin the argon2 parameters explicitly**, and size them against the box: `memory_cost × max concurrent hashes` is RAM you must actually own.

**`MAX_REQUEST_BYTES` — a safety valve, not a restriction.** The hub currently has no ceiling at all on the size of a body it will read, and it is on the public internet. Set it **just above the attachment cap** (A3), so it never touches a legitimate upload and only ever catches the 10 GB body that comes from a bug or an attacker. It is not the mechanism that makes large uploads safe — streaming is (A3) — it is the thing that stops an unbounded one.

**Starts from — roughly 40% of a fresh build. This phase owns the backend foundation, because it is the first that can run it.**

- **Import — the shared infrastructure, which lands here rather than in a staging phase.** Two pieces are hard-won and would be easy to rebuild subtly wrong:
  - **SQLite connect/transaction discipline.** `busy_timeout` is set **before** `journal_mode=WAL` — the order is load-bearing, because switching to WAL takes a brief exclusive lock and a racing boot dies without the timeout already in place. Plus `foreign_keys=ON` and `BEGIN IMMEDIATE` for writers. The pragma comes across whole because it is per-connection discipline, not a feature: it is set here and it is *exercised* at A4, whose cascade SQLite would otherwise ignore in silence.
  - **The error envelope**, and specifically the part that strips Pydantic's `input` key from validation errors. That key **echoes the value that failed** — and for a *missing field* error, the value is the entire request body, password included. It matters more once 422s carry field-level detail, not less.

  Also the schema-export script and its CI drift gate, which arrive now because now is when there is finally something to export.

  **No `schema_guard`.** A schema change is a wipe-and-recreate — no stamp table, no version constant, nothing to bump. Its concurrency lesson survives for A7 though: create-and-stamp must be **one transaction**, or two booting processes make the guard reject a brand-new database.
- **Import — the auth package, verbatim:** argon2id with pinned parameters, the bounded-hash semaphore (the 2.5 GB arithmetic above is *already in its comments*), a dummy-verify that closes the username-timing oracle, transparent hash upgrade on sign-in, 256-bit tokens hashed at rest with constant-time compare. Also the cursor-pagination probe (`limit+1`, and the rule that "has more" means different things paging forward vs back), the idempotency lookup, and the CLI. The QR tool takes an opaque URL, so it survives untouched.
- **Adapt.** Every contract model — the *shapes* save nothing, only the field-level facts do. Cursors lose their ULID resolution and become plain integers. `agent_id` is stripped from everything it was threaded through. The health endpoint is rewritten rather than edited down (every field it returns was vetoed). `app.py` likewise: what it wires up is dead weight.
- **Fresh.** The `users`, `devices` and `messages` tables. The SSE hub and `GET /v1/events` — the old app's *only* SSE was the response body of a send, so there is no standing, agent-independent stream to adapt from. `POST /v1/messages` as a plain POST returning a row.
- **Read first — one of these is a bug the new code can inherit.** Idempotency uniqueness must be a **database constraint, not a convention**: the old app shipped it as a convention with a 24-hour TTL purge, and a next-day retry duplicated a message under the same key. `client_msg_id UNIQUE` plus retention-forever closes it structurally — *if the constraint is actually declared*. Also read the ordering discipline (with its measured 49.7% inversion rate on same-millisecond ids) before anyone reintroduces a sortable string id anywhere.

*Verify:* curl login → POST message → `curl -N /v1/events` shows `message_created`; double-POST the same `client_msg_id` returns the same id. Then, with an SSE stream and a bot long-poll both open, hammer `/v1/auth/login` with bad passwords — **neither stalls**, and the rate limiter starts refusing before the CPU notices.

### A2 — Bot API + fake agent

**Table: `bot_updates(id, type, payload)`** — created here, by the only phase that reads it.

Hanging `GET /bot/v1/updates` (asyncio.Condition), ack-by-offset (acked rows deleted), bot send + PATCH, `/bot/v1/events` relay, `/bot/v1/commands`.

**`AGENT_TOKEN` is the only guard on this surface, and the surface is public** (architecture §7 says what that accepts, §10 says what would close it). Two things follow, and they are requirements, not hygiene: the CLI **generates** the token from 32 random bytes — it is never chosen, never memorable — and the hub **never logs it**, not on error, not at debug. Leak is the threat model here; brute force is not.

**The ack stamps `delivered_at`.** The agent's next poll carries `offset = last_seen + 1`, which acks everything below it; the hub stamps `delivered_at` on those message rows and emits `message_updated` — this is what drives ✓✓. The agent does nothing to opt in: the poll it already makes *is* the signal. The ack means *received*, not *processed* (architecture §5).

**`fake_agent` must poll the way the real agent does** — fetch in one task, advance the offset immediately, re-poll, run the "turn" in another. A serial fake would ack only after it finished replying, so ✓✓ would land together with the reply and M2's tick behaviour would be verified against timing the real stack never produces.

**And it needs a slow-turn mode** — a `/slow` command, or a delay flag. An echo bot answers instantly, so ✓✓ and the reply arrive together *whether or not the code is correct*: concurrency is unobservable without latency, and the tick test passes vacuously. A turn that takes five seconds is what makes the gap between ✓✓ and the reply visible, and it is the only way A2's and M2's verifications mean anything.

Ship `scripts/fake_agent.py`: echoes messages, sends a demo confirmation block, emits demo tool chips, and **declares a couple of commands** via `POST /bot/v1/commands` so M3's slash menu has something real to render. This is what unblocks all Android work before Track B exists — and it doubles as the executable example set for valid payloads.

It also ships the **markdown torture-test message** — a heading ladder, all six levels; bold, italic, strikethrough and their nesting; emphasis inside an RTL (Hebrew) sentence; Hebrew/English mixups both ways with numbers; a nested list (LTR and RTL); a mixed-direction list (Hebrew and English items in one list); a nested blockquote (English outer, Hebrew inner); GFM tables with a bold cell; fenced code with a language hint; inline code, including one inside a Hebrew sentence; a link, a scheme-rejected link shown as inert text, and a rejected link whose text is its own target (dedup); and a Hebrew paragraph — which is what M2.5 is verified against. It grows with the renderer: each slice both styles its own feature and leaves structure for a later one to light up. Written here, it costs each milestone nothing.

**Starts from — nothing. This phase is 100% new, and it is the real work of Stage 1.** There is no long-poll, no `offset`, no update queue anywhere in the old app: it inverted this boundary, and the hub called *out* to the agent. Everything here is written from scratch. Note that **`AGENT_TOKEN` generation is net-new too** — the old shared secret was typed into a config file by hand, which is a materially different threat model from a 32-byte secret the CLI mints and never logs. It is easy to mistake for a port; it isn't one.

*Read first:* the old stub agent's think-delay knob (an instant echo bot makes ✓✓-versus-reply concurrency bugs invisible — the slow-turn mode above is that idea, not that code), and its keyword-triggered demo content: one small fixture exercising several paths without branching sprawl. `fake_agent`'s demo bundle should be that shape.

*Verify:* two-terminal curl round-trip (app-side POST → bot-side long-poll returns it → bot send → SSE delivers). With the fake agent in **slow-turn** mode: `delivered_at` flips on the bot's **next** poll — while the turn is still running — with a `message_updated` on the client stream seconds *before* the reply. Replay is now two tests, because the unacked window is milliseconds and can't be hit by hand: (a) **agent restart** — stop the agent, POST two messages, restart it, both arrive on its first poll; (b) **hub restart** — with no agent connected, POST two messages, restart the hub, the queued updates survive and are delivered when an agent connects.

### A3 — Attachments + voice

**Table: `attachments`** — created here. **And the contract grows here too:** `attachment_ids` on `POST /v1/messages`, and `attachments[]` on the message. A1 ships neither, because until this phase there is nowhere to store the bytes an id would point at, and the only thing the hub could do with an `attachment_id` is refuse it (architecture §7b, and the standing rule against a field nothing reads). `CONTRACT.md` regenerates, `contract_version` moves, and both repos redeploy — which is the §7c posture, not an exception to it.

Multipart upload, disk store, size cap and mime allowlist enforced server-side. **Passthrough metadata the uploader computes and the hub only carries** (it opens no attachment, decodes no image — architecture §4): `duration_ms` for audio, and `width`/`height` + a `blur_preview` (a tiny downscaled-image thumbnail, algorithm-neutral field name) for images; all optional. A `filename` on every kind — **captured** by the hub from the multipart upload (`file.filename`), not uploader-computed — for the file chip. No `waveform` — deferred (architecture §10); no page count — dropped.

**Stream the upload to disk. Never buffer it.** This is the phase the single-worker rule (architecture §4) was written for. Ten attachments at 50 MB each is not a problem *unless* the body is read into memory on the event loop — at which point it is 500 MB of RAM and a stalled hub, and every SSE stream and bot long-poll stops with it. Streamed to disk, off the loop, the same ten uploads are ordinary I/O. **The fix for big uploads is a correct upload path, not a stricter limit.**

**The 50 MB cap is config, not a constant.** It is a *product* decision — what the user may send — and there is exactly one user, on his own hardware. Wanting to send a 200 MB video should be a line in a config file, not a code change. (M12 already notes that 50 MB rejects most real phone video.) Distinct from A1's `MAX_REQUEST_BYTES`, which is a safety valve and sits above it.

**The hub bounds the attachment count too, not just the client.** "Up to 10 attachments" is currently a *composer* limit (M4) — a rule the client politely follows. The hub must enforce its own, or the limit is advisory and the only thing standing between it and an unbounded message is an APK we also wrote.

**Starts from — ~90% fresh.** Only values survive: the **50 MB cap and the mime allowlist** were reached independently by both designs, so they are settled numbers rather than open questions. Every line of upload and fetch code is new — the old transport inlined attachment parts into the send, which the pre-upload-then-reference design replaces outright. *Read first:* the old route's literal `400 "Attachments are not supported yet"` stub, which confirms there is no partial implementation to go looking for.

*Verify:* upload an OGG/Opus clip with `duration_ms`, reference it from a message, fetch it back with the device token; oversized and disallowed-mime uploads get the error envelope. Then the one that matters: **upload several large attachments concurrently while an SSE stream and a bot long-poll are open — neither stalls, and hub memory does not track upload size.**

### A4 — Push

`PushSender` interface with `NoopSender` / `FcmSender` (data-only), selected by config. **`NtfySender` is deferred (`D48`)** — the interface keeps ntfy a swap-in (§4, "ntfy swap-in possible"), but `push_backend` is `fcm` (or `noop`) and never `ntfy`, so building the sender now would ship a class nothing instantiates and `ntfy_*` config fields nothing reads; it lands the day a provider swap is actually wanted, with a real reader.

**Firebase setup is part of this phase, not an assumption behind it.** Create the project, register the Android app, put `google-services.json` in the client, and get a service-account credential onto the hub LXC. It is an afternoon with an **external dependency** (a Google console, not a shell), so it is named here rather than discovered at M-push with the client already waiting on it. `NoopSender` is what keeps everything else unblocked meanwhile.

**Fired on `message_created` — but not for the user's own messages.** That event fires for `role: "user"` too (it is what the app's send-reconciliation listens for), so pushing on it unfiltered means your phone tickles itself every time you type, syncs, and offers you a notification for the sentence you just wrote. Push only for `role != "user"`; the client also declines to notify for its own messages, because two cheap guards on a silly failure are worth more than one. (When a second device exists, the *tickle* should still reach it so it syncs — but it must never notify you about your own text. Additive; nothing here forecloses it.)

**A push registration belongs to a device, and dies with it — but *dies* means a hard delete, which `logout` does not do.** `push_registrations(device_id FK → devices, ON DELETE CASCADE)` is created here, and it is where A1's `foreign_keys=ON` stops being a pragma and starts being load-bearing: **SQLite ignores `ON DELETE CASCADE` in silence without it**, so the test that deleting a user takes its devices *and their registrations* with it is the first one that can actually fail. But that cascade is the whole cleanup story only for a **deleted** user or device — and `logout`/`revoke-device` **soft-delete** (`revoked_at`), leaving the row in place so a revoked token stays refusable and history survives, so the cascade never fires on them. Cleanup of a signed-out phone is therefore not automatic: **the send path skips any device whose `revoked_at` is set**, so a revoked phone is never tickled — the guarantee is the guard, run on every send, not the table staying tidy. There is still no unregister endpoint — a revoked registration is inert by that filter, and a dead FCM token is pruned when a send returns `UNREGISTERED` — and the row it leaves behind is harmless at one user.

**High priority, not normal.** A normal-priority data message can be held indefinitely in Doze; high priority punches through. This is one field, and it is the difference between a reminder arriving at 18:00 and at 19:40.

**Starts from — nothing.** No Firebase anywhere in the old app; its only trace is a column that was never written to, and a spec'd-but-unbuilt push model of the *wrong shape* — content-bearing, where this one is a data-only tickle. Nothing to port, nothing to read.

*Verify:* with `NoopSender`, the send path is unaffected; with `FcmSender`, a data tickle lands on the device and triggers a sync (paired with M-push) — including with the app swiped away and its process not running.

### A5 — Actions

`POST /v1/actions {message_id, action_id}` → enqueue `bot_updates{type:"action"}`. The hub re-validates the action against the *current* block state: already-resolved → error envelope + the current state, so the app can re-render. The same lookup stamps `block_kind` and the block's `callback_id` on the bot update.

**The block envelope is restructured here, ahead of the endpoint** — all four kinds onto one `{kind, summary, state, payload}` base with `payload` discriminated on `kind` (architecture §5). Both consumers are written against it: this endpoint's re-validation, which becomes kind-agnostic (`state is not None` is a staleness test valid for every kind), and M5's client decoder. `card.image` and the now-callerless lenient read adapter go in the same edit — a decision about what a payload *is* cannot leave a field nothing reads inside it.

**Two checks, and only one is generic.** Staleness comes off the base. Whether the tap names a real affordance is per-kind: the reserved `confirm`/`cancel` for `confirmation`, declared ids in the payload for the others. **`values` is not on the request** — it exists for submitted form data, which nothing reads until the `form` renderer (architecture §9, Stage 21).

**Resolution is terminal, enforced on both doors** (architecture §5). A tap on a resolved block is refused; a PATCH that would change an already-set `state` is refused. The guard is read-compare-write and belongs **inside a transaction** — `update_message_blocks` is a blind `UPDATE` today, and a read added in autocommit is the TOCTOU `db.transaction()`'s own docstring exists to describe. **A PATCH may change nothing but `state` because its body carries nothing but `state`** — not the block. Making that structural rather than validated is what keeps expiry reachable: an agent resolving a `callback_id` it has forgotten has forgotten the block's content too, so any shape requiring it back could never answer the very tap the expiry rule exists for.

**Also here: at most one interactive block per message**, validated inbound on both send paths. It is what makes `{message_id, action_id}` an unambiguous address, so no per-block id is invented.

*Verify:* tap-equivalent curl against a live confirmation block → agent (or fake agent) sees an action update carrying `block_kind` and `callback_id`; a second tap on the now-resolved block → structured stale error with current state; a PATCH re-resolving a settled block → refused, and the state stands; a send carrying two interactive blocks → 422.

### A6 — Apps registry + query relay

**Table: `apps`** — created here.

Enqueue `app_query` updates, await `/bot/v1/apps/{id}/results` with a timeout.

**Open — decide here: `GET /v1/apps/{id}/query` should probably be `POST`.** As specified it is a mutating, blocking, body-carrying call behind a GET. POST is the obvious answer, but nothing is built yet and the manifest schema (deferred until the first real app forces it) will constrain the shape anyway — so settle it with the rest of the apps design rather than in isolation.

*Verify:* register a manifest, query it, get results back within the timeout; a non-answering agent yields a clean timeout error rather than a hang.

### A7 — Ready for continuous development *(the last MVP phase — it gates MVP-done)*

Everything until now assumes **change happens before use**. Schema changed? Delete the file. Contract changed? Rebuild the APK. Deploy broke? Nothing was running anyway.

This phase inverts that. **M-push is the moment it inverts** — until the app can notify you, Telegram is the real channel and the hub holds nothing you would miss (architecture §7c); after it, the app *is* the channel. So the first day the app is real is the first day change has to survive contact with something you depend on. Three things follow, and they are one idea; a fourth rides in on the same day for a reason of its own; a fifth is not part of that idea at all, but *ready for continuous development* is not true until someone can stand the project up from a clean checkout.

**The ground all of this stands on: staging.** Continuous development needs a place to rehearse a change before it touches the prod transcript, so this phase stands up a second always-on `{hub + agent}` — tailnet-only, on the same LXC (architecture §6). It is not a sixth idea; it is what makes two of the five real: the migration is proven on staging before prod (item 1's test bed), and the one command redeploys staging first (item 3).

**1. Hub migrations.** A migration tool, baselined against the schema as it stands the day this runs, plus the convention that every later schema change ships one.

Nothing accrues by waiting — a tool baselines against whatever the schema *is* when it is switched on, so the dev-time churn needs no history and leaves no debt. That is exactly why this is cheap here and would have been ceremony at A1.

**The client never gets this.** Room is a cache; the hub is the source of truth and the client re-syncs by cursor. A wipe costs `last_read_id` and — in a window seconds wide, since the outbox flushes on connectivity and an app update requires being online — an unflushed queued send. Named and accepted (architecture §7c), not engineered around.

**2. The client staleness tripwire.** The app reads `contract_version` from `/v1/health` (A1 serves it) and compares it against the contract it was **built** against. Mismatch → *"Update the app."*

It fires on every connect, not just at onboarding: the skew appears **after** pairing, not during it. Until now the app failing on a contract change was self-explanatory — you are the person who changed it, thirty seconds ago. Once the app is real, a hub deploy happens and nobody is thinking about the APK, and the old client throws 422s at a user hunting a bug that does not exist. §7b: that is an app lying about its own limitations.

**It is not a compatibility ramp, and it structurally cannot become one.** The version is a **hash of the generated contract** — nothing to bump, nothing to remember, and it cannot drift from reality because it *is* reality. A hash has no ordering, so `if (clientVersion < 3) { … }` is unwriteable. The schema does the work a rule would otherwise have to.

**3. Redeploy is one command.** §7c *requires* the hub and the agent to redeploy together on every contract change. If that is a fifteen-minute manual dance, you will quietly stop doing it — and then you are preserving compatibility by *avoidance*, which is precisely the failure §7c exists to prevent. **A rule that is expensive to obey is a rule that gets disobeyed**, and §7c is the load-bearing rule of this design. A-deploy already laid the track — an editable install from a git checkout, so a redeploy is `fetch && checkout && restart` and the box records its own SHA ([docs/design/deploy.md](design/deploy.md)); this phase is where that becomes the *one command* both sides run together, **parameterized by environment**: the loop redeploys staging first (hub and agent), proves the change there, then runs the same command against prod. The command never carries the Funnel toggle — exposing staging publicly is a deliberate, retractable manual step (deploy.md), never something a redeploy does for you.

**4. The restore drill — deferred (D51).** A-deploy proved the backup *mechanism* — the vzdump job covers the LXC and its archives leave the host — and proving a backup *restores* to a working hub was to land here. It is **deferred instead** (decided with the user), because the premise that made it load-bearing does not hold: the hub is **not** the sole copy of the transcript. The app is a **secondary channel** (Telegram is primary) and its messages are recoverable from the agent's own history log, so an untested backup risks no conversation that has no other home — and the service redeploys from git regardless. Backups keep running; only the restore *proof* waits. **Revisit** if the app becomes the primary/sole record, or the hub holds sole-copy data with no other home (un-mirrored **attachment blobs** are the live candidate). Corrected in `deploy.md §4` and architecture §4.

**5. The setup README.** The repo has none, and *ready for continuous development* is not true until a clean checkout can be stood up without tribal knowledge. A root `README.md` whose **Setup** section names every **service** the project leans on — Firebase/FCM, the Tailscale Funnel that publishes the hub, the LXC host, GitHub Actions — and every **secret** it needs with where each lives: the hub's `agent_token` and the FCM service-account credential (`fcm_credentials_path`) in gitignored `config.yaml`, the client's `google-services.json`, the `GOOGLE_SERVICES_JSON` Actions secret — plus how to build and run the backend and the app. It documents **both environments** — the two systemd units and their separate `config.yaml`s, prod served by Funnel on 443 and staging by Funnel on 8443 (reversed from tailnet-only `serve` — the agent is off-tailnet; §6), and the debug-vs-release split (`base_url`, `google-services.json`, applicationId) that points each build at its own hub. **Placeholders only (CLAUDE.md):** it names *which* secret and *how to obtain and place it*, and how to rediscover a real value — never a hostname, IP, tailnet name, container id, username, or key itself. This is the file likeliest to tempt a real host identifier into git, so the rule is load-bearing exactly here.

*Verify:* seed a hub with real messages, apply a schema change through the tool **on staging first, then prod**, and confirm the messages are still there. Point an app built against the old contract at the new hub and confirm it says *"Update the app"* rather than failing. Deploy both sides with one command, **staging first then prod**. **The restore drill (item 4) is deferred (D51)** — not part of A7's Verify (the hub is not the sole store; see item 4). **And the README (item 5):** from a clean checkout, its Setup section alone stands up a working hub and app — no gap filled by memory.

### A-deploy (runs in parallel with the phases above)

The hub's LXC already exists — a prior app ran on this box, so its **Tailscale node, `/dev/net/tun` grant, and Funnel** are already proven (uvicorn binds loopback; Funnel publishes it at a public `*.ts.net` HTTPS URL). So this phase is a **staged replacement, not a from-scratch build**: deploy the hub alongside the prior backend on a spare loopback port, flip Funnel to it once it serves, then retire the prior backend. It is also the fix for a *live* misconfiguration — the prior unit trusts uvicorn's proxy headers, which is exactly what the next paragraph forbids. Confirm the LXC is covered by the existing vzdump backup job (add it if not). Those backups **leave the host**, so a host failure cannot take them with it. (The *restore drill* — proving one restores — was deferred to A7 and then **deferred outright, D51**: the app is a secondary channel and its transcript is recoverable via the agent's own history, so the hub is not the sole store that would demand it.) No Caddy, no port forward, no later HTTPS cutover — Funnel *is* the TLS terminator, from day one.

**Uvicorn's own proxy-header trust must be disabled** (`--no-proxy-headers`, or an emptied `--forwarded-allow-ips`) — non-negotiable, not a tuning choice. Uvicorn defaults to trusting `127.0.0.1` as a proxy and rewriting `request.client` from `X-Forwarded-For` before the app ever runs; since Funnel proxies to uvicorn's loopback socket, the peer is always `127.0.0.1`, so that default silently pre-empts `routes/auth.py`'s `_client_ip()` (A1.3c) — the login rate limiter's Funnel-header check never gets a say, because the "peer address" it falls back to is already the forged `X-Forwarded-For` value. This cannot be fixed in app code once the scope's client has been rewritten (architecture §6); it is fixed here, in the unit that starts uvicorn.

Two prerequisites bite before any of this, and neither is a shell command:

- **MagicDNS and HTTPS certificates must be enabled for the tailnet** in the Tailscale admin console. Funnel needs both. Deployment therefore begins in a browser, not at a prompt.
- **`tailscaled` needs `/dev/net/tun`, which an unprivileged LXC does not have.** Either grant the device to the container, or run `tailscaled --tun=userspace-networking`.

*Verify:* the backup **mechanism** is confirmed in place — the scheduled vzdump job covers this LXC and its archives leave the host — but the **restore drill is deferred (D51)**: the app is a secondary channel whose transcript is recoverable via the agent's own history, so the hub is not the sole store that drill assumed (deploy.md §4, architecture §4). What **is** proven here, **from off-tailnet** (force public DNS so MagicDNS cannot shortcut over the tailnet): `/v1/health` answers over HTTPS, and — the one that matters — **an SSE stream flushes events promptly through the public edge rather than arriving in a buffered clump.** Proxy buffering is the failure that would quietly gut the whole design, so it is checked on the real path, not assumed. The agent's long-poll is not at risk here and needs no equivalent test: it resolves over MagicDNS and never crosses Funnel (architecture §6).

**And, against the real deployed server, not `ASGITransport`:** hit `/v1/auth/login` with a forged `X-Forwarded-For` and no `tailscale-funnel-request` header and confirm it lands in the peer-address bucket, not the forged one — a repeat from the forged IP must still be refused as if from the true peer. `ASGITransport` has no uvicorn layer to defeat, so it cannot catch uvicorn shipping with proxy-header trust on; only a real server proves it's off.

**Also settle the one XFF assumption A1.3c could not verify off-tailnet.** `_client_ip()` reads the **rightmost** `X-Forwarded-For` entry — the only non-forgeable one *if* Funnel appends its observed client IP to the right of any client-supplied value (the standard proxy convention, and what makes the choice correct whether Funnel appends or overwrites). Confirm that against the real edge: send a request **through Funnel** carrying a client-prepended `X-Forwarded-For: 9.9.9.9, <anything>` and confirm the limiter buckets by Funnel's appended real client IP, **not** the client's `9.9.9.9`. If Funnel turns out to *prepend* rather than append, `_client_ip` picks the wrong end and the choice flips — which is exactly why this is a real-edge check, not a unit test.

---

## Android milestones

Keep the existing Compose UI/design layer; rebuild everything beneath it.

### Standing quality bars — every Android milestone

Not a milestone; a floor that each one is held to. They live here because they are *requirements*, and the checklist only tracks whether they were met.

- **No hardcoded colour** — everything through theme tokens (the existing `JarvisColors` composition-local). This is what makes the dark palette (M9) a swap and not a refactor, so it is binding on MVP even though the payoff is post-MVP (architecture §9).
- **Text sizes in `sp`, defined in `Typography`** — never a hardcoded `fontSize` in a composable, or the app quietly ignores the user's font-size setting. Which is the kind of accessibility failure nobody reports; they just stop using it.
- **Touch targets ≥ 48 dp** — Material3 components do this for free; hand-rolled tappables need `minimumInteractiveComponentSize()` or padding.
- **Landscape doesn't crash or clip the composer.** Not a designed experience — just "doesn't break".
- **StrictMode in debug builds** — it names main-thread disk and network I/O at the moment it is written, rather than months later as mystery jank with no author.
- **Demoed against `fake_agent` first, the real stack second.** Every milestone. The fake is the fast loop and the one that can be made to misbehave on purpose.

**These apply to imported files at the moment they are imported.** There is no Stage 0 sweep — a file is brought up to the bar by the milestone that brings it in, which is when someone is actually looking at it. The old app is already clean on colour; it has three touch targets under 48 dp and no StrictMode, and its font sizes are correctly in `sp` (so cosmetic, not an accessibility bug).

### M1 — Onboarding + account surface
Welcome → connect (QR carrying `{server_url}` from `print-qr`, or manual URL; `/v1/health` verify with the design's full error taxonomy) → sign-in (429 countdown, generic error copy).

**The device token is wrapped with an Android Keystore key**, and the app sets `allowBackup=false`. `EncryptedSharedPreferences` is deprecated, but the replacement for it is not *nothing*: DataStore alone is a cleartext file, and this is a long-lived bearer token on a hub that is reachable from the internet (architecture §4). It is not a read-only credential — it can **send messages**, which is to say it can drive an agent holding shell and filesystem tools. So: Keystore-wrapped ciphertext in DataStore (~40 lines, no new dependency, the key never leaves the secure element), and no backup path it can be lifted out of.

**No in-app QR scanner: the phone's own camera app is the scanner.** It reads the `print-qr` code and opens `jarvisapp://connect?base_url=…`, which the app receives via its intent filter. Manual URL entry is the fallback.

**The manifest grows up here.** Stage 0 ships it bare — no permissions, no intent filter, default launch mode — because every one of those is an affordance for code that does not exist yet (§7b, applied to a manifest). This milestone adds all three, and they are one mechanism, not three: `INTERNET` + `ACCESS_NETWORK_STATE` (the first code that talks to the hub), the `jarvisapp://` intent filter (the pairing link), and `launchMode="singleTask"` — without which a link tapped while the app is running stacks a **second** activity, and a second nav graph, on top of the live one.

**`print-qr` emits `base_url` and nothing else** — no agent identity on the wire or in the QR: the app hardcodes "Jarvis" (architecture §4, *Agent-agnostic*, and §10).

**`jarvisapp://connect` ships in MVP** and is *not* part of the deferred deep-link work (§10) — that covers `jarvisapp://chat` and `jarvisapp://app/…`, the in-app routes. Confusing the two would silently kill onboarding-by-QR.

Plus the **menu panel and sign-out** — the account surface pairs with sign-in, and you must be able to sign out. This is *not* the Settings screen (Stage 9); the menu renders its Apps section and an account footer, and no Settings row at all until there is one.

**The splash lands here too — it is this milestone's only new dependency** (`androidx.core:core-splashscreen`, which the old app already carries). It is here rather than at Stage 0 because it exists to *hold the first frame until startup routing knows where to go*, and this is the milestone that builds that routing: the session is read (a Keystore decrypt and a DataStore read, a few milliseconds) before the first screen is chosen, so a signed-in user never sees Welcome flash past. Two rules come with it, both learned in the old app: the launch theme must **not** set `windowSplashScreenAnimatedIcon` — letting the platform default to the adaptive launcher icon is what renders the mark on its documented 240 dp canvas, which the welcome screen reproduces exactly — and the splash's window background must equal the Compose background, or the cold start flashes.

**Starts from — ~25% of a fresh build, the biggest client win in the plan.**

- **Import.** The Keystore token store is **already built**, correctly, with the same reasoning this doc arrived at independently — 256-bit AES-GCM key in `AndroidKeyStore`, ciphertext in DataStore, a decrypt failure returning null rather than crashing. The whole onboarding flow shape comes over, and with it a security property worth keeping *deliberately* rather than by accident: **a confirm screen before any credential is typed, because a pairing payload can name any host in the world.** The no-in-app-scanner decision and the `jarvisapp://` intent filter are likewise already there.
- **Adapt.** Session handling is the real salvage: write-the-new-token-before-revoking-the-old, clear the cache only on an *identity* change rather than on every re-auth, capture-before-overwrite. It arrives with a five-case suite including hostile-pairing-link protection. The error taxonomy for the connect screen survives nearly whole — minus its `AgentDown` branch, which cannot exist any more: the hub no longer calls the agent, so "hub up, agent down" is not a state the client can observe (liveness is deferred, architecture §10).
- **Import — the screens too, not just the data behind them.** This is the first milestone with any UI, so the app shell, navigation graph and onboarding screens arrive here, wired to a real data layer on the day they land. Nothing sits stubbed.
- **Fresh.** Structurally, nothing.

Each imported file is brought up to the standing quality bars **as it lands** (touch targets, `sp` typography) — checked when someone is actually looking at the file, rather than swept once in a phase that isn't running any of it.

### M2 — Plain chat
Room as source of truth + Paging 3. WorkManager outbox. okhttp-eventsource SSE, foreground-only; since-cursor refetch on connect, then attach.

**Three delivery states, WhatsApp-shaped:** clock (queued on device, no server `id`) → ✓ (hub accepted, `id` but no `delivered_at`) → ✓✓ (`delivered_at` set, arriving via `message_updated`). ✓✓ means the agent **received** it, not that it answered — so it lands within a moment of the send, long before the reply. Plus a failed state with a retry affordance for sends the hub rejects. `client_ts` is stamped at compose time and sent with the message.

**Starts from — ~85% fresh, the costliest client milestone.** Six deltas land on the data layer at once and nothing in it survives as code. What *does* survive is design certainty, and one live landmine.

- **Adapt.** The message cache's reconciliation rule — *same client-minted id means same message; adopt the canonical id; never insert a duplicate* — is **already the send-reconciliation paragraph in architecture §5, already built and already tested against 13 adversarial cases.** Take it. Delete its arrival-order counter entirely: the id is monotonic now, so the reason it existed is gone, not merely renamed. The delivery-state enum changes *meaning*, not just names — the old third state was *failure*, this one is *delivery*, and failure now means only a hub rejection, because offline queues instead of failing.
- **Room stays destructive forever** (architecture §7c) — it is a cache of hub state and re-syncs by cursor.
- **Import.** The chat screen and its components arrive **here**, with the data layer that makes them work — reverse layout, sticky day pill, and the landscape-keyboard handling, all real engineering. Its hand-rolled scroll pagination does not come: Paging 3 supersedes it.
- **Fresh.** Paging 3, the WorkManager outbox, the `okhttp-eventsource` client, and the three-tick logic driven by `message_updated`.
- **Read first — the highest-value read on the client, and the easiest to skip** because the file looks like an obvious rewrite target: the old sync/catch-up/recover routines (18 tests) are a fully-worked answer to telling *"nothing happened since I last looked"* apart from *"the server's history was rebuilt underneath me."* Read it **before** designing the Paging 3 `RemoteMediator`, not after.
- **Two bugs the old code already paid for.** A JSON-null helper once returned the four-character string `"null"` instead of a null — and every assistant reply briefly shared one client id and merged into a single cache row. And a `PRAGMA incremental_vacuum` issued through the wrong Room call threw on any statement returning rows: it bricked the app silently until the first bulk delete, then permanently on every cold start.

*Verify:* airplane-mode → sends sit at clock, deliver on reconnect, and reconcile onto the existing row (no duplicates); with `fake_agent` in **slow-turn** mode, ✓✓ appears while it is still "thinking", seconds before the reply (against an instant echo this test cannot fail, so it must not be run that way — A2); stop the agent and confirm sends stall at ✓.

### M2.5 — Rich text + bidi

The markdown renderer, built once as **the component every later milestone calls** — not a branch inside a text widget. M3's captions, M4's media captions, M5's confirmation prose (and the card bodies and form labels of Stage 21, when those renderers arrive), and M6's search snippets all route through it, which is why it lands before them rather than inside M5.

Markdown: bold/italic/strikethrough, inline code, fenced code blocks (language hint + copy affordance), lists, headings, blockquotes, links (scheme-allowlisted), GFM tables. Bidi: per-paragraph direction via first-strong-character, code always LTR, table cells per-cell — `MessageDirection.kt` from the existing app already does this and is kept.

Two constraints from the architecture doc: tolerate incomplete markdown (so streaming doesn't force a rewrite later), and strip to plain text when building a notification body.

**Cache the parsed markdown per message** (keyed on message id). Re-parsing on every recomposition is the one performance trap in this milestone, and it turns a long chat into a slideshow.

**Starts from — ~60% fresh.** The bidi resolver is **imported free**, and it would be easy to get subtly wrong from scratch: it walks code points rather than UTF-16 units, so a surrogate-pair emoji doesn't derail the direction of the paragraph it opens. The renderer's *placement* is also already right — one shared component that every block's prose routes through, direction resolved before rendering, and every call site already using it. Only the body underneath is missing: the old one is a bare text call whose own comment admits the renderer was future work, and no markdown library was ever a dependency. So this milestone writes the renderer into a socket that already exists.

*Verify:* `fake_agent`'s torture-test message renders correctly on device — every markdown feature, plus Hebrew, mixed Hebrew/English, and an RTL table.

### M3 — Chat surface polish
Date pills landed early — built in M2 alongside Paging 3 (`ThreadRows`, the day divider, sticky headers), so this phase no longer owns them. What remains splits in two.

**M3.1 — `before_id` backfill + the unread model.** Wire `backCursor` to a caller on top of M2's REFRESH-only RemoteMediator, and build the unread model (architecture §6c): `last_read_id` in Room advancing only when the newest message is actually visible · divider snapshotted on entering the chat so it stays put while you read · jump-FAB carrying the unread count · never auto-scroll past unread. Both need only `fake_agent`'s many-message echo, so M3.1 is pulled ahead of Stage 3.

*Verify:* seed `fake_agent` to many messages, several pages deep; scrolling up pages older history in via `before_id` with no jank and no event-loop stall; the divider holds its position while you read; the jump-FAB shows the correct unread count and returns to the bottom on tap; messages arriving while you are scrolled up do not yank the view.

**M3.2 — the menus. Long-press message menu: Copy + Share.** Long-press enters a WhatsApp-style **contextual selection** — a selection bar (✕ · count · Copy · Share) replaces the top bar, and tapping more messages extends the set (multi-select). Copy and Share emit **sanitized plain text**, not the raw markdown source — otherwise a heading, `**bold**`, or a `[link](url)` pastes its syntax into a plain field. Plain-only (no raw-markdown option); links render `label (url)`, code stays verbatim, reusing M2.5's plain-text pipeline; a multi-message export joins in thread order. Save-to-device joins at M4, when there is media to save.

**And the `/` slash menu**, populated from `GET /v1/commands` — typed, filtered as you go. It ships in MVP because Telegram has it, and losing it is a regression. Never a hardcoded list: the agent declares its own commands, or a swapped-in agent would show Jarvis's and none would work. `fake_agent` (A2) declares a couple so this is testable. The *browsable* `+` command sheet over the same list is deferred (§10).

**Starts from — ~90% fresh, despite appearances.** Day pills and thread rows already came over in M2. But **the unread model is entirely new** — the old app has no divider, no jump-FAB, no read cursor of any kind — and so are the long-press menu and the slash menu. Two things invert rather than port: its hand-rolled scroll pagination is superseded by M2's Paging 3, and its send-failed footer said *"no retry, ever"*, which is the opposite of what a queue means.

**Resolved (M3.2): the menu refreshes lazily and does not track live re-declares.** The client fetches `GET /v1/commands` the first time the menu could open and caches the result for the app process; it does not refetch on each open, and nothing listens for a live re-declare. The agent can re-declare at any time (`POST /bot/v1/commands` — restart, deploy, config change), so a menu opened long after a mid-session redeploy can lag the agent's real set; accepted for a single-user app. Two refinements were weighed and deferred as post-MVP polish, not built here: refetch-on-open backed by the cache, and an SSE-driven refresh that pushes a re-declare to the client. The list stays agent-declared, never baked into the APK — a swapped-in agent brings its own, and an empty list until one declares is the honest state (§7b).

### M4 — Attachments + voice
Coil images with an auth interceptor, MediaRecorder OGG/Opus, and playback on the **platform `MediaPlayer`** — **Media3 was evaluated here and deliberately not taken**, because a plain seekable bar needs nothing it offers and the marquee feature that would justify it (background playback with a `MediaSession` and lock-screen transport) is itself deferred to §10. Reconsider it there, not here. Attachments render inline by kind — image, audio player, and a **file chip** for everything else (PDF and friends); there is no `document` block, so this is the only path a file takes. The long-press menu gains **Save to device**. And Copy/Share must become **kind-aware** here (honest-UX guard, §7b): a media message's payload is not in `text`, so M3.2's text-only export would silently drop it — Copy the image to the clipboard, Share via `ACTION_SEND`/`ACTION_SEND_MULTIPLE` with the real stream + MIME, or don't offer text-copy on a media-only message. Never the degraded-but-silent version.

**Sending:** the `+` sheet offers **Android Photo Picker** (no storage permission), **SAF file picker**, and **camera capture** (`CAMERA` + `FileProvider`) — up to 10 attachments, thumbnail strip with per-item remove. The client computes each image's `width`/`height` and `blur_preview` at send — it already decodes the picture to draw the queued bubble — and uploads them as passthrough fields (a tiny downscaled thumbnail encoded off the main thread with the platform's own bitmap tools; the same tools decode inbound blurs). No new dependency — Coil/`BitmapFactory` already decode it.

**Starts from — nothing, and the reason is worth keeping.** The old app shipped *zero* attachment or voice UI, deliberately: its composer carries no `+` and no mic, with the comment *"this project does not ship affordances that do nothing."* That is §7b, written by someone else, and it governs this milestone's own open decision below — **a tap that appears to do nothing while a 40 MB file downloads is exactly the failure that rule exists to prevent.**

**Voice notes: hold the mic to record, release to send, slide left to cancel — or slide up to lock.** The composer's input bar is replaced while recording by a pulsing dot, an elapsed timer and the hint *"‹ slide to cancel · release to send"*. Sliding up past the lock threshold latches recording on: the bar becomes discard · pulsing dot · timer · live waveform · pause/resume · send, and the take survives lifting the finger. 5-minute cap, measured against active recording time so a paused span doesn't count against it; reaching it, or leaving the app while locked, stops capture without sending and leaves the bar with send and discard live. A release under about a second discards without a message: the recording bar appearing and vanishing is the feedback, and there is no tap-to-toggle for it to be confused with.

**Video renders as a file chip in MVP** — tap hands off to the system player via `ACTION_VIEW`. It is in the mime allowlist because the agent can consume it (and because cutting it would be a regression against the MVP bar), but MVP does not play it inline. Inline playback is post-MVP (M12), and it arrives with the thing that actually blocks it: **the 50 MB cap rejects most real phone video**, so a player without a size story would just fail more decoratively.

**Tap behaviours:** image → fullscreen viewer with pinch-zoom · audio → play (only one clip plays at a time; starting another stops the current) · file chip (video, PDF, everything else) → `ACTION_VIEW` via `FileProvider`.

Audio player: play/pause, elapsed/total, seek. Plain progress bar — no waveform (§10).

**Open — decide before building: what the client does with the bytes.** The contract settles how the URL is *formed* (the client builds `base_url` + `/v1/attachments/{id}`; there is no `url` on the wire, because the hub does not reliably know its own public address and one hostname resolves two ways — architecture §6), and it now carries an image's `width`/`height` + `blur_preview` so layout and a blur placeholder are known before the bytes are. What it still says nothing about is the client's *behaviour* with the bytes, and these are UX calls, not protocol ones:

- **Images** — streamed and cached by Coil on demand, or fetched once and kept? What is the cache ceiling, and does M9's "clear cache" evict them?
- **Voice notes** — streamed for playback, or fully downloaded first? Streaming over a flaky mobile link stutters; downloading makes playback late.
- **Files and video** — `ACTION_VIEW` needs a **local file**, so a tap must download first. With what progress affordance, and to where — cache, or `Downloads`?
- **Save to device** — a second fetch, or a promotion of something already cached?
- **Offline** — is an attachment fetched once still viewable with no network, or gone?

None of it touches the wire. All of it is visible to the user, and §7b applies: a tap that appears to do nothing while a 40 MB file downloads is the app lying about what it is doing.

*Verify:* on device, both directions, every kind. **Inbound:** an image renders inline at its wire dimensions with its blur standing in until the bytes land, and opens fullscreen; several images render as a grid and page in the viewer; a voice note shows it is *not here yet*, downloads on an explicit tap, and plays with a seekable bar; a document arrives as a chip and opens through `ACTION_VIEW` under its **real filename**, not its id. **Outbound:** photos, a camera capture and documents send through the `+` tray with per-item progress; holding the mic records and releasing sends, sliding left cancels, and the note plays back instantly with the network off — proof it was never re-fetched. **On the selection:** Copy is *refused* on a media-only selection rather than putting an empty string down; Share carries the streams and the text together; Save writes each kind to its own collection and is offered only for a selection it can fully honour. **On a failed send:** retry sits on the bubble and works; discard sits where the retry habit lands and asks first. **And the one that is not on glass:** a cold launch of the debug build reaching the chat screen emits **no StrictMode violation at all** — the phase's own quality bar, and the thing a slice-by-slice pass cannot confirm because it only appears once everything is assembled.

### M5 — Confirmations
**The `confirmation` renderer and the action POST — one block kind, end to end.** Blocks reach the client (decode, persist, survive process death), a confirmation renders, a tap POSTs, and the agent's resolution locks it. Action POSTs are online-only: no outbox, network failure → a retry state, the widget stays tappable (architecture §4's deliberate asymmetry with queued messages, and the one pattern the old app wrote that survives — refuse and never touch the network). `message_updated` is what drives the block to resolved-and-locked, and because the state lives in the message row it survives a restart for free.

**`card`, `form` and `buttons` are not rendered here** (architecture §8). The hub accepts and validates all four kinds, so they round-trip and reach the phone; the client draws the honest *this app does not show that yet* chip in their place, with the rest of the message still rendering. Their renderers are Stage 21. **That is what finally makes the chip testable against a real producer** — `fake_agent` already sends a `card` — where a chip guarding only genuinely-unknown kinds could never be exercised at all, the hub rejecting those by design.

**The chip carries two different messages, and that is a §7b requirement rather than copy** — a kind newer than the APK can honestly be fixed by updating; a kind this app deliberately does not draw cannot. Architecture §5 holds the rule.

**Blocks render alongside `text` and `attachments`, as their own independent element** — the same stacking order M2 and M4 built, gaining a third kind of thing to hold rather than a bound partner for the second. `title`/`body` come from the block's own `payload`, never from `text`, and the block draws whether or not `text` is present. Free, because render order is not contract (architecture §5). Three cases it has to answer: no `text` (the block alone — legal); `text` + attachments + a block, each its own element; and a long-press selection, which still acts on whole messages so Copy/Share are unaffected, and whose tint covers each element it always covered — there is no shared container left to extend it over.

**Three render states, not two.** `POST /v1/actions` can only answer *accepted* — the outcome arrives later, over SSE, after a round trip through the agent — so the block goes **live → awaiting → locked**. The awaiting state is never persisted (on restart the truthful render is the hub's state), and its timeout must not offer a retry: the tap is durable in `bot_updates` and will be delivered whenever the agent returns, so a re-tap sends a second action.

**A resolution the app never saw must still be reconciled.** `GET /v1/messages?since_id=` selects on `id`, and a resolution bumps `updated_at` only — so a confirmation answered while the phone was offline sits below the reconnect cursor and is never refetched, leaving a live-looking button forever. On reconnect and cold start the client re-reads the messages it holds that carry an unresolved block. This needs no new endpoint (`before_id` composes to fetch one message, per §5's own precedent), and it covers a missed expiry PATCH by the same route.

**Both contract holes this milestone used to own are closed, and neither is answered here.** The **`form` field taxonomy** moves with the renderer that forces it (Stage 21, `P21.3`) — inventing a taxonomy for a producer that does not exist is a schema nothing reads. The **destructive-styling signal** is decided *no*, with its reasoning and revisit trigger in architecture §10 (`D46`).

**Starts from — 100% fresh as code.** The interaction route was never mounted, and confirmations used a dedicated bidirectional protocol with no PATCH-shaped analogue, so nothing ports. Two patterns re-aim: the old *"unsupported message"* fallback is this milestone's chip, moved from message level to block level; and the composer's offline pre-flight is dropped on the message path (which now queues) and kept verbatim on the action path.

**`confirmation` is the only kind a real agent sends, which is why it is the only one rendered.** B2 routes it below the LLM, like a Telegram inline-button callback. Every other kind would fall through to the synthesized turn **B4** builds, and B4 is post-MVP (Stage 8) — so a renderer for those kinds would have had `fake_agent` as its only producer for the whole of MVP. When B4 arrives it brings the producer and `P21.1` the renderer, together.

*Verify:* on device, against `fake_agent`. A confirmation arrives and renders as its own independent card — `title` (when present) and `body` from its own `payload`, never from `text` — sitting alongside whatever `text`/`attachments` the message also carries, not bound into either. Tapping Confirm shows it waiting, then locked, and it is still locked after force-stopping the app. With the network off the tap is refused rather than queued. Resolving one by curl while the phone is in airplane mode leaves it locked on reconnect, untapped. A second tap on a settled block re-renders it rather than hanging. A `card` shows the chip with its `text` intact above it. And a confirmation whose `callback_id` the agent has forgotten locks as expired on the first tap instead of doing nothing.

### M-push (after A4) — *last MVP milestone*
FCM data-message → sync → local notification, with the notification built client-side per architecture §5 (*Text*) — M2.5's own parser is what both the thread's renderer and the notification's markdown reduction run on. Tapping it opens the chat at its normal position — the oldest unread ([chat.md](design/chat.md)), or the newest when caught up — never deep-linked to the message that fired it: deep links are deferred (architecture §10).

**A plain notification, not `MessagingStyle`.** `BigTextStyle` carries the expanded body, `BigPictureStyle` an image preview; a shared group key lets the OS collapse a run of them into one card, with **no explicit summary notification of our own** (`minSdk` 29 bundles a shared group on its own — see the grouping bullet). `MessagingStyle` is where inline reply eventually lands — deferred to **M10**, below — and the strings built here survive that move even though the assembly around them does not.

**Two icons.** The status-bar/header **small icon** is a flat monochrome silhouette — Android tints it one colour, so the detailed mark cannot survive there — traced from the Jarvis mark's head. The **large icon** is the full-colour mark (the launcher asset), where detail is allowed. The accent (`Accent`, `#5B7893`, the existing token in `ui/theme/Color.kt`) tints the small icon and the app label only.

**A title line, ours, usually absent.** There is one sender and the header already names it, so a second label repeating "Jarvis" is noise. Set it only when the payload carries a topic worth reading before opening — a `card`/`buttons`/`form` block's own type name, or, for a `confirmation`, the fixed `Jarvis needs your confirmation`, naming what kind of decision this is before its own question (the body) is read — and omit it otherwise, letting the body sit on the header line.

**The body.** When `text` is present it renders under `BigTextStyle`/`BigPictureStyle` stripped to plain text (`markdownToPlainText`) — a link degrades to its label text (never tappable there) and block markdown (headings, bullets, code fences, tables, blockquotes) flattens, since a notification has no form for any of them regardless. A markdown→`Spanned` reduction (`StyleSpan` over bold/italic) was built and tried instead (M-push.8) — **device-confirmed that Android does not render it in the notification body**, so it was reverted; recorded as `D49` (architecture §10), not a revisit candidate. When `text` is absent, the body is synthesised — precedence **text → attachments → block**:

| Message carries | Title | Body |
|---|---|---|
| an image attachment | — | `📷 Photo` |
| image attachments, N ≥ 2 | — | `📷 {N} photos` |
| a voice-note attachment | — | `🎤 Voice message` |
| a file attachment, named | — | `📎 {filename}` |
| a file attachment, unnamed | — | `📎 Attachment` |
| a `confirmation` block | `Jarvis needs your confirmation` | its own `payload.body` — the question itself (falling back to `summary` if `body` is ever blank) |
| a `card` / `buttons` / `form` block | the block's own type, capitalised (`"Card"`/`"Buttons"`/`"Form"`) | the block's own `summary` (M5.5's unknown-block precedent), falling back to a generic line only when `summary` itself is blank |

Settled at this slice, closing the question slice 0 left open: `card`/`buttons`/`form` decode as `UnknownBlock` (Stage 21 has not shipped a structural decode for them yet), so `summary` is the only prose this app can read off them — the same honest-MVP answer the unknown-block chip already gives (M5.5). `confirmation` is the one kind decoded structurally, and its notification reads its own structured fields directly rather than a synthesised label: the fixed title names what kind of decision this is, and the body is `payload.body` itself — reversing an earlier call to withhold the question behind a fixed body, made before the notification's own `VISIBILITY_PUBLIC` stance existed to weigh it against. Every other kind's full body already reaches the lock screen; withholding just this one question was the silent exception, not the safer default.

A `confirmation` notification renders and tap-opens the chat like any other — it carries **no answer buttons** in MVP. The `BroadcastReceiver` + `POST /v1/actions`-from-the-shade path that would add them is deferred to **M10** (below), alongside the `MessagingStyle` move.

**Ships alongside the above:**

- **`POST_NOTIFICATIONS` request** (Android 13+), asked **once per install** — the first time a signed-in user reaches Chat un-asked, covering both sign-in routes. Hard prerequisite — without it there are no notifications at all. It is built here rather than at M1 because asking before anything can notify you is a dead affordance.
- **One channel** (`messages`). Android requires at least one; a channel's behaviour is owned by the user in system settings, so we build no UI for it. The `confirmations` split is Stage 10 — adding a channel later is free, and the failure mode of not splitting is benign (a missed confirmation just times out and the agent doesn't act).
- **Grouping** (`setGroup`) with **no explicit summary notification** — a chatty heartbeat collapses to one card because `minSdk` 29 bundles a shared group on its own. The design's own `InboxStyle` **"5 new messages"** summary was built, then found not to surface on-device — the OS generates the collapsed header from the children and ignores our summary's `contentTitle` — so it was removed with the user as dead weight rather than kept as a value nothing reads. The OS-native bundle still meets design F's intent (one card, not twelve).
- **In-app suppression** — no OS notification while the chat is foregrounded, and foregrounding cancels any already posted. SSE already delivered it; buzzing the phone you are looking at is noise.
- **`VISIBILITY_PUBLIC`** on the lock screen — the full body shows there. Hide-previews / `VISIBILITY_PRIVATE` stays deferred (architecture §10, `D23`).
- **`BigPictureStyle` image preview** — a best-effort bitmap fetch on any message carrying an image attachment (captioned or not), degrading to the plain body line (`📷 Photo` when there is no caption) when the bytes aren't there yet; never blocks the notification post.

**Starts from — nothing, confirmed.** No notification code exists in the old app beyond a single comment referring to *"the FCM that never arrived."* Designed for, never touched.

**Notifications never write read state** (architecture §6c). Dismissing one leaves the message unread — no delete-intent that marks read. The shade is a view of unread, not its store.

**Carried from A4 (the hub half) — three things this milestone inherits:**
- **The `google-services` Gradle plugin breaks CI.** Applying it (needed for `FirebaseMessagingService`) fails `assembleDebug` when no `google-services.json` is present — and it is gitignored (a project-identifier rule: the file carries the project id/number and a package-restricted API key). Arrive with a decision — a committed placeholder, a GitHub Actions secret, or `FirebaseOptions` in code with the plugin dropped — not a red build. Add the `.gitignore` rule for `android/app/google-services.json` **before** the file lands. The app id is `com.jarvis.app` (+ a `.debug` suffix); **both** variants are registered in the one Firebase project, so the merged `google-services.json` carries both client entries — the plugin hard-fails on a variant id absent from that file.
- **The service-account credential on the LXC must not live under `$HOME`.** The hardened unit sets `ProtectHome=yes` (deploy.md invariant 6), so a key under `~/.config` — fine on the dev box — is invisible to the service. Place it at a `/opt`/`/etc` path `ProtectSystem=strict` still allows reading, `chmod 600`, path in gitignored `config.yaml` (`fcm_credentials_path`) — the `agent_token` model. When it lands, that becomes a deploy.md invariant.
- **The live `UNREGISTERED → prune` round-trip.** A4 proved auth + the `HIGH`-priority body against real FCM with a *fake* token (which returns `INVALID_ARGUMENT`); a real `404 UNREGISTERED` needs a real device token that has since been unregistered — reachable only here. Confirm on device that an uninstalled/rotated token prunes its `push_registrations` row.

*Verify:* background the app, have `fake_agent` send → notification appears with the message text, **including with the app swiped away and its process not running**; foreground the chat, send again → no notification, message arrives live; swipe a notification away → the message is still unread on next open. **Spot-check the closed-app tickle→sync across kinds** — an attachment message, a `confirmation` block, and an unread bump all reconcile correctly on the sync a tickle triggers, not just a plain text line.

### Stage 6.5 — Found on glass *(after M-push)*

Device findings from Stage 5 that were not that phase's to fix. The error items are scheduled here rather than fixed in place because the app grows its **last** error surface at M-push — a failed sync behind a notification — and deciding the family's rules against a partial set is how the inconsistency was created in the first place.

**E1 — the hub-reachability banner outlives the condition.** It reports an outage after the stream has reattached and a catch-up has already landed, so the user is told the hub is unreachable while the phone is visibly syncing. Observed directly: the banner still read *"Couldn't reach the hub"* after `GET /v1/events` and a `since_id` catch-up had both succeeded. **Honest UX (§7b) cuts both ways** — a surface that under-reports a failure and one that keeps reporting a failure that is over are the same defect wearing opposite signs.

**E2 — the inline error surfaces are four independent designs.** The composer's hub banner, sign-in's error banner, the confirmation failure strips, and the attachment retry overlay each grew inside the slice that needed them, and they now disagree on the three things that matter: **what persists versus auto-clears**, **what owns a retry versus defers to a live control**, and **where the surface sits relative to the thing that failed**.

That disagreement is not cosmetic, and M5.3 is the proof: its failure strip originally owned a Retry that replayed a stored choice while the block's own buttons stayed live — pressing Cancel sent Confirm. The fix was to strip the action entirely and let the live control be the retry. **Whether that rule generalises is exactly what E2 has to decide**, and it cannot be decided one surface at a time.

**Decide the rules before touching any of them.** The deliverable is the shared rule, not four separate tidyings; E1 is then either a consequence of it or a bug the rule leaves standing, and either answer is informative.

**E3 — the `/` command menu renders every command, with no scroll and no subset.** It is correct at the demo agent's six and unbounded as the real agent's list grows: nothing caps the height, nothing scrolls, and nothing narrows the set beyond the prefix already typed. **Not yet a live defect, and that is why it is recorded rather than fixed on sight** — the failure arrives with the command count, not with a code change, so it will present as the menu quietly eating the screen one command at a time. **The decision it forces is what the menu is for**: a scrollable list of everything, or a ranked subset with the full list somewhere else. That is the same question `D30`'s browsable `+` sheet exists to answer, so the two should be decided together rather than each inventing an answer. **Verify with a producer that has enough commands to overflow** — the demo agent's six cannot show the bug, so this needs a fixture grown for it.

*Verify:* on-glass, per surface — a failure appears, the condition clears, and the surface agrees with reality without being tapped. For E3, a command list long enough to overflow the screen stays usable.

---

**— MVP line —** Everything above ships before anything below. See architecture §8.

---

### M6 — Search + starred messages *(post-MVP)*

**Table: `messages_fts` (FTS5 + triggers), and `GET /v1/search` — the hub half of this milestone, built here.** Nothing before this reads an index, so nothing before this builds one.

**This is the one table whose move is not free, and it is worth being plain about.** M6 is post-MVP, therefore **after A7**, therefore the schema is no longer wipe-and-recreate: creating the index is a **migration**, and the triggers only fire on future writes — so it needs a one-time `INSERT INTO messages_fts(messages_fts) VALUES('rebuild')` to backfill everything A1–A6 accumulated. That is one migration and one command, and it is precisely the work A7 exists to make routine (architecture §7c: migrations are §7c's life-support, not an exception to it). The alternative — carrying an empty index and its triggers through six phases that never query it — buys nothing but an untested table, and would have to be right on the first try with no test that could tell us otherwise.

Server FTS search overlay, and **starred messages**. They ship together because they are two halves of one problem: search is retrieval by *recall*, stars are retrieval by *foresight* — finding a thing again when you can't remember its words (architecture §9). The slash menu moved to M3 (MVP) and the browsable `+` command sheet is deferred (§10), so those are not here.

**Open — decide here: where a star lives.** Client-local in Room (like `last_read_id`, no contract surface, dies with the install) or hub-side (an endpoint and a column, survives a reinstall — which is arguably the entire point of marking something you intend to find later). Nothing above needs the answer, so it is not being decided now; it is decided when this milestone is built.

### M7 — Streaming chips + thinking indicator *(post-MVP)*
Tool-activity chip driven by the ephemeral events; `agent_message_final` tears it down.

Plus a **"Jarvis is thinking" indicator**, mirroring the typing indicator the agent's Telegram channel already shows while it works. The concept is settled — the app makes it visible that the agent is working — and **how it is driven is deliberately undecided**; that's a design conversation, not a foregone conclusion.

### M8 — Apps *(post-MVP)*
Menu Apps section from `/v1/apps`; first app views (memory browser, fitness).

### M9 — Settings + dark theme *(post-MVP)*
The Settings screen — Appearance, Data (cache size, clear), About (version, agent, debug info) — and the **dark palette**. Notification preferences are one row that opens Android's own per-channel settings; that is where the behaviour actually lives.

Sign-out is *not* here; it ships at M1. Change-password stays deferred (`ARCH §10`) — recovery today
is account-recreate, since no CLI `reset-password` exists yet (also deferred, `ARCH §10`).

This is a palette swap rather than a refactor **only because MVP held the theme-token bar** — see *Standing quality bars*. If it didn't, this milestone is where that bill arrives.

### M10 — Notification polish *(post-MVP)*
Where everything post-MVP about notifications collects:

- **The `MessagingStyle` migration** — M-push ships a plain notification (`BigTextStyle`/`BigPictureStyle`, OS-bundled grouping); inline reply needs the conversation shape `MessagingStyle` provides, so the notification is rebuilt onto it here. The synthesised-body strings M-push builds survive the move; the assembly around them does not.
- **Inline reply** (`RemoteInput` → `BroadcastReceiver` → `POST /v1/messages`) — answer Jarvis from the shade without opening the app. Pure client work over the existing endpoint; no contract change.
- **Confirmation shade action-buttons** — the answer buttons a `confirmation` notification does not carry in M-push. `RemoteInput`'s sibling here is a plain action: a `BroadcastReceiver` posting `POST /v1/actions` for the tapped `action_id`, resolving the block without opening the app, on the same `state` + PATCH path the in-app buttons already use.
- **Mark-read action** — a local Room write from the receiver; no server cursor needed at single-device scale. This is the second surface that may advance `last_read_id`, and it is bound by the same rules as the first: architecture §6c, in full. Dismissal is *not* one of them.
- **The channel split** — a `confirmations` channel at max importance, once Jarvis's real notification habits are known and it's clear which messages deserve to break through Do Not Disturb.

### M11 — OS integrations *(post-MVP)*
- **Share target** (`ACTION_SEND` / `SEND_MULTIPLE`) — "share this to Jarvis" from Gallery, Chrome, Files. Reads `EXTRA_STREAM` / `EXTRA_TEXT`, preserves the payload across sign-in, and lands in the composer pre-attached. It reuses M4's upload pipeline entirely.
- **Quick Settings tile** (`TileService`) — a one-tap launcher in the shade.

Both are faster *routes* to capabilities MVP already has, not new capabilities — which is why they are here and not above the line.

### M12 — Video playback *(post-MVP)*
Inline video: a player in the message container, and a fullscreen viewer. It ships with the constraint that currently makes it pointless — **the attachment cap**, which at 50 MB rejects most real phone video. The player is the easy half; what the hub does with a 300 MB clip (raise the cap, transcode, or refuse it in a way the user understands) is the half that matters. Until then, video is an honest file chip (M4).

---

## Sync points with Track B

Track B phases (B0–B6, including B1.5 and B1.6) are defined in **[APP_CHANNEL_PLAN.md](APP_CHANNEL_PLAN.md)**. **This section owns the capability table and the build order**; the Track B plan links here rather than keeping a copy, because the copy is what drifted.

**One structural requirement on B1: the poll loop must be concurrent.** Poll `/bot/v1/updates` in one task, run turns in another — never a serial `poll → process → poll`. This is how PTB already works on Telegram (the fetcher never waits for a handler), so it is the shape the agent has, not a new one.

Three things ride on it. An agent that stops polling while it thinks cannot see anything that arrives mid-turn, which forecloses both cancellation (architecture §10) and any handling of a message sent during a run. And the ack **is** the next poll — so a serial agent stamps `delivered_at` at the same instant its reply lands, and ✓✓ degenerates into a second copy of "the reply arrived" (architecture §5).

**Concurrent polling is not concurrent turns.** Fetch in one task, put updates on a queue, and drain that queue with **one** consumer. Do *not* `create_task` a turn per update — that runs turns for the same user in parallel, which APP_CHANNEL_PLAN accepts as a known failure mode but does not implement against (memory files, `scheduled_events.json` and the confirmation store are shared, and `ask_jarvis` has no lock). PTB's default is exactly this shape: a fetcher that never blocks, feeding a single sequential handler. It costs nothing to structure this way from the start, and it spares restructuring the agent's main loop later.

**And on SIGTERM it must drain: stop fetching, finish what is queued, then exit.** Updates are acked on receipt, so anything fetched and unfinished is already gone from the hub (architecture §7) — and the agent's ordinary restart is a *deploy*, which is the most frequent restart there is. Without a drain, the accepted rare-crash loss quietly becomes a routine, per-deploy one.

| Capability | Track A | Track B |
|---|---|---|
| First round-trip w/ real agent | A1+A2 | B1 |
| Continuity across Telegram ↔ app mid-conversation | — | B1.5 |
| Heartbeat/reminders on phone | A1–A2 (+A4 background) | B3 |
| Voice → agent understands (Gemini native; agent echoes transcription) | A3 + M4 | **B1.6** |
| First confirmation on phone | A5 + M5 | B2 |
| First workout card | A5 + **P21.1** *(the card renderer — post-MVP; M5 renders `confirmation` only)* | B4 |
| Streaming chips | A2 + M7 | B5 |
| Apps section | A6 + M8 | B6 |

**Build order:** **Stage 0** → A1 → **B0** → A2 → M1–M2 → **M3.1** → M2.5 (against `fake_agent`) → **B1** → B1.5 → B3 → A3/M3.2/M4/**B1.6** → B2+A5+M5 → A4/M-push → **A7** **← MVP** → B5+M7 → M6 → A6/B6/M8 → B4+**P21.1** → M9 → M10 → M11 → M12.

The ordering principle: get the hub's two APIs up first, let Android build against the fake agent, then swap in the real agent as early as B1 so every later phase is exercised end-to-end.

M2.5 sits inside the pre-B1 block deliberately: it is the renderer every later client milestone calls, so it is cheaper to have it before M3.2–M6 than to retrofit those onto it. M3.1 (backfill + unread) sits *before* M2.5 in that block — it is list mechanics, not content rendering, so it never calls the renderer and does not wait on it; it needs only `fake_agent`'s many-message echo, not the real agent, so gating it on Stage 3 would be arbitrary. M3.2 (the menus) stays in Stage 4.

---

## Verification strategy

- **Hub:** pytest contract tests (httpx `AsyncClient`) + curl scripts; SSE via `curl -N`; idempotency double-POST; restart-replay of unacked updates.
- **Android:** every milestone demoed against `fake_agent.py` first, the real stack second.
- **Backend-down drill** (coordinated with Track B's B3): stop the hub LXC → reminders still reach Telegram, the agent backs off cleanly, the backlog drains on restart.

### M13 — Message provenance *(post-MVP)*
Render an *automated* message — a templated reminder, a canned acknowledgement — differently from prose the model actually composed (architecture §9).

**Starts with a contract change, not a renderer.** There is no field for this today, and the tempting one is wrong: `meta.source` carries the **trigger** (`heartbeat`/`reminder`/`notifier`), not the **authorship**, and a reminder can be either LLM-composed or canned — so `source` cannot tell them apart. It is also non-branchable by design (architecture §4). So this milestone: agree a universal authorship field with Track B, add it to the contract, *then* decide what the UI does with it.

**And decide whether the UI should do anything at all.** §7b: a visual distinction the user cannot act on is decoration pretending to be information. It has to earn the pixel.
