# jarvis-app — Checklist

Progress and ordering **only** — one line per item. Historical `P*`/`D*` reasoning lives in **[JARVIS_APP_ARCHITECTURE.md](../archive/app/JARVIS_APP_ARCHITECTURE.md)** (§9 planned, §10 deferred); durable invariants live in **[`docs/system/`](../system/)**, **[`docs/hub/`](./)**, and **[`docs/android/`](../android/)**. Completed history is archived at **[JARVIS_APP_CHECKLIST_MVP.md](../archive/app/JARVIS_APP_CHECKLIST_MVP.md)** (Stage 0–6.5) and **[JARVIS_APP_CHECKLIST_COMPLETED.md](../archive/app/JARVIS_APP_CHECKLIST_COMPLETED.md)** (post-MVP).

**Structure:** Split by coordination boundary — **App-only** (self-contained in `jarvis-app`, no agent sync) vs **Cross-repo** (requires a contract change or `jarvis-agent` work). **Codes are append-only identities** (`P<stage>.<n>`, `M<n>`, `B<n>`, `D<n>`) — never renumbered, never reused.

**Legend:** `[ ]` todo · `[~]` in progress · `[x]` done · `[!]` blocked

---

## ⭐ Next tasks *(priority shortlist)*

References into the tracks below, ordered by priority within each track.

### App-only *(fast, no agent sync)*
- **Ops** — `P22.5` deployed dependency CVE visibility

---

## Track 1 — App-only (`jarvis-app`)

Self-contained Android or Hub+Android work. Zero `jarvis-agent` changes or contract sync required.

### Hub reliability & ops *(hub-only)*
- [ ] **P22.5** Visibility / alerting when a deployed dependency goes bad

---

## Track 2 — Cross-repo (App + Agent)

Requires a contract change, Track B handoff, or coordinated `jarvis-agent` deploy.

### Streaming & agent turns
- [ ] **B5** Streaming tool-activity chips (agent producer) `[agent]`
- [ ] **P7.1** Tool activity — live chips + kept trail with web-search sources *(client half of `B5`)* `[contract + agent]`
- [ ] **D9** Cancelling an in-flight run (stop button; requires agent-side concurrent polling) `[contract + agent]` *(promoted from Deferred)*

### Provenance
- [ ] **M13** Automated vs authored message provenance `[contract + agent]`

### Future surfaces
- [ ] **P23.2** Topic threads / sub-channels `[major agent]`
- [ ] **P23.5** Scheduled messages `[contract + agent]`
- [ ] **P23.6** Folders / tags (likely an app sharing starred-messages surface) `[agent]`
- [ ] **P23.10** *Open question:* phone as an agent-callable tool (Health Connect, etc.; inverts §2) `[agent + security]`

### Waiting on `jarvis-agent` *(agent-only, zero client work)*
- [ ] **P19.4** Render Mermaid diagrams to PNG attachments agent-side

---

## Deferred (`D*`)

Not planned — reasoning and revisit triggers live in **ARCH §10** (mirrored by code).

- [ ] **D2** Search match-stepping arrows
- [ ] **D3** `GET /v1/messages?around_id=`
- [ ] **D4** Per-device server-side read cursor
- [ ] **D5** Client-side action outbox
- [ ] **D7** Token-delta streaming
- [ ] **D10** Close bot API to public path *(revisit on any token exposure)*
- [ ] **D11** Agent-liveness watchdog (hub-side)
- [ ] **D12** Agent display name on `/v1/health`
- [ ] **D13** `format: "plain"` discriminator on `text`
- [ ] **D14** Message-menu extras beyond Copy + Share
- [ ] **D15** Branded, printed pairing QR
- [ ] **D17** Change password in-app
- [ ] **D18** Account disable/enable *(revisit when a second person exists)*
- [ ] **D19** Account deletion / self-serve data wipe
- [ ] **D22** Network-state banners *(dropped)*
- [ ] **D23** Hide-previews lock-screen setting
- [ ] **D24** `system` notification channel
- [ ] **D26** Scroll indicator for composer's staged-file row
- [ ] **D29** Control over auto-downloading inbound media
- [ ] **D30** `+` command sheet (browsable twin of `/` menu)
- [ ] **D32** Choose where a saved voice note or document goes
- [ ] **D33** Know across sessions that an image is already in gallery
- [ ] **D34** Audio playback speed control
- [ ] **D36** Google Assistant App Actions (`shortcuts.xml` for "Hey Google, send a message to Jarvis…")
- [ ] **D38** Biometric app lock + `FLAG_SECURE`
- [ ] **D39** TTS read-aloud *(folded into `P23.9`)*
- [ ] **D40** Mixed-kind attachments share badly `[agent]`
- [ ] **D41** Cell never learns bytes arrived after first check *(revisit on second cache writer)*
- [ ] **D42** Keyboard collapses when confirmation dialog opens
- [ ] **D43** Orphaned upload cleanup on refused send
- [ ] **D44** Failed messages stay pinned to bottom *(accepted)*
- [ ] **D46** Destructive-styling signal on confirmation/card action *(decided no)*
- [ ] **D47** Tap unknown-block chip to see raw fields
- [ ] **D48** `NtfySender` push backend
- [ ] **D49** Notification-body bold/italic emphasis *(dropped)*
- [ ] **D50** Scroll/read cached history while app is stale *(dropped)*
- [ ] **D51** Prod backup restore drill *(revisit if app becomes primary/sole record)*
- [ ] **D52** Form field accessible name for TalkBack *(revisit for second user / voice control)*
- [ ] **D53** Previews for more than one link

---

## Standing gates *(every task)*

- [ ] Hub: contract tests green
- [ ] Android: demoed against `fake_agent.py` before real stack
- [ ] Android: quality bars held — theme tokens · `sp` typography · 48 dp targets · landscape · StrictMode
- [ ] Cross-repo: Telegram regression + gateway conformance review before merge
