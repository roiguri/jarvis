# Plan gaps — working list

**What this doc is:** the open findings from the 2026-07-13 cross-doc review of [JARVIS_APP_ARCHITECTURE.md](JARVIS_APP_ARCHITECTURE.md) (ARCH), [JARVIS_APP_IMPL.md](JARVIS_APP_IMPL.md) (IMPL), [JARVIS_APP_CHECKLIST.md](JARVIS_APP_CHECKLIST.md) (CHECK) and [APP_CHANNEL_PLAN.md](APP_CHANNEL_PLAN.md) (CHAN).

**How it is used:** each gap is discussed, written into the real docs, and then **deleted from here** — not ticked off. Only open items live in this file, so its length is the size of the remaining work. When it is empty, it goes.

Nothing here is a decision, and nothing here is a record. The docs above hold the decisions; git holds the history. A resolved gap kept around as `[x]` would be a third copy of both, which is the failure this review exists to remove.

**Legend:** `[ ]` open · `[~]` under discussion

---

## Decisions needed — these change locked choices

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
