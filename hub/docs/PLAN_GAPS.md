# Plan gaps — working list

**What this doc is:** the open findings from the 2026-07-13 cross-doc review of [JARVIS_APP_ARCHITECTURE.md](JARVIS_APP_ARCHITECTURE.md) (ARCH), [JARVIS_APP_IMPL.md](JARVIS_APP_IMPL.md) (IMPL), [JARVIS_APP_CHECKLIST.md](JARVIS_APP_CHECKLIST.md) (CHECK) and [APP_CHANNEL_PLAN.md](APP_CHANNEL_PLAN.md) (CHAN).

**How it is used:** each gap is discussed, resolved into the real docs, and then **deleted from here**. This file is scaffolding — when it is empty, it goes. Nothing here is a decision; the docs above hold the decisions.

**Legend:** `[ ]` open · `[~]` under discussion · `[x]` resolved into the docs (delete on next pass)

---

## Decisions needed — these change locked choices

### [ ] G5 — push fires on the user's own messages

**Where:** IMPL A4:54 — "Fired on `message_created`."

**The problem.** `message_created` fires for `role: "user"` too — it is the event the app's own send-reconciliation path listens for (ARCH:175). As written, sending from the phone tickles the same phone, which syncs and builds a local notification for your own text. The filter (assistant/system only) is obvious and unstated; A4's verify step wouldn't catch it, because it only tests the fake agent sending *to* the device.

**Touches:** IMPL A4 (spec + verify step).

---

### [ ] G6 — the mime allowlist accepts video; nothing renders it

**Where:** ARCH:64 allowlists "images, OGG/Opus audio, **video**, PDF". IMPL M4:121 renders "image, audio player, and a **file chip** for everything else."

**The problem.** A video attachment is accepted, is allowed 50 MB of it, and lands in the chat as a file chip that punts to `ACTION_VIEW`. That may be a fine deliberate choice — but right now it is a choice made by silence in one doc and inherited by another, which is the shape §7b warns about. Either drop video from the v1 allowlist, or state plainly that video renders as a chip in MVP.

**Touches:** ARCH:64 · IMPL M4.

---

### [ ] G7 — B2's fall-through arm is implemented in B4, but M5 ships the taps

**Where:** CHAN B2 — every non-`confirmation` `block_kind` "falls through to **the B4 synthesized turn**". CHAN B4 owns that arm. Build order: `B2+A5+M5 → B4`.

**The problem.** M5 ships the renderer for **all four kinds** (IMPL:132). So between M5 and B4, `card` actions, `form` submits and `buttons` taps render, are tappable, POST to `/v1/actions`, reach the agent — and are dropped on the floor. Both land inside CHECK Stage 5, so the stage *closes* correct; but the mid-stage demo of M5 against the real agent is broken, and nothing says so.

**Options.** Move B4 ahead of M5 · or state that M5's non-confirmation kinds are demoed against `fake_agent` only until B4 lands.

**Touches:** IMPL build order + M5 · CHAN B2/B4 · possibly CHECK Stage 5 ordering.

---

### [ ] G10 — starred messages: planned in two docs, excluded by the third, stored nowhere

**Where:** ARCH §9 Stage 8 ("**starred/pinned messages**" — "they belong together" with search) · CHECK:66 ("**M6** Search overlay + starred messages") · IMPL M6:139 ("**this milestone is search and nothing else**").

**The problem.** A direct contradiction, and underneath it an unmade decision: starring has **no home in the contract**. No endpoint in ARCH §5's client API, no column in A1's table list, and it isn't in §10 deferred either. Client-local (Room, like `last_read_id`) or hub-side (survives reinstall — arguably the entire point of retrieval-by-foresight)? IMPL currently resolves the contradiction by silently dropping the feature.

**Touches:** ARCH §5 (if hub-side) + §9 · IMPL M6 · CHECK M6.

---

## Consistency — the docs disagree with each other

### [ ] G8 — `B0` is in the plan and in no checklist

CHAN:52 defines **B0 — Contract pin + doc** (writes `docs/architecture/APP_CHANNEL.md`, updates GATEWAY.md tables). CHECK Stage 3 lists B1, B1.5, B3 — no B0. It is also in neither build-order string. Since B0 is what *records* the pinned contract version, and G1 was a contract-drift bug, this is the Track B item that most needs tracking.

### [ ] G9 — `B1.5` is in the checklist and in neither sync table

CHECK:27 lists **B1.5** (cross-device continuity). IMPL:193 says "Track B phases (**B1–B6**)" — B1.5 isn't in the range, has no row in IMPL's capability table, and appears in neither build order. It was promoted into B1 on 2026-07-12 (CHAN:56) and only the checklist heard.

### [ ] G11 — the two build-order strings have already drifted

IMPL:207 vs CHAN:82. CHAN drops **M2.5**, drops the **MVP marker**, and **truncates the tail** (no M9/M10/M11). Neither contains B0 or B1.5. This is the predicted consequence of G25 (the sync table is copied, not referenced) — the drift has already happened, which is the argument for fixing the duplication rather than just patching the copies.

### [ ] G13 — M6 sits above the MVP line while being labelled post-MVP

IMPL orders M6 (:138) → M-push (:141) → `— MVP line —` (:157), and the marker reads "everything above ships before anything below." M6 is tagged *(post-MVP)* and CHECK puts it in Stage 8. Presentation only — but in a doc whose entire point is that the line is unambiguous.

### [ ] G14 — B1 ships "media inbound" two stages before media exists

CHECK Stage 3 lists **B1** ("text round-trip + **media inbound**"; CHAN:54 — download attachments → `media_cache.save`). Attachments are **A3** and the client picker/recorder is **M4**, both Stage 4. IMPL's own sync table concedes it: *"Voice → agent understands | **A3 + M4** | B1"*. So B1's media half is unexercisable at the moment it is written. Either call that out explicitly, or split B1 into B1-text / B1-media with the latter in Stage 4 — otherwise "B1 done" means two different things depending on who is asked.

---

## Responsibilities — content in the wrong doc

### [ ] G12 — five quality bars live *only* in the checklist

CHECK:89-98 introduces requirements that appear nowhere else: text sizes in `sp` via `Typography` · touch targets ≥ 48 dp · landscape doesn't crash or clip the composer · StrictMode in debug builds · fake-agent-first demo rule. They are good requirements — but CHECK is declared "progress + ordering only," so a requirement that exists only there has no stated *what* and no stated *why*. (The sixth gate, no-hardcoded-colour, is correctly anchored in ARCH §9 and IMPL M9.) They need a home in IMPL, or a standing-quality-bars subsection in ARCH next to §7b.

### [ ] G18 — the checklist carries *what*, not just order

"A5 Actions endpoint + block-state re-validation + `block_kind` stamping" · "M3 … date pills · unread divider · backfill · long-press menu · slash menu" · "M7 … (concept settled; how it's driven is undecided)" · the MVP-vs-deferred explainer at :51-55. This is IMPL's content. Mild and readable — but it is the layer people edit while working, so it is the one that will silently disagree with IMPL first.

---

## Duplication — copies that will drift (two already have)

### [ ] G25 — the duplication ledger

The pattern the docs already use well elsewhere is **cite the section, don't restate it** (IMPL M4's "Not hold-and-slide (§10)"; M5's "(architecture §5)"). Ranked by drift risk:

| # | Duplicated | Where | Status |
|---|---|---|---|
| 1 | Bot API surface + contract facts | ARCH §5 ↔ CHAN | **had drifted** — fixed 2026-07-13 (909a28d) |
| 2 | Sync-point table + build order | IMPL:197-207 ↔ CHAN:72-82 | **already drifted** (G11). One owner (IMPL); CHAN links it |
| 3 | Unread rules (monotonic write, newest-id grouping, dismissal writes nothing) | ARCH §6c ↔ IMPL M3 ↔ IMPL M10 | 3 copies, verbatim in places |
| 4 | Block taxonomy + composition rule | ARCH §5 ↔ IMPL A1's two contract notes | about to become a third copy in Pydantic |
| 5 | `text` → plain-text notification body | ARCH §4 ↔ ARCH §5 ↔ IMPL M-push | 3 copies, twice within ARCH |
| 6 | At-least-once bot updates | ARCH §7 ↔ CHAN flag 3 | identical wording |
| 7 | Outbound media notifications (open item) | ARCH §7 ↔ CHAN open items | identical. ARCH §7 is *entirely* Track B items — consider making it a pointer |
| 8 | Theme-token rule | ARCH §9 ↔ IMPL M9 ↔ CHECK gate | 3 copies; a standing gate legitimately restates, but 3 is where it rots |
| 9 | Single-uvicorn-worker rule | ARCH:64 ↔ IMPL A1:30 | 2 copies |
| 10 | Per-device read cursor deferral | ARCH §4 ↔ ARCH §10 | twice within ARCH |
| 11 | MVP-vs-deferred bin explainer | ARCH §8 ↔ CHECK:51-55 | 2 copies of a *rule* |
| 12 | Topology / ASCII diagram | ARCH §2 ↔ CHAN | benign, identical — leave it |

### [ ] G26 — two sources of truth for the contract, by design

ARCH §5 opens with "Source of truth: `docs/CONTRACT.md` + Pydantic models" — and then **is** the contract, in full detail, for 110 lines. `CONTRACT.md` does not exist and no phase writes it (G15). This must resolve **before A1 writes the Pydantic models**, because that is the moment a third copy appears.

**Direction.** Let the Pydantic models + `CONTRACT.md` be canonical for *shape* (field lists, endpoints), and let ARCH §5 keep what it is uniquely good at — the *arguments* (why no format discriminator, why affordance-only blocks carry no prose, why `text` can't be a fallback), citing CONTRACT.md for the fields.

---

## Gaps — work the architecture implies that no task owns

### [ ] G15 — `docs/CONTRACT.md` is never written
It is in IMPL's repo layout (:12), named as source of truth (ARCH:70), and *pinned* by B0 — but no A-phase or M-milestone authors it. See G26.

### [ ] G16 — FCM project setup is unowned
A4 selects `FcmSender` "by env" and M-push consumes the tickle, but nothing owns creating the Firebase project, registering the app, `google-services.json`, or getting a service-account credential onto the hub LXC. Real work, external dependency, invisible in Stage 6.

### [ ] G17 — importing the existing Kotlin app is unowned
ARCH:12 says a partial app exists and its UI layer is kept; M0 is "audit & strip". Nothing moves it into the new `jarvis-app` repo, and it is not in this repo now.

### [ ] G19 — the contract version has no wire surface
B0 pins a contract version; `/v1/health` is described only as "identifiable shape". Nothing puts the version on the wire, so nothing can detect a hub/agent contract skew — which is the exact failure class G1 was an instance of.

---

## Smaller contract nits

### [ ] G20 — `meta.turn_id` is consumed by nobody
In the Message schema (ARCH:78) and mentioned in no other line of any doc. By the docs' own standard (§10, on dropping `waveform`: "shipping a field nothing consumes is the same dishonesty one step earlier") it needs a consumer or it needs to go.

### [ ] G21 — `v` is ambiguous: message-level or block-level?
ARCH:76 puts `"v": 1` on the *message*; A1:22 makes it a *messages* column. But the unknown-block rule (ARCH:101, :142) reads "unknown kind, **or `v` > client**" in a per-block context, and M5 renders the chip per block. If `v` is per-message, one new block kind bumps the *whole message* out of an old client's reach — precisely the failure the chip exists to avoid.

### [ ] G22 — attachment `url` vs `id`
The Message JSON (ARCH:77) carries both `id` and `url` per attachment, while the API is `GET /v1/attachments/{id}` under bearer auth. Two names for one byte-stream, with no statement of whether `url` is absolute, whether it needs the token (M4's Coil auth interceptor implies yes), or which one the client should use.

### [ ] G23 — `GET /v1/apps/{id}/query` should almost certainly be POST
ARCH:158 lists it as GET; A6:68 describes it as "enqueue an `app_query` update, await results with a timeout" — a mutating, blocking, body-carrying call behind a GET.

### [ ] G24 — nothing de-registers a push token
`POST /v1/push/register` exists (ARCH:157) and `POST /v1/auth/logout` exists, but nothing unregisters the FCM token on logout or on `revoke-device`. Harmless (the sync 401s) but a loose end in a doc that otherwise thinks carefully about revocation.

### [ ] G27 — no refresh path for `/v1/commands`
The agent can re-declare commands at any time (`POST /bot/v1/commands`), but no SSE event announces it, so the slash menu is stale until the app refetches — and nothing says when it does.

### [ ] G28 — the device token sits in plain DataStore
IMPL M1 — "Token in DataStore (EncryptedSharedPreferences is deprecated)." The premise is right (Jetpack Security *is* deprecated) but the conclusion doesn't follow: the replacement for it isn't *nothing*. This is a long-lived bearer token in a cleartext file, and the client half of "hardened as if public" was decided in a parenthesis.

**G29 raised the stakes.** The hub is now genuinely public, and the token is not a read-only credential — it can **send messages**, which is to say it can drive an agent that holds shell and filesystem tools. A leaked token is not "someone reads my chat"; it is "someone commands Jarvis".

**Direction.** Wrap the token with an Android Keystore key (~40 lines, no new dependency, key never leaves the secure element) and set `allowBackup=false` so it cannot be lifted out of a backup. Recommended, pending sign-off.

---

### [ ] G30 — Funnel publishes the **bot API** to the internet too

**Where:** falls straight out of G29. `tailscale funnel` publishes the whole service at that port — it does not select paths. So `/bot/v1/updates`, `/bot/v1/messages`, `/bot/v1/events` and friends become **publicly reachable**, guarded by a single static `AGENT_TOKEN` bearer with none of the login path's defences (no argon2, no rate limit, no lockout).

**Why it matters.** That token is the agent's whole identity. Anyone holding it can long-poll `/bot/v1/updates` — which *contains the user's messages* — and post messages **as Jarvis**, including `confirmation` blocks. It is a strictly more valuable credential than the device token, protected by strictly less.

**And it never needs to be public.** The agent is a sibling LXC on the same host; it reaches the hub over MagicDNS, direct via WireGuard, never through Funnel (architecture §6). So the entire bot surface can be closed to the public path.

**Direction (proposed, not decided).** One middleware: any request whose path starts with `/bot/` **and** carries `tailscale-funnel-request: ?1` gets a 404 (not a 403 — don't confirm the surface exists). The bot API is then reachable only from the tailnet, and the static token stops being the only thing standing between the internet and the agent's identity.

**Status:** raised as a **flagged decision in ARCH §7**, awaiting sign-off. Nothing has been written into A1/A2 yet — that happens once it is decided.

**Would touch:** IMPL A1 or A2 (wherever the middleware lands) · ARCH §6 (state the bot API is tailnet-only) · A-deploy verify (from off-tailnet, `/bot/v1/updates` must 404).

---

## Resolved (delete on next pass)

- [x] **G29 — the hub was planned as plain HTTP on the tailnet, reachable only when the phone was on the tailnet.** Two problems, one fatal. The fatal one: the phone's tailnet connection **drops on its own**, and the plan's reachability rested on it being up. A chat that silently stops receiving whenever the VPN blinks is the feature §7b forbids — and it takes the push path down with it (FCM tickles arrive over Google's network, but the *sync* they trigger needs the hub, so a dropped tailnet means a reminder that never fires at all). The lesser one: Android blocks cleartext by default, and since `base_url` is user-supplied at pairing it cannot be scoped to a host — so a plain-HTTP client would have needed a global cleartext exception in the release APK, i.e. a build that will send a bearer token in the clear to anywhere it is pointed.

  Resolved 2026-07-14: **Tailscale Funnel**, publishing the hub at a public `*.ts.net` HTTPS URL with a real cert. The LXC dials *out* — no port forward, nothing inbound on the router — and one hostname resolves two ways (public DNS → Funnel; MagicDNS on-tailnet → direct WireGuard), so the app holds a single `base_url` and never chooses. That kills this gap outright: no cleartext, no `networkSecurityConfig` hole, and no "later Caddy cutover" to plan for.

  What it costs, now folded into the docs: the hub is **actually public**, so G3's login hardening is load-bearing rather than precautionary; the rate limiter must trust `X-Forwarded-For` **only** behind the `tailscale-funnel-request` header and use the peer address otherwise, or a forged header walks past it on the tailnet path; A-deploy gains two prerequisites that are not shell commands (MagicDNS + HTTPS certs enabled in the admin console; `/dev/net/tun`, which an unprivileged LXC lacks); and A-deploy's verify now checks the thing that would quietly gut the design — that **SSE is not buffered by the public edge**. The agent's long-poll needs no equivalent check: it resolves over MagicDNS and never crosses Funnel.
- [x] **G4 — onboarding-by-QR rested on an assumption about stock camera apps.** The path depends on a phone's own camera opening a **custom scheme** (`jarvisapp://connect?base_url=…`), which stock scanners frequently render as inert text. Closed 2026-07-14 by **checking rather than reasoning**: v1's pairing QR was decoded and carries exactly this scheme, and it worked on the real phone. So the docs now record it as *verified*, not assumed, and the design stands unchanged (no in-app scanner, no App Link, no bridge page). Two corrections fell out: ARCH said the QR "carries `{server_url}` only" while M1 described a deep link — ARCH now matches reality; and v1's QR also carried `agent_id` / `agent_name`, both abolished in v2, so M1 now says `print-qr` emits `base_url` and nothing else, lest they be copied forward out of habit. My own report had also called this "the only pairing path in MVP" — wrong: manual URL entry was always the fallback, and the severity was overstated.

  It also turned up **G29**: v1's `base_url` was **https**, over a Tailscale cert — i.e. v1 had already done the HTTPS "cutover" the plan schedules for later.
- [x] **G3 — argon2id on the single uvicorn worker could stall every stream at once.** One worker means one event loop, and argon2id is *designed* to be expensive — so a synchronous verify inside an async endpoint freezes every SSE stream and every hanging bot long-poll for the duration of the hash, handing an unauthenticated caller a way to take down the message stream by doing nothing but guessing passwords. Resolved 2026-07-14 in A1: **rate-limit before the hash** (a rejected attempt must cost nothing — this is what makes the attack pointless rather than merely slower), **hash off the loop behind a small semaphore** (not the default 40-thread pool: at argon2's default 64 MiB per hash that is 2.5 GB of RAM, so the naive fix for the CPU problem is a memory problem), and **pin the argon2 parameters** against the box's actual RAM. Verify step added: hammer login with bad passwords while an SSE stream and a bot long-poll are open, and confirm neither stalls.

  Generalised into a standing rule in ARCH §4, because argon2 is only the *acute* case: **one worker means the event loop is the server, so nothing blocking or CPU-bound may run on it.** The chronic cases arrive later and are not being solved now — a large FTS5 query (M6), a 50 MB attachment write (A3) — but they now have a rule to check themselves against, so the day the stream starts stuttering is not the day this gets discovered.
- [x] **G2 — `delivered_at` was defined at two different moments, and the offset cursor was overloaded.** ARCH §4 said hand-out, ARCH §5 and IMPL A2 said ack; underneath, three claims could not all hold (at-least-once *and* a concurrent poll loop *and* a prompt ✓✓), because Telegram's single `offset` cursor cannot mean both "received" and "processed". Resolved 2026-07-13 in favour of **receipt-ack**: the fetcher advances the offset as soon as the batch is in hand and re-polls, so ✓✓ lands within a moment of the send and means *the agent has your message*, not *the agent has answered*.

  Accepted consequence, recorded in ARCH §7: a crash loses **everything fetched and not yet completed** — not one message, because the fetcher never stops and a long turn accumulates an in-memory queue — and **nothing recovers it** (the liveness watchdog sees a healthy agent; the ticks read ✓✓; recovery is human vigilance). Taken anyway because it is the same exposure the agent already has on Telegram, and because the alternative replays turns and re-runs tools that already fired. Durability, if ever wanted, is agent-side with no contract change.

  New requirement on B1 that fell out of this: **drain on SIGTERM** (stop fetching, finish the queue, exit). Without it the accepted rare-crash loss becomes a routine per-deploy one, since a deploy is the most frequent restart there is — which is what makes the receipt-ack trade tolerable at all.

  Also: rewrote ARCH §2's long-poll justification, which was circular (it cited default-deny inbound, itself a choice); corrected the claim that SSE "carries no ack" (it has `Last-Event-ID` — a *resume cursor*, not a delivery receipt, which is the argument that actually holds); scoped the bot-API replay bullet so it can't be read as covering the §7 loss; added a **slow-turn mode** to `fake_agent`, without which the ✓✓ test passes vacuously against an instant echo; and replaced A2's now-untestable hand-timed replay check with agent-restart and hub-restart tests. The concurrent poll loop is tagged on B1 in the checklist; `fake_agent`'s obligations live in IMPL, which is where the checklist says *what* comes from.
- [x] **G1 — Track B was pinned to a contract that no longer existed.** CHAN:29 still described a required plain-text fallback and `table`/`code`/`document` block kinds; it was authored before `e97c387` and landed unrevised. Fixed 2026-07-13 (`909a28d`): CHAN now carries a corrected digest, explicitly marked as a digest rather than a second source of truth, plus the one new agent-side obligation (`text=None` must not become an empty Telegram send).
