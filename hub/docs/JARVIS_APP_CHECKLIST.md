# jarvis-app — Checklist (Track A)

Progress + ordering only. **What** each item means: **[JARVIS_APP_IMPL.md](JARVIS_APP_IMPL.md)**. **Why**: **[JARVIS_APP_ARCHITECTURE.md](JARVIS_APP_ARCHITECTURE.md)**.

Items are listed in build order. `(B)` items belong to Track B ([APP_CHANNEL_PLAN.md](APP_CHANNEL_PLAN.md)) and appear only to show where they interleave.

**Legend:** `[ ]` todo · `[~]` in progress · `[x]` done · `[!]` blocked

---

## Stage 1 — Hub foundations

- [ ] **A1** Core store + client API + SSE
- [ ] **A2** Bot API + `fake_agent.py`
- [ ] **A-deploy** LXC + systemd + Tailscale + vzdump backup + restore drill *(parallel, any time from A1)*

## Stage 2 — Android on the fake agent

- [ ] **M0** Audit & strip
- [ ] **M1** Onboarding + menu panel + sign-out
- [ ] **M2** Plain chat
- [ ] **M2.5** Rich text + bidi — the markdown renderer every later milestone calls

## Stage 3 — Real agent joins

- [ ] **B1** Agent adapter: text round-trip + media inbound · concurrent poll loop *(Track B)*
- [ ] **B1.5** Cross-device continuity: sibling-thread chat injection *(Track B)*
- [ ] **B3** Proactive fan-out: heartbeat + reminders reach the phone *(Track B)*
- [ ] Backend-down drill — hub stopped: reminders still reach Telegram, agent backs off, backlog drains

## Stage 4 — Media

- [ ] **A3** Attachments + voice
- [ ] **M3** Chat surface polish — date pills · unread divider · backfill · long-press menu (copy / share) · `/` slash menu
- [ ] **M4** Attachments + voice (client) — picker (photos / files / camera) · tap-to-record voice · image viewer · audio player

## Stage 5 — Widgets & confirmations

- [ ] **A5** Actions endpoint + block-state re-validation + `block_kind` stamping
- [ ] **M5** Blocks renderer + action POSTs
- [ ] **B2** Confirmations: fan-out UI + typed action routing *(Track B)*
- [ ] **B4** Rich payloads: `OutboundReply` / `send_rich` / first workout card *(Track B)*

## Stage 6 — Push

- [ ] **A4** `PushSender` interface (Noop / FCM / ntfy)
- [ ] **M-push** FCM data tickle → sync → local notification · `POST_NOTIFICATIONS` request · one `messages` channel · grouping · suppress while chat foregrounded

---

# ═══ MVP LINE ═══

**Stages 1–6 are the MVP.** The bar is everything Telegram does today. Nothing below ships before everything above.

Below the line is **post-MVP: planned, will be built.** That is a different bin from **deferred** (architecture §10 — *not* planned, may never be built). Don't blur them.

---

## Stage 7 — Streaming *(post-MVP)*

- [ ] **B5** Streaming chips: `turn_events` pub/sub → `/bot/v1/events` *(Track B)*
- [ ] **M7** Tool-activity chip UI + **"Jarvis is thinking" indicator** (concept settled; how it's driven is undecided)

## Stage 8 — Finding things & apps *(post-MVP)*

- [ ] **M6** Search overlay + starred messages
- [ ] **A6** Apps registry + query relay
- [ ] **B6** Agent answers `app_query` below the LLM *(Track B)*
- [ ] **M8** Apps section + first app views (memory browser, fitness)

## Stage 9 — Settings & appearance *(post-MVP)*

- [ ] **M9** Settings screen (Appearance · Data/cache · About · a row linking to Android's notification settings) + **dark theme**

*(Sign-out is not here — it ships at M1, inside MVP.)*

## Stage 10 — Notification polish *(post-MVP)*

- [ ] **M10** Inline reply (`RemoteInput`) · mark-read action · `confirmations` channel split

## Stage 11 — OS integrations *(post-MVP)*

- [ ] **M11** Share target (`ACTION_SEND`) · Quick Settings tile

*(Home-screen widget is deferred — architecture §10.)*

## Stage 12 — Video playback *(post-MVP)*

- [ ] **M12** Inline video player + the attachment-cap story *(MVP renders video as a file chip)*

---

## Standing gates (every phase)

- [ ] Hub: contract tests green (pytest + curl scripts)
- [ ] Android: milestone demoed against `fake_agent.py` before the real stack
- [ ] Android: **no hardcoded colour** — everything through theme tokens, so the dark palette (M9) is a swap and not a refactor
- [ ] Android: **text sizes in `sp`, defined in `Typography`** — never a hardcoded `fontSize` in a composable, or the app ignores the user's font-size setting
- [ ] Android: **touch targets ≥ 48 dp** — Material3 components do this for free; hand-rolled tappables need `minimumInteractiveComponentSize()` or padding
- [ ] Android: **landscape doesn't crash or clip the composer** — not a designed experience, just "doesn't break"
- [ ] Android: **StrictMode in debug builds** — names main-thread disk/network I/O at the moment it is written, not months later as mystery jank
- [ ] Track B phases: Telegram regression + gateway conformance review before merge
