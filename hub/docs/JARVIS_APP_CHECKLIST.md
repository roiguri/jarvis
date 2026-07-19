# jarvis-app — Checklist (Track A)

Progress + ordering only. **What** each item means: **[JARVIS_APP_IMPL.md](JARVIS_APP_IMPL.md)**. **Why**: **[JARVIS_APP_ARCHITECTURE.md](JARVIS_APP_ARCHITECTURE.md)**.

Items are listed in build order. `(B)` items belong to Track B ([APP_CHANNEL_PLAN.md](APP_CHANNEL_PLAN.md)) and appear only to show where they interleave — they are tracked there, not here.

**Legend:** `[ ]` todo · `[~]` in progress · `[x]` done · `[!]` blocked

---

## Stage 0 — Scaffold

- [x] **S0** Repo skeleton · CI · both test harnesses run · empty app launches
  - [x] **S0.0** Doc fix — the salvage sheet's Stage 0 realigned to IMPL
  - [x] **S0.1** Backend scaffold — package · `pyproject` · `ruff` · `conftest` · CI python job
  - [x] **S0.2** Android scaffold — Gradle project · manifests · theme + assets · empty `MainActivity` · StrictMode
  - [x] **S0.3** CI android job · phase Verify · close — *CI green on both jobs, on a runner.*

Sub-steps are the commits on `phase/stage-0` — how S0 is followed while it runs. They go when it closes. What each means, and what closes it: IMPL.

## Stage 1 — Hub foundations

- [x] **A1** Core store + client API + SSE — the foundations; invariants in [docs/design/hub-foundations.md](design/hub-foundations.md)
- [x] **A2** Bot API + `fake_agent.py` — the agent-facing surface; invariants in [docs/design/hub-bot-api.md](design/hub-bot-api.md)
- [x] **A-deploy** LXC + systemd + Funnel + off-host vzdump backup confirmed; **restore drill deferred to A7** — invariants in [docs/design/deploy.md](design/deploy.md) *(parallel, any time from A1)*

## Stage 2 — Android on the fake agent

- [x] **M1** Onboarding + menu panel + sign-out — invariants in [docs/design/onboarding.md](design/onboarding.md)
- [x] **M2** Plain chat — invariants in [docs/design/chat.md](design/chat.md)
  - [x] **M2.1** Message cache + reconciliation primitive (Room + adopt)
  - [x] **M2.2** Paging 3 + chat screen — history displays
  - [x] **M2.3** WorkManager outbox — clock→✓, offline queues
  - [x] **M2.4** `okhttp-eventsource` SSE — ✓✓ + incoming messages
  - [x] **M2.6** Session cache re-acquisition (identity wipe) — `.5` skipped, it names the milestone below
- [~] **M3.1** `before_id` backfill + unread model + many-message/scroll testing — pulled ahead of Stage 3; needs only `fake_agent`
  - [x] **M3.1.1** `fake_agent` `seed N` keyword — the thread goes several pages deep
  - [x] **M3.1.2** `before_id` backfill in the mediator — *direction superseded by M3.1.3 (Option A)*
  - [x] **M3.1.3** Newest-first chat — cache DESC · mediator→APPEND · render, cold-start correct
  - [x] **M3.1.4** Scroll loads older — access-hint wiring, lazy on a deep thread
  - [x] **M3.1.5** Chat motion & polish — empty-state ✓ · composer height ✓ · composer scroll-hint ✓ · loading/scroll investigated *(arrival motion + deep fast-fling flicker → post-MVP)*
  - [x] **M3.1.6** Chat scroll-derivation cleanup — one shared topmost-visible-message derivation (pill + access-hint); O(n) `indexOfFirst` → O(1) map
  - [x] **M3.1.7** `last_read_id` read cursor — Room store, monotonic, unread count + live Flow
  - [x] **M3.1.8** Unread UI — jump-FAB (plain → live count) · advance-on-read · divider · open-at-divider *(recompute-trigger reconsider → post-MVP)*
    - [x] **8.1** jump-FAB, plain — shown when scrolled up, tap → newest (no badge yet)
    - [x] **8.2** advance-on-read — extend slice-6's derivation; cursor moves as you read
    - [x] **8.3** unread divider — entry-snapshot, day+unread ordering, suppress-when-far-behind
    - [x] **8.4** open-at-divider — land on the oldest unread (anchored at the bottom, read history above); catch-up-aware
    - [x] **8.5** live count on the FAB — badge off the unread Flow; doubles as new-message indicator

Sub-steps are the commits on `phase/m3-1`; they go when it closes. What each means, and what closes it: [docs/plans/m3-1.md](plans/m3-1.md).
- [ ] **M2.5** Rich text + bidi

## Stage 3 — Real agent joins

- [ ] **B1** Agent adapter: text round-trip *(Track B)*
- [ ] **B1.5** Cross-device continuity *(Track B)*
- [ ] **B3** Proactive fan-out: heartbeat + reminders reach the phone *(Track B)*
- [ ] Backend-down drill

## Stage 4 — Media

- [ ] **A3** Attachments + voice
- [ ] **M3.2** Slash menu + long-press message menu — rest of M3 (date pills landed in M2; backfill + unread pulled ahead to M3.1)
- [ ] **M4** Attachments + voice (client)
- [ ] **B1.6** Media inbound *(Track B)*

## Stage 5 — Widgets & confirmations

- [ ] **A5** Actions endpoint
- [ ] **M5** Blocks renderer + action POSTs
- [ ] **B2** Confirmations *(Track B)*
- [ ] **B4** Rich payloads + first workout card *(Track B)*

## Stage 6 — Push

- [ ] **A4** `PushSender` + Firebase project setup
- [ ] **M-push** FCM tickle → sync → local notification
- [ ] **A7** Ready for continuous development — *gates MVP-done: migrations · client staleness tripwire · one-command redeploy · restore drill (deferred from A-deploy)*

---

# ═══ MVP LINE ═══

**Stages 1–6 are the MVP.** Nothing below ships before everything above. Below the line is **post-MVP** — planned, and a different bin from *deferred* (architecture §8).

---

## Stage 7 — Streaming *(post-MVP)*

- [ ] **B5** Streaming chips *(Track B)*
- [ ] **M7** Tool-activity chips + "Jarvis is thinking" indicator

## Stage 8 — Finding things & apps *(post-MVP)*

- [ ] **M6** Search + starred messages
- [ ] **A6** Apps registry + query relay
- [ ] **B6** Agent answers `app_query` *(Track B)*
- [ ] **M8** Apps section + first app views

## Stage 9 — Settings & appearance *(post-MVP)*

- [ ] **M9** Settings screen + dark theme
- [ ] **M2.7 (polish)** Collapse repeated per-minute timestamps — deferred from M2. A run of messages from the same sender within one minute shows the time once, not under each row. **Implementation to be discussed and agreed before building** (grouping rule — per-sender or global; which row carries the time; how it interacts with the delivery tick, the day dividers, and a message that arrives a minute later).
- [ ] **M3.1.8.6 (polish)** Divider recompute trigger — deferred from M3.1. The unread divider is snapshotted on **nav-entry** and held for the visit (§6c). Reconsider whether **foregrounding** the chat should re-snapshot it (so a divider drawn before a long background still reflects "since you last looked"). **MVP keeps nav-entry only; behaviour is correct, this is a refinement.** Decide the intended foreground behaviour with the user first — may be no-code.
- [ ] **M3.1.5 (polish)** New-message arrival motion — deferred from M3.1. The bubble fade, the follow-scroll, and the insert's layout shift land at once and read a little jumpy when a message arrives at the bottom. **Behaviour is correct; only *how it moves*.** Accepted as-is for MVP (the composer-height fix took out the worst of it). Candidates + reasoning in M3.1.5's plan history.
- [ ] **M3.1.5 (polish)** Deep fast-fling scroll flicker — a fast fling *deep* into history triggers a Paging invalidation-reload loop: each backfill's write invalidates the source, REFRESH rebuilds the loaded window to `initialLoadSize`, and with **placeholders off** the reader is clamped to the reset window's edge, re-firing backfill — a self-sustaining loop that flickers and snaps the view newer. **Normal scrolling is fine; the data is always correct.** Root-caused in M3.1.5 (logcat trace). **Fix = Paging placeholders ON** (absolute stable indices restore position exactly), which reverses M3.1.3's whole-snapshot render — a deliberate rework, not a tweak. `initialLoadSize` tuning and heuristic drag-gates were tried and rejected; `prefetchDistance = 2×PAGE_SIZE` is kept (it mitigates, not causes). Root cause + fix path in [docs/design/chat.md](design/chat.md).
- [ ] **Composer basic formatting (polish)** — bullets / numbering the user can compose in the chat box. **To be discussed and agreed at implementation** (composer affordance — auto-continue a list, or a toolbar). No contract change (formatting is markdown in `text`); **leans on M2.5's markdown renderer applying to user messages**, and on bidi.
- [ ] **Splash mark-flight scoped to chat (polish)** — the splash mark's flight into the chat top bar (`markFlightEntrance` / `ui/splash/MarkFlight.kt`) also plays on **non-chat** destinations reached from the same cold start — e.g. the onboarding "You're already connected" confirm — where there is no top-bar mark for it to fly into. **Cosmetic only; no wrong data or state.** Scope the entrance to the chat destination (or gate it on where the mark actually lands). Surfaced during M3.1.6 device verification.

## Stage 10 — Notification polish *(post-MVP)*

- [ ] **M10** Inline reply · mark-read · `confirmations` channel split

## Stage 11 — OS integrations *(post-MVP)*

- [ ] **M11** Share target · Quick Settings tile

## Stage 12 — Video playback *(post-MVP)*

- [ ] **M12** Inline video player + the attachment-cap story

## Stage 13 — Message provenance *(post-MVP)*

- [ ] **M13** Automated vs authored messages — contract field first, then the UI

---

## Standing gates (every phase)

The bars themselves are defined in IMPL (*Standing quality bars*, and each phase's *Verify*). These are just the boxes.

- [ ] Hub: contract tests green
- [ ] Android: demoed against `fake_agent.py` before the real stack
- [ ] Android: quality bars held — theme tokens · `sp` typography · 48 dp targets · landscape · StrictMode
- [ ] Track B phases: Telegram regression + gateway conformance review before merge
