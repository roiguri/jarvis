# jarvis-app — Checklist

Progress and ordering **only** — one line per item. Historical `P*`/`D*` reasoning lives in **[JARVIS_APP_ARCHITECTURE.md](../archive/app/JARVIS_APP_ARCHITECTURE.md)** (§9 planned, §10 deferred); durable invariants live in **[`docs/system/`](../system/)**, **[`docs/hub/`](./)**, and **[`docs/android/`](../android/)**. Completed history is archived at **[JARVIS_APP_CHECKLIST_MVP.md](../archive/app/JARVIS_APP_CHECKLIST_MVP.md)** (Stage 0–6.5) and **[JARVIS_APP_CHECKLIST_COMPLETED.md](../archive/app/JARVIS_APP_CHECKLIST_COMPLETED.md)** (post-MVP).

**Structure:** Split by coordination boundary — **App-only** (self-contained in `jarvis-app`, no agent sync) vs **Cross-repo** (requires a contract change or `jarvis-agent` work). **Codes are append-only identities** (`P<stage>.<n>`, `M<n>`, `B<n>`, `D<n>`) — never renumbered, never reused.

**Legend:** `[ ]` todo · `[~]` in progress · `[x]` done · `[!]` blocked

---

## ⭐ Next tasks *(priority shortlist)*

References into the tracks below, ordered by priority within each track.

### App-only *(fast, no agent sync)*
- **Bugs** — `P16.5` rejected sign-in says "couldn't reach hub" · `P10.6` notification tap doesn't jump when scrolled up · `P17.12` unread badge on search/Settings back arrows · `P16.6` sign-in disk IO on main thread
- **Notifications** — `P10.3` confirmation shade action-buttons · `P10.2` heads-up bars
- **Messages** — `P16.2` cancel / clear stale queued message
- **OS & Ops** — `D8` deep links + in-app router · `D35` home-screen widget · `P22.5` deployed dependency CVE visibility

### Cross-repo *(needs `jarvis-agent` / contract sync)*
- **Notifications** — `M21` notifications inbox
- **Messages & Reactions** — `D1` delete a sent message · `D37` reactions on a message
- **Apps** — `P25.39` reminders app (upcoming scheduled reminders, read-only first) · `P25.41` todo app
- **Commands & Blocks** — `P18.1` command arguments · `P21.1` `card` renderer · `P21.2` `buttons` renderer · `P21.4` rest of `form` field vocabulary
- **Attachments & Voice** — `P23.7` location sharing · `P23.8` live conversation

---

## Track 1 — App-only (`jarvis-app`)

Self-contained Android or Hub+Android work. Zero `jarvis-agent` changes or contract sync required.

### Chat thread, sending & search
- [ ] **P16.1** Doomed send retries forever and never reaches failed (§7b) `[bug]`
- [ ] **P17.8** Thread is empty on fresh install until background-and-return `[bug]`
- [ ] **P17.12** Unread badge missing on search and Settings back arrows `[bug]`
- [ ] **P17.9** Jump-FAB entrance ignores reduced motion `[bug]`
- [ ] **P17.7** Confirmation waiting indicator can still flash at grace boundary `[bug]`
- [ ] **P16.2** Cancel / clear a queued message
- [ ] **P16.3** Upload-failure attribution (which photo failed, retry per photo)
- [ ] **P8.1** Starred messages
- [ ] **D31** Step to a date
- [ ] **P8.3** Richer search row for block messages
- [ ] **P17.3** Collapse repeated per-minute timestamps
- [ ] **P17.4** Advance-on-read visibility bar
- [ ] **P17.5** New-message arrival motion
- [ ] **P17.10** Move system `Toast`s onto the app's action toast
- [ ] **P17.11** Background download of whole chat history
- [ ] **P17.13** Jump button's first tap skips to newest when unread start is already visible
- [ ] **P20.1** Explain why a disabled selection action is unavailable
- [ ] **P20.2** Snooze a message locally (notification at chosen time; client-local)

### Markdown & blocks
- [ ] **P19.1b** Extended markdown coverage (thematic breaks, task lists, indented code)
- [ ] **P19.2** Syntax highlighting in fenced code *(needs dependency or tokenizer — stop-and-ask)*
- [ ] **P19.3** Inline-code rounded chip
- [ ] **P21.5** Scrollable / wrapped collapsed form rows *(needs design)*
- [ ] **P21.6** Open decisions in one place (client-side filter over unresolved blocks)

### Notifications
- [ ] **P10.6** Notification tap does not jump when reader left chat scrolled up `[bug]`
- [ ] **P10.2** Floating / heads-up notification bars, not just a dot
- [ ] **P10.3** Confirmation shade action-buttons (separate card per pending block)
- [ ] **P10.4** Separate `confirmations` notification channel
- [ ] **P10.1** Ringtone choice + vibration patterns
- [ ] **P10.5** Captioned image draws both picture and caption in shade *(unproven)*

### Attachments & video
- [ ] **P15.2** Failed message's images stay stacked instead of collapsing into grid `[bug]`
- [ ] **P15.15** Update-required freeze does not gate photo preview send `[bug]`
- [ ] **P12.4** Video bubble poster stays blurred after video is downloaded in viewer `[bug]`
- [ ] **P12.5** Fast drag in trim editor queues a frame read for every passed position `[bug]`
- [ ] **P12.6** Video screen-reader gaps (seek line unexposed, viewer arrows say "image") `[bug]`
- [ ] **P12.1** Mute a video before sending
- [ ] **P12.2** Raise the 50 MB attachment cap for video *(hub + client)*
- [ ] **P12.3** Shared over-cap video opens trim editor instead of refusing
- [ ] **P15.1** Widen attachment mime allowlist (HEIC; *ARCH §4 amendment*)
- [ ] **P15.7** File preview before send / on receipt
- [ ] **P15.8** Global media gallery across the thread
- [ ] **D27** Block the same attachment twice on one message *(promoted from Deferred)*
- [ ] **D28** Real file-type icons on file chips *(dependency or hand-drawn glyphs; promoted from Deferred)*

### Voice & audio
- [ ] **P14.1** Voice note audio quality above platform default
- [ ] **P14.2** Background audio playback with notification
- [ ] **P14.3** Voice lock affordance animation and travel
- [ ] **P14.4** `VoiceRecorder` state read outside mutex *(accepted risk — ARCH §7)*
- [ ] **P14.5** Voice test burns ~6s real time instead of virtual time
- [ ] **P14.6** `onCleared` cleanup can be skipped *(accepted risk — ARCH §7)*
- [ ] **P14.7** Replay a voice take before sending
- [ ] **P14.8** More sensitive voice amplitude presentation
- [ ] **P14.9** Amplitude waveform on voice-note bubbles
- [ ] **P23.9** Turn-based Talk mode (on-device STT + TTS over existing transport; absorbs `D39`)

### Apps *(client-only)*
- **Shared**
  - [ ] **P25.10** Send context from an app into chat composer (*Ask* / *discuss selection*)
  - [ ] **P25.5** Hide an app from the drawer/grid
- **Memory**
  - [ ] **P25.21** Memory picker header jumps when entering a folder `[bug]`
  - [ ] **P25.8** Memory app loading state better than bare spinner
  - [ ] **P25.9** Choose which memory files are pinned *(sibling of `P25.5`)*
  - [ ] **P25.7** Full breadcrumb trail in memory picker *(trigger: 3+ levels deep)*
- **Travel**
  - [ ] **P25.37** Travel month overview page resets on rotation (3+ week columns) `[bug]`
  - [ ] **P25.24** Travel transit route arrow sits low in monospace font `[bug]`
  - [ ] **M14.9** Travel time grounding — silent resume refresh + "now" line *(needs `timezone`)*
  - [ ] **P25.25** Travel grey out past itinerary items *(blocked on `M14.9`)*
  - [ ] **P25.13** Travel "Modify in chat" on itinerary card / day tag *(needs `P25.10`)*
  - [ ] **P25.14** Travel "Add something" on empty day *(needs `P25.10`)*
  - [ ] **P25.15** Travel "Find stays" on day with no lodging *(needs `P25.10`)*
  - [ ] **P25.16** Travel "Set a time in chat" on untimed item *(needs `P25.10`)*
  - [ ] **P25.26** Travel "Plan a trip" on no-trip screen *(needs `P25.10`)*
  - [ ] **P25.17** Travel rank wishlist by `priority` *(open honesty question)*
- **Fitness**
  - [ ] **P25.29** Fitness composer pre-fills (*Ask* / *modify session*; *needs `P25.10`)*

### Auth, settings & appearance
- [ ] **P16.5** Rejected sign-in (`401`) shows "Couldn't reach the hub" instead of sign-in prompt (§7b) `[bug]`
- [ ] **P16.6** Sign-in touches disk on main thread (StrictMode, Keystore token store) `[bug]`
- [ ] **P9.4** Chat bubble colours
- [ ] **P9.5** Adjustable text scaling + font options
- [ ] **P9.6** Data / cache section in Settings
- [ ] **P9.7** Profile / connection card at top of Settings

### OS integrations & deep links
- [ ] **D8** Deep links (`jarvisapp://chat?msg=…`, `jarvisapp://app/<ns>/<path>`) + in-app router *(promoted from Deferred; needed for mini-app ↔ chat/agent navigation & widgets)*
- [ ] **P11.2** Quick Settings tile (focus composer via `ComposerRequest`)
- [ ] **P11.1** Persist share arriving while signed out across process death
- [ ] **P23.1** WearOS complementary app (via Wearable Data Layer, no watch credentials)

### Client AI
- [ ] **P24.1** Smart reply chips
- [ ] **P24.2** Draft auto-complete + expansion
- [ ] **P24.3** Let Android Gemini assistant drive jarvis-app

### Hub reliability & ops *(hub-only)*
- [ ] **P22.1** Intermittent hang (~1/20) in `test_fake_agent.py` (SQLite WAL contention)
- [ ] **P22.2** Missing attachment file raises 500 instead of 404
- [ ] **P22.3** `test_concurrent_boot_applies_a_migration_exactly_once` intermittently red (`database is locked`)
- [ ] **P22.4** Evaluate cancellation-safe one-shot DB writes
- [ ] **P22.5** Visibility / alerting when a deployed dependency goes bad

---

## Track 2 — Cross-repo (App + Agent)

Requires a contract change, Track B handoff, or coordinated `jarvis-agent` deploy.

### Streaming & agent turns
- [ ] **B5** Streaming tool-activity chips (agent producer) `[agent]`
- [ ] **P7.1** Tool activity — live chips + kept trail with web-search sources *(client half of `B5`)* `[contract + agent]`
- [ ] **D9** Cancelling an in-flight run (stop button; requires agent-side concurrent polling) `[contract + agent]` *(promoted from Deferred)*

### Notifications, messages & reactions
- [ ] **M21** Notifications inbox — fired/past notices in dedicated inbox, unread badge, swipe-to-read/snooze `[contract + agent]`
- [ ] **M13** Automated vs authored message provenance `[contract + agent]`
- [ ] **D1** Delete a sent message *(decide reply-quote snapshot cleanup)* `[contract + agent]`
- [ ] **D37** Reactions on a message (acknowledgement signal, no LLM turn; mirror Bot API) `[contract + agent]`

### Commands & blocks
- [ ] **P18.1** Command arguments `[contract + agent]`
- [ ] **P18.4** `@`-mention people (agent-registered contacts) `[contract + agent]`
- [ ] **P21.1** `card` block renderer *(pairs with shipped `B4`; needs design)* `[agent-paired]`
- [ ] **P21.2** `buttons` block renderer *(in contract, needs design + agent producer)* `[agent-paired]`
- [ ] **P21.4** Rest of `form` type vocabulary (`select`, `toggle`, `date`, `time`; *starts in Claude Design*) `[contract + agent]`
- [ ] **P21.7** Show when a decision expires (agent-declared expiry on `confirmation`/`form`) `[contract + agent]`

### Apps *(new & interactive)*
- [ ] **P25.39** Reminders app — view upcoming scheduled reminders from agent scheduler (read-only first) `[agent-first]`
- [ ] **P25.41** Todo app *(separate from Collections; starts in Claude Design)* `[agent-first]`
- [ ] **P25.42** *Suggestion:* Usage app (token spend & cost by day/source) `[agent-first]`
- [ ] **P25.1** Search inside memory app (third `GET` entry + client surface) `[agent + client]`
- [ ] **P25.2** Edit memory from app (`POST` entry + `SOUL.md` confirmation rule) `[agent-first]`
- [ ] **P25.4** `too_large` error code for oversized memory files *(trigger: when it fires)* `[contract + agent]`
- [ ] **P25.12** Travel: schedule a wishlist place into trip (`POST` entry) `[agent-first]`
- [ ] **P25.36** Fitness: cancel a class registration (third-party booking write + confirm) `[agent-first]`
- [ ] **P25.31** Fitness: show workout title instead of summary *(blocked on `P25.33`)* `[blocked on agent]`
- [ ] **P25.32** Fitness: show personal best on collapsed exercise row *(blocked on `P25.34`)* `[blocked on agent]`

### Attachments, voice & future surfaces
- [ ] **P23.7** Location sharing as an attachment kind `[contract + agent]`
- [ ] **P23.8** Live conversation (bidirectional WebSocket/WebRTC + foreground service) `[contract + agent]`
- [ ] **P14.10** Transcribing voice messages *(open question)* `[agent]`
- [ ] **D25** Voice-note waveform on received notes (wire-carried amplitude buckets; cf. `P14.9`) `[contract + agent]` *(promoted from Deferred)*
- [ ] **P23.2** Topic threads / sub-channels `[major agent]`
- [ ] **P23.5** Scheduled messages `[contract + agent]`
- [ ] **P23.6** Folders / tags (likely an app sharing starred-messages surface) `[agent]`
- [ ] **P23.10** *Open question:* phone as an agent-callable tool (Health Connect, etc.; inverts §2) `[agent + security]`

### Waiting on `jarvis-agent` *(agent-only, zero client work)*
- [ ] **P19.4** Render Mermaid diagrams to PNG attachments agent-side
- [ ] **P25.6** Serve `heartbeat_state.json` usably in memory listing
- [ ] **P25.22** Travel: transit leg carries both endpoints or neither
- [ ] **P25.23** Travel: wishlist hidden-saves count across other trips
- [ ] **P25.27** Travel: saved places outlive the trip they were saved for
- [ ] **P25.30** Fitness: carry `source` on `history` and `session` (not only `dashboard.upcoming`)
- [ ] **P25.33** Fitness: add `title` column on `workouts` *(unblocks `P25.31`)*
- [ ] **P25.34** Fitness: carry best weight on `exercises` entry *(unblocks `P25.32`)*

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
- [ ] **D35** Home-screen widget *(depends on `D8`)*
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
