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

- [x] **A1** Core store + client API + SSE
  - [x] **A1.0** Doc fix — the messages timestamps, and each table lands with the phase that reads it
  - [x] **A1.1** App boots · error envelope · `MAX_REQUEST_BYTES` · `/v1/health` + `contract_version` · generated `CONTRACT.md` + CI drift gate
  - [x] **A1.2** The store — SQLite discipline + `users` / `devices` / `messages`
  - [x] **A1.3a** Passwords + tokens (verbatim) + `create-user`
  - [x] **A1.3b** Login + logout + `require_device` — *ships unprotected; A1.3c is what closes it*
  - [x] **A1.3c** The limiter — before the hash, on an IP that cannot be forged
  - [x] **A1.3d** `list-devices` · `revoke-device` · `print-qr`
  - [x] **A1.4a** The contract + the idempotent send — models · `POST /v1/messages` · composition rules
  - [x] **A1.4b** The history — `GET /v1/messages` cursor pagination both directions
  - [x] **A1.5** SSE hub + `GET /v1/events` · phase Verify · close

Sub-steps are the commits on `phase/a1` — how A1 is followed while it runs. They go when it closes. What each means, and what closes it: [docs/plans/a1.md](plans/a1.md), which is deleted on merge.
- [ ] **A2** Bot API + `fake_agent.py`
  - [x] **A2.1** `AGENT_TOKEN` — mint · `config.agent_token` · `require_agent` guard
  - [x] **A2.2** `bot_updates` + enqueue-on-send + `GET /bot/v1/updates` ack-by-offset
  - [x] **A2.3** The long-poll hang — `asyncio.Condition` · `timeout=25`
  - [x] **A2.4** Bot authors messages — `POST` + `PATCH /bot/v1/messages/{id}`
  - [x] **A2.5** Ephemeral relay `POST /bot/v1/events` + commands (`POST /bot/v1/commands` · `GET /v1/commands`)
  - [ ] **A2.6** `scripts/fake_agent.py` · phase Verify · close

  Sub-steps are the commits on `phase/a2` — how A2 is followed while it runs. They go when it closes. What each means, and what closes it: [docs/plans/a2.md](plans/a2.md), which is deleted on merge.
- [ ] **A-deploy** LXC + systemd + Funnel + vzdump backup + restore drill *(parallel, any time from A1)*

## Stage 2 — Android on the fake agent

- [ ] **M1** Onboarding + menu panel + sign-out
- [ ] **M2** Plain chat
- [ ] **M2.5** Rich text + bidi

## Stage 3 — Real agent joins

- [ ] **B1** Agent adapter: text round-trip *(Track B)*
- [ ] **B1.5** Cross-device continuity *(Track B)*
- [ ] **B3** Proactive fan-out: heartbeat + reminders reach the phone *(Track B)*
- [ ] Backend-down drill

## Stage 4 — Media

- [ ] **A3** Attachments + voice
- [ ] **M3** Chat surface polish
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
- [ ] **A7** Ready for continuous development — *gates MVP-done: migrations · client staleness tripwire · one-command redeploy*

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
