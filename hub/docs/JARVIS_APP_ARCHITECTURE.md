# jarvis-app — Architecture (Track A)

**What this doc is:** the durable design of the jarvis-app system — the problem, the shape, the contract, the locked decisions. It is the *what and why*. It outlives the build.

**Companions:**
- **[JARVIS_APP_IMPL.md](JARVIS_APP_IMPL.md)** — the *how*: phased work, per-phase deliverables and verification.
- **[JARVIS_APP_CHECKLIST.md](JARVIS_APP_CHECKLIST.md)** — ordered task list, progress tracking only.
- **[APP_CHANNEL_PLAN.md](APP_CHANNEL_PLAN.md)** — Track B, the agent-side adapter that lives in `jarvis-agent`.

**Repo:** this one — `backend/` (FastAPI hub) + `android/` (Kotlin/Compose client) + `docs/`. Nothing in Track A lands in `jarvis-agent`.

**Design source of truth:** Claude Design project *"Jarvis Android app design brief"* (`9e8f2146-d1f6-48ed-9511-d23fdf626786`) — chat + widgets, content types A–M, onboarding, dates/unread, search overlay, slash menu, add-sheet, voice recording. A previous app implementing this design was built; its **UI layer is kept** and its data layer is rebuilt, along with roughly a third of the hub. What survives, what changes, and why is in the implementation plan, per phase.

---

## 1. Problem

Jarvis speaks only Telegram. Telegram caps what a personal agent can render (inline keyboards only), owns the transport, and can't grow into agent-published data apps. We want a first-party Android app with rich in-thread widgets — without the agent codebase learning anything about it.

## 2. Shape

The hub is a **self-hosted Telegram-Bot-API clone for exactly one bot and one user**: the Android app is the "Telegram client" (HTTPS + SSE to the hub), and jarvis-agent is the "bot" that connects **out** to the hub via long-poll. Neither hub nor app ever imports or addresses jarvis-agent.

```
[Android app] ⇄ HTTPS+SSE ⇄ [jarvis-hub backend] ⇄ bot API (agent connects OUT) ⇄ [gateway/channels/app/]
 keep existing UI            sibling LXC, FastAPI     long-poll, like PTB          Track B — APP_CHANNEL_PLAN.md
```

**Why long-poll rather than a hub→agent webhook.** Default-deny inbound on the agent LXC is a *choice*, so it cannot be the reason on its own. Four that stand without it:

- The agent runs an LLM with filesystem and shell tools. An inbound port whose purpose is *triggering agent turns* is a surface worth not having, tailnet or no tailnet — this is the reason the deny-inbound policy exists, not a consequence of it.
- A webhook makes the **hub smart**: it would own an agent URL, a retry queue, backoff, and a dead-letter story for "agent was down for three hours." Today the updates simply sit in SQLite until the agent collects them. The hub stays dumb, the agent stays smart.
- The app channel then **mirrors the Telegram channel structurally** — PTB polls too — so the adapter is the same shape as the code beside it, and the agent has one inbound mechanism rather than two.
- **Liveness is free**: a parked poll every ≤25 s is a heartbeat. A webhook hub knows nothing about the agent until a delivery fails.

Note what the transport does *not* decide: whether a crash mid-turn loses a message or replays it (§7). That is a question of who owns durability, and it lands the same way under either transport.

A hub→agent SSE stream would also work outbound-only, and is rejected for a different reason: it has no **delivery receipt**. `Last-Event-ID` is a *resume cursor*, not an ack — the hub learns nothing about what the agent has received while the stream is healthy, and sees an id at all only if the agent reconnects. So there would be no signal to stamp ✓✓ with (§5) and no safe moment to delete an update. Long-poll's `offset` is both at once.

## 3. Research-backed foundations

Verified against Slack / Telegram / Matrix / Discord / Anthropic primary docs:

- server-monotonic message `id` as the sync cursor
- `client_msg_id UNIQUE` for idempotent offline sends
- SSE receive + plain POST send (no WebSocket)
- `text` is **optional prose**, not a mandatory fallback — see §5. (An earlier draft mandated it on every message, citing Telegram; Telegram's `sendPhoto`/`sendVoice` take *optional* captions, so the precedent never supported the rule.)
- refetch-not-resume for dropped streams
- server-side FTS5 search
- long-lived bearer device tokens (hash stored), QR-provisioned

## 4. Decisions locked (with Roi, 2026-07-12)

| Decision | Choice |
|---|---|
| Backend stack | Python + FastAPI, SQLite (WAL), sibling LXC on the Proxmox host |
| Reachability | **Tailscale Funnel** — the hub is published at a public `*.ts.net` HTTPS URL with a real Let's Encrypt cert. The LXC dials *out* to the Tailscale edge, so nothing inbound is ever opened on the home router, and no port forward exists. **Not tailnet-direct:** the phone's tailnet connection drops on its own, and a chat that silently stops receiving whenever the VPN blinks is precisely the feature §7b forbids — worse, the push path would break with it (§6b), so a reminder would simply never arrive. Consequence to internalise: the hub is **actually public, not hypothetically** — argon2id, rate limits and hashed tokens are load-bearing, not precautionary |
| Push | FCM **data-only** tickle `{"type":"sync"}` behind a `PushSender` interface (ntfy swap-in possible); push is an accelerator over cursor sync — failure means late, never lost; notification body = message plain-text after local sync |
| Existing Kotlin app | Keep UI/design layer; rebuild data/network from scratch |
| Hub store scope | App-channel transcript **only** — no Telegram mirroring, no historical backfill; FTS search covers app history only; the app starts empty on day one |
| Read/unread state | Client-local (Room/DataStore); a per-device `last_read_id` endpoint is a later additive option if a second device ever appears |
| Onboarding QR | A `jarvisapp://connect?base_url=…` deep link generated by a hub CLI (`print-qr`), carrying **`base_url` and nothing else**. The phone's own camera app is the scanner; manual URL entry is the fallback. Password login is the **single** token-minting path (no one-time provision tokens) |
| Offline sends | **Queue, with three-state delivery.** WhatsApp-shaped: clock = queued on device · ✓ = accepted by the hub · ✓✓ = **the agent has the message** (received — not answered). The third tick is real, not inferred: the bot API is ack-by-offset, so the agent's next poll tells the hub it has the message, and under the concurrent fetcher (§5) that poll is milliseconds later. Messages stuck at ✓ are also the cheapest signal that the agent is down |
| Stale queued sends | A queued message can land long after it was written ("remind me in 10 minutes", delivered 3 h later). The client stamps **`client_ts`** at compose time and the hub passes it through; the **agent** decides what an old message means. The hub stays dumb, the agent stays smart. No expiry, no dropped sends |
| Offline widget actions | Fail fast + retry affordance (no action outbox); hub re-validates every action against current block state (expired/stale → structured error + current state, app re-renders); forms keep local drafts in Room until submitted. **The asymmetry with queued messages is deliberate:** an action is bound to a block state the hub re-validates, so a stale action is *invalid* (the confirmation already resolved) and failing it is correct. A stale message is merely *old* — still meaningful, and `client_ts` gives the agent what it needs to judge |
| Agent-agnostic | **Swappable, not simultaneous.** One agent at a time; the bot API is the boundary, so replacing jarvis-agent with another agent means writing an adapter, not touching hub or app. No `agent_id`, no switcher, no multi-connection data layer. The slash menu and apps registry are agent-*declared* (never hardcoded in the APK), and the transcript belongs to the hub, so it survives a swap. Corollary: `meta.source` is informational — the app must not branch on it, since `heartbeat`/`reminder`/`notifier` are Jarvis's concepts, not universal ones |
| Users | **One user for now; not foreclosed.** Single-user everywhere in v1 (no per-user threads or push routing), but the `users` table keeps a second person additive rather than a rewrite |
| Contract enforcement | The hub's Pydantic models are the single enforcement point (strict validation, field-level 422s); the agent stays dict-loose; `fake_agent.py` doubles as executable examples of valid payloads |
| **`text` is markdown** | Every message's `text` renders as markdown — bold/italic/strikethrough, inline code, fenced code blocks (language hint + copy affordance), lists, headings, blockquotes, links, GFM tables. **No `format` discriminator**: plain text is a subset of markdown, and the escape hatch for literal content is a code fence, which markdown already provides. The agent sets nothing. Consequence: `table` and `code` are **not** block kinds — everything presentational is markdown; blocks are only what is interactive or structural |
| SSE posture | Foreground-only connection; background delivery = FCM data tickle → `since_id` sync → local notification; reconnect = refetch-then-attach, never mid-stream resume |
| Hub durability | Hub LXC joins the existing Proxmox vzdump backup schedule; deploy includes one restore drill |

**Contract hygiene defaults:** retention = forever (per-attachment 50 MB cap; mime allowlist: images, OGG/Opus audio, video, PDF) · uniform error envelope on every non-2xx · `bot_updates` rows deleted once acked by offset · `/v1/search` paginated (`limit`+`offset`) · search jump-to-context = two calls (`before_id`+`since_id`; `around_id` only if that proves annoying) · hub runs as **one** uvicorn worker (in-memory SSE fan-out + long-poll wakeup break under multi-worker) · `list-devices`/`revoke-device` CLI for lost phones · ISO-8601 UTC on the wire, app renders local · **HTTPS everywhere** — Funnel terminates TLS, so there is no cleartext transport and the Android release build permits none (no `networkSecurityConfig` exception; the base URL is user-supplied at pairing, so an exception could not be scoped to a host anyway and would have to allow cleartext to *everywhere*).

**One worker means the event loop *is* the server. Nothing blocking or CPU-bound may run on it.** This is a constraint on the code, not only on the deploy: a single stalled loop stalls *every* client at once — every SSE stream, every hanging bot long-poll, every send — because they are all parked on it. The rule exists because the acute case is one we deliberately signed up for: **argon2id is designed to be slow**, so a synchronous verify inside an async endpoint hands an unauthenticated caller a way to freeze the message stream by doing nothing but guessing passwords (A1 says how to hold the line). The chronic cases are quieter and arrive later — a large FTS5 query (M6), a 50 MB attachment write (A3) — and neither needs solving today. They need a rule to check themselves against, so that the day the stream starts stuttering is not the day this gets discovered.

---

## 5. Shared Contract v1

**Canonical: the hub's Pydantic models.** `docs/CONTRACT.md` is **generated** from them (A1) — JSON Schema plus the endpoint list — so it cannot drift from the code by construction. It is never hand-edited.

**This section is not the spec.** It is the *argument* — why `text` is markdown with no discriminator, why affordance-only blocks carry no prose, why `text` cannot be a fallback, why `v` sits on the block. The shapes below are illustrative, and where they and the models disagree, **the models are right**. Keeping the reasoning here and the shape in code is what stops there being three copies of the contract, which is how the last drift happened.

**Skew is detectable, not hoped-for.** `GET /v1/health` reports `contract_version`; the agent reads it at startup and logs a warning on mismatch (it does not hard-fail — the hub's strict validation already rejects bad payloads with a 422; this exists so a *silent* skew has a voice).

### Message (persistent unit; `id` = cursor)

```json
{"id": 412, "client_msg_id": "…|null", "role": "user|assistant",
 "text": "markdown|null", "blocks": [{"kind": "…", …}]|null,
 "attachments": [{"id", "kind", "mime_type", "size", "filename?", "duration_ms?", "width?", "height?", "blur_preview?"}],
 "meta": {"source": "user|agent|heartbeat|reminder|notifier"},
 "client_ts": "…|null", "delivered_at": "…|null",
 "created_at", "updated_at"}
```

**There is no version field, on the block or the message.** Versioning a block schema would only pay off if we shipped two versions of it at once, and §7c says we never do — so a `v` would be a field nothing reads, which is the same claim we can't cash that removed `meta.turn_id`. The degradation path survives on a narrower and more honest trigger: **an unknown `kind`**. That one is not a compatibility hedge, it is physics — a phone cannot update in the same instant as the server, so a hub that learns a new kind will always, briefly, be talking to a client that hasn't. `role` is `user|assistant` for the same reason: a `system` role had no producer, and §10 already concluded there is no system traffic.

**Delivery state.** `client_ts` is stamped by the client at compose time (null for agent messages) — it is what lets the agent recognise a message written long before it arrived. `delivered_at` is stamped by the hub when the agent acks the message off `/bot/v1/updates`, and its transition fires a `message_updated` event. Together they drive the three send states: queued (no server `id`) → accepted (`id`, no `delivered_at`) → received (`delivered_at`).

**The ack means *received*, not *processed*** — and that is what makes ✓✓ worth showing. The bot API has one cursor: the `offset` on the agent's next poll simultaneously requests the next batch and acknowledges everything below it. There is no separate ack call. So the agent's fetcher advances the offset the moment a batch is in hand and re-polls immediately, while the turn runs in another task — the concurrent poll loop B1 is required to have. ✓✓ therefore lands milliseconds after the send and means *Jarvis has your message*, not *Jarvis has answered*.

The alternative — acking only once the turn is done — forces a serial loop (re-polling with an unadvanced offset just re-delivers the update already in flight), which would stamp `delivered_at` at the same instant the reply arrives and leave the tick saying nothing the reply doesn't. It would also make the app channel behave *differently from Telegram*, where PTB's fetcher likewise never waits for a handler. See §7 for the consequence this accepts.

`client_ts` vs `created_at`: identical for a normal online send, and they diverge only when a message was queued — the gap between them *is* the staleness. Two rules follow. **`client_ts` is agent-facing, not user-facing:** the bubble renders `created_at`, because the timeline orders by server `id`, so a message composed at 09:00 and delivered at noon sits among the noon messages and a 09:00 label would read as a bug. **It is a hint, not a fact:** it comes from a device clock, so the agent treats a wild value as noise, and the hub never branches on it — it only carries it.

### Composing a message

A message carries `text`, `attachments`, and `blocks`. **Any of them may be absent; at least one must be present** — that is the one composition rule the hub validates. So Jarvis can send a bare image, a bare voice note, or a bare confirmation, and you can send a voice note with no caption, without the contract forcing anyone to invent a caption they don't have.

**Affordance-only blocks carry no prose.** `confirmation` and `buttons` have no `title`, `prompt` or `body` field — they are buttons and nothing else:

```json
{"kind": "confirmation", "callback_id": "del_842", "state": null}
```

So "Delete Severance with files (1.2 TB)?" has exactly **one** place it can live: the message's `text`. This is a *schema* doing the work a rule would otherwise have to: if the block had a text field too, the agent could fill both and the question would render twice — and "don't fill both" is a convention the LLM forgets, Track B forgets, and we forget. The schema simply cannot express the bad state. (`card` and `form` do carry their own content — title, body, field labels — and there is no ambiguity there, so they keep it.)

This is Telegram's `sendMessage(text, reply_markup=…)`: text renders, buttons attach below, nothing is said twice.

It is also why `text` **cannot** double as a fallback for an unknown block: a fallback would have to restate the block's content, which is precisely what we just made impossible. Instead — an **unknown block kind** renders a quiet *"Update the app to see this"* chip in its place, and the rest of the message still renders.

**Render order is not contract.** The default is `text` → `attachments` → `blocks`, but nothing about it goes on the wire: the agent never sees it and the hub never enforces it. It is purely how the client stacks three things it already holds — so varying it by type later (images above their caption, WhatsApp-style, while blocks stay last) is a layout change in one file, with no migration and no coordination with Track B. Pick one; stay unfixated. Interleaving (text, image, text, image) is the only thing the fixed order forbids, and the escape hatch is free: send two messages.

### Text

`text` is **markdown**. One renderer handles it — the same component every block calls for its own prose (card body, form labels), never a branch inside a "text widget".

Two rules the renderer must hold from day one:

- **Bidi-aware.** Direction resolves per paragraph via the Unicode first-strong-character rule (Hebrew / English / mixed). Code blocks are always LTR; table cells resolve per-cell. The user's own bubble stays right-aligned regardless of script; the assistant stays left.
- **Tolerant of incomplete input.** Renders best-effort on unclosed fences and half-written tables, so token-delta streaming (`agent_stream_delta`, deferred) doesn't force a rewrite.

Link schemes are allowlisted — **`http` and `https` only**; anything else renders as inert text. (Not `jarvisapp`: deep links are deferred, and permitting a scheme nothing handles would ship a link that does nothing when tapped. The allowlist grows the day a router exists to receive it.)

**The notification body is derived here, and only here.** It is the message's markdown **stripped to plain text client-side**, at the point the notification is constructed after sync — no server-side derivation, no extra field on the wire. And since `text` is optional, a message that has none gets a body synthesised from whatever it *does* carry: "📷 Photo", "🎤 Voice message", "Jarvis needs your confirmation".

### Blocks

**Attachments are bytes; blocks are interaction.** A block is something you *tap*. An image, a voice note, a PDF is an **attachment**, rendered inline by the client (image, audio player, or a file chip for everything else) — there is no `document` kind, and no `image`/`audio`/`file` kind, because a file arriving two different ways would leave the agent with no rule for choosing. The mime allowlist on `attachments` already covers them.

Every attachment also carries an optional `filename` — the original name from the multipart upload, which the hub **captures** (`file.filename`) rather than the uploader computing; the file chip shows it, falling back to a type label when absent. An image attachment also carries `width`/`height` and a `blur_preview` (the bytes of a tiny downscaled thumbnail — a few hundred bytes of WebP/JPEG, base64 on the wire; the field name stays algorithm-neutral and the encoding is an implementation detail, not contract) — **uploader-computed passthrough, exactly like `duration_ms`**: the hub carries them and decodes nothing (§4), the client reserves exact layout from the dimensions so the thread never reflows when an image lands, and shows the blurred thumbnail while the bytes download. Optional — an uploader that omits them degrades to placeholder-then-measure, never an error.

The same principle removes `table` and `code`: everything **presentational** is markdown in `text`. So blocks are only what is interactive.

| Kind | Carries | Prose? |
|---|---|---|
| `card` | title, subtitle, optional image, body, actions | **yes** — its own content |
| `form` | labelled fields + submit | **yes** — its own labels |
| `buttons` | `options: [{action_id, label}]`, `state` | **no** — labels only |
| `confirmation` | `callback_id`, `state: null\|confirmed\|cancelled\|expired`, optional button labels | **no** |

The "prose?" column is the load-bearing one — see *Composing a message* above. `buttons` and `confirmation` have nowhere to put a question, which is what stops it being asked twice.

`buttons` absorbs what a separate `choice` kind would do — select-then-lock falls out of the `state` field and the PATCH → `message_updated` path that `confirmation` already uses. One mechanism, two kinds.

**Extending the taxonomy.** A new kind costs a Pydantic model + a Compose renderer + a `fake_agent` example — no new endpoints, no new events, no migration. Three generic mechanisms are inherited for free: `state` + PATCH + `message_updated` (any interactive kind), `POST /v1/actions` (one action endpoint for all kinds), and the unknown-block chip.

The strictness is deliberately **asymmetric**:

- **The hub is strict.** Unknown kinds are rejected, not waved through — otherwise a typo (`"crad"`) would silently degrade to plain text instead of raising a 422, gutting the one place agent bugs get caught. The cost is that a new kind needs a hub deploy before the agent can use it; hub and agent are both ours, on the same host, so that is one deploy.
- **The client is lenient.** An unknown kind → the block is replaced by a quiet *"Update the app to see this"* chip; everything else in the message still renders. This is what lets an old APK survive a new kind — the phone updates on its own schedule, and it degrades to something honest rather than a blank bubble. The alternative (mandating that `text` restate every block, so it can serve as a fallback) would tax every message forever to hedge a version skew between two components we control.

Widget resolution = agent PATCHes the message (`blocks[].state`) → `message_updated` → widget states persist across app restarts because they live in the message row.

### Client API (`Bearer <device_token>`)

- `GET /v1/health` — unauthenticated, identifiable shape (onboarding "verify server" step); reports `contract_version`
- `POST /v1/auth/login {username, password, device_name}` — argon2id; 401 generic ("username or password incorrect"); 429 + `retry_after_s` for the countdown UI · `POST /v1/auth/logout`
- `GET /v1/messages?since_id|before_id&limit` — cursor pagination both directions
- `POST /v1/messages {client_msg_id, client_ts, text, attachment_ids?}` — idempotent replay returns the existing row
- `POST /v1/attachments` (multipart; voice = OGG/Opus + `duration_ms`) · `GET /v1/attachments/{id}`
- `POST /v1/actions {message_id, action_id, values?}`
- `GET /v1/events` — SSE (catalog below)
- `GET /v1/search?q=&limit&offset` — FTS5, paginated (hit = message id + snippet + ts; match-stepping UX is pure client work over this response)
- `GET /v1/commands` — slash menu
- `POST /v1/push/register {platform, token_or_topic}`
- `GET /v1/apps`, `GET /v1/apps/{id}/query` (later)

### Bot API (`Bearer <AGENT_TOKEN>`, single static token)

- `GET /bot/v1/updates?offset=&timeout=25` — hanging long-poll, Telegram `getUpdates` semantics; `offset` acks everything below it; unacked updates replay on agent restart — meaning updates the agent **never received** (queued while it was down). Once handed out and acked, an update is gone: replay does not cover the crash-mid-turn loss in §7
- `POST /bot/v1/messages {text, blocks?, attachment_ids?, meta?}` · `PATCH /bot/v1/messages/{id}`
- `POST/GET /bot/v1/attachments`
- `POST /bot/v1/events` — ephemeral SSE fan-out (tool chips, deltas), never persisted
- `POST /bot/v1/commands` · `POST /bot/v1/apps`, `POST /bot/v1/apps/{id}/results` (later)

Updates: `{update_id, type: "message"|"action"|"app_query", ...}`. Action updates additionally carry the source block's kind — `{"block_kind": "confirmation"|"form"|"buttons"|…}` — stamped by the hub from the same current-block-state lookup it already performs for re-validation. This is what lets the agent route actions with a typed switch instead of payload sniffing (Track B, B2).

### Conventions

- Every non-2xx response is `{"error": {"code", "message", "retry_after_s"?}}` (the onboarding error taxonomy maps to `code`)
- Timestamps ISO-8601 UTC; the app renders local
- **`client_msg_id`** = client-generated UUIDv4, global UNIQUE — a *reconciliation key only*. The server `id` is message identity (Room PK, history, paging, search). History rows carry `client_msg_id` so replays reconcile onto existing rows, never duplicate.
- **Send-reconciliation:** the app writes a local Room row keyed by `client_msg_id` (no server id yet → "sending" bubble); the POST response, the `message_created` SSE event, or any later history fetch carries both ids — the app matches on `client_msg_id`, stamps the server `id`, and any incoming copy reconciles onto the existing row instead of inserting.

### SSE event catalog

`message_created` / `message_updated` (persistent; SSE `id:` = message id) · `tool_call_started` / `tool_call_result` / `agent_stream_delta` / `agent_message_final` (ephemeral, no `id:`).

**The ephemeral events will need a correlation key, and it isn't in the contract yet.** A tool chip has to attach to *something*, and the message it belongs to does not exist yet while the turn is running — so when streaming lands (M7 / B5), a turn identifier is what ties the chips to the message that eventually arrives, and `meta.turn_id` is the natural home for it. It is deliberately **not** in v1: nothing consumes it, `meta` is a JSON blob so adding it is free and needs no migration, and a field nothing reads is a claim the system can't cash.

Reconnect contract: refetch `GET /v1/messages?since_id=<last local row>` then attach the stream; never mid-stream resume.

---

## 6. Deployment topology

Hub runs in a **new sibling LXC** on the same Proxmox host as jarvis-agent: FastAPI under one uvicorn worker, systemd unit, SQLite (WAL) on local disk, attachments on disk, bound to **loopback only**. Tailscale Funnel publishes it. The LXC joins the existing vzdump backup job.

**The hub is the only internet-facing process in the system, and it holds the password hash, every device token, and the whole transcript.** That is why it gets its own container rather than sharing the agent's: a compromise of the public surface must not also hand over the agent's API keys.

**One hostname, two paths — and the app never chooses.** Public DNS resolves it to Tailscale's Funnel edge (over the internet); MagicDNS on a tailnet device resolves it to the node's tailnet IP and goes direct over WireGuard, bypassing Funnel entirely. The app holds a single `base_url` either way. Two consequences that matter:

- **Only the phone's SSE crosses the public edge.** The agent is a sibling on the same host, so its long-poll resolves over MagicDNS and never traverses Funnel — Funnel idle timeouts cannot cut a 25 s hanging `GET /bot/v1/updates`.
- **The client IP arrives differently on each path**, which is a trap for the rate limiter, not a curiosity. The Funnel path carries a trustworthy `X-Forwarded-For` (the edge overwrites any client-supplied value) and the header `tailscale-funnel-request: ?1`. The tailnet path carries **no `X-Forwarded-For` at all** — so a limiter that trusts the header unconditionally can be walked straight past by a forged one. Trust `X-Forwarded-For` *only* when the Funnel header is present; otherwise use the peer address (A1).

**The app must be the sole authority on that trust — which makes it a deployment setting, not only an app-code guarantee.** Uvicorn ships its own proxy-header handling (`proxy_headers=True`, trusted-proxy list `127.0.0.1` by default), and it runs *before* any application code sees the request. Funnel (and the tailnet path too) always proxies to uvicorn's loopback socket, so the peer is always `127.0.0.1` — which means uvicorn's own middleware rewrites `request.client` from `X-Forwarded-For` on *every* request, Funnel header present or not, before the app's own Funnel-gated check ever runs. A request that forges `X-Forwarded-For` and omits the Funnel header would already be laundered by the time it reaches the app: the "peer address" it falls back to is the forged value, and nothing in the handler can tell the difference — the true peer is gone from the scope. So uvicorn's proxy-header trust must be off in production (A-deploy); the app cannot compensate for it once the rewrite has happened.

---

## 6b. Background delivery

The push path must work with **the app closed and its process not running** — that is the normal case, not an edge case, and it is the one that decides whether a reminder is worth anything.

- **FCM data messages are sent high-priority.** Normal priority can be held indefinitely in Doze. Android starts the app's process and calls `FirebaseMessagingService` even when the app has been swiped away — this is exactly how WhatsApp works, and nothing here is harder than what it does.
- **A force-stopped app receives nothing** (Settings → Force Stop, or an aggressive OEM battery-killer). This is OS policy and it breaks *every* messaging app on Android, WhatsApp included. There is no fix and it needs none: the foreground sync recovers everything on next open. Nothing is lost, it is only late.
- **On an aggressive OEM** (Xiaomi, Huawei, Oppo — which whitelist WhatsApp but not us), the remedy is a one-time "don't optimise this app" toggle. On a Pixel or Samsung this does not arise.
- **The sync runs on every foreground**, not only on push. This is the safety net that makes the previous three bullets survivable: **push is an accelerator, never the source of truth.** A dropped tickle means a message is late, never lost.

## 6c. Unread

**`last_read_id` in Room is the only source of truth.** It advances on a genuine read *intent*, and on nothing else:

- the **newest message becomes visible on screen** (not "the app opened" — you may have glanced and locked the phone; not "you scrolled" — you may have scrolled *up* to find something old);
- or you tap **mark-as-read** on a notification (M10), which is the same claim, made from a different surface.

**Notification *lifecycle* events never write read state.** Dismissing a notification means "get this off my screen," not "I read it" — so it writes nothing, and the message stays unread. Pushes can be dropped in Doze, arrive late, or never fire at all; none of it touches read state, because read state was never stored there. Wiring dismissal to mark-read is the mistake this rule exists to prevent: it puts the truth in a surface with no history, so once the shade and the app disagree, nothing can reconcile them.

**Writes are monotonic:** `last_read_id = max(last_read_id, id)`. A stale notification tapped an hour late must not *rewind* read state, and a grouped notification carries the **newest** id so marking it read clears the whole group.

Three consequences for the UI:

- **The divider is pinned for the visit.** On entering the chat, snapshot `last_read_id`; draw the divider from the snapshot so it stays put while you read, rather than sliding ahead of you and vanishing at the bottom. Recomputed next visit.
- **Never auto-scroll past unread.** Restore position on open; the jump-FAB carries the unread count (`id > last_read_id`) and goes to the bottom when *you* ask. Messages arriving while you are scrolled up must not yank the view.
- **Foregrounding the chat cancels all notifications.** The shade and the in-app divider may then disagree — notifications gone, divider still showing five unread because you haven't scrolled down. That is correct: they answer different questions, *"did the phone tell me?"* and *"have I looked at it?"*

## 7. Flagged decisions

- **Bot updates are acked on receipt, so a crash loses everything fetched and not yet completed.** The ack is the agent's next poll (§5), which goes out while the turn is still running, so the hub has already deleted the update by the time the agent dies. And the scope is not one message: **the fetcher never stops.** Three messages arriving during a long turn are all fetched, acked, deleted from the hub, and queued in the agent's memory — a hard crash takes the whole queue. A global turn lock (the remedy APP_CHANNEL_PLAN names for concurrent same-user turns) would widen the window further, since the queue could then sit behind a heartbeat turn rather than a millisecond gap.

  **Nothing recovers them, and that is the part to be clear-eyed about.** The §10 liveness watchdog catches a *dead* agent (no poll for N minutes). It cannot catch the failure receipt-ack actually creates: an agent that restarted, is polling happily, is healthy — and silently dropped its queue. The ticks can't catch it either, because those messages were acked, so they read ✓✓. Recovery is human: you notice Jarvis never answered, and you send it again. That is acceptable at single-user scale, but it is *vigilance*, not a mechanism.

  **This is only tolerable because a graceful shutdown drains.** The agent's ordinary restart is a deploy — SIGTERM, not SIGKILL — and a deploy is the *most frequent* restart there is. So the agent must stop fetching, finish what it holds, and only then exit; otherwise the loss stops being a rare-crash risk and becomes a routine one, silently, on every deploy. With draining, what remains is OOM, kernel panic, power cut, `kill -9`. That is the risk being accepted here, and it is a much smaller one. The requirement lands on B1.

  **It is not a new exposure**, which is why the trade is still worth taking: it is what the agent has always done on Telegram, where PTB's fetcher acks as soon as it has the batch. The alternative trades a *lost* message for a *replayed* one — re-running tools that already fired — while also serialising the poll loop and killing the ✓✓ tick. If durability is ever wanted, it is bought agent-side: persist the update before acking, re-process on restart. No hub change, no contract change.
- **The bot API is public, and a static token is the only thing guarding it. Accepted for v1.** Funnel publishes a *port*, not a selection of paths, so `/bot/v1/*` reaches the internet alongside the client API. Where the login path has argon2id, rate limits, a lockout and a revocation CLI, the bot path has **one static bearer token and no rate limit at all** — the more valuable credential, protected by less. Written out so this stays a decision rather than an oversight, `AGENT_TOKEN` grants:
  1. **Read every message you have ever sent Jarvis** — that is precisely what `/bot/v1/updates` returns.
  2. **Post as Jarvis**, `confirmation` blocks included — phishing you from inside the one channel you trust.
  3. **Silently eat your messages** — the subtle one. Polling with a higher `offset` *acks*, and acked updates are **deleted** (§5), so an attacker consumes your messages before the agent ever sees them. You get ✓✓ and silence — a failure the bullet above establishes has *no recovery path*.

  This is tolerable only because the token is a high-entropy secret living on two machines we own, so **two conditions are part of the decision, not optional hygiene**: generate it with real entropy (32 random bytes, never a memorable string), and keep it out of logs, backups, and anything that leaves the host. **Brute force is not the threat; leak is.** The remedy is cheap and deliberately not taken now — §10.
- **A locked voice take's cleanup can be skipped on `onCleared`, and the worse case is not the obvious one.** `ChatViewModel.onCleared()` cannot be `suspend`, so cancelling a live recording runs on a detached `CoroutineScope` nothing joins. On process death the OS reclaims the encoder and the microphone regardless, leaving only an orphaned temp file — the cheap case. The costly one is a **surviving process** (sign-out, not a kill): if the recorder's mutex is held by a wedged transition, the cancel queues behind it forever, and `MediaRecorder` keeps holding the microphone — the OS privacy indicator staying lit — for the rest of the process's life. `runBlocking` was rejected as the fix: it would block Main on a call already proven to hang, trading a rare stuck-mic case for a routine ANR. Accepted with the user. **Revisit trigger:** the mic indicator staying lit after sign-out, or a wedged transition found by another path.
- **`VoiceRecorder`'s elapsed-time and amplitude reads are not synchronized with its own state transitions.** Every transition (`start`/`stop`/`pause`/`resume`/`cancel`) is serialised by a `Mutex`, closing the concurrent-`stop()` race that motivated it, but `elapsedMs()` and `maxAmplitude()` read the underlying timestamps as plain fields, off whichever dispatcher the caller happens to be on — the elapsed-time tick from Main, the waveform poller from IO — never through the mutex. The worst case observed is cosmetic and self-correcting: a sample or a tick reads mid-write, inside the brief window a transition holds the lock. No crash, no stall, and no effect on the encoded file or the recorded duration, both of which come from the recorder's own mutex-guarded writes. **Revisit trigger:** any *decision* — a guard, a cap check, a send-eligibility test — that comes to read this state off-Main. A stray sample is tolerable; a stale read deciding whether a take may be sent is not.
*(Agent-side flags — the ABC exceptions, confirmation broadcast, outbound media reaching the app only once A3+M4 land — live in [APP_CHANNEL_PLAN.md](APP_CHANNEL_PLAN.md), which owns them. This section holds only what the architecture itself accepts.)*

## 7b. The standing principle

Inherited from the previous attempt, where it appears throughout the docs and is followed by the code:

> **Honest UX** — never ship a feature that has to lie about its own limitations.

It is why a failed send says *Not delivered* instead of silently queuing; why an empty Apps section renders rather than hides; why search is cut rather than shipped with a disclaimer over a partial index; why the composer shows no `/` hint and no `+` button until they do something (*"an invitation to type `/` that does nothing is worse than no invitation"*); why the old app's Settings row does not render at all rather than render empty; and why a stop button waits until the agent can actually stop.

Most features are safe to cut. This rule is not.

## 7c. The development posture

> **Nothing is decided for backward compatibility.**

No dead code preserving an option we no longer use, no field kept alive because something old might still send it, no endpoint that supports two shapes. The database is wipe-and-recreate; a schema change is a schema change; a contract change is made in both repos and both are redeployed.

This is a *posture*, not a permanent stance, and it holds precisely because nothing is in production yet. It is what lets the contract stay honest — every field is one somebody currently reads, and the moment a field survives only to avoid breaking something, that is the thing this rule prevents. It is the same instinct as §7b, applied to the schema instead of the UI: **do not carry a claim you cannot cash.**

**Two kinds of versioning, and only one of them is banned.** Versioning that *supports an old format* — a v1 and a v2 of an endpoint, a column read two ways, a branch on a schema number — is exactly what this rule forbids. Versioning that *carries data forward* through a change is the opposite: it is what makes an aggressive schema change survivable, and therefore what lets this rule keep holding. Because the alternative is worse than it looks: once the database holds something you'd miss, "change the schema freely" starts to mean "wipe your conversations" — so you stop changing it, and work around it instead. **The absence of a migration path manufactures precisely the backward-compatibility pressure this section exists to forbid.**

So migrations are not an exception to §7c. They are its life-support, and they get switched on at the moment the data starts mattering — which is later than it sounds, and knowable:

Two things are *not* violations of it, and the distinction is worth holding:

- **`contract_version` on `/v1/health`** is a **tripwire, not a negotiation.** It supports nothing; it detects that hub and agent were built against different contracts and says so. The alternative is not "less versioning" — it is a silent skew found three weeks later.
- **The unknown-kind chip** is not a compatibility hedge either — it is **physics.** A phone cannot update in the same instant as a server, so a hub that learns a new block kind is always, briefly, talking to a client that has not. That gap exists in development too.

**The trigger is M-push, and it is not a coincidence.** Telegram remains the *real* channel until the app can notify you — before that it is something you open deliberately to test, not the place you actually talk to Jarvis, and nothing in it is worth keeping. Push is exactly what flips that. So the last MVP milestone is also the last moment a wipe is free.

That is why **A7 gates MVP-done**, and why it holds more than migrations. Everything before it assumes **change happens before use**; A7 is where change starts happening *during* use, and three things follow from the same fact. The schema stops being free to wipe (migrations). The app stops being able to explain its own failures, because you are no longer the person who broke it thirty seconds ago (the client staleness tripwire). And redeploying both sides on a contract change stops being optional — **a rule that is expensive to obey is a rule that gets disobeyed**, and this section *is* the rule. Everything before A7: wipe-and-recreate, freely, without ceremony.

Nothing accrues in the meantime — a migration tool baselines against whatever the schema is on the day it is switched on, so the dev-time churn needs no history and leaves no debt.

**The two sides are not symmetric, and only one needs this.** The hub is the *sole* store of the transcript — no Telegram mirroring, no backfill (§4) — so a hub wipe is irreversible, and that is what A7 exists for.

**Room never gets migrations, in development or after.** It is a cache: the hub is the source of truth and the client re-syncs by cursor, so a wipe costs `last_read_id` (everything reads unread once) and, in the narrowest of windows, an unflushed queued send. That window is seconds wide — the outbox flushes on connectivity, and installing an app update requires being online — so the loss is named here and accepted rather than engineered around. Buying a client migration story would be paying ceremony for a guarantee the client does not need, while the side holding the irreplaceable data pays none.

**But a *forward* cursor re-sync does not reconcile a hub whose history was rebuilt, and that asymmetry is the one this posture creates.** The client catches up with `since_id=<newest cached>`, and `GET /v1/messages` answers an unknown `since_id` by simply returning rows with a higher id — no error (§5). So when the hub is wiped and recreated, its `AUTOINCREMENT` restarts and the new messages *reuse* the old ids: the client's cached rows are never contradicted, the catch-up appends the reused ids on top of them, and the thread shows stale history merged with new. There is no signal that would tell the client its anchor is meaningless — the lost-anchor recovery the client carries fires on a `400` the hub never sends. **Pre-A7 this is real and accepted: a hub wipe is a dev event, and the remedy is to wipe the client alongside it (clear app data / reinstall), exactly as `§7c` already treats the two as wiped together.** Post-A7 it cannot arise — migrations replace wipes, and a monotonic id is never reused. Making the client *detect* a rebuild at runtime (the hub `400`ing an unknown cursor, or publishing a history epoch that changes on every wipe) is **deferred (§10)**: it buys nothing until the hub can be rebuilt in front of a client that isn't also being wiped, which is precisely what A7 ends.

## 8. The MVP line

**MVP = Stages 1–6** of the [checklist](JARVIS_APP_CHECKLIST.md): hub foundations · Android on the fake agent · real agent joins · media · the widget renderer and confirmations end-to-end · push. That is everything Telegram does today, which is the bar. The agent *producing* rich in-thread cards (B4, the workout card) sits below the line, in Stage 8 — the Telegram agent sends no cards, so it is not part of the bar. MVP renders every block kind and wires `confirmation`, the one kind a real agent actually sends today.

Two bins live below it, and they are **not** the same thing:

- **§9 Post-MVP** — planned. It will be built; it is simply below the line. It appears in the checklist.
- **§10 Deferred** — not planned. It may never be built. It appears only here, with the reasoning and, where one exists, a revisit trigger.

Anything that would blur the two — "we'll get to it" — belongs in §10 until someone commits to it.

## 9. Post-MVP — planned, below the line

Stages 7–9 of the checklist:

- **Stage 7 — Streaming.** Tool-activity chips, and a **"Jarvis is thinking" indicator** mirroring the typing indicator the agent's Telegram channel already shows while it works. The *concept* is settled: the app makes it visible that the agent is working. How it's driven is an implementation question, deliberately not decided here.
- **Stage 8 — Finding things & apps.** Server-side FTS search overlay, **starred/pinned messages**, apps registry and first app views. Search is retrieval-by-*recall*; stars are retrieval-by-*foresight* — finding a thing again when you can't remember its words. They belong together. It also carries **B4 — Track B rich payloads**: the `send_rich`/`OutboundReply` seam and its first consumer, the fitness workout card. B4 lives here rather than in MVP because the Telegram agent sends no rich cards, so the agent *producing* them is not part of the bar — MVP ships only the renderer (M5) and wires `confirmation` (B2). (The sub-apps design in the previous attempt — namespace negotiation, a `/v1/data/<ns>` proxy, pin/hide preferences — is worth **reading** when this stage arrives, rather than reinventing. It is not ported now: that would be designing months ahead of need.)
- **Stage 9 — Settings & appearance.** The Settings screen (Appearance, Data/cache, About) and the **dark theme**. Notification preferences are a link out to Android's own settings, which is where channel behaviour lives anyway. Sign-out is *not* here — it ships inside MVP, in the menu panel (M1).
- **Stage 10 — Notification polish.** Inline reply (`RemoteInput`), the mark-read action, and the **channel split** — a `confirmations` channel at max importance, separable from `messages` once we know Jarvis's actual notification habits. Everything post-MVP about notifications collects here.
- **Stage 11 — OS integrations.** The **share target** (`ACTION_SEND` — "share this photo to Jarvis" from Gallery, Chrome, Files) and the **Quick Settings tile**. Both are *faster routes to capabilities MVP already has*, not new capabilities — which is why they sit below the line. The MVP bar is capability parity with Telegram, not shortcut parity; otherwise it swallows every door into the app.

- **Stage 12 — Video playback.** MVP accepts video (the agent can consume it, and refusing it would be a regression against the bar) but renders it as a **file chip** that hands off to the system player. Inline playback waits, because the thing that really blocks it is not the player: the **50 MB attachment cap rejects most real phone video**, so shipping a player first would only make the failure prettier. The two are one piece of work.

- **Stage 13 — Message provenance in the UI.** Not every message from Jarvis is *written* by Jarvis: reminders and heartbeat notices may be templated strings the LLM never composed. The user may reasonably want to tell those apart from prose the model actually wrote — a canned "⏰ Dentist, 15:00" is a different kind of utterance from "traffic's bad, leave early", and rendering them identically flattens something real.

  **This stage's first job is to decide what the UI is allowed to branch on**, because §4 currently forbids the obvious answer: the app must *not* branch on `meta.source`, since `heartbeat`/`reminder`/`notifier` are Jarvis's concepts and hardcoding them into the APK undoes agent-agnosticism. The way out is likely a **universal** axis rather than a Jarvis-specific one — *"was this composed by a model?"* is a question any agent can answer about itself, where *"is this a heartbeat?"* is not. That needs a contract field which does not exist yet, so this stage begins with a contract change, not a renderer. The agent-side half is parked in [APP_CHANNEL_PLAN.md](APP_CHANNEL_PLAN.md)'s open items.

  §7b binds hard here: do not invent a visual distinction the user cannot act on. If "Jarvis wrote this" and "Jarvis's timer fired" look different but mean nothing different to the person reading them, that is decoration wearing the costume of information.

- **Stage 14 — Audio.** The hands-free lock/pause mechanism itself shipped ahead of schedule (checklist Stage 14); what sits below the line is what building it turned up and did not build.

  **Recording quality and the waveform's readability are both artifacts of shipping the platform's defaults.** `VoiceRecorder` never calls `setAudioEncodingBitRate`/`setAudioSamplingRate`, so every take records at whatever bitrate the OEM defaults to — usually tuned for file size, not voice — and raising it has to be weighed against the 50 MB attachment cap and the 5-minute recording cap, both of which interact with bitrate directly; Opus's own sweet spot for speech sits well below music rates, so the value should be chosen against voice rather than maximised. Separately, the recording waveform's amplitude mapping is linear against `getMaxAmplitude()`'s full range, and ordinary speech occupies under 3% of it — honest, but unreadable at conversational volume. The fix is a perceptual curve or a voice-scaled ceiling, and whichever is chosen must keep the bars driven by real amplitude and distinct between speech and silence (§7b) — raising sensitivity must not become a gain that makes silence look like speech.

  **A locked take cannot be replayed before it is sent**, only sent or discarded — the obvious gap once a take can run five minutes unattended. It would reuse the existing playback controller, but a locked take's file is a temp file that `stop()` has finalised and nothing has promoted, so playback would have to read from the recording path rather than the attachment cache the controller otherwise assumes.

  **Background playback needs a notification-panel player** — a progress bar and transport controls — which is what makes continuing playback out of the app reachable rather than orphaned. That is the `MediaSessionService` + foreground service + lock-screen-controls bundle, and it is the point at which Media3 would finally earn its place; M4.2 chose the platform `MediaPlayer` precisely because that bundle stays below the line.

  **The lock rail's animation and travel are judged good enough, not finished.** The rail sits immediately above the mic and the puck's own footprint *is* the mic's, so at full lock progress the two overlap by construction — resolved for now by drawing the puck over the rail rather than by moving either, since shrinking the puck's travel brings back "the mic can't move" and lifting the rail undoes "just above the mic." Any change to the travel has to answer the overlap again.

  **A sent voice note could carry its own waveform on the bubble**, extending §10's received-side waveform entry (a different, wire-carried feature, still deferred because no agent sends voice today) to the side where no wire is involved — the phone already measured the amplitude while recording. The catch is that today's poller keeps only an 18-sample rolling window and discards the rest, so a sent note's full shape is not retained; this needs the samples persisted alongside the attachment, which is new work rather than a rendering change. The two entries stay cross-referenced so neither drifts into a half-spec of the other.

  **Transcribing voice messages is an open question, not a scoped feature.** It could run on-device (a bundled model — size, battery, a new dependency, but nothing leaves the phone) or agent-side (the hub already has the audio and the agent already has model access, but transcription by something remote is a decision about the user's own voice that belongs to them). What makes it attractive regardless: notes are already durable and already carry `duration_ms`, so text would make them searchable, and `/v1/search` today cannot see a word anyone said. Either path must reckon with §7b: a transcript shown without a confidence signal reads as what was said rather than as a guess, and a wrong transcript of your own voice is worse than none.

**One rule binding on MVP so Stage 9 stays cheap:** *all colour goes through theme tokens, never hardcoded.* Shipping the dark palette then becomes a swap, not a refactor. The existing `JarvisColors` composition-local is the mechanism; this makes using it non-negotiable.

## 10. Deferred — not planned

- User edit/delete of sent messages (no endpoints; send a correction instead)
- Search match-stepping arrows (WhatsApp-style next/prev) — pure client UX over the existing paginated `/v1/search`, no API change
- `GET /v1/messages?around_id=` convenience param (two-call context fetch suffices)
- Per-device server-side read cursor (`PATCH /v1/devices/me {last_read_id}`) — additive if a second device appears
- Client-side action outbox (actions are online-only in v1; adding a queue later touches zero hub/agent code)
- Voice calls with Jarvis — separate bidirectional transport (WebSocket/WebRTC endpoint on the hub + high-priority push for incoming-call UI + foreground service for call duration); nothing in v1 forecloses it
- Token-delta streaming — contract slots (`agent_stream_delta`) reserved; the agent side is scheduled after Track B's B5
- **Deep links** (`jarvisapp://chat?msg=…`, `jarvisapp://app/<ns>/<path>`) and the in-app router behind them. **Not `jarvisapp://connect`** — that is the QR pairing route and it ships in MVP (M1); the phone's own camera app is the scanner. Confusing the two would silently kill onboarding-by-QR. Client-only — nothing on the wire, no hub or agent change — so deferring costs nothing. Until they exist, tapping a notification opens the chat at the bottom rather than at the message that fired it, which is the degradation most likely to make this worth building. Also blocks: home-screen widget tap-through, card actions that *navigate* rather than POST, and sub-app routes. The old app already carries the fiddly half — a `jarvisapp://connect` intent filter, a hand-rolled parser, and `singleTask` launch so a link tapped while running arrives via `onNewIntent` — so this starts from more than zero. The markdown link allowlist grows to include the scheme on the same day (§5)
- **Cancelling an in-flight run** (stop button). The naive version does not work: the bot API is pull-based long-poll, and an agent that is mid-turn **is not polling** — so a `cancel` update would only be seen on the next poll, which happens *after* the turn it was meant to stop. The fix is not a hub endpoint (the hub can already enqueue a cancel update like any other); it is **agent-side concurrent polling** — poll in one task, run the turn in another, cancel the turn's task when the update lands. Nothing needs reserving in the contract; a new update type is additive. Worth revisiting **after M7/B5**, since without streaming there is nothing visible to interrupt. Note that cancellation is *not* the safety mechanism for destructive actions — `confirmation` blocks are, and aborting mid-tool-call risks half-done side effects. Until the agent can actually stop, ship no button: *a button that doesn't work is worse than no button*
- **Closing the bot API to the public path.** Funnel stamps `tailscale-funnel-request: ?1` on everything arriving over the internet, and the agent reaches the hub over MagicDNS — direct WireGuard, no such header (§6). So rejecting any `/bot/` request that carries it, with a **404** rather than a 403 (a 403 confirms the surface exists), makes the bot API tailnet-only in about five lines. It **fails safe**: an attacker cannot *strip* the header, only add it, which merely gets them a 404 sooner. The one real hazard is locking out our own agent, and a WARN log on every rejection makes that diagnosable in one `journalctl` rather than looking like a dead hub. Not in v1 because the token is the control and this is defence in depth against a leak that has not happened. **Revisit the moment any of these is true:** the token has appeared in a log, a backup, or a repo · a second agent or second person exists · the hub becomes something more than one person reaches · or simply because it is five lines and you would rather have it (§7 records what is being accepted meanwhile).
- **Agent-liveness watchdog.** The hub can be healthy while the agent is dead, and the silent failure that matters is the *proactive* one — a reminder that never fires, which is indistinguishable from having nothing to say. The delivery ticks already cover the case where you just sent something (a message stalling at ✓ means the agent isn't picking it up); what's uncovered is the ambient case. The fix, if it's ever needed, is a hub-side watchdog rather than an in-app banner: record `last_poll_at`, and if no bot has long-polled for N minutes, **push** "Jarvis is offline" (reusing A4's `PushSender`), with a grace period so deploys don't trip it. A banner is the trap — it only fires when the app is open, which is when you'd have noticed anyway. A dead-man's switch must live outside the thing it watches, so the hub is the only candidate. Deferred: `last_poll_at` is hub-internal with no contract surface, so nothing needs reserving. **Check first whether the agent unit already has `Restart=always`** — if it does, this may never be worth building
- Agent display name on `/v1/health` — the app hardcodes "Jarvis"; a swapped-in agent would need an APK rebuild to rename. Additive, so it waits until a second agent is actually real
- A `format: "plain"` discriminator on `text` — purely additive (absence means markdown), so it costs nothing to defer. Add it only if a real need for literal rendering appears that a code fence can't serve
- **Message-menu extras** beyond copy + share (M3): multi-select / bulk actions · delete-from-this-device (a local hide of something still on the server — real machinery for a weak promise) · **selecting a span of text inside a message** rather than copying the whole thing
- **A branded, printed pairing QR** (`tools/make_pairing_qr.py`, v1) — a PNG with the Jarvis emblem
  punched into the middle of the code, for a printed card rather than onboarding. `print-qr` (A1.3d)
  already prints a real, scannable QR as terminal block-art via `segno` (pure Python, no native
  deps) — this entry is only the *branded* variant, which needs `opencv-python` + `numpy` + `Pillow`
  (heavy, native) and a hand-drawn asset (`docs/assets/jarvis-emblem.png`, ~874 KB) that never
  crossed to v2. **Revisit trigger:** someone actually wants a printed/branded pairing card, at
  which point the asset ports and the heavy deps are accepted for that purpose alone
- **A dedicated `reset-password` CLI command.** The intended recovery channel for a forgotten
  password — and it is not built; A1.3d ships only `list-devices` / `revoke-device` / `print-qr`.
  Until it exists, a forgotten password is recovered by recreating the account (`create-user`
  refuses a duplicate, so today that means deleting the user row, or — pre-A7 — wiping the database,
  which is already the schema-change model, §7c). Cheap only because nothing is in production yet.
  **Revisit trigger:** A7, where the database stops being free to wipe
- **Change password in-app** — needs a hub endpoint. Deferred; until `reset-password` (above) exists,
  recovery is account-recreate, not a CLI command that exists today
- **Account disable/enable.** A `disabled_at` on a user row would reject every device belonging to it, but this hub is single-user (§4, "one user for now"): there is nobody to disable and no second party who would do the disabling. It is multi-user machinery that arrived by salvage — the old app's `user disable` CLI command does not come across (`SALVAGE.md` §2.1, §2.4). Device-level cutoff still exists via `revoke-device`, so a single user is not left without a way to cut off access. **Revisit trigger: a second person exists** — which §4 already gates
- **Account deletion / self-serve data wipe.** There is no `DELETE FROM users`, no delete route, no delete command anywhere, and none planned. At one user on his own hardware, "delete my account" is stopping the service and wiping the SQLite file — which is already how a schema change works before A7 (§7c). A real delete path (cascade through messages/attachments/devices, a confirmation step) is multi-user work, or answers a data-retention requirement that does not exist. **Revisit trigger: multi-user, or a genuine retention/erasure requirement**
- **Runtime detection of a rebuilt hub (stale-cache reconciliation).** The client re-syncs *forward* by cursor, but nothing tells it its cached history was rebuilt underneath it — `GET /v1/messages` returns no error for an unknown `since_id`, so a wipe-and-recreate (ids reused from 1) leaves the client showing stale rows merged with new (§7c). The client already carries a lost-anchor recovery, but it fires on a `400` the hub does not send, so it is inert. Detecting this needs the hub to either `400` an unknown cursor or publish a history epoch that changes on every wipe — real work in **both repos** (§7c) that buys nothing today, because pre-A7 a hub wipe is a dev event paired with a client wipe. **Revisit trigger: A7** — where migrations replace wipes and the hub could, in principle, change under a client that isn't also being reset. Until then the client's inert recovery path should be treated as awaiting this decision, not as working machinery.
- **Composer draft persistence across app death.** ~15 self-contained lines in the composer, no contract or architecture surface, so there is no retrofit cost. Note that `SavedStateHandle` already buys survival across process death *while the task is in recents* — nearly free, and most of the real-world benefit. What is deferred is only true cross-reboot persistence
- **Network-state banners.** Dropped rather than deferred-with-intent: the delivery ticks are the signal. Accepted consequence — opening the app with no network shows stale history and no warning; you find out when you send
- **Hide-previews setting** ("New message from Jarvis" instead of content). With the per-message `sensitive` flag dropped, this is the whole preview-privacy story — so accept the consequence: **MVP notifications show message content on the lock screen.** On an owner-locked phone that is fine. Stage 10 is its natural home if it ever stops being fine
- **A `system` notification channel** (silent — sign-in events, errors, debug). Nothing posts to it; it would be a channel with no traffic
- **Voice-note waveform** (~100 amplitude buckets, the loudness bars on a voice note). Removed from the contract rather than carried unrendered — in MVP the only audio in the chat is *your own voice notes played back to you* (Jarvis sends none; TTS is deferred), so the bars would be decoration on a message you just recorded. Shipping a field nothing consumes is the same dishonesty one step earlier. Additive whenever voice notes start looking bare
- **A scroll indicator for the composer's staged-file row.** The staged chips scroll horizontally, and the only thing saying so is the clipped last chip plus a soft edge fade — too quiet on glass. What is wanted is a thin indicator carrying both position and proportion, sitting **outside** the scrolling area so nothing has to stay legible over a moving chip. **Worth knowing before reopening it:** a numeric count (`2 / 7`) was built for exactly this and tuned across five rounds before being removed — anything overlaid *inside* the row fights the chips for legibility, and every fix for one cost the other. An indicator outside that area is the shape that avoids the fight, which is why it is the next attempt rather than a return to the count. It needs a few dp under the row, and must not make the composer's height change with the number of staged files
- **Blocking the same attachment twice on one message.** Picking a file or photo that is already staged adds it again, and both copies upload and send — nothing dedupes a pick against what is already staged, so a double-tap in the picker costs a second upload of identical bytes and delivers the same document twice. The staging path (`addPickedFiles`, which already enforces the per-message cap) is the one place every pick passes through. **The hard part is what "the same" means:** a repeated content URI covers the ordinary case, since SAF and Photo Picker URIs are stable per document — but two camera captures must *not* count as duplicates, each being a genuinely new file, and matching on name and size instead would wrongly collapse distinct files that agree on both. Anything stronger needs hashing bytes, which is real work for a rare mistake
- **Real file-type icons.** The staged chip and the in-thread file chip label a document with type *text* (`PDF`, `MP4`) where the design draws an icon. The blocker is a dependency: this app ships only `material-icons-core`, which has no document glyphs, and the extended artifact is a new dependency for a handful of shapes. Two honest routes — take the dependency, or hand-draw the glyphs as the mic and the attach-sheet tiles already are. Deferred rather than chosen because the text label is legible and the filename beside it carries the extension anyway
- **Any control over auto-downloading inbound media.** An inbound image is fetched the moment its row scrolls into view, while a file or voice note waits for an explicit tap. The asymmetry is deliberate — an image cannot be shown without its bytes, and `blur_preview` is the compromise — but there is no control over it: scrolling a thread of photos downloads every one, on whatever connection you are on. What is missing is the preference every messaging app has (auto-download by network type, or off), which has nowhere to live until M9 gives settings a home. **Whoever builds it owes an honest answer for a *skipped* image** — the cell's existing tap-to-retry is for a *failed* fetch, and a deliberately-skipped one must not silently wear the same face
- **The `+` command sheet** — the browsable "do something" surface over the agent's declared commands. The **typed `/` menu ships in MVP** (Telegram has it, so its absence is a regression); the browsable twin over the same list is a second surface for the same capability
- **Jump-to-date** (long-press a date pill → date picker → scroll). *Not purely client-side*, contrary to how it looks: the contract is id-cursored (`since_id` / `before_id`) with no date-based query, so a real one needs a **contract addition** — a date→id lookup. Without it, it works only inside the cached range and lies about the rest
- **Choosing where a saved voice note or document goes.** Save routes by kind to fixed destinations — images `Pictures/Jarvis/`, video `Movies/Jarvis/`, audio and files flat in `Download/`. **The asymmetry is the point, and it is why only half of this is deferred:** an image has exactly one right destination, because the gallery is where images are looked for; a document does not, and `Download/` is the same pile every browser download lands in. **The shape, decided with the user rather than left open:** images keep saving silently, and a *later* picker covers only the non-image items — **one folder pick per Save action, never one per file**, since this is the bulk gesture and five files must not mean five pickers. **Why it is not folded into the slice that builds Save:** it needs a **second write backend** — a user-chosen tree writes through SAF/`DocumentFile`, not MediaStore — and it introduces a **third outcome** the count must report honestly, because cancelling the picker after the images have already been written is neither success nor failure. Both land on top of the one slice that already carries partial-failure reporting, which is this milestone's genuinely hard new thing. **A later slice only overrides the destination**; the kind routing it builds on is unchanged, so nothing here is wasted work. **Revisit trigger:** documents actually getting lost in `Download/` in practice
- **Knowing across sessions that an image is already in the gallery.** The viewer disables Save for an image you just saved, but only while you are looking at it — reopen the app and it offers to save a copy you already have, and taking it writes a real duplicate (`name (1).jpg`). The cross-session version was designed and then deliberately declined; **the findings are recorded here so they are not paid for twice.** *Confirmed:* MediaStore auto-renames on a display-name collision rather than overwriting or failing, so duplicates are silent; a **rename** in the gallery app does **not** break tracking, because content URIs key on the row's numeric `_ID` and a rename only rewrites `DISPLAY_NAME`; and querying rows this app itself inserted needs **no permission** at `minSdk = 29`, since scoped storage filters the query to `owner_package_name` and the app owns what it wrote. *Unverified, and would need settling first:* whether ownership survives an uninstall/reinstall of the same package, and what a move by a non-MediaStore-aware file manager does. **The blocker is identity, not permission:** nothing identifying is written into the row today, and the filename stops being unique after the first collision, so there is no way to ask MediaStore the question directly — it needs a **local ledger** (`attachment_id → saved URI`) written at save time. **The design trap that decided it:** a persistent "already saved" state is a standing claim about a file the user can delete at any moment, so it must be re-checked live at every render or it becomes a lie — and a *stale* disabled button refusing a legitimate re-save is worse than the duplicate it prevents. Any revisit must therefore verify at the point of use, and must keep an explicit way to save anyway. **Revisit trigger:** duplicates actually accumulating in practice, or bulk save being wanted to report "already in gallery" as its own outcome
- **Audio playback speed control** — a per-note playback-rate control. Not yet requested; not scoped
- **Home-screen widget** (Jetpack Glance — a "Talk to Jarvis" launcher, a recent-message preview, and an **instant-talk** variant that goes straight to recording on tap, with no app launch and no navigation). Depends on **deep links** for tap-through, so it cannot be built cleanly until those exist
- **Assistant hand-off** — declare an App Action capability (`shortcuts.xml`, e.g. `actions.intent.SEND_MESSAGE`) so *"Hey Google, send a message to Jarvis…"* hands text straight to the app. This is **wake-word by proxy**, and it is a far better trade than building one: the OS is already always-listening and already paying the battery cost. Which is why a **wake word of our own is dropped, not deferred** — there is no cheap path to it without hardware-specific work, a foreground service, and per-OEM background-kill workarounds
- **Reactions** on a message (👍/👎 as an agent-feedback signal)
- **Biometric app lock + auto-lock timeout, and `FLAG_SECURE`** (screenshot/recents blocking). Client-only and additive. The phone's own lock screen already covers the actual threat model — someone glancing at an unlocked phone. Revisit if the phone gets shared, or genuinely sensitive data starts flowing
- **TTS read-aloud** (a per-message speaker button over Android's system TTS, and eventually a hands-free auto-read mode). Genuinely useful driving or walking, and cheap enough that it may well happen
