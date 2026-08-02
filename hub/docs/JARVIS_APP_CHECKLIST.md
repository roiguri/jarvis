# jarvis-app — Checklist (Track A)

Progress + ordering only. **What** each item means: **[JARVIS_APP_IMPL.md](JARVIS_APP_IMPL.md)**. **Why**: **[JARVIS_APP_ARCHITECTURE.md](JARVIS_APP_ARCHITECTURE.md)**.

`(B)` items belong to Track B ([APP_CHANNEL_PLAN.md](APP_CHANNEL_PLAN.md)) and appear only to show where they interleave — they are tracked there, not here.

**Above the MVP line, items are listed in build order** — position carries real information, because each item is a coding step that starts from what the one before it built. **Below the line there is no build order**, so every item carries its own code instead — `P<stage>.<n>` for planned work, `D<n>` for deferred (architecture §10) — and the code, never the position, is what a commit scopes and a doc cites. Codes are **append-only: never renumbered, never reused**, so a bin can be re-sorted or an item moved between stages without stranding a reference.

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
- [x] **A-deploy** LXC + systemd + Funnel + off-host vzdump backup confirmed; **restore drill deferred → D51** (hub is not the sole store — recoverable via the agent's history) — invariants in [docs/design/deploy.md](design/deploy.md) *(parallel, any time from A1)*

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

- [x] **B1** Agent adapter: text round-trip *(Track B)*
- [x] **B1.5** Cross-device continuity *(Track B)*
- [x] **B3** Proactive fan-out: heartbeat + reminders reach the phone *(Track B)*
- [x] Backend-down drill

## Stage 4 — Media

- [x] **A3** Attachments + voice — hub half; invariants in [docs/design/attachments.md](design/attachments.md)
  - [x] **A3.1** Attachment store + streaming upload — the single-worker rule (§4) in isolation
  - [x] **A3.2** Reference + serve — `attachment_ids` on send, `attachments[]` on read, device-token `GET`
  - [x] **A3.3** Bot-side attachments + `fake_agent` image/voice/file fixtures
- [x] **M3.2** Slash menu + long-press selection menu — rest of M3 (date pills landed in M2; backfill + unread pulled ahead to M3.1). Shipped in two halves: the `/` slash menu ahead of Stage 3, then the long-press selection menu (Part 2).
  - [x] **Slash menu** — invariants folded into [docs/design/chat.md](design/chat.md) (§ The slash-command menu). Built to the current `{name, description}` contract; lazy fetch + process cache, no proactive refresh; inline ghost-text autocomplete (single-match completion, swipe-to-accept). Verified on glass.
  - [x] **Long-press selection menu** (Copy + Share) — WhatsApp-style contextual selection: long-press → select, a top selection bar, multi-select. Copy/Share emit sanitized plain text. Invariants in [docs/design/selection-menu.md](design/selection-menu.md).
    - [x] **5** Select one message + Copy (end to end) — + shared `ChatBar` base, both bars tightened to match
    - [x] **6** Multi-select + merged tint (uniform-alpha run band); Copy orders by thread position
    - [x] **7** Share
    - [x] **7.5** Copy semantics — Copy/Share emit **sanitized plain text** (plain-only; links → `label (url)`; code verbatim), reusing M2.5's plain-text pipeline. Reverses §M3.2's one-copy-action; reconciled in Slice 8
    - [x] **8** Doc reconciliation — IMPL §M3.2 (selection model + source→plain) + §M4 media guard; invariants in [docs/design/selection-menu.md](design/selection-menu.md). Client-only, no contract change (verified in the branch gate rather than a standalone `/jarvis-amend`)
- [x] **M4** Attachments + voice (client) — client half; invariants in [docs/design/attachments.md](design/attachments.md)
  - [x] **M4.1** Inbound image + file chip — Coil + auth, aspect from wire dims, `blur_preview` blur-up. Split by kind
    - [x] **M4.1a** Inbound images inline — Coil loader + auth, blur-up, offline retry, sized to the imported design; stands up the shared slot/DTO/kind→cell plumbing. Fullscreen descoped to M4.1c
    - [x] **M4.1b** Inbound file chip end-to-end — WhatsApp-style download states (button → progress ring → tap-to-open), `FileProvider` + `ACTION_VIEW`, `filename` on the contract; reuses M4.1a's scaffolding
    - [x] **M4.1c** Image viewer + gallery — deferred (device-found), sliced in three
      - [x] **M4.1c.1** Fullscreen viewer (single) — tap → fullscreen on a scrim, pinch + double-tap zoom, survives rotation, close-X + Back dismiss. Close-X floats over an edge-to-edge image (a reserved bar squeezed landscape). Re-adds the tap-to-fullscreen M4.1a removed
      - [x] **M4.1c.3** Gallery paging — viewer swipes between a message's images (entered from the interim stack), counter + prev/next + follow-along thumbnail strip, tap-toggle overlay chrome, zoom resets on leave. Built before the grid; exposes the `(images, startIndex)` entry c.2 reuses
      - [x] **M4.1c.2** Multi-image grid — 2 side-by-side · 3 one-big-two-small · 4 as 2×2 · 5+ 2×2 with `+N` overflow; tiles open the c.3 pager at their own index. Replaces the interim stack
  - [x] **M4.2** Inbound audio player (Receive) — download-first, one clip at a time, plain seekable bar (no waveform, §10). **no Media3** — platform `MediaPlayer` covers it, so no new dependency
  - [x] **M4.3** Sending — `+` tray (Photos / Camera / Files) → **media: system picker → preview → send** · **documents: SAF → chips → composer** → upload→ids via outbox. Re-sliced in four after a one-slice attempt was reverted, then replanned to the `Jarvis Chat - Attachments` design (the phase plan §M4.3); the cut is by risk area — drawer UI · pick+preview · send pipeline · sources
    - [x] **M4.3a1** The `+` drawer — interaction shell only; tiles inert, no picking. A **non-modal** tray docked under the composer: container owns the insets, a plain `AnimatedVisibility` animates only the tray's content, and a constant-height strip carries the tray's colour under the nav bar. No scrim, no keyboard-retract, field stays typable, slash menu coexists — all consequences of the standard shape
    - [x] **M4.3a2** Photos → system Photo Picker → **preview screen** (carousel · caption · ✕-remove · count FAB) + the 10-cap — picks stage only, no send yet. Replanned to the `Jarvis Chat - Attachments` design: the thumbnail strip is dropped, the OS picker supplies the grid (no permission), the preview is ours. Caption caps at 3 lines then scrolls (shorter than the composer's — it sits over the image)
    - [x] **M4.3a3** Discard confirmation on leaving the preview — modal Keep editing / Discard on both exits whenever picks are staged (device-found, unmocked). Factored the app's first reusable `ConfirmDialog` out of the sign-out dialog's existing shape; `destructive = true` tints Discard with `colorScheme.error`
    - [x] **M4.3b1** Send **one** photo end to end — size pre-check → upload → `attachment_ids` + caption as `text` → arrives; byte-level progress ring on the optimistic bubble; offline queues. Forces the whole pipeline at the simplest state machine (reuses the stashed, review-passed data layer)
    - [x] **M4.3b2** Bundles — **absorbed by b1, not built as a slice.** b1 was required to build the pipeline for a list and merely run it with one element, so multi-photo send, per-part progress rings and cross-part resume all landed there (2-part resume is tested). The `+N` overflow and "see all" strands were dropped on glass (grouping happens only after the send lands). What remained — *which* image hard-failed, and tap-to-retry on it — is post-MVP below
    - [x] **M4.3c1** Camera → `ACTION_IMAGE_CAPTURE` + `FileProvider` → the a2 preview (`CAMERA` permission, honest denied path). Completes the *media* path — a capture is a pick like any other, so it reuses the preview and b1's pipeline whole
    - [x] **M4.3c2** Files → SAF multi-select → the design's **document chip** above the composer, several scrolling in a row, sending with the composer's text. Opens the *document* path; the one new mechanism is a send that leaves from the composer rather than the preview
  - [x] **M4.4a** Voice notes: record — **hold the mic to record, slide left to cancel**, the recording bar (pulsing dot · timer · hint) replacing the input bar, 5-min cap, `RECORD_AUDIO` with an honest denied path. **Replanned to the `JarvisChat` mock, reversing §10's tap-to-toggle** (decided with the user). Release stops and keeps the clip; **nothing user-visible follows it yet** (interim, closed by b) — so no staged pill and no `playLocal` get built only to be deleted. Split in two: the recorder and the hold, then the cancel gesture
    - [x] **M4.4a1** Hold the mic to record — the mic fills the composer's reserved slot as Send's mirror, a press-and-hold from the raw pointer stream starts capture on the *down*, and the bar (pulsing dot · elapsed count, **no hint text yet** — neither clause is true until a2/b) replaces the `+` and the field. `VoiceRecorder` state machine, OGG/Opus, 5-min cap on the same `stop()` a release calls, `RECORD_AUDIO` mirroring the camera's denied path. **Two constraints the gesture must satisfy, both device-proven:** the mic stays composed through the bar swap (unmounting the node holding a live pointer cancels the press), and the pointer is followed to its own up rather than to `waitForUpOrCancellation`, which reads a thumb sliding off the glyph as a cancellation — fatal for a2 and b, which both need the finger to travel. Haptics arrive here too (the app's first): a tick as the bar appears, and one at the otherwise-invisible cap
    - [x] **M4.4a2** Slide left to cancel — the mic becomes a draggable puck that follows the thumb, reddening as it approaches; crossing the threshold cancels **at once** (temp file deleted, haptic, puck springs home), and the bar gains its first hint clause (*"‹ slide to cancel"*, sliding and fading with the thumb). **Redesigned mid-slice against a revised `JarvisChat` mock** after a motionless first pass; cancel now requires the thumb to be far enough left **and** not risen into the region slide-up-to-lock will claim, so lock can land later without changing cancel. The mock's release-decides preview layer (destructive tint, trash glyph, "Release to cancel") dies with immediate cancel and is not built; nor, yet, are the lock rail, the locked bar or its waveform — built later, in M4.4c. **Every distance and curve here was tuned on glass** — the cancel reach ended at 170dp, nearly twice the mock's figure, and the return is a decelerating tween because a spring overshot; **each constant's own comment records why it disagrees with the mock**, since none of it has automated coverage and none can, in a repo with no Compose harness
  - [x] **M4.4b** Voice notes: send — release-to-send folds the clip into the existing kind-agnostic pipeline, carries `duration_ms`, and **plays a sent note back from the phone's own copy** by moving the recording into the attachment cache under its id, so it never re-downloads what it recorded. Pinned by a round-trip test that walks send → promote → play with the downloader stubbed to fail, so it goes red if either half drifts. **A queued note is playable and carries no dim or ring** — unlike an image or file, its bytes were never remote, so there is no wait to draw; the message's own send status says whether it has landed. **`duration_ms` is measured from the encoded file, not the wall clock**: `MediaRecorder`'s startup latency made every note read ~130ms longer than it was, which the seed fixture (accurate to 6ms) could never have surfaced
  - [x] **M4.5** Save to device + kind-aware Copy/Share — sliced in three. **Re-shaped by a question from the user:** Save was planned only on the selection bar, which acts on whole messages; he asked whether saving *all* of a five-image message makes sense and whether Save belongs in the viewer too. It does — the viewer is the only place the app already knows *which* image you mean, so the per-image affordance goes there and no per-attachment selection model has to be invented. The selection bar keeps Save as the bulk gesture, and is the only route for audio and files, which have no viewer
    - [x] **M4.5a** Copy and Share stop lying about media — **a bug fix first**: a media-only message has no `text`, so selecting a photo and tapping Copy silently puts an **empty string** on the clipboard today. Copy is **disabled** when the selection carries no text (a `[photo]` placeholder is the same silent failure wearing a label; putting the image on the clipboard was rejected because text-only paste targets reintroduce it one layer down). Share carries **everything** — `ACTION_SEND_MULTIPLE` with real streams and MIME plus the joined text — so a mixed selection loses nothing. Touches no bytes
    - [x] **M4.5b** Save the image you are looking at — the fullscreen viewer's overlay gains Save → `Pictures/Jarvis/` via MediaStore, cache-first and fetching when it must. Introduces the whole save machinery at its smallest size, exactly one file. Joins the existing `overlayVisible` fade rather than inventing chrome. **The permission question is answered no, and was confirmed rather than reasoned**: at `minSdk = 29` scoped storage is mandatory, so an app's own MediaStore insert needs none — pinned by a Robolectric test that inserts and reads back with zero permissions granted, and re-checked against the manifest and `build.gradle.kts` in review. No manifest change. **Grew one behaviour on the user's question**: a successful save disables that image's button while the viewer still shows it, because the save name is derived from the attachment and MediaStore renames rather than overwrites, so a double-tap silently writes `name (1).jpg`. In-memory, per image, dying with the viewer — it claims only *"you saved this a moment ago"*, and the cross-session version was designed and declined (ARCH §10). **Ownership of the save-button state moved from `ChatScreen` into `FullscreenImageViewer`, which fixed a latent bug rather than churning:** `remember(galleryTarget)` compares by `==` and `GalleryTarget` is a data class, so a reopened gallery of the same photo would have kept a stale "already saved" state; composable teardown gives forget-on-close for free. **A resolution failure returns `null`, not an `ImageSaveOutcome` case** — "the attachment is gone" belongs to this slice's `GalleryImage`→`Attachment` lookup bridge, not to what a save attempt settled on, so the type stays the three things `saveImage` can actually produce and M4.5c inherits it clean
    - [x] **M4.5c** Save a whole selection — the bulk gesture, and the **only** way to save a voice note or a file. Images → `Pictures/Jarvis/`, video → `Movies/Jarvis/`, audio and files → `Download/`, routed by **MIME prefix rather than cell kind**, since the app's own allowlist files PDF and video under one kind. **Reshaped four times on glass, and the reversals are the substance.** *(1)* **Save reads the attachment cache and never fills it** — the standing invariant is that filling it is the download affordance's job alone. Save was first built to fetch, on the reasoning that getting bytes onto the device is the point; that made it a second, invisible writer into a cache other surfaces watch, and the build surfaced that those surfaces watch badly (each samples once in a `LaunchedEffect` keyed on an id that never changes). Reading-only keeps that defect latent rather than live — recorded in the deferred list with the trigger that would wake it. It also makes a save *guaranteed* fast rather than incidentally so, which is what makes shipping no progress indicator honest. *(2)* **Enabled only when every selected message carries an attachment** — an ALL, the true mirror of Copy, not the ANY first built: an ANY lets a text-only message ride along and be silently dropped, the §7b failure a2 removed from Copy reappearing on the other axis. A captioned photo still counts; the caption is dropped because the message is represented by the photo. A mixed selection therefore offers only Share, which is the coherent outcome. *(3)* **No progress indicator** — a `completed/total` readout was built, then removed: it flickered on cached bytes and displaced the selection size from the slot that shows it. *(4)* **A selection just fully saved disables Save until the selection changes** — nothing dedupes a save, so a second tap writes a genuine second copy; only a *full* success disables, or a partial failure would strand its own failures. **Share and Save share one locality computation**, not two — a duplicate is a second thing to go stale. **`FetchFailed` survives for one narrow race**: an image present via Coil's LRU alone at enablement time, evicted before the tap resolves — every other kind short-circuits Coil entirely
  - **Device-found bugfixes** (surfaced on glass during M4; each its own small slice on this branch, must clear before the phase merges)
    - [x] **M4.fix-fullscreen-ime** Opening the fullscreen image viewer (M4.1c) while the keyboard is up kept the keyboard instead of collapsing it — the viewer now retracts the IME on open, from inside the viewer so the behaviour travels with it
    - [x] **M4.fix-fileopen-strictmode** File-chip open path (M4.1b/c) ran `FileProvider.getUriForFile`'s `getCanonicalPath()` disk read on the main thread → StrictMode violation. `open()` now takes a resolved `Uri`, so the read can only happen in the IO hop and `startActivity` stays on Main
  - [x] **M4.fix-playback-bar-jump** — while a voice note plays, the progress bar moved forward, jumped **backward a little**, then continued; on an ordinary play as well as after dragging the slider. **Pre-existing since M4.2 and proved so on device** — the in-progress work was stashed and a clean earlier build installed, where scrubbing a *received* note reproduced it, so it was the shared playback controller rather than the send path. **Fixed by flooring each poll with the position already displayed** (`maxOf`), read fresh from state each tick so a deliberate seek — which writes state outside the ticker — re-establishes the floor itself and is never fought. `pauseActive` carried the same raw poll and got the same floor. **Cause, confirmed only on glass:** `MediaPlayer.getCurrentPosition()` is non-monotonic and can report an earlier position between polls; no test can prove that of the real player, and none claims to. **One hypothesis was built, unit-proved and rejected first:** that `seekTo`'s asynchrony let the ticker publish a stale pre-seek position — a `setOnSeekCompleteListener`/`seekPending` suppression changed nothing on glass and was deliberately never committed, since the jump happens with no interaction at all. **Accepted risk:** a backward drag followed by a stale higher read would floor at that stale value until playback catches up; judged unlikely on the same evidence, and not observed on device
  - [x] **M4.fix-attachment-colours** Unify attachment surfaces by role — **received → `Surface` (`#FFFEFA`, white) · sent → `UserBubble` (`#EDE4D3`)**. Today three different backgrounds are in use and only the audio cell knows about roles, because each cell landed in a different slice: the **file chip** is `surface` (white) for *every* role — the one that prompted this — while the **image cell**, **image grid** and **pending image cell** all use `chipBackground` (5% ink), and the **audio cell** uses `userBubble`/transparent. Files: `FileChipCard.kt` (needs `isOutbound`; shared by the received, sent and uploading chips, so the highest-value single change) · `ImageAttachmentCell.kt` · `ImageAttachmentGrid.kt` · `PendingAttachmentCell.kt` (always outbound — no parameter needed) · `AudioPlayerCell.kt` · and threading `isOutbound` from `AttachmentSlot` to the image cell and grid (it already reaches the file and audio cells). **Reverses a decision made on glass at M4.2**: received audio was set to transparent-with-border because `chipBackground` and `userBubble` proved ~2% apart; under this rule it becomes white, and beige-vs-white is the same unmistakable signal every other attachment would then use. **Deliberately excluded:** `DocumentChipRow` (the composer staging chip — it is not a message, and was made deliberately distinct) and `AttachmentRetryOverlay` (an overlay, not a surface). **Decide while building:** whether a border is still wanted once both roles carry a solid fill (cells currently mix `borderCard` and `borderDivider`), and whether to extract one `attachmentSurfaceFor(isOutbound)` helper — repeating the conditional in five files is exactly how these drifted apart. **No automated coverage is possible** (no Compose harness in this repo), so it is one on-glass pass over every attachment kind at once. **Extended with the user to also unify the download/retry affordance**, which is a second axis through the same cells: the square-ripple-on-a-round-button just fixed for play/pause (`fe0efd1`) is still live in `FileAttachmentCell`'s `DownloadButton` and `DownloadingRing`, and — **wrongly assumed when this was widened** — supposedly in the retry overlay's `clickable` at each call site. Same fix and same precedent (`JumpToNewestButton`, and now the audio cell): **clip the touch target, never shrink it.** Three call sites already agree on the shape — 48dp target, ~34dp accent disc, `onPrimary` glyph — so this is the moment to extract one shared circular affordance rather than write a fourth copy of it. **The retry overlay turned out to need nothing at all**, and the premise above was checked rather than obeyed: all three call sites were audited and none has the bug — the image cell's `clickable` already clips to the cell's own shape, the file cell's overlay carries no `clickable` (the row's own click retries), and the audio cell's is a full-chip scrim rather than a round button, with a `textSecondary`-on-scrim glyph that is not the accent-disc family at all. It stays out of both halves. **What the affordance half actually fixed** was `FileAttachmentCell`'s `DownloadButton` and `DownloadingRing`, which genuinely lacked the clip; `PlayPauseButton` moved onto the same shared wrapper so its hand-rolled fix is not left as a fourth variant. **Decisions taken while building:** borders kept everywhere and the mixed `borderCard`/`borderDivider` tokens standardised onto `borderCard`; `attachmentSurfaceFor(isOutbound)` extracted so the role conditional lives once rather than five times; grid tiles left borderless, which they always were. `DocumentChipRow` untouched, per the exclusion above
  - [x] **M4.fix-audio-download-affordance** An inbound voice note looks identical whether its bytes are on the device or not — one play button either way, and tapping it silently downloads before playing. That invisibility became a real problem once Share arrived: a note that has never been played **cannot be shared** (nothing is downloaded to hand over), and nothing on screen says why. **Fix:** the audio cell grows the file chip's own three states — **download glyph → progress ring → play** — so "not here yet" is visible, and the disabled Share explains itself. **Decided with the user: downloading does NOT auto-play**, mirroring the file chip exactly; the play tap stays deliberate. Costs a second tap on first listen, which is the price of the state being legible. **Only inbound-and-unplayed shows it** — a note you recorded is promoted into the cache at upload, and a queued one plays from its temp file, so both are local from the start. **Watch for:** the cell must learn whether its bytes are cached, which is disk I/O per cell in a scrolling list — `FileChipDownload` already solves exactly this and is the precedent to follow rather than a second mechanism; and `AudioPlaybackController.toggle` currently fuses download-and-play into one action, so the two will need separating
  - [x] **M4.fix-sent-file-refetch** Opening a file you just sent shows a loading spinner and only then opens it — the app fetching back bytes it held minutes earlier. **Reverses the trade accepted at M4.1b** ("a sent chip re-fetches its own bytes the first time it is opened … something large and rarely reopened right away"), which Share made intolerable: the same missing bytes are why a sent file cannot be shared at all. **Fix, decided with the user: keep a copy in the attachment cache at upload**, so a sent file opens and shares instantly ever after — the same end state M4.4b gives a recorded voice note, reached differently. **Audio can *move* its temp file because the app created it; a picked document must be *copied*, since the bytes live at a SAF location the app does not own.** That is the whole cost: every sent file is stored twice, in a cache nothing evicts until M9's clear-cache exists. Accepted explicitly — a 40 MB video costs 40 MB. **Scope is the `file` kind only.** A sent *image* is already shareable and openable because Coil cached it to render the bubble, and a sent *voice note* is already promoted; adding images here would double every photo's storage for nothing. **Rejected:** reopening the original SAF URI (the app does keep a persistable grant, but the id→URI mapping is dropped by `MessageCache.adoptLocked`, Android caps how many grants an app may hold, and it breaks silently once the user moves or deletes the file); and a size threshold (the same action would feel fast or slow with no visible reason). **Must not** make sending slower or hold a file in memory, and a failed copy must never fail the send — the hub has the bytes, so the fallback is exactly the fetch that happens today
  - [x] **M4.fix-shared-filename** A shared or opened attachment arrives named after its attachment id (`att_01KY….pdf`), never its real name — stock `FileProvider` reports the file's own name on disk, and the cache names files by id so they cannot collide or carry unsafe characters. The real name exists only as hub metadata and never travels. **Fix, decided with the user: give each attachment its own folder** — `attachment_files/<id>/<real name>` instead of `attachment_files/<id>.<ext>`. The folder carries the uniqueness, so the file itself can keep its name, and `FileProvider` then reports it. All nine call sites already go through `attachmentCacheFile`, so only that function changes. Fixes Share, Open and the voice note (which finally arrives as `Voice message ….ogg`) together. **No compatibility path and no migration sweep** (§7c, and decided explicitly): already-cached files are simply orphaned, and the cache is wiped by hand rather than carrying code to tidy an old layout. **The real work is the sanitiser, not the layout.** The name comes from the *hub*, so this puts an externally-supplied string into a filesystem path: it must not contain separators, must never resolve to `.` or `..`, must survive an empty or absent name (falling back to the id), must cap length against the filesystem's byte limit rather than character count, and must keep the extension intact so type-sniffing on the receiving side still works. Non-ASCII must be preserved — a Hebrew filename arriving intact is the point of the change. **Every write path must create the attachment's folder**; the path helper itself stays pure, since it is also called on read/existence checks that must not touch disk
  - [x] **M4.fix-staged-chip-design** The composer's staged-document row rebuilt to a new design the user produced mid-branch (`Jarvis Chat - Staged Files.dc.html`, option **2a** "Elevated, no rail", plus 2c's load states — 1a–1d and 2b were considered and rejected). Elevated 34dp pills floating over the chat, readable filenames, horizontal scroll, per-chip entry animation, edge fades gated so they never appear when everything fits, and a row that expands and collapses without the composer's height jumping. **A count of off-screen files was built, tuned across five rounds, and then removed** — anything overlaid inside a scrolling row fights the chips for legibility, and every fix for one cost the other; the clipped last chip is the affordance instead. An indicator *outside* the row is deferred (ARCH §10). **The ✕ took four rounds and two review blockers**, and the lesson generalises: `minimumInteractiveComponentSize()` reserves 48dp of *layout* and hardcodes centring, so inside a fixed-height `Row` it both widened the pill and stranded the circle 13dp from where it belonged — and a clipping ancestor silently defeats an expanded target entirely, since Compose's hit-test gates on clip, never on reported size. The touch region is now a sibling reporting `(0, 0)` and placing its real 48dp at a derived offset, which no parent can inflate. **Diverges from the mock deliberately:** type is shown as text (`PDF`) rather than an icon, because the icon set is a new dependency (ARCH §10)
  - [x] **M4.fix-failed-actions** Retry and discard on a failed message — **retry moves onto the bubble itself** (an icon on the failed bubble), and **discard takes the footer's place** where *tap to retry* sits today. Its own slice, agreed with the user. Device-found: a failed message currently offers only retry, so a send that will never succeed can only accumulate. **Discard is local-only by nature** and therefore **failed-only**: an unsent message never reached the hub, so removing it is safe, whereas a *sent* message exists server-side and a local delete would simply return on the next sync (that would need a hub-side delete — a different feature). Not a merge blocker. **Discard is confirmed before it acts, and the confirmation is load-bearing rather than politeness** (both decided with the user, and the second answers a hazard raised by the first): the footer strip is *today's retry target* — the whole 48dp of "Not delivered · Tap to retry" — so handing that exact position and gesture to a destructive action means anyone acting from habit reaches for retry and destroys the message instead. The content never reached the hub, so nothing can recover it. **The dialog is what converts that mis-tap into a recoverable one**, and the alternatives were considered and rejected: putting both actions on the bubble and making the footer inert (no gesture changes meaning, but a second bubble icon), and leaving retry in the footer with discard as the icon (the destructive act becomes the deliberate one). **Whoever later finds the dialog to be friction must restore the safety another way, not simply drop it.** **Discard releases the cache folders of parts that already uploaded, and deliberately leaves the original pick alone** — a distinction that took two reversals to get right. An attachment part is promoted into the attachment cache *the instant its own upload succeeds*, before the message send is even attempted, so a refused send leaves a FAILED row owning real cached bytes under a hub id. **The row is the only remaining pointer to them**, which is what makes discard the *last* moment cleanup is possible rather than an optional tidy-up: delete the row and those bytes can never be named again. So the folders go first, then the row. Images are excluded because nothing ever promotes one there — a sent image is already in Coil's cache off the picker's own URI, and the exclusion is structural, not a rule to remember. **The original pick's own file is still left where it lies**, because a *successful* send leaves it too — that asymmetry is real and deliberate: the picked file is symmetric across success and failure, the promoted copy is not. **Release is best-effort** — a failed delete leaves the same kind of orphan an interrupted promote already could, and never blocks the row's deletion. **The hub keeps its own copy regardless** (see the deferred entry on unreferenced uploads): the attachment was accepted before the send was refused, so a row with no message, and its bytes, survive on the server
  - [x] **M4.fix-strictmode-coil-cache** `ChatScreen` reads Coil's disk cache on the main thread during composition — `remember(imageLoader) { coilCacheReader(imageLoader.diskCache) }`, where `RealImageLoader.getDiskCache()` blocks on `ensurePrivateCacheDirExists()`. **Measured on device: a 204 ms `DiskReadViolation`**, caught by the StrictMode that debug builds run precisely to catch it — a fifth of a second of the main thread, on the chat screen, before anything can draw. **Pre-existing, and proved so rather than assumed:** it arrived with M4.5a's Share, and the M4.5b review checked line 690 against the diff hunks to confirm the Save work only adds a second consumer of the already-memoized value, not a second read. **Deliberately not deferred** (decided with the user): StrictMode-clean in debug is one of the standing Android quality bars, and the violation sits in the screen this whole phase is about, so it is fixed before the phase merges rather than surviving as a §10 entry. **Fix shape, to confirm while building:** resolve the disk cache off the composition — warmed once at `AppContainer` construction on a background dispatcher, or reached lazily at use time — rather than inside a `remember` on the composing thread. **Watch for:** the read is lazy in Coil, so moving it must not simply relocate the same blocking call to another main-thread caller; the fix is verified on glass by a launch with a clean logcat, since no test in this repo can observe a StrictMode violation. **Fixed by making `coilCacheReader` take a supplier (`() -> DiskCache?`) rather than a resolved `DiskCache?`**, so the blocking resolve happens inside `contains`/`copyCachedBytes` instead of at the composition that builds the reader. **Lazy-at-use beat warm-at-construction because every consumer already dispatches** — `selectionAttachmentsPresent`, `ShareAction.perform` and `AttachmentSaver.saveAttachment` each wrap their call in `withContext(Dispatchers.IO)`, so deferring alone lands the read off the main thread with no consumer change and no warm-up state to sequence. **The relocation trap was checked, not assumed:** all four call chains were traced to confirm none evaluates the supplier on a thread that may be main, and Coil's own `.diskCache { }` builder lambda was confirmed to defer rather than force the resolve. **Proved on device** — a cold launch reaching the chat screen (confirmed by the hub's own message-fetch and SSE entries, not by foreground alone) produced *zero* StrictMode output for the app's PID, grepped case-insensitively rather than for the old signature, so nothing resurfaced under a different stack. The one new test pins only that building the reader resolves nothing, and says in its own doc that thread placement is beyond what it can prove
  - [x] **M4.fix-image-tail-side** The tail corner, made one rule instead of one cell's accident. **Device-found, then widened by the user to every message surface that has a container.** The treatment is 18dp everywhere except one smaller ~6dp corner nearest the sender: **bottom-start when inbound (left-aligned), bottom-end when outbound (right-aligned)**. Today only the image surfaces carry a tail at all, and they carry the wrong one — `IMAGE_CELL_SHAPE` (`ImageAttachmentCell.kt`) and `GRID_OUTER_SHAPE` (`ImageAttachmentGrid.kt`) each pin `bottomStart = 6.dp` and consult nothing, so **an image you sent wears the received side's tail**. The rest have no tail at all: `AUDIO_CELL_SHAPE` (`AudioPlayerCell.kt`) is a uniform `RoundedCornerShape(18.dp)` on both sides, and the **user's own text bubble** (`ChatComponents.kt`) is the same uniform 18dp pill. **Jarvis's prose is the one surface that cannot take a tail and must not grow one** — it renders as flat text with no container, which is why the tail is a property of *having a bubble*, not of being a message. **The plumbing already exists** — `isOutbound` reaches the attachment composables, threaded for the surface fill by `M4.fix-attachment-colours`; the text bubble already branches on `isUser`. So the shape learns what the fill already knows rather than carrying new state. **Check the whole family:** the **queued bubble**'s image in `PendingAttachmentCell` — an already-sent message not yet reconciled with the hub, rendering local picks under an upload ring, *not* a composer staging state, which exists for documents only — is always outbound and must not be left behind; the grid's *tiles* are square-cornered by design so only the outer shape carries the tail; and the fullscreen viewer has no bubble at all. **The document chip is deliberately excluded** (decided with the user, after being offered the alternative): `FileChipCard` runs a uniform 16dp radius against the bubbles' 18dp and pairs an icon with a label, so it already reads as its own furniture rather than a member of this family — giving it a tail would either scale the corner to a second radius scheme or drag the chip onto the bubbles' scheme, and neither buys anything the chip's own shape does not already say. **Recorded because the rule now has an exception**, and an exception nobody wrote down is indistinguishable from an oversight at the next review. **Five surfaces resolving the same corner independently is exactly how the fills drifted apart** before they were unified — one shared helper, not five conditionals. **Landed as `messageBubbleShape(isOutbound)` in `ui.chat`, deliberately *not* beside `attachmentSurfaceFor`:** the fill is genuinely attachment-scoped (the text pill never calls it), but the shape never was — it is a message-bubble concept the attachment cells share, and an attachment cell depending on the general message layer is the right direction, where `ChatComponents` reaching down into the attachments package was not. **The queued voice note needed no patch of its own** — `PendingAudioAttachmentCell` reuses the real `AudioPlayerCell`, so it inherits the tail. Verified on glass by the user across both directions of image, gallery, voice note and text pill **A mirrored corner is a right-to-left question:** `bottomStart`/`bottomEnd` already flip with layout direction, which is the behaviour wanted, so the fix must express the tail as start-vs-end and never as left-vs-right — Hebrew is a first-class case in this app. **No automated coverage is possible** (no Compose harness in this repo), so it is one on-glass pass over a sent image, a received image, a sent gallery and a received gallery
- [x] **B1.6** Media inbound *(Track B)*

## Stage 5 — Confirmations

The hub's action endpoint and block envelope, and the Android confirmation renderer — end to end against
`fake_agent`. Invariants in [docs/design/blocks.md](design/blocks.md); what each item means: IMPL §A5/§M5.
**Scope narrowed to `confirmation` only, ratified by Slice 0** — `card` / `form` / `buttons` round-trip but
render the unknown-block chip until their renderers land (Stage 21). `A5` and `M5` interleaved as build order,
as Stage 4 did. **B2 stays open** — it is Track B, tracked in `APP_CHANNEL_PLAN.md`, not gated by this close.

- [x] **Slice 0** Doc reconciliation — confirmation-only scope; IMPL §M5's two open items closed
- [x] **A5.1** The block envelope — one base across all kinds, payload discriminated on `kind`
- [x] **A5.R** The long-poll's connection race — a repair, outside the confirmations arc
- [x] **M5.1** Blocks reach the client and survive a restart — scaffold, nothing on glass
- [x] **Slice 0.2** Doc reconciliation, round two — the payload-contains-everything ruling landed across ARCH/IMPL/APP_CHANNEL_PLAN and `hub-foundations.md`'s leniency claim; its stale confirmation-prose passage was *missed* here and finished at the phase gate. `D45` deleted (its reasoning moved to ARCH §5, beside `ConfirmationPayload.title`), `D46`'s stale `text` premise repointed at `body`
- [x] **A5.1a** Catch the block envelope up to the ruling — `summary`, confirmation `title`/`body`
- [x] **M5.1a** Catch the client decode up to the same ruling
- [x] **M5.2** A confirmation renders, and locks on a curl'd PATCH — buttons inert. *First glass; blocked on the `awaiting`/`locked` design*
- [x] **A5.2** At most one interactive block per message — validated inbound on both send paths; 422. Every kind is interactive (§5), so it is a length check, not a kind filter
- [x] **A5.3** `POST /v1/actions` + the action update the agent polls (one commit — see the plan) — `BotUpdate` is now a union discriminated on `type`; `MessageUpdate` is the old model renamed, so the ✓✓ wire shape is unchanged. The tap returns `202` and carries no outcome: the answer comes back over SSE
- [x] **A5.4** The stale tap — structured error carrying the current state, in the envelope's existing `detail`. No new error shape; the client locks to the returned outcome without a refetch
- [x] **A5.5** The PATCH guard — a resolved state cannot be overwritten. State-only, read-compare-write inside a transaction; a message with no blocks refuses any PATCH
- [x] **A5.6** `fake_agent` answers a confirmation, and expires an unknown `callback_id` — *never seen* and *already resolved* are separate branches; only the first expires, the second re-affirms the stored outcome. Building it surfaced that a real agent cannot construct a legal resolution PATCH at all, which A5.7 fixes
- [x] **A5.7** Resolution carries `state` alone — `BotPatchRequest` becomes `{state}`; the guard keeps terminality and its transaction, loses the content comparison. Added mid-phase: A5.5's shape was unimplementable by any real agent. The merge is revalidated against the `Block` union, since the body no longer carries a `kind` and a bad `state` would otherwise commit and break every later read
- [x] **A5.8** `fake_agent`'s store sweeps on its own TTL — an untapped confirmation expires by itself, and a sweep that loses a race to a tap accepts the refusal. Device-found: A5.6 modelled only the tap-driven half of expiry. Also fixes A5.6's shared `callback_id`, which made two live confirmations one store entry
- [x] **M5.3** The tap — live → awaiting → locked, offline refused rather than queued. Seven renders per the design; `awaiting` never persisted; a timeout offers no retry (the tap is durable) while a failed POST keeps the live buttons. **Neither failure strip owns a retry action** — one that replayed a stored choice sent Confirm when Cancel was pressed, found on glass, so the buttons are the retry
- [x] **M5.4** Reconciling a resolution the app never saw — on SSE (re)connect and cold start, refetch the cached messages carrying an unresolved block via `before_id=id+1&limit=1`; no new endpoint. Covers a missed expiry PATCH by the same route
- [x] **M5.5** The unknown-block chip, with `fake_agent`'s `card` as its producer — the block's `summary` renders as the message's own text, and the chip below says one thing once. The per-cause second line was built and cut on glass: version skew is unreachable while the hub rejects unknown kinds at the door, so the cause enum, the kinds set and their tests went with it
- [x] **M5.6** Delete `docs/SALVAGE.md` — every citation resolved first: `CLAUDE.md`'s routing row and archive sentence, `JARVIS_APP_IMPL.md`'s file-life paragraph, ARCH §10 D18 (which now carries the evidence it used to cite rather than pointing at it), and `jarvis-plan`/`jarvis-amend`'s conditional mentions. `jarvis-import` is **deleted** — its whole premise was the sheet, and no phase after M5 imports anything, so its trigger can never fire again
- **Device-found refinements** (on glass, after the slices; each its own small slice, must clear before the phase merges)
  - [x] **M5.fix-pill-ripple** The confirm/cancel press ripple matches the pill's stadium shape, not the 48dp box behind it — the square-ripple-on-a-rounded-target bug again (M4's precedent: clip the target, never shrink it). Visual unchanged; only the ripple. Split hit-box from ripple: outer 48dp box keeps the tap with `indication = null`, inner stadium-clipped box carries the ripple through a shared `MutableInteractionSource`. Verified on glass
  - [x] **M5.fix-state-jumps** Kill the layout jumps between confirmation renders — one container-level `animateContentSize` on the card's inner column (height only, no content cross-fade) so a live→resolved change moves straight to the final height rather than collapse-then-grow; error strip fades/expands via `AnimatedVisibility` with its last content retained for the exit. §7b held (no mid-fade tappable row). Verified on glass on the direct untapped-resolution path
  - [x] **M5.fix-awaiting-flash** Only show the "waiting for Jarvis" dots when there is a real wait — a confirmation resolves fast (B2 answers below the LLM), so `live → awaiting → locked` flashed the dots for ms and stuttered. On tap the buttons commit inert (unchosen dimmed, no layout change, no second action); the dots appear only if unresolved past a ~250ms grace, so a fast answer goes straight to locked. Lives in `ChatViewModel` (delayed promotion, mirroring `startAwaitingTimeout`). **Partial** — a resolution just past the grace still flashes briefly (P17.7, deferred). Verified on glass
- [ ] **B2** Confirmations *(Track B)*

## Stage 6 — Push

- [x] **A4** `PushSender` + Firebase project setup — hub-side push; invariants in [docs/design/push.md](design/push.md). Device round-trip + cross-surface glass are M-push's
  - [x] **A4.0** Doc fix — §A4's soft-delete cleanup claim (the cascade never fires on logout/revoke; skip-at-send instead)
  - [x] **A4.1** `push_registrations` + `POST /v1/push/register` — device-authed upsert; the first load-bearing `foreign_keys=ON` cascade test
  - [x] **A4.2** The `PushSender` seam — `NoopSender`/`RecordingSender`, selected by config
  - [x] **A4.3** Fire on an agent message, not the user — role + revoked filter, fire-and-forget best-effort
  - [x] **A4.4** `FcmSender` (hand-rolled v1) + prune-on-`UNREGISTERED` — `httpx`+`google-auth`, token refresh off the loop (`NtfySender` deferred, `D48`)
  - [x] **A4.5** Firebase setup + live glass-free proof (runbook) — real FCM minted a token and accepted the `priority: HIGH` body; live `UNREGISTERED`→prune pairs with M-push
- [x] **M-push** FCM tickle → sync → local notification — plain notification (design brief `Jarvis Notifications`); slice plan in [docs/plans/m-push.md](plans/m-push.md). Confirmation shade-actions deferred to M10
  - [x] **M-push.0** Doc reconciliation — §M-push ← the design (styles · two-icon model · synth table · "5 new messages" · `VISIBILITY_PUBLIC` · BigPicture in · shade-actions → M10)
  - [x] **M-push.1** Firebase + Gradle scaffold — `google-services.json` via GH-Actions secret, CI green; build wiring only (service → .2, permission → .3)
  - [x] **M-push.2** Register the FCM token — `POST /v1/push/register`, device row confirmed live (204). `UNREGISTERED→prune` carried to .3 (needs a dead token → re-onboard)
  - [x] **M-push.3** Closed-app tickle → sync → plain notification *(spine)* — `syncOnce` · `onMessageReceived` · channel · robot small icon · BigText · tap→chat (oldest unread) · `VISIBILITY_PUBLIC` · which-to-notify. Merges the former sync/permission/notification split. **Proven on device:** closed-app (killed process) tickle → sync → notification; `POST_NOTIFICATIONS` asked on first Chat entry; `UNREGISTERED`→prune (1→0 rows)
  - [x] **M-push.4** Synthesised bodies + titles — attachments + confirmation (title *"Jarvis needs your confirmation"*, body = the question); `card`/`buttons`/`form` titled by block kind, body = `summary`. Glass-verified across kinds
  - [x] **M-push.5** BigPictureStyle image preview — best-effort bitmap, collapsed thumbnail via `setLargeIcon`. Glass-verified
  - [x] **M-push.6** Grouping — shared group key only; `minSdk` 29 bundles it with no explicit summary. The design's `InboxStyle` "5 new messages" summary was cut in two steps (`c4142bf` dropped its transcript; the summary node itself removed at phase close) — its `contentTitle` doesn't surface on-device. Glass-verified collapse
  - [x] **M-push.7** In-app suppression — no OS notification while chat foregrounded; re-checked after the image await to close the post-vs-cancel race. Glass-verified (3-step walk)
## Stage 6.5 — Found on glass *(MVP)*

Device findings from Stage 5 that are not that phase's to fix, scheduled after push so the error work lands against the full set of surfaces rather than a partial one, and **before A7** — the continuous-development wrap-up is the last thing done, once the MVP's own glass bugs are closed. `E<n>` is this bin's identity, append-only like every code below the line. What each means: [IMPL](JARVIS_APP_IMPL.md).

- [x] **E1** The banner now clears on reconnect — a non-latching `reconnected` edge on `EventStream`, fired only on a real SSE attach (silent through a sustained outage), collected in chat to retry Paging's stale REFRESH. Also **repositioned** under the top bar and animated in/out (device-found request), and fixed a **reconnect-loop blink** caught on glass (emitting on the best-effort catch-up fired every reconnect interval). Invariant in [docs/design/chat.md](design/chat.md)
- [x] **E2** Decided with the user — **no shared retrofit.** The four inline error surfaces (composer hub banner · sign-in banner · confirmation failure strip · send-failed badge) are honest on their own terms; each owns its own contract. E1 was the one bug that ruling left standing; no code touched the other three
- [x] **E3** The `/` command menu now **caps at ~5 rows and scrolls** rather than growing unbounded above the composer. **No subset** — hiding declared commands the user typed toward would be the dishonest fix (§7b); scroll keeps every one reachable. A **soft edge fade** into the card surface marks a scrollable edge (top when scrolled, bottom when more below), the only cue touch has with no hover or scrollbar; the 1 dp border is painted last so the fade can't cover its stroke. Invariant folded into [chat.md](design/chat.md) (§ The slash-command menu), and the standalone slash-menu doc retired into it. On-glass only (no Compose harness)

- [x] **A7** Ready for continuous development — **MVP-done.** Four code slices + six runbook steps shipped (staging topology in ARCH §6 `f3ee147`); the deploy loop is two skills (`jarvis-stage`/`jarvis-promote`), exercised on prod. The workflow-reshaping steps (A7.skills, A7.postmvp) **moved below the line** as the first post-MVP work, so the phase closes clean.
  - [x] **A7.1** Hub migration runner + baseline — `schema.sql` becomes migration zero; `schema_migrations`; create-and-stamp atomic (retires wipe-and-recreate)
  - [x] **A7.2a** Contract-hash plumbing — `export_contract.py` emits/drift-checks `docs/contract_version.txt`; Gradle bakes `BuildConfig.CONTRACT_VERSION`
  - [x] **A7.2b** Tripwire behaviour + banner — on-connect health check → `updateRequired` → non-dismissable "Update the app" banner + the whole chat frozen (one blocker over composer + thread; every block by construction). Scroll-while-stale deferred → D50
  - [x] **A7.3** `reset-password` CLI *(D16)* — joins `list-devices`/`revoke-device`
  - [x] **A7.4a** Rebuilt-hub detection, hub half *(D20)* — `migrations/0001` mints a per-DB lineage id (`history_epoch`), served on `/v1/health` read-once-at-startup (§4). Shape decided (a) history epoch over (b) 400-on-cursor, which id-reuse defeats
  - [x] **A7.4b** Rebuilt-hub detection, client half *(D20)* — compare the epoch on connect, re-sync on change, retire the dead `400`-recovery path. Verified on glass (epoch rotation → GHOST wiped, REBUILT re-synced, no ghost merge)
  - [x] **A7.R1** Provision staging *(runbook)* — 2nd systemd unit, same LXC, **Funnel-public** on 8443 (reversed from tailnet-only `serve`: the agent is off-tailnet — ARCH §6), never backed up; the migration test bed. Staging + prod both proven on A7 end-to-end (round-trip, confirmations, slash commands); staging agent → staging, prod agent → prod (one agent per hub). Invariants in [deploy.md §7](design/deploy.md)
  - [x] **A7.R2** ~~Funnel 8443 toggle manual~~ — **obviated at A7.R1** (resolved, not built): staging is now *always* Funnel-public on 8443 (the agent is off-tailnet, so tailnet-only `serve` was unreachable — ARCH §6 reversed), so there's no on-demand toggle
  - [x] **A7.R3** Staging→prod promotion, hub+agent — **delivered as two skills** (`jarvis-stage`, `jarvis-promote`) rather than one shell command, and **exercised on prod this session**. Agent redeploy is a **handoff** (what to update/test; the agent repo owns its own deploy — user's call). Prod's checkout points at `main` at the merge
  - [x] **A7.R4** Restore drill — **deferred → D51, not built** (decided with the user): the app is a secondary channel (Telegram primary) and its transcript is recoverable via the agent's own history, so the hub is not the sole store the drill assumed; backups still run, only the restore *proof* is deferred. Not an A7 blocker
  - [x] **A7.R5** Setup README — root `README.md`: layout, the three-tier env map, services + a secrets table (placeholders), backend/app clean-checkout setup, the shipping-a-change loop pointing at the two skills. Placeholders only
  - [x] **A7.R6** APK release — **release keystore dropped** (personal app, never Play Store → debug-signing is sufficient, no secret to manage); the release-APK build+install is **folded into `jarvis-promote`** (adb install over the release build), back-to-back with the hub deploy to minimize the tripwire freeze
  - [x] **A7.docs** Reconciliation sweep — every doc reads true for what A7 shipped (wipe→migration across CLAUDE.md/ARCH/IMPL/chat.md; D16/D20 marked shipped; staging Funnel-not-serve fixed in IMPL §5). Verified against the plan's own done-when grep at the branch gate

---

# ═══ MVP LINE ═══

**Stages 1–6 are the MVP.** Nothing below ships before everything above.

Below the line the stages are **bins, not a sequence** — each collects the work touching one surface, so the item found while building voice notes sits with audio only if it *is* an audio problem. Stage numbering below the line records nothing about order or priority; **the codes are the identities** (see the note at the top). Everything here is **post-MVP: planned, below the line** — a different bin from *deferred*, which is the last section (architecture §10).

---

## Continuous development — workflow *(post-MVP; do first)*

The MVP is done. These reshape *how we work* now that development is continuous — moved out of
the A7 phase (so it could close) to become the first post-MVP work. In order:

- [ ] **A7.skills** Rework the build skills — `jarvis-plan`/`build`/`review`/`gate`/`pilot` and
  CLAUDE.md's build-loop references assume a **linear phase** loop that ends at A7; post-MVP the
  checklist is **bins, not a sequence**, so the loop needs reshaping for bin-based work. The
  deploy half (`jarvis-stage`/`jarvis-promote`) already exists. Discussion-driven, no code
- [ ] **A7.postmvp** Reshape CHECKLIST / ARCHITECTURE / IMPL for the post-MVP era — reprocess or
  archive the below-the-line bins (B/M/P/A/D) and stand up the structure continuous development
  actually uses. Runs after A7.skills. *(discussion → docs)*

## Stage 7 — Streaming *(post-MVP)*

- [ ] **B5** Streaming chips *(Track B)*
- [ ] **M7** Tool-activity chips + "Jarvis is thinking" indicator

## Stage 8 — Finding things & apps *(post-MVP)*

- [ ] **M6** Search + starred messages
- [ ] **A6** Apps registry + query relay
- [ ] **B6** Agent answers `app_query` *(Track B)*
- [ ] **M8** Apps section + first app views
- [ ] **B4** Rich payloads + first workout card *(Track B)* — the `send_rich`/`OutboundReply` seam; moved from Stage 5 (the Telegram agent sends no cards, so it is not part of the MVP bar). **Renderer: `P21.1`** — B4 is the producer half only

## Stage 9 — Settings & appearance *(post-MVP)*

- [ ] **M9** Settings screen + dark theme
- [x] **P9.1** Mark-flight speed — resolved by *replacing* the cold-start mark-flight, not re-timing it. The original flew a 240 dp icon copy into the top bar while shrinking it, and on device the large moving-and-shrinking element read as a glitch (a "zap in place" — cold-start frame starvation). It is now a **native system-splash hand-off**: on a cold start into Chat the splash is held over the thread's first load and then fades out onto the top bar's own icon (`MainActivity`; chat readiness flows up via `onChatContentReady`). The overlay copy, the coordinated fades, and `MarkFlight.kt` are gone — the platform splash does the work.
- [x] **P9.2** Splash mark-flight scoped to chat — obviated by the hand-off rework above. The splash fade now fires **only** on a cold start into Chat (the exit listener gates on `startDestination == Chat`); every other destination removes the splash instantly. The `markFlightEntrance` machinery that could play where no mark lands is deleted.

## Stage 10 — Notification polish *(post-MVP)*

- [ ] **M10** `MessagingStyle` migration · inline reply · confirmation shade action-buttons · mark-read · `confirmations` channel split

## Stage 11 — OS integrations *(post-MVP)*

- [ ] **M11** Share target · Quick Settings tile

## Stage 12 — Video playback *(post-MVP)*

- [ ] **M12** Video, end to end — inline player + the attachment-cap story + **video as first-class media on the send path** (in the gallery picker, play button + duration on its preview slide). All three are blocked by the same 50 MB cap, so they land together rather than shipping a picker whose picks mostly fail (§7b); moved here from M4 at the M4.3 replan. Until then video is still sendable via Files/SAF and renders inbound as a file chip

## Stage 13 — Message provenance *(post-MVP)*

- [ ] **M13** Automated vs authored messages — contract field first, then the UI

## Stage 14 — Audio *(post-MVP)*

- **Completed**
  - [x] **M4.4c** Hands-free recording: slide up to lock, and pause — sliding the thumb up past a threshold latches recording on; the locked bar (discard · dot · timer · waveform · pause/resume · send) survives lifting the finger, and a locked take also ends on its own via the 5-minute cap or backgrounding. Sliced in five on `phase/audio`; coverage is the drag-outcome function, the pause/resume state machine and the amplitude-to-bar-height mapping — the Compose half has none and cannot, in a repo with no Compose harness
    - [x] **M4.4c.1** The latch — sliding up past the rise (short of half the cancel reach) locks the take; lock rail while holding; locked bar shell (discard · dot · timer · send); release after locking stops nothing. **Retuned on glass:** lock rise 74→130dp, puck clamp 18→36dp. Four glass-only defects, fixed at cause: rail `padding` counted toward the parent's measured size, lifting the input bar (now `offset`); `remember`ed drag state left the mic lifted after discard/send, since lock skips the spring-home; the pill's `Row.clip` cut the puck at the border (split into a paint layer + unclipped content row); stale measurement handles on an unmounted node crashed every lock cycle, now guarded by `isAttached`. Rotation forced the recorder, locked state and clock into `ChatViewModel` — proven on device (`duration_ms` 104539 vs measured 104.40s across a destroy-and-recreate); the recorder starts on `viewModelScope` from the first press since a live encoder can't cross scopes mid-take. The hoist moved `voiceLocked` from Snapshot state to laggy `collectAsState()`, so three guards moved into the ViewModel: a send claims by file identity, `releaseVoiceTake` refuses a locked take, cancel/discard refuse a file a send already claimed. Sliding up and far left also cancels now (M4.4a2 didn't). Coverage: the drag-outcome function (14 cases) and ViewModel orchestration; Compose half has none. **Accepted risk:** a send's claim is taken before its last two suspension points, so a sign-out racing a resolving send can orphan a cache file with no message ever created
    - [x] **M4.4c.2** Pause and resume — `MediaRecorder.pause()`/`resume()`; `Paused` is a sibling sealed state, not a flag on `Recording`. `VoiceRecorder` owns pause-aware elapsed time; the cap measures active capture only, so an hour paused and four minutes recorded still has a minute to give. **The bug this slice fixes:** `elapsedMs()` was a plain `now - startedAtMs`, subtracting no paused time at all. `MediaRecorder.stop()` from `Paused` with no resume isn't documented, and `VoiceRecorder.stop()` treats any `RuntimeException` as a hard failure (delete the file, land in `Idle`) — verified safe: a paused take sent without resuming produced a real note whose `duration_ms` (28619) matched the frozen timer, proving the catch path wasn't taken. `IconPrimary` (`#5B5348`) joins the palette for the pause glyph
    - [x] **M4.4c.3** The waveform is real — `getMaxAmplitude()` polled off the main thread at ~16 Hz, flattened but not blanked while paused (§7b). A scrolling window of real samples (newest right, oldest falls off left, each bar frozen history); the mock's per-bar looping animation is not built — decoration, and would itself violate §7b. Rejected: a centre-out mirror (half the width carries nothing), whole-take compression (motion dies out as the take lengthens), an all-bars level meter (no history). `VoiceRecorder.maxAmplitude()` returns `null` unless `Recording`, so the poller stops appending rather than pushing silence. Two invented numbers, judged on glass: the silent-bar floor is 8% of the strip's height; a window under 18 samples draws right-aligned rather than padding fabricated silence. **Coverage:** the pure normalization seam (`normalizedBarHeight`) and `maxAmplitude()`'s null-unless-`Recording` contract; the poller and `Canvas` have none. A pre-existing test defect was fixed here: `ChatViewModelTest`'s `voiceIoDispatcher` was plain `Dispatchers.Unconfined`, so the poller's `delay` ran on real wall-clock time and leaked a live timer for the JVM process's life — fixed by sharing `Dispatchers.Main`'s test scheduler
    - [x] **M4.4c.4** A take that ends on its own — the cap and backgrounding both stop capture and leave the bar with send and discard live; neither auto-sends. `LockedBar` drew the pause disc unconditionally after the cap; now gated on recorder state. Backgrounding was a live §7b hole — the mic kept recording invisibly. **Central finding:** `MediaRecorder.stop()` at `ON_STOP` does not throw once the OS has torn down the audio session — it hangs indefinitely, so the catch never runs; worse, tapping Send on a stuck take flipped `voiceLocked` false, vanishing the bar though nothing reached the hub. Fixed by moving the stop to `ON_PAUSE`, while the session is alive: `stop()` returns in ~103ms (`durationMs` 11026) and the take sends. A watchdog around `stop()` was rejected — trades a hang for a possibly-unfinalised file. Leaving mid-take stops, not pauses: a paused `MediaRecorder` still holds the mic (indicator lit) and resume can lose the take; stop finalises bytes instead. `onStopOrDispose` fires on any composition leave and `MainActivity` declares no `configChanges`, so the new stop would have fired every rotation, undoing c.1 — gated on `isChangingConfigurations`, proven by forcing `ROTATION_90` and sending after (`duration_ms` 61979). A concurrent-`stop()` race: the cap's and a send's `stop()` land on different `Dispatchers.IO` threads reading a stale `current` — closed with a `Mutex` serialising `start`/`stop`/`pause`/`resume`/`cancel`, making them `suspend`. The pause control derives from `VoiceRecorder.current` (a `StateFlow`), not a mirrored flag tried first. A flat-waveform bug: the pause button leaving the row handed its width to the strip (relaying the same 18 samples as fatter bars) while paused scaled heights to 40%, crushing speech into the 8% floor; fixed by dropping the pause height-scaling and fixing bar width at 4dp, also fixing landscape stretch. Bars now summarise ~155ms spans by peak, so 18 bars hold ~2.8s. Coverage: `peakBarHeight` and ViewModel orchestration; cap-then-background and background-twice are uncovered. **Two accepted risks:** `onCleared` can't be `suspend` — process death leaves only an orphaned temp file; a surviving process (sign-out) with the mutex held by a wedged transition holds the mic, indicator lit, for the process's life (`runBlocking` rejected, would block Main on a proven hang); `elapsedMs()` still reads three fields unsynchronized
    - [x] **M4.4c.5** Doc reconciliation — IMPL's deferral sentence rewritten to match what ships; ARCH §10's entry deleted, not reworded. Audio gets its own post-MVP section (Stage 14) instead of nesting inside Stage 9, with this M4.4c block under **Completed** ahead of what's still outstanding. ARCH §10's separate voice-note **playback** waveform entry is untouched — a different, still-deferred feature
- **Outstanding**
  - [ ] **P14.1** Voice note audio quality is the platform default — reasoning in ARCH §9
  - [ ] **P14.2** Background audio playback with a notification — reasoning in ARCH §9
  - [ ] **P14.3** The lock affordance's animation and travel — reasoning in ARCH §9
  - [ ] **P14.4** `VoiceRecorder`'s state is read outside its mutex — accepted risk; reasoning in ARCH §7
  - [ ] **P14.5** One voice test burns ~6 real seconds where it should burn virtual time — latent; reasoning in ARCH §9
  - [ ] **P14.6** `onCleared`'s cleanup can be skipped — accepted risk; reasoning in ARCH §7
  - [ ] **P14.7** Replay a take before sending it — reasoning in ARCH §9
  - [ ] **P14.8** Make the amplitude presentation more sensitive — reasoning in ARCH §9
  - [ ] **P14.9** An amplitude waveform on voice-note bubbles — reasoning in ARCH §9
  - [ ] **P14.10** Transcribing voice messages — open question; reasoning in ARCH §9

## Stage 15 — Attachments & media *(post-MVP)*

Reasoning for all five: ARCH §9, Stage 15.

- [ ] **P15.1** Widen the attachment mime allowlist — **HEIC puts this on the common photo path**; needs an ARCH §4 amendment, so stop-and-ask
- [ ] **P15.2** A failed message's images stay stacked instead of collapsing into the grid
- [ ] **P15.3** Add more pictures from the send preview
- [ ] **P15.4** The ✕ on a staged image sits off-centre
- [ ] **P15.5** The fullscreen viewer's thumbnail strip is too translucent

## Stage 16 — Sending & delivery *(post-MVP)*

Reasoning for all three: ARCH §9, Stage 16.

- [ ] **P16.1** A doomed send retries forever and never reaches failed — **a live §7b violation**, and the reason this stage exists
- [ ] **P16.2** Cancel a queued message
- [ ] **P16.3** Upload-failure attribution — which photo failed, and retry on it

## Stage 17 — Chat surface & motion *(post-MVP)*

Reasoning for all seven: ARCH §9, Stage 17. **P17.1 and P17.2 are decisions to take with the user before any code**, and may be no-code.

- [ ] **P17.1** First-open read behaviour on a fresh box
- [ ] **P17.2** Divider recompute trigger — should foregrounding re-snapshot it?
- [ ] **P17.3** Collapse repeated per-minute timestamps
- [ ] **P17.4** Advance-on-read visibility bar — the cursor is eager, never wrong
- [ ] **P17.5** New-message arrival motion
- [ ] **P17.6** Deep fast-fling scroll flicker — root-caused; the fix is Paging placeholders ON, a rework rather than a tweak
- [ ] **P17.7** Confirmation waiting indicator can still flash at the grace boundary — `M5.fix-awaiting-flash` removed it for the common fast-resolve case; a resolution just past the ~250ms grace still flashes briefly. Open, no committed approach

## Stage 18 — Composer & commands *(post-MVP)*

Reasoning for both: ARCH §9, Stage 18.

- [ ] **P18.1** Command arguments — **starts with a contract change**, in both repos (§7c); decide the shape first
- [ ] **P18.2** Composer basic formatting — bullets and numbering

## Stage 19 — Markdown rendering *(post-MVP)*

Reasoning for all three: ARCH §9, Stage 19.

- [ ] **P19.1** Extended markdown coverage — bare autolinks · thematic breaks · task lists · indented code
- [ ] **P19.2** Syntax highlighting in fenced code — **needs a new dependency or a hand-rolled tokenizer**, so stop-and-ask
- [ ] **P19.3** Inline-code chip — rounded, padded, drawn rather than a `SpanStyle` background

## Stage 20 — Selection & sharing *(post-MVP)*

- [ ] **P20.1** A disabled selection action says nothing about why — reasoning in ARCH §9, Stage 20; decide the surface before the copy

## Stage 21 — Blocks & widgets *(post-MVP)*

Reasoning for all three: ARCH §9, Stage 21. The envelope, the action endpoint, the resolution path and the
unknown-kind chip all ship in MVP — these are the renderers MVP accepts on the wire but does not draw.

- [ ] **P21.1** The `card` renderer — pairs with **B4**, the producer that would first send one *(Track B, Stage 8)*
- [ ] **P21.2** The `buttons` renderer — the affordance; the resolution path ships with `confirmation`
- [ ] **P21.3** The `form` renderer — **starts with the field taxonomy**, a contract decision; brings `values` on the action and local drafts

## Stage 22 — Hub reliability *(post-MVP)*

- [ ] **P22.1** An intermittent hang, ~1 run in 20 of `test_fake_agent.py` never finishes — reasoning in ARCH §9, Stage 22
- [ ] **P22.2** Serving an attachment whose row exists but whose file is gone raises an unhandled `RuntimeError` (→ 500) rather than a clean 404 — the fetch path trusts `storage_path` points at a real file. Reachable only via a data-integrity break (a moved/deleted file under a live row); surfaced on glass during A7.4b when a stale dev-hub row pointed at an old checkout path

---

# ═══ DEFERRED ═══

**Not planned** (architecture §10): these may never be built, and a box here is not a commitment. It exists so the deferred list can be reviewed in one pass alongside the planned work, and so an item that *is* picked up has somewhere to be ticked.

**The reasoning, the trade accepted, and any revisit trigger live in ARCH §10 — one entry per code, mirrored here by code, never by position.** Codes are append-only; a new deferred item gets the next `D<n>` in both places.

- [ ] **D1** User edit/delete of sent messages
- [ ] **D2** Search match-stepping arrows
- [ ] **D3** `GET /v1/messages?around_id=`
- [ ] **D4** Per-device server-side read cursor
- [ ] **D5** Client-side action outbox
- [ ] **D6** Voice calls with Jarvis
- [ ] **D7** Token-delta streaming
- [ ] **D8** Deep links + the in-app router — **not** `jarvisapp://connect`, which ships in M1
- [ ] **D9** Cancelling an in-flight run (stop button) — needs agent-side concurrent polling, not a hub endpoint
- [ ] **D10** Close the bot API to the public path — five lines; **revisit on any token exposure**
- [ ] **D11** Agent-liveness watchdog — hub-side, not an in-app banner
- [ ] **D12** Agent display name on `/v1/health`
- [ ] **D13** A `format: "plain"` discriminator on `text`
- [ ] **D14** Message-menu extras beyond Copy + Share
- [ ] **D15** A branded, printed pairing QR
- [x] **D16** A `reset-password` CLI command — **SHIPPED at A7.3** (its A7 revisit trigger fired: the DB stopped being free to wipe)
- [ ] **D17** Change password in-app
- [ ] **D18** Account disable/enable — **revisit when a second person exists**
- [ ] **D19** Account deletion / self-serve data wipe
- [x] **D20** Runtime detection of a rebuilt hub — **SHIPPED at A7.4** via the history epoch (A7.4a hub + A7.4b client); the inert `400` recovery was retired
- [ ] **D21** Composer draft persistence across app death
- [ ] **D22** Network-state banners — dropped, not deferred-with-intent
- [ ] **D23** Hide-previews setting — MVP notifications show content on the lock screen
- [ ] **D24** A `system` notification channel
- [ ] **D25** Voice-note waveform on a received note — wire-carried; cross-referenced with P14.9
- [ ] **D26** A scroll indicator for the composer's staged-file row
- [ ] **D27** Block the same attachment twice on one message
- [ ] **D28** Real file-type icons — blocked on a dependency
- [ ] **D29** Any control over auto-downloading inbound media
- [ ] **D30** The `+` command sheet — the browsable twin of the `/` menu
- [ ] **D31** Jump-to-date — **needs a contract addition**, contrary to how it looks
- [ ] **D32** Choose where a saved voice note or document goes
- [ ] **D33** Know across sessions that an image is already in the gallery
- [ ] **D34** Audio playback speed control
- [ ] **D35** Home-screen widget — depends on D8
- [ ] **D36** Assistant hand-off (App Actions) — wake-word by proxy; our own wake word is dropped, not deferred
- [ ] **D37** Reactions on a message
- [ ] **D38** Biometric app lock + `FLAG_SECURE`
- [ ] **D39** TTS read-aloud
- [ ] **D40** Mixed-kind attachments share badly — **nothing can be done at share time**; reconsider at composition, which reaches Track B
- [ ] **D41** A cell never learns its bytes arrived after its one check — latent; **revisit on any second writer into the attachment cache**
- [ ] **D42** The keyboard collapses when a confirmation dialog opens — considered and left
- [ ] **D43** An upload whose send is refused is never cleaned up hub-side — **`routes/attachments.py` names an orphan sweep that does not exist**; correct that comment whenever this is picked up
- [ ] **D44** Failed messages stay pinned to the bottom — accepted, not a defect
- [ ] **D46** A destructive-styling signal on a confirmation or a card action — decided no
- [ ] **D47** Tap the unknown-block chip to see the block's raw fields — the chip already carries `summary`; a payload dump is a developer affordance on a user surface
- [ ] **D48** `NtfySender` — the ntfy PushSender backend, not built; the interface keeps ntfy a drop-in for the day a provider swap is actually wanted
- [ ] **D49** Notification-body bold/italic emphasis — tried and dropped; `StyleSpan` does not render in the notification body on the target device
- [ ] **D50** Scroll/read cached history while the app is stale — the update-required state (A7.2b) freezes the whole chat behind one blocker so every current *and future* block is disabled by construction; letting the thread still scroll/read while blocking only writes would reintroduce the per-surface split, so it was dropped for that simplicity
- [ ] **D51** Restore drill — proving a prod backup restores to a working hub. Deferred (decided with the user, at A7): the app is a **secondary channel** (Telegram primary) and its transcript is recoverable via the **agent's own history log**, so the hub is **not** the sole store the drill's premise assumed; the service redeploys from git regardless. Backups still run — only the restore *proof* is deferred. **Revisit:** the app becomes the primary/sole record, or the hub holds sole-copy data with no other home (un-mirrored **attachment blobs** are the live candidate). Premise corrected in [deploy.md §4](design/deploy.md) + ARCH §4

---

## Standing gates (every phase)

The bars themselves are defined in IMPL (*Standing quality bars*, and each phase's *Verify*). These are just the boxes.

- [ ] Hub: contract tests green
- [ ] Android: demoed against `fake_agent.py` before the real stack
- [ ] Android: quality bars held — theme tokens · `sp` typography · 48 dp targets · landscape · StrictMode
- [ ] Track B phases: Telegram regression + gateway conformance review before merge
