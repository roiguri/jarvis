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
- [x] **M3.1** `before_id` backfill + the unread model — invariants in [docs/design/chat.md](design/chat.md)
- [x] **M2.5** Rich text + bidi — invariants in [docs/design/richtext.md](design/richtext.md)

## Stage 3 — Real agent joins

- [ ] **B1** Agent adapter: text round-trip *(Track B)*
- [ ] **B1.5** Cross-device continuity *(Track B)*
- [ ] **B3** Proactive fan-out: heartbeat + reminders reach the phone *(Track B)*
- [ ] Backend-down drill

## Stage 4 — Media

- [x] **A3** Attachments + voice — hub half; planned with M4 as one feature in [docs/plans/a3-m4.md](plans/a3-m4.md)
  - [x] **A3.1** Attachment store + streaming upload — the single-worker rule (§4) in isolation
  - [x] **A3.2** Reference + serve — `attachment_ids` on send, `attachments[]` on read, device-token `GET`
  - [x] **A3.3** Bot-side attachments + `fake_agent` image/voice/file fixtures
- [x] **M3.2** Slash menu + long-press selection menu — rest of M3 (date pills landed in M2; backfill + unread pulled ahead to M3.1). Shipped in two halves: the `/` slash menu ahead of Stage 3, then the long-press selection menu (Part 2).
  - [x] **Slash menu** — invariants in [docs/design/slash-menu.md](design/slash-menu.md). Built to the current `{name, description}` contract; lazy fetch + process cache, no proactive refresh; inline ghost-text autocomplete (single-match completion, swipe-to-accept). Verified on glass.
  - [x] **Long-press selection menu** (Copy + Share) — WhatsApp-style contextual selection: long-press → select, a top selection bar, multi-select. Copy/Share emit sanitized plain text. Invariants in [docs/design/selection-menu.md](design/selection-menu.md).
    - [x] **5** Select one message + Copy (end to end) — + shared `ChatBar` base, both bars tightened to match
    - [x] **6** Multi-select + merged tint (uniform-alpha run band); Copy orders by thread position
    - [x] **7** Share
    - [x] **7.5** Copy semantics — Copy/Share emit **sanitized plain text** (plain-only; links → `label (url)`; code verbatim), reusing M2.5's plain-text pipeline. Reverses §M3.2's one-copy-action; reconciled in Slice 8
    - [x] **8** Doc reconciliation — IMPL §M3.2 (selection model + source→plain) + §M4 media guard; invariants in [docs/design/selection-menu.md](design/selection-menu.md). Client-only, no contract change (verified in the branch gate rather than a standalone `/jarvis-amend`)
- [~] **M4** Attachments + voice (client) — client half; planned with A3 in [docs/plans/a3-m4.md](plans/a3-m4.md)
  - [x] **M4.1** Inbound image + file chip — Coil + auth, aspect from wire dims, `blur_preview` blur-up. Split by kind (`docs/plans/a3-m4.md`)
    - [x] **M4.1a** Inbound images inline — Coil loader + auth, blur-up, offline retry, sized to the imported design; stands up the shared slot/DTO/kind→cell plumbing. Fullscreen descoped to M4.1c
    - [x] **M4.1b** Inbound file chip end-to-end — WhatsApp-style download states (button → progress ring → tap-to-open), `FileProvider` + `ACTION_VIEW`, `filename` on the contract; reuses M4.1a's scaffolding
    - [x] **M4.1c** Image viewer + gallery — deferred (device-found), sliced in three (`docs/plans/a3-m4.md`)
      - [x] **M4.1c.1** Fullscreen viewer (single) — tap → fullscreen on a scrim, pinch + double-tap zoom, survives rotation, close-X + Back dismiss. Close-X floats over an edge-to-edge image (a reserved bar squeezed landscape). Re-adds the tap-to-fullscreen M4.1a removed
      - [x] **M4.1c.3** Gallery paging — viewer swipes between a message's images (entered from the interim stack), counter + prev/next + follow-along thumbnail strip, tap-toggle overlay chrome, zoom resets on leave. Built before the grid; exposes the `(images, startIndex)` entry c.2 reuses
      - [x] **M4.1c.2** Multi-image grid — 2 side-by-side · 3 one-big-two-small · 4 as 2×2 · 5+ 2×2 with `+N` overflow; tiles open the c.3 pager at their own index. Replaces the interim stack
  - [x] **M4.2** Inbound audio player (Receive) — download-first, one clip at a time, plain seekable bar (no waveform, §10). Planned jointly with M4.4 in `docs/plans/a3-m4.md`; **no Media3** — platform `MediaPlayer` covers it, so no new dependency
  - [x] **M4.3** Sending — `+` tray (Photos / Camera / Files) → **media: system picker → preview → send** · **documents: SAF → chips → composer** → upload→ids via outbox. Re-sliced in four after a one-slice attempt was reverted, then replanned to the `Jarvis Chat - Attachments` design (`docs/plans/a3-m4.md` §M4.3); the cut is by risk area — drawer UI · pick+preview · send pipeline · sources
    - [x] **M4.3a1** The `+` drawer — interaction shell only; tiles inert, no picking. A **non-modal** tray docked under the composer: container owns the insets, a plain `AnimatedVisibility` animates only the tray's content, and a constant-height strip carries the tray's colour under the nav bar. No scrim, no keyboard-retract, field stays typable, slash menu coexists — all consequences of the standard shape (`docs/plans/a3-m4.md`)
    - [x] **M4.3a2** Photos → system Photo Picker → **preview screen** (carousel · caption · ✕-remove · count FAB) + the 10-cap — picks stage only, no send yet. Replanned to the `Jarvis Chat - Attachments` design: the thumbnail strip is dropped, the OS picker supplies the grid (no permission), the preview is ours. Caption caps at 3 lines then scrolls (shorter than the composer's — it sits over the image)
    - [x] **M4.3a3** Discard confirmation on leaving the preview — modal Keep editing / Discard on both exits whenever picks are staged (device-found, unmocked). Factored the app's first reusable `ConfirmDialog` out of the sign-out dialog's existing shape; `destructive = true` tints Discard with `colorScheme.error`
    - [x] **M4.3b1** Send **one** photo end to end — size pre-check → upload → `attachment_ids` + caption as `text` → arrives; byte-level progress ring on the optimistic bubble; offline queues. Forces the whole pipeline at the simplest state machine (reuses the stashed, review-passed data layer)
    - [x] **M4.3b2** Bundles — **absorbed by b1, not built as a slice.** b1 was required to build the pipeline for a list and merely run it with one element, so multi-photo send, per-part progress rings and cross-part resume all landed there (2-part resume is tested). The `+N` overflow and "see all" strands were dropped on glass (grouping happens only after the send lands). What remained — *which* image hard-failed, and tap-to-retry on it — is post-MVP below
    - [x] **M4.3c1** Camera → `ACTION_IMAGE_CAPTURE` + `FileProvider` → the a2 preview (`CAMERA` permission, honest denied path). Completes the *media* path — a capture is a pick like any other, so it reuses the preview and b1's pipeline whole
    - [x] **M4.3c2** Files → SAF multi-select → the design's **document chip** above the composer, several scrolling in a row, sending with the composer's text. Opens the *document* path; the one new mechanism is a send that leaves from the composer rather than the preview
  - [~] **M4.4a** Voice notes: record — **hold the mic to record, slide left to cancel**, the recording bar (pulsing dot · timer · hint) replacing the input bar, 5-min cap, `RECORD_AUDIO` with an honest denied path. **Replanned to the `JarvisChat` mock, reversing §10's tap-to-toggle** (decided with the user). Release stops and keeps the clip; **nothing user-visible follows it yet** (interim, closed by b) — so no staged pill and no `playLocal` get built only to be deleted. Split in two: the recorder and the hold, then the cancel gesture (`docs/plans/a3-m4.md`)
    - [x] **M4.4a1** Hold the mic to record — the mic fills the composer's reserved slot as Send's mirror, a press-and-hold from the raw pointer stream starts capture on the *down*, and the bar (pulsing dot · elapsed count, **no hint text yet** — neither clause is true until a2/b) replaces the `+` and the field. `VoiceRecorder` state machine, OGG/Opus, 5-min cap on the same `stop()` a release calls, `RECORD_AUDIO` mirroring the camera's denied path. **Two constraints the gesture must satisfy, both device-proven:** the mic stays composed through the bar swap (unmounting the node holding a live pointer cancels the press), and the pointer is followed to its own up rather than to `waitForUpOrCancellation`, which reads a thumb sliding off the glyph as a cancellation — fatal for a2 and b, which both need the finger to travel. Haptics arrive here too (the app's first): a tick as the bar appears, and one at the otherwise-invisible cap
    - [x] **M4.4a2** Slide left to cancel — the mic becomes a draggable puck that follows the thumb, reddening as it approaches; crossing the threshold cancels **at once** (temp file deleted, haptic, puck springs home), and the bar gains its first hint clause (*"‹ slide to cancel"*, sliding and fading with the thumb). **Redesigned mid-slice against a revised `JarvisChat` mock** after a motionless first pass; cancel now requires the thumb to be far enough left **and** not risen into the region slide-up-to-lock will claim, so lock can land later without changing cancel. The mock's release-decides preview layer (destructive tint, trash glyph, "Release to cancel") dies with immediate cancel and is not built; nor are the lock rail, the locked bar or its waveform — both still deferred (§7b, ARCH §10). **Every distance and curve here was tuned on glass** — the cancel reach ended at 170dp, nearly twice the mock's figure, and the return is a decelerating tween because a spring overshot; the plan records why, since none of it has automated coverage and none can, in a repo with no Compose harness
  - [ ] **M4.4b** Voice notes: send — release-to-send folds the clip into the existing kind-agnostic pipeline, carries `duration_ms`, and **plays a sent note back from the phone's own copy** by moving the recording into the attachment cache under its id, so it never re-downloads what it recorded
  - [ ] **M4.5** Save to device + kind-aware Copy/Share
  - **Device-found bugfixes** (surfaced on glass during M4; each its own small slice on this branch, must clear before the phase merges)
    - [x] **M4.fix-fullscreen-ime** Opening the fullscreen image viewer (M4.1c) while the keyboard is up kept the keyboard instead of collapsing it — the viewer now retracts the IME on open, from inside the viewer so the behaviour travels with it
    - [x] **M4.fix-fileopen-strictmode** File-chip open path (M4.1b/c) ran `FileProvider.getUriForFile`'s `getCanonicalPath()` disk read on the main thread → StrictMode violation. `open()` now takes a resolved `Uri`, so the read can only happen in the IO hop and `startActivity` stays on Main
  - [ ] **M4.fix-attachment-colours** Unify attachment surfaces by role — **received → `Surface` (`#FFFEFA`, white) · sent → `UserBubble` (`#EDE4D3`)**. Today three different backgrounds are in use and only the audio cell knows about roles, because each cell landed in a different slice: the **file chip** is `surface` (white) for *every* role — the one that prompted this — while the **image cell**, **image grid** and **pending image cell** all use `chipBackground` (5% ink), and the **audio cell** uses `userBubble`/transparent. Files: `FileChipCard.kt` (needs `isOutbound`; shared by the received, sent and uploading chips, so the highest-value single change) · `ImageAttachmentCell.kt` · `ImageAttachmentGrid.kt` · `PendingAttachmentCell.kt` (always outbound — no parameter needed) · `AudioPlayerCell.kt` · and threading `isOutbound` from `AttachmentSlot` to the image cell and grid (it already reaches the file and audio cells). **Reverses a decision made on glass at M4.2**: received audio was set to transparent-with-border because `chipBackground` and `userBubble` proved ~2% apart; under this rule it becomes white, and beige-vs-white is the same unmistakable signal every other attachment would then use. **Deliberately excluded:** `DocumentChipRow` (the composer staging chip — it is not a message, and was made deliberately distinct) and `AttachmentRetryOverlay` (an overlay, not a surface). **Decide while building:** whether a border is still wanted once both roles carry a solid fill (cells currently mix `borderCard` and `borderDivider`), and whether to extract one `attachmentSurfaceFor(isOutbound)` helper — repeating the conditional in five files is exactly how these drifted apart. **No automated coverage is possible** (no Compose harness in this repo), so it is one on-glass pass over every attachment kind at once
  - [ ] **M4.fix-failed-actions** Retry and discard on a failed message — **retry moves onto the bubble itself** (an icon on the failed bubble), and **discard takes the footer's place** where *tap to retry* sits today. Its own slice, agreed with the user. Device-found: a failed message currently offers only retry, so a send that will never succeed can only accumulate. **Discard is local-only by nature** and therefore **failed-only**: an unsent message never reached the hub, so removing it is safe, whereas a *sent* message exists server-side and a local delete would simply return on the next sync (that would need a hub-side delete — a different feature). Not a merge blocker
- [ ] **B1.6** Media inbound *(Track B)*

## Stage 5 — Widgets & confirmations

- [ ] **A5** Actions endpoint
- [ ] **M5** Blocks renderer + action POSTs
- [ ] **B2** Confirmations *(Track B)*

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
- [ ] **B4** Rich payloads + first workout card *(Track B)* — the `send_rich`/`OutboundReply` seam; moved from Stage 5 (the Telegram agent sends no cards, so it is not part of the MVP bar)

## Stage 9 — Settings & appearance *(post-MVP)*

- [ ] **M9** Settings screen + dark theme
- [x] **Mark-flight speed (polish)** — resolved by *replacing* the cold-start mark-flight, not re-timing it. The original flew a 240 dp icon copy into the top bar while shrinking it, and on device the large moving-and-shrinking element read as a glitch (a "zap in place" — cold-start frame starvation). It is now a **native system-splash hand-off**: on a cold start into Chat the splash is held over the thread's first load and then fades out onto the top bar's own icon (`MainActivity`; chat readiness flows up via `onChatContentReady`). The overlay copy, the coordinated fades, and `MarkFlight.kt` are gone — the platform splash does the work.
- [ ] **Background audio playback with a notification (post-MVP)** — a voice note currently **stops when the app backgrounds** (decided with the user; it follows the same foreground-only posture the SSE connection already takes via `onStopOrDispose`). It stops rather than continues because there is nothing to control it with: no notification, no lock-screen transport, no `MediaSession` — all deferred by ARCH §10. Wanted eventually: keep playing in the background **with a notification-panel player** carrying a progress bar and transport controls, which is what makes continued playback reachable instead of orphaned. That is the §10 bundle (`MediaSessionService` + a foreground service + lock-screen controls), and it is the point at which Media3 may finally earn its place — M4.2 deliberately chose the platform `MediaPlayer` precisely because Media3's marquee feature is this deferred half
- [ ] **Hands-free recording: slide up to lock, and pause (post-MVP)** — MVP records only while a thumb is held down (M4.4a, to the `JarvisChat` mock), so the **5-minute cap is five minutes of holding**, and a long dictation to an agent — the case that argued for tap-to-toggle in the first place — is the one this leaves worst served. Wanted: sliding the thumb **up** past a threshold latches recording on (the bar swaps its cancel hint for a **pause** button and an explicit send), pause/resume on a latched take, and a locked state that survives lifting the finger entirely. Deferred with the user when M4.4a was replanned; ARCH §10 carries the reversal and the reasoning. **Nothing in MVP may hint at it** (§7b) — the recording bar says only *"‹ slide to cancel · release to send"*, so this is additive rather than a promise now outstanding. The design mock does not draw it either; drawing it is part of this item, not a prerequisite
- [ ] **Cancel a queued message (post-MVP)** — a message waiting to send can only be waited out; there is no way to call it back. Matters most offline, where one can sit queued indefinitely. Deferred with the user alongside `M4.fix-failed-actions`, which covers the *failed* case only. Needs more than deleting the row: the WorkManager job has to be cancelled too, and the race where the send lands between the tap and the cancellation has to resolve honestly rather than leaving a message the user believes was recalled
- [ ] **Failed messages stay pinned to the bottom (accepted, not a defect)** — an unsent message sorts after everything with a server id (`MessageDao`'s `serverId IS NULL` clause), so a failure drifts further from where it was written as new messages arrive. Placing it chronologically was designed, reviewed and then **dropped with the user**: a message that never reached the hub is not really part of the history, so the bottom is an honest place for it, and `M4.fix-failed-actions` addresses the actual complaint (they accumulate) by letting them be discarded. Recorded because the design work found real traps worth not repeating if this is ever reopened: an anchor snapshotted at send time **cannot see a sibling that is also still unsent**, so two messages sent back-to-back leapfrog permanently once one acks first (verified against the real SQL, and invisible to tests that never resolve only one of two siblings); and any stored anchor is **stranded by a hub id-space rebuild**, where it can end up numerically above freshly-renumbered history. A live correlated subquery avoids the first trap but not the second, and moves work onto the paging read path
- [ ] **Widen the attachment mime allowlist (post-MVP)** — the hub accepts exactly eight types (`image/jpeg|png|webp|gif`, `audio/ogg`, `video/mp4|webm`, `application/pdf`), locked in ARCH §4. The Files tile opens SAF with **arbitrary** MIME, so a `.zip`, `.docx`, `.csv`, `.apk` or `.txt` can all be picked and all refused — and the Attachments design's own example files are a zip, a docx and a csv, so the design assumes a wider set than the architecture allows. Device-found (an APK failed to send). **Client-side honesty landed separately**: unsupported picks are now refused at pick time, naming the type, rather than failing after upload. What remains is the decision to widen: a `config.py` change **plus an ARCH §4 amendment** (the allowlist is locked there, so this is a stop-and-ask, not a config tweak), and ideally passing the accepted types to SAF so the OS greys out what can't be sent instead of us rejecting it afterwards. **The sharpest case is HEIC, and it is on the *common* path, not the exotic one:** the Android Photo Picker can hand back `image/heic`, which the allowlist does not contain, so a phone that shoots HEIC by default hits the same silent upload-then-fail on an ordinary photo — no `.apk` required. The Files fix does not cover it (that check is on the SAF path only), so this is **live**. Three ways out when it is picked up, in rough order of preference: **transcode HEIC→JPEG client-side before upload** (what most chat apps do — any picked photo simply works, at the cost of a lossy re-encode), **add `image/heic`/`heif` to the allowlist** (smallest useful version of the widening above), or **refuse it at pick time** like a `.zip` — honest, and quite bad, since it means telling someone they cannot send their own photo. Deferred with the user after being found at the M4.3 device-fix pass
- [ ] **M4.3 add more pictures from the preview (polish)** — the preview is opened once, with whatever the picker or the camera handed over, and there is no way to **add** to it. Adding a second photo today means backing out (through the discard confirmation), losing the caption, and picking the whole set again. Wanted: an *add* affordance inside the preview that re-opens the Photo Picker or the camera and **appends** to the current bundle, keeping the caption and the existing picks. Bounded by the same 10-cap. Sharpest for the camera, where "take another" is the natural next action and is currently impossible without discarding. Not built in M4.3: the preview was designed around a single hand-off from the picker, and appending touches the pick list, the carousel index and the cap together — worth its own slice rather than a corner of c1
- [ ] **M4.3 upload-failure attribution (polish)** — what was left of M4.3b2 once b1 absorbed the rest. When a hard refusal (4xx) fails a multi-photo send, the message says *"Not delivered · tap to retry"* honestly but **does not say which photo caused it**, and retry lives on the message rather than on the offending image. Settled design if it is ever built: a **durable per-attachment failure marker** (a 4xx must not be swept back into the exponential backoff meant for 5xx/timeouts), an error glyph on that slot, and **tap-to-retry on the image** — which costs nothing extra, because resume already skips every part that landed, so retrying the image and retrying the message are one operation. **Deliberately not built now:** a hard failure is rare (size is pre-checked client-side before upload, so 4xx mostly means a mime the hub refuses), and message-level retry already recovers it. Also deferred with it, each with reasons in `docs/plans/a3-m4.md` *Decisions taken → upload UX*: **cancel** (nothing has sent, so there is little to abort, and Telegram's own bug tracker shows how badly a destructive per-item cancel lands) and **remove-and-send-the-rest** (which must be *offered*, never automatic — silently sending fewer photos than were picked is a §7b lie)
- [ ] **M2.7 (polish)** Collapse repeated per-minute timestamps — deferred from M2. A run of messages from the same sender within one minute shows the time once, not under each row. **Implementation to be discussed and agreed before building** (grouping rule — per-sender or global; which row carries the time; how it interacts with the delivery tick, the day dividers, and a message that arrives a minute later).
- [ ] **M3.1.8.6 (polish)** Divider recompute trigger — deferred from M3.1. The unread divider is snapshotted on **nav-entry** and held for the visit (§6c). Reconsider whether **foregrounding** the chat should re-snapshot it (so a divider drawn before a long background still reflects "since you last looked"). **MVP keeps nav-entry only; behaviour is correct, this is a refinement.** Decide the intended foreground behaviour with the user first — may be no-code.
- [ ] **M3.1.8 (polish)** First-open read behaviour on a fresh box — deferred from M3.1. On a fresh account or a reinstall the open lands at the bottom with no divider (no read anchor is loaded), so advance-on-read marks the **whole backlog read at once** — at odds with §7c's "a wipe costs `last_read_id`, everything reads unread once." **Not a blocker; behaviour is defined, just not the intended one.** Decide the intended first-open behaviour with the user.
- [ ] **M3.1.8 (polish)** Advance-on-read visibility bar — deferred from M3.1. The cursor advances the instant **any pixel** of a message is visible; the intended bar is *fully* visible. **Cosmetic; the cursor is never wrong, only eager.**
- [ ] **M3.1.5 (polish)** New-message arrival motion — deferred from M3.1. The bubble fade, the follow-scroll, and the insert's layout shift land at once and read a little jumpy when a message arrives at the bottom. **Behaviour is correct; only *how it moves*.** Accepted as-is for MVP (the composer-height fix took out the worst of it). Candidates + reasoning in M3.1.5's plan history.
- [ ] **M3.1.5 (polish)** Deep fast-fling scroll flicker — a fast fling *deep* into history triggers a Paging invalidation-reload loop: each backfill's write invalidates the source, REFRESH rebuilds the loaded window to `initialLoadSize`, and with **placeholders off** the reader is clamped to the reset window's edge, re-firing backfill — a self-sustaining loop that flickers and snaps the view newer. **Normal scrolling is fine; the data is always correct.** Root-caused in M3.1.5 (logcat trace). **Fix = Paging placeholders ON** (absolute stable indices restore position exactly), which reverses M3.1.3's whole-snapshot render — a deliberate rework, not a tweak. `initialLoadSize` tuning and heuristic drag-gates were tried and rejected; `prefetchDistance = 2×PAGE_SIZE` is kept (it mitigates, not causes). Root cause + fix path in [docs/design/chat.md](design/chat.md).
- [ ] **Composer basic formatting (polish)** — bullets / numbering the user can compose in the chat box. **To be discussed and agreed at implementation** (composer affordance — auto-continue a list, or a toolbar). No contract change (formatting is markdown in `text`); **leans on M2.5's markdown renderer applying to user messages**, and on bidi.
- [ ] **M3.2 command arguments (polish)** — deferred from M3.2. The slash-menu popover ships with **no args-hint column** (`docs/plans/m3.2.md` Slice 3: "no args-hint column — there is no data for one") because `Command` carries only `{name, description}`. Closing the gap needs a **contract change** — `Command` gains an argument descriptor — a Pydantic change in both repos, redeployed together (§7c). **This item's first job is deciding that shape**: a plain string hint (cheapest) vs a structured per-argument spec (richer), the way Stage 13 opens by deciding what the UI may branch on. It clears the "does anything read it?" test (§5) once built: the slash-menu row gains a per-command args hint, and the composer shows a **ghost-text hint** for the required argument(s) once a command is selected into the draft (e.g. `/note ` → a gray "what to write"), reusing M3.2's inline single-match ghost-completion (`ghostSuffix` + the composer's ghost rendering), not a second mechanism. **Open sub-decision, not settled here:** whether a **no-argument** command should send immediately on selection instead of inserting `/name ` — M3.2 shipped one uniform accept path (insert, never auto-send; `docs/plans/m3.2.md` decision 1) so the popup tap and ghost-swipe share it; auto-sending only the no-arg subset reopens that. Decide when built. **Reaches Track B:** the agent declares commands over `POST /bot/v1/commands` (`APP_CHANNEL_PLAN.md`); the field is additive there — no change until an agent populates it. No salvage prior art — v1 never built a slash menu (`ChatInputBar.kt:52-53`).
- [ ] **M2.5 inline-code chip (polish)** — deferred from M2.5. MVP renders an inline `` `code` `` span as a flat `SpanStyle.background`: a tight rectangle, square corners, no padding — the only inline background a `SpanStyle` can paint. A **rounded chip with small horizontal padding** needs drawing the background ourselves (`onTextLayout` → each code span's bounds → `drawBehind` rounded rects, one per line a span wraps across). **Cosmetic; the flat chip is correct and readable.** Cheap at runtime (a couple of rounded rects per visible message, computed once per layout — the cost is code, not frames). Fits the appearance pass (M9). A working `drawBehind` implementation was built and reverted during M2.5 — recoverable from that branch's history if wanted.
- [ ] **M2.5 syntax highlighting (polish)** — deferred from M2.5 (requested on-glass during device verification, deferred with the user). Fenced code blocks render **monochrome**; per-token syntax colours were explicitly out of scope at plan time ("No syntax highlighting" — language hint + copy affordance only). Reintroducing them needs either a **new dependency** (e.g. `dev.snipme:highlights`, Compose-native, token ranges → `SpanStyle`) or a hand-rolled per-language tokenizer — both stop-and-ask triggers; update the plan doc first. Tokenisation must be **cached** as theme-independent token ranges on the block model, colours applied at render via `RenderPalette`/`style()` — tokenising in composition would reintroduce the main-thread cost the parse/style split exists to avoid. Interacts with M9 theming (a highlight palette per theme). **Monochrome code is correct and readable; this is appearance polish.**
- [ ] **M2.5 extended markdown coverage (polish)** — deferred from M2.5 (surfaced auditing renderer coverage vs full CommonMark+GFM). The renderer handles everything IMPL §M2.5 specified; these beyond-spec features are not yet rendered: **bare autolinks** — a `https://…`/`www.…` typed *without* `[](…)` is not tappable (only the angle-bracket `<…>` form is, via the core parser); LLMs emit bare links constantly. Add `AutolinkExtension`; it flows through the existing scheme-allowlist. **Thematic breaks** (`---`/`***`) are **silently dropped** (no divider drawn) — add a hairline block kind via `RenderPalette`. **Task list items** (`- [x]`) render as literal bracket text — add `TaskListItemsExtension` + a checkbox marker in list rendering. **Indented code blocks** (4-space) degrade to a plain paragraph, losing the monospace/LTR/scroll card — route through the fenced-code path. **All correct-enough for MVP** (agents overwhelmingly emit fenced code + `[](…)` links). Inline **images** `![alt](url)` render as **alt text only** today; real image rendering belongs to **M4** (attachments/Coil), not the renderer. Raw **HTML** rendering-as-literal-text is a deliberate safe choice, not a gap.
- [x] **Splash mark-flight scoped to chat (polish)** — obviated by the hand-off rework above. The splash fade now fires **only** on a cold start into Chat (the exit listener gates on `startDestination == Chat`); every other destination removes the splash instantly. The `markFlightEntrance` machinery that could play where no mark lands is deleted.

## Stage 10 — Notification polish *(post-MVP)*

- [ ] **M10** Inline reply · mark-read · `confirmations` channel split

## Stage 11 — OS integrations *(post-MVP)*

- [ ] **M11** Share target · Quick Settings tile

## Stage 12 — Video playback *(post-MVP)*

- [ ] **M12** Video, end to end — inline player + the attachment-cap story + **video as first-class media on the send path** (in the gallery picker, play button + duration on its preview slide). All three are blocked by the same 50 MB cap, so they land together rather than shipping a picker whose picks mostly fail (§7b); moved here from M4 at the M4.3 replan. Until then video is still sendable via Files/SAF and renders inbound as a file chip

## Stage 13 — Message provenance *(post-MVP)*

- [ ] **M13** Automated vs authored messages — contract field first, then the UI

---

## Standing gates (every phase)

The bars themselves are defined in IMPL (*Standing quality bars*, and each phase's *Verify*). These are just the boxes.

- [ ] Hub: contract tests green
- [ ] Android: demoed against `fake_agent.py` before the real stack
- [ ] Android: quality bars held — theme tokens · `sp` typography · 48 dp targets · landscape · StrictMode
- [ ] Track B phases: Telegram regression + gateway conformance review before merge
