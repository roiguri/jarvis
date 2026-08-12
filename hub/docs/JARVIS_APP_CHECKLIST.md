# jarvis-app — Checklist (Track A)

Progress + ordering only. Reasoning lives in **[JARVIS_APP_ARCHITECTURE.md](JARVIS_APP_ARCHITECTURE.md)** — §9 for planned work, §10 for deferred. The MVP (Stage 0–6.5, shipped before A7 closed it) is archived at **[JARVIS_APP_CHECKLIST_MVP.md](archive/JARVIS_APP_CHECKLIST_MVP.md)**, its *what-it-meant* in the archived **[JARVIS_APP_IMPL.md](archive/JARVIS_APP_IMPL.md)**.

**The MVP shipped; everything here is post-MVP.** The stages are **bins, not a sequence** — each collects the work on one surface, and the numbering carries nothing about order or priority. **The codes are the identities** — `P<stage>.<n>` planned · `D<n>` deferred · `M`/`A`/`B` milestone — **append-only: never renumbered, never reused**, so an item can be re-binned without stranding a reference. `(B)` items are Track B, tracked in the **`jarvis-agent`** repo and shown only to mark where they interleave.

**Legend:** `[ ]` todo · `[~]` in progress · `[x]` done · `[!]` blocked

---

## ⭐ Next tasks *(promoted focus set)*

Pulled forward from the bins below — the current shortlist. **These are references, not a new
home:** each task still lives and is tracked in its bin (the grouping is unchanged). Codes point
into the sections further down.

- **Finding things** — `M6` search by word · `D31` step to a date *(promoted from Deferred)*
- **Messages** — `D1` delete a sent message *(promoted from Deferred)* · `P16.2` cancel / clear a
  stale queued message
- **Cards** — `B4` + `P21.1` fitness / workout card *(the Track B producer + the card renderer)*
- **OS integrations** — `P11.2` Quick Settings tile *(`M11`'s share target shipped)*
- **Video** — `M12` fuller video support, end to end
- **Appearance** — `P9.3` a visible "this is the staging build" indicator *(new)*
- **Composer** — `D21` save draft state in the background *(promoted from Deferred)*

---

## Continuous development — workflow

The MVP is done. These reshape *how we work* now that development is continuous — moved out of
the A7 phase (so it could close) to become the first post-MVP work.

- [x] **A7.postmvp** Reshape the docs for the post-MVP era *(done ahead of A7.skills, user's
  reorder)* — MVP checklist (Stage 0–6.5) and `IMPL` archived; **IMPL retired** as a doc type,
  its forward reasoning folded into ARCH §9; `APP_CHANNEL_PLAN` archived (Track B → `jarvis-agent`
  repo, handoff-coordinated); CLAUDE.md routing table repointed (design/* row added); the
  `m-push` plan deleted. The below-the-line bins stay as the live backlog (they're post-MVP
  planned work, not MVP cruft).
- [x] **A7.skills** Reworked the build skills for bin-based, triaged work — **8 skills, concise
  step-lists** (prose reasoning pushed to the docs they cite): `jarvis-pilot` (triage small→solo /
  large→split, + after-merge "update a skill?" prompt), `jarvis-plan`, `jarvis-build`,
  `jarvis-verify` (review+gate **converged**), `jarvis-deploy-stage`/`-promote` (renamed),
  `jarvis-dev-device`/`-loop` (new — the phone-install + local-hub loops that kept biting).
  Removed `jarvis-explain`/`jarvis-amend`. Grouped by name prefix (category subfolders aren't a
  Claude Code discovery path). IMPL/phase citations gone. Parallelism parked.

## Stage 7 — Streaming
- [ ] **B5** Streaming chips *(Track B)*
- [x] **M7** The "Jarvis is thinking" indicator — design variant `5g`. **Tool-activity chips left this item** and stay with `B5`: dropping the design's gloss removed the only thing that needed a tool label, so the indicator no longer waits on a producer. Reasoning in ARCH §9, Stage 7
  - [x] **M7.1** The beat arrives, and something shows — `agent_thinking` on the SSE catalog *(contract change)*, the `fake_agent` producer, the client's TTL state, an unstyled row. **The row draws inside the newest message row, not as a list item of its own** — a dedicated item renumbers every index this screen derives scroll anchoring, the unread landing, the sticky pill, the Paging hint and the read cursor from; reasoning in `docs/design/chat.md`
  - [x] **M7.2** The Orbit Core glyph — standalone in `ui/components/`, hue + speed as parameters, reduce-motion honoured. **Only the resting hue landed**; the two escalating hues arrive with the `tierFor` that first reads them, in `M7.4`
  - [x] **M7.3** The spellbook, settling, and the entrance — a weighted-random spell per cycle from one pool of 84, landing character by character; plus how glyph and word take the floor together — three variants judged on glass, `Rise` chosen, the other two deleted. **The entrance sits here, not with the glyph**, because each variant times the word against the core and `M7.2` has only the core to show. **Reduce-motion is code-verified, not glass-verified** — the three branches were read, not seen
  - [x] **M7.4** The tiers escalate — elapsed time drives hue and speed; **which spell is drawn** is not tiered, but its colour is: the word takes the tier hue alongside the glyph, so the row escalates as one object. The clock lives in the ViewModel (survives rotation) and is armed on the turn's first beat, not the grace-delayed show
  - [x] **M7.5** The changeover — **closed with nothing built.** Asked whether the swap from indicator to reply needed choreographing; the owner ruled **no change to how a message appears**, so the reply keeps landing exactly as every other message does. Kept as a decision, not a gap: the three variants would have needed `ChatScreen` to know a row is *new* rather than merely composed, which the read cursor and scroll anchoring both key off — reopening this buys that cost, not a small animation
  - [x] **B7** The real agent beats, on staging *(Track B)* — `post_event` + a keep-alive around the turn, mirroring the Telegram router's `keep_typing`. `M7.1`–`M7.4` were proven against `fake_agent`; the staging agent is the first real one, and the reason the task could not skip staging. **Ticked on what this repo can see**: the real staging agent beats, and the whole feature was driven start to finish against it — including the tier flash that only a real turn exposed. The agent-side code lives in `jarvis-agent` and is that repo's to vouch for. **The prod agent was a separate question** and is now answered: it beats too, deployed at promote time
  - [x] **M7.6** Ship — branch-mode verify, merge, promote to prod. Live on prod and confirmed by the owner on their own device. No migration shipped, so rollback stayed a checkout. **The prod agent got the beat too**, closing `B7`'s open half

## Stage 8 — Finding things
- [ ] **M6** Search by word — the FTS index, the endpoint and the overlay
- [ ] **P8.1** Starred messages — **split out of `M6`** *(new)*
- [ ] **D31** Step to a date *(promoted from Deferred)*
- [ ] **B4** Rich payloads + first workout card *(Track B)* — the `send_rich`/`OutboundReply` seam; moved from Stage 5 (the Telegram agent sends no cards, so it is not part of the MVP bar). **Renderer: `P21.1`** — B4 is the producer half only

## Stage 9 — Settings & appearance
- [ ] **M9** Settings screen + dark theme
- [x] **P9.1** Mark-flight speed — resolved by *replacing* the cold-start mark-flight, not re-timing it. The original flew a 240 dp icon copy into the top bar while shrinking it, and on device the large moving-and-shrinking element read as a glitch (a "zap in place" — cold-start frame starvation). It is now a **native system-splash hand-off**: on a cold start into Chat the splash is held over the thread's first load and then fades out onto the top bar's own icon (`MainActivity`; chat readiness flows up via `onChatContentReady`). The overlay copy, the coordinated fades, and `MarkFlight.kt` are gone — the platform splash does the work.
- [x] **P9.2** Splash mark-flight scoped to chat — obviated by the hand-off rework above. The splash fade now fires **only** on a cold start into Chat (the exit listener gates on `startDestination == Chat`); every other destination removes the splash instantly. The `markFlightEntrance` machinery that could play where no mark lands is deleted.
- [ ] **P9.3** A visible "staging build" indicator, so the staging app reads as distinct from prod *(new)*
- [ ] **P9.4** Chat bubble colours
- [ ] **P9.5** Adjustable text scaling + font options

## Stage 10 — Notification polish
- [ ] **M10** `MessagingStyle` migration · inline reply · confirmation shade action-buttons · mark-read · `confirmations` channel split
- [ ] **P10.1** Ringtone choice + vibration patterns
- [ ] **P10.2** Notifications as floating / heads-up bars, not just a dot

## Stage 11 — OS integrations
- [x] **M11** Share target — a share of text, images or files lands in the composer, built on a `ComposerRequest` seam the three existing pickers were moved onto first, so the door is one caller among five rather than a path of its own. Reasoning in ARCH §9, Stage 11. **The Quick Settings tile split out as `P11.2`**: it is the stage's other half, not this one's
  - [x] **M11.0** The doc stops promising what we will not build — ARCH §9's Stage 11 said the share payload survives an unauthenticated launch; it will not (`P11.1`), and the stage's own decisions are recorded in its place. Stage 12 gains the cross-reference it needs: promoting video to first-class media re-routes the share target with it
  - [x] **M11.1** The request exists, and shared text lands in a focused composer — `ComposerRequest` plus a consume-once holder in `AppContainer` that outlives navigation; text appends to the draft (never replaces) with the cursor at the end, and the composer gained the `FocusRequester` it never had. **One glass-found gap, and it was the seam's own**: the activity is `singleTask`, so a share arriving while the menu or an app screen was on top resumed *that* — the text landed and the composer never did. The nav host now routes a waiting request to the chat, which is also what makes an in-app producer work at all, so the fix belonged to the mechanism rather than to share. Two guards the focus needs and the words do not: no voice take running, and a frame's wait for the field's first layout. `ComposerRequest` carries `text` alone — the other fields arrive with their readers. Independent verify: **LAND**
  - [x] **M11.2** One staging entrance, the three existing pickers moved onto it — **a pure move** (M14.0's rule): the Photo Picker, Camera and Files callbacks now build a `ComposerRequest` and hand it to `ChatViewModel.stage`, which returns one `StagingOutcome` the screen speaks from a single wording. Lifted *unchanged*, the asymmetry included: Files refuses at pick time, media at the preview's send FAB, and both KDocs say that is inherited rather than chosen. `ComposerRequest` gained `attachments` and `landing` here, where they first have readers — **the landing is the producer's, since a SAF-picked image chips while a shared image previews, and the mime type cannot tell them apart**. `partitionSendable` *calls* the existing predicates rather than restating them, so nothing lost its tests and the lift is faithful by construction. **The win beyond tidiness: 10 tests over a refusal ladder that had none**, the oversize message's pluralisation included, because it had been string logic inside a composable. `openMediaPreview` is private now; `addStagedDocuments` stays internal, since four ChatViewModel tests arrange state through it and rewriting tests to suit a refactor is how a pure move stops being one. Independent verify: **LAND**, no findings *(after `M11.1`)*
  - [x] **M11.3** Shared bytes become ours, and files land in the chips — a shared stream's grant is task-scoped and unpersistable, so bytes are copied into `shared_streams/` on receipt; video rides here as a file. **The copy is also the gate**: no-session, the per-message cap, the allowlist and the size cap are all settled from provider metadata before a byte is spent, which is why refusing needs no sweep — nothing was ever kept. Refusals are spoken from `MainActivity`, since the signed-out one lands while onboarding is on screen and the chat is not there to say it. **Proved on glass by the kill test** — force-stop between share and send, and the upload still succeeds, which a dead grant could not have survived. What this slice shipped about *where the bytes then live* was superseded within the hour by `P15.10`; `docs/design/attachments.md` is the current word *(after `M11.2`)*
  - [x] **M11.4** Images land in the preview, with the caption already written — routed through `M11.2`'s applier, so a later change to the preview cannot reach back into the share target. Prose that rode along becomes the **caption** rather than the draft (the draft sits behind a fullscreen preview: the same words would be in two places, and the hidden one is not the one that sends), with the caret at its end for free — `TextFieldState` seeds its selection there. **The bug worth remembering: focus was derived from whether the caption currently held text, not from where the preview came from.** A rotation rebuilds the screen, so it re-fired every time — forcing the keyboard back on a user who had just dismissed it, and stealing focus in a *picker*-opened preview the moment they typed a caption by hand, the one case the code's own comment forbade. Found by review; neither glass nor any test could have failed on it. Now `MediaPreviewState.captionFocusPending`, set once at open and claimed once, with the two cases pinned *(after `M11.3`)*
  - [x] **M11.5** The combinations are honest — **closed with no code, and that is the finding**. The planned mixed-share refusal was decided when a mixture looked like an ordinary path; it is not one. A sender labels a mixed bundle with the fully-wildcard mime type, which matches none of the filters declared here, so Jarvis never appears in that share sheet — checked on the platform. The one case that could still arrive, a bundle mislabelled `image/*` with a document in it, already lands well: `M11.4`'s whole-bundle landing sends it as chips, one message, nothing split or dropped. Building the refusal would have blocked a working send to avoid photos arriving as file chips. ARCH §9 Stage 11 rewritten to say so *(after `M11.4`)*
- [ ] **P11.2** Quick Settings tile — `M11`'s other half, split out when the share target closed rather than holding that item open. **A tile is a sixth producer of the same seam**: a `ComposerRequest` carrying nothing at all, which routes to the chat and focuses the composer exactly as a share does. Reasoning in ARCH §9, Stage 11
- [ ] **P11.1** A share arriving while signed out does not survive process death — text is held in memory and lands after sign-in, a stream is refused at intake; persisting either is what stays deferred. Reasoning in ARCH §9, Stage 11

## Stage 12 — Video playback
- [ ] **M12** Video, end to end — inline player + the attachment-cap story + **video as first-class media on the send path** (in the gallery picker, play button + duration on its preview slide). All three are blocked by the same 50 MB cap, so they land together rather than shipping a picker whose picks mostly fail (§7b); moved here from M4 at the M4.3 replan. Until then video is still sendable via Files/SAF and renders inbound as a file chip
- [ ] **P12.1** Mute a video before sending it

## Stage 13 — Message provenance
- [ ] **M13** Automated vs authored messages — contract field first, then the UI

## Stage 14 — Audio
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

## Stage 15 — Attachments & media
Reasoning for `P15.1`–`P15.5` and `P15.9`: ARCH §9, Stage 15.

- [ ] **P15.1** Widen the attachment mime allowlist — **HEIC puts this on the common photo path**; needs an ARCH §4 amendment, so stop-and-ask
- [ ] **P15.2** A failed message's images stay stacked instead of collapsing into the grid
- [x] **P15.3** Add more pictures from the send preview — a `+` and a camera tile on the strip; an open preview is appended to, never replaced
- [x] **P15.4** The ✕ on a staged image sits off-centre — target placed by hand, press feedback moved back onto the drawn circle with it
- [x] **P15.5** The fullscreen viewer's overlay chrome is too translucent — widened on glass to the close-X and Save; ARCH §9 carries the reasoning
- [ ] **P15.6** In-composer image editor — rotate · crop · draw
- [ ] **P15.7** File preview before send / on receipt
- [ ] **P15.8** A global media gallery across the thread
- [x] **P15.9** Pinch-zoom/pan in the pre-send preview — the gesture base is shared with the gallery rather than copied; also fixes the two-finger freeze
- [x] **P15.11** The preview's caption field does not share the composer's LTR/RTL handling *(found on glass)*
- [x] **P15.12** The gallery's prev/next arrows take no `safeDrawing` inset, so landscape hides one under the cutout *(found on glass)*
- [x] **P15.13** The send preview stacks its chrome instead of overlaying it, so landscape leaves the photo a sliver *(found on glass)*
- [x] **P15.14** A share arriving over an open send preview loses its words, and could send them unseen — one owner per composing surface; invariant in `docs/design/chat.md` *(found on glass, after `P15.3`)*
- [x] **P15.10** The send moves what the app owns instead of copying it — **found while building `M11.3`, and it is a correctness fix rather than thrift**: `discard` releases a failed message's bytes by uploaded id, so a left-behind share copy was unreachable to it and would have orphaned for the life of the install. A staged share now holds a plain path rather than a `FileProvider` URI (nothing hands one out, so `shared_streams` left `file_paths.xml`), which is what makes the move expressible — and the same ownership guard fixed the audio path, where a shared `.ogg` had been stranded after every send. A SAF pick still copies: the app never owned that location. Invariants in `docs/design/attachments.md`

## Stage 16 — Sending & delivery
Reasoning for all three: ARCH §9, Stage 16.

- [ ] **P16.1** A doomed send retries forever and never reaches failed — **a live §7b violation**, and the reason this stage exists
- [ ] **P16.2** Cancel a queued message
- [ ] **P16.3** Upload-failure attribution — which photo failed, and retry on it

## Stage 17 — Chat surface & motion
Reasoning for the five `P17.x`: ARCH §9, Stage 17.

- [x] **M16** The apps drawer — the menu stops being a screen and the apps list moves into a drawer over the chat, so an app is one level from the thread rather than two. Verified on glass. Invariants: **[navigation.md](design/navigation.md), which this bin created**. Filed here rather than under Stage 25 because what it settles is the chat's place in the stack; the grid becoming a list is the consequence. **The bin's plan file is deleted**; the commits are the record
- [ ] **M17** Read/unread, refactored — the read cursor gets an owner, a visit becomes a foreground return, and a tapped notification lands on the thread. **Absorbs `P17.1` and `P17.2`.** Plan: [read-unread.md](plans/read-unread.md)
  - [x] **M17.0** The docs say what is true — `D8` and `push.md` §12 corrected (the tap carries no destination at all, and `singleTask` resumes whichever screen was on top), §6c gained the foreground-return rule and the interactive gate, ARCH §9 gained the bin. Docs only
  - [x] **M17.1** The cursor stops advancing when you are not looking — **closed with nothing built, on an analysis glass later disproved.** The closure argued a lifecycle gate was a no-op because layout freezes while stopped; in fact composition coroutines keep running, and the visibility derivation paired *frozen* layout indices with *live* rows — so a background sync re-pointed the old indices at the new messages and the still-armed collector marked them read in the pocket, exactly the §6c text `M17.0` wrote. ARCH was right and the closure contradicted it unnoticed. The gate ships in `M17.3` as `RESUMED`-scoped collectors; the session rule this line moved there was also needed, but was never the whole fix
  - [x] **M17.2** The read session gets an owner — the landing verdict and the advance guard leave `ChatScreen` for a `ReadSession` of plain Kotlin over plain data, so the policy is reachable from outside a composition and testable at all (12 tests where there were none). A pure move, and **proven on glass against the old build both ways**: the landing, the frozen divider, advance-on-read and the two-stage FAB behave as before, *and* the two known bugs are still exactly as broken — a refactor that quietly fixed one would have been the finding. **The unread predicate did not move** and is `M17.3`'s, which changes what it reads anyway. One inert lifetime change: the advance guard now survives a rotation, which spares a redundant no-op write and nothing else, since the cursor's write is `MAX(lastReadId, :id)`
  - [x] **M17.3** A visit is a foreground return, and the cursor advances only inside one — re-snapshot on every return; whether it *moves* the reader keys on where they left from, not on elapsed time (an elapsed-time model was built, reviewed green, and cut on the owner's argument — a photo pick is not a departure). Answers `P17.2`, absorbs `M17.1`. **The bug took three correct-but-insufficient landing fixes before glass forced the real mechanism**: composition coroutines outlive a stopped activity, and index-paired visibility re-pointed a frozen layout at background-synced rows — read in the pocket, upstream of any landing logic. Fixed by deletion, not guards: visibility collectors exist only while `RESUMED`, and visibility pairs by row key (`resolveVisibleMessages`, pinned by the test that would have caught it). Both original glitches — the stale-divider jump and pocket-read messages — verified dead on glass, seven cases both ways; 32 tests where this logic had none. **The rebuild path is JVM-tested, not glass-proven**: the attempt destroyed its own precondition (a full dev-DB wipe kills the device row, and every recovery resets the epoch the detection compares), and the surgical way to stage it is recorded in the plan
  - [x] **M17.7** Unread is visible from inside an app — the `AppHeader` back affordance carries the count, top-**left** of the arrow (the stem leaves that corner open; the right crowds the title). The badge became `ui/components/UnreadBadge` on its second caller, the cap stated once; the count is collected once at the nav host and threaded as a plain value, so no app screen gained its own reach into chat data. Off-chat liveness rides the tickle's sync by design — SSE stays chat-scoped. Verified on glass
  - [ ] **M17.5** One place that says where the app should go — the three navigation holders become one consume-once intent; a pure move *(after `M17.0`)*
  - [ ] **M17.6** A tapped notification lands on the thread, from any screen — and forces the landing, since a tap is an explicit ask to be moved rather than a passive return (§6c). Deep-link-to-message stays `D8` *(after `M17.5`)*
  - [ ] **M17.4** What notifies is read from the transcript, not from one sync's batch *(with `M17.6` — both need a real push path, so they share one staging trip)*
  - [ ] **M17.8** First-open read behaviour on a fresh box — `P17.1`; **a decision to take with the user before any code**, and may be no-code *(after `M17.3`)*
  - [ ] **M17.9** The app-screen badge enters with motion — 0→n while the screen is up animates; already-nonzero at compose does not; reduced motion just appears *(after `M17.7`, owner request)*
- [ ] **P17.3** Collapse repeated per-minute timestamps
- [ ] **P17.4** Advance-on-read visibility bar — the cursor is eager, never wrong; `M17.2` makes it a one-place change
- [ ] **P17.5** New-message arrival motion
- [ ] **P17.6** Deep fast-fling scroll flicker — root-caused; the fix is Paging placeholders ON, a rework rather than a tweak
- [ ] **P17.8** The thread is empty on a fresh install until a background-and-return *(new)*
- [ ] **P17.7** Confirmation waiting indicator can still flash at the grace boundary — `M5.fix-awaiting-flash` removed it for the common fast-resolve case; a resolution just past the ~250ms grace still flashes briefly. Open, no committed approach
- [ ] **D1** Delete a sent message — edit was scoped alongside it; delete is the ask *(promoted from Deferred)*

## Stage 18 — Composer & commands
Reasoning for the pre-existing two: ARCH §9, Stage 18.

- [ ] **P18.1** Command arguments — **starts with a contract change**, in both repos (§7c); decide the shape first
- [ ] **P18.2** Composer basic formatting — bullets and numbering
- [ ] **P18.3** Highlight `/commands` in the composer
- [ ] **P18.4** `@`-mention people — may let the agent register contacts the way it registers commands
- [ ] **D21** Save composer draft state in the background — `SavedStateHandle` already covers survival while in recents; the work is true cross-reboot persistence *(promoted from Deferred)*

## Stage 19 — Markdown rendering
Reasoning for all of these: ARCH §9, Stage 19.

- [x] **P19.1a** Bare autolinks — and `mailto:` into the link-scheme allowlist
- [ ] **P19.1b** Extended markdown coverage — thematic breaks · task lists · indented code
- [ ] **P19.2** Syntax highlighting in fenced code — **needs a new dependency or a hand-rolled tokenizer**, so stop-and-ask
- [ ] **P19.3** Inline-code chip — rounded, padded, drawn rather than a `SpanStyle` background

## Stage 20 — Selection & sharing
- [ ] **P20.1** A disabled selection action says nothing about why — reasoning in ARCH §9, Stage 20; decide the surface before the copy

## Stage 21 — Blocks & widgets
Reasoning for all three: ARCH §9, Stage 21. The envelope, the action endpoint, the resolution path and the
unknown-kind chip all ship in MVP — these are the renderers MVP accepts on the wire but does not draw.

- [ ] **P21.1** The `card` renderer — pairs with **B4**, the producer that would first send one *(Track B, Stage 8)*
- [ ] **P21.2** The `buttons` renderer — the affordance; the resolution path ships with `confirmation`
- [ ] **P21.3** The `form` renderer — **starts with the field taxonomy**, a contract decision; brings `values` on the action and local drafts

## Stage 22 — Hub reliability
- [ ] **P22.1** An intermittent hang, ~1 run in 20 of `test_fake_agent.py` never finishes — reasoning in ARCH §9, Stage 22
- [ ] **P22.2** Serving an attachment whose row exists but whose file is gone raises an unhandled `RuntimeError` (→ 500) rather than a clean 404 — the fetch path trusts `storage_path` points at a real file. Reachable only via a data-integrity break (a moved/deleted file under a live row); surfaced on glass during A7.4b when a stale dev-hub row pointed at an old checkout path
- [ ] **P22.3** `test_concurrent_boot_applies_a_migration_exactly_once` is intermittently red with `database is locked` — measured ~2 in 8 on a baseline commit, so it is **not** a regression. Reasoning in ARCH §9, Stage 22
- [ ] **P22.4** One-shot DB writes are not cancellation-safe — a candidate, not a confirmed defect: whether the codebase-wide bar should rise to `get_updates`'s wrapper is the question. Reasoning in ARCH §9, Stage 22

## Stage 23 — Future surfaces *(large, not yet scoped)*

A bin for big bets that don't fit an existing surface. Each is a one-line intent, not a plan, and
several lean heavily on Track B (the agent side).

- [ ] **P23.1** A wearOS complementary app
- [ ] **P23.2** Topic threads / sub-channels — branching a topic with the agent; **needs major agent-side support**
- [ ] **P23.5** Scheduled messages
- [ ] **P23.6** Folders / tags — likely an app, sharing the starred-messages surface (`M6`)
- [ ] **P23.7** Location sharing
- [ ] **P23.8** Live conversation — real-time voice with Jarvis; needs a separate bidirectional transport (WebSocket/WebRTC + a foreground service), nothing in v1 forecloses it

## Stage 24 — AI features
Features driven by a model rather than a fixed rule — reply/compose assistance and the Android
Gemini integration. Each is a one-line intent; several depend on Gemini-side capabilities we don't control.

- [ ] **P24.1** Smart reply chips
- [ ] **P24.2** Draft auto-complete + expansion
- [ ] **P24.3** Let the Android Gemini assistant drive the jarvis app
- [ ] **P24.4** Let Gemini summarise notifications — may be a Gemini-side feature; unclear whether it needs opt-in

## Stage 25 — Apps
Reasoning for the bin and for `P25.1`–`P25.4`: ARCH §9, Stage 25. Invariants: `docs/design/apps.md`.

- [x] **A6** Apps registry + query relay — the hub half
  - [x] **A6.1** The registry — in memory on `app.state`, no table
  - [x] **A6.2** The query relay — park, enqueue `app_query`, return what `/results` brings
- [x] **M8** Apps section + first app views — the client half
  - [x] **M8.0** The seven app icons + the extraction script
  - [x] **M8.1** The icon grid in the menu panel body *(superseded by `M16`)*
  - [x] **M8.2** Edit mode — long-press, drag to rearrange, order client-local *(the mode is gone in `M16`; the rearrange survives)*
  - [x] **M8.3** The memory app — directory listing + markdown detail
  - [x] **M8.4** Memory app polish — real glyphs, compact pinned tiles, in-picker folder browsing
- [x] **B6** Agent answers `app_query` *(Track B)*
  - [x] **B6.1** Declare a manifest, and re-declare on reconnect
  - [x] **B6.2** `app_query` on its own consumer, below the LLM — apps never delay chat, proven on glass
  - [x] **B6.3** Memory `list`/`read` as structured JSON, inside the sandbox
- [x] **M14** The travel app — the second app on the grid, read-only over `GET tile`. Reasoning in ARCH §9, Stage 25; **the invariants that outlived the bin are in [apps.md](design/apps.md), under *The travel app, as the second one*** — `item_type` decides content while `role` decides placement; what has no moment is the day's frame rather than a slot; one card serves both tabs because the timeline wraps it rather than containing it; and a null category draws no chip though the wishlist still files the place. **The bin's plan file is deleted** — the commits are the record, which is what that file said of itself on its first line. **A parallel design track ran alongside every slice**, its gaps enumerated in that same deleted file: the mock drew one populated trip mid-flight and none of the states the payload can produce, so each unmocked state was designed before the slice that drew it. `M14.9` left the bin rather than closing with it, and took the undesigned “now” line along as part of itself
  - [x] **M14.0** Shared app chrome, before travel needs it — the loading / didn't-answer / error notices **and `CompactPill`** lifted out of memory into `ui/apps/`, with both memory screens migrated onto them. Two callers is the evidence; it also deletes a privately duplicated `Centred`, and travel inherits the pill's already-correct 48 dp box + moved-ripple rather than rewriting it
  - [x] **M14.1** The tile appears and the trip is real — the catalog entry, the DTO, the trip card, **the three failure states** (from `M14.0`'s shared notices, so the first screen can already fail honestly), and **`fake_agent`'s travel fixture**, without which no later slice can be verified locally *(after `M14.0`)*
  - [x] **M14.2** The view switch, the date strip, and the day ordered as a schedule — rows deliberately minimal, so the ordering is provable before any card exists. **A compact toggle rather than segmented tabs**, and it is `M14.0`'s shared chrome, not travel's *(after `M14.1`)*
  - [x] **M14.3** The place card — the card **both tabs use**, built once, plus the category icon and the role-driven time column *(after `M14.2`)*
  - [x] **M14.4** The Maps action — the only action a card gets *(after `M14.3`)*
  - [x] **M14.4b** The card that runs off the day — an arrival loses its top border and fades in from above, a departure loses its bottom and fades out below, so a journey across midnight reads as one thing crossing two days. **Glass-found and previously unassigned**: it fell between `M14.5`'s content variants and `M14.6`'s frame and belonged to neither *(after `M14.4`)*
  - [x] **M14.5** The transit and note cards — content variants inside the one card; branching on `item_type` only, which is the proof it stayed separate from `role`. **The note gained a container and a glyph mid-slice** (note-container mock, `1c`+`1d`): a filled paper slip when the card *is* the note, an outline of the same frame when the note sits inside an ordinary card *(after `M14.3`)*
  - [x] **M14.6** The day's pinned frame — a stay **and an all-day event** are the day's frame, never slots; the same argument moves both. **Redesigned wholesale by the frame-library mock**: one row model over four contents, and a **handover is one row split in two** rather than two rows, since a day where one bed ends and another begins is one event *(after `M14.3`)*
  - [x] **M14.7** The wishlist tab — one list narrowed by category in place, reusing `M14.3`'s card unchanged. **The mock's two-hop bucket grid is not built**: it was drawn for a pile spanning three trips, and ours arrives scoped to one. **The mock caught up mid-slice** — it now draws the filter strip and new empty copy, settling the wishlist's two open design questions — its filter strip and its empty copy — from the design rather than from our reading of them *(after `M14.3`, `M14.4`)*
  - [x] **M14.8** The two states only travel has — no trip, and undated. **Loading/timeout/error ship in `M14.1`**, so no slice ever draws a screen that blanks while the relay is silent. **A third empty state was designed and then disproved mid-slice**: the agent's `day_span` never consults `position`, so a finished trip returns its full history and only an undated trip can arrive dayless — which also corrected a `fake_agent` fixture that had been claiming otherwise *(after `M14.2`)*
  - [x] **M14.10** Untimed items — the `N more` pill and its drawer, landing together. Supersedes "untimed sort last": an item with no time is not late in the day, it is not on the clock. **The drawer's shell went to `ui/components/` on its first caller** — an owner's call, against the second-caller rule the rest of the bin held to, because scrim/sheet/handle/heading is a whole-app widget rather than travel vocabulary. **The mock's smaller drawer row is not built**: the card is reused unchanged, since the timeline supplies the time column *around* it and a drawer card is therefore already missing nothing *(after `M14.3`)*
  - [x] **M14.11** The wishlist's city axis — **a tab row above the chip row, both visible**, which is the mock's answer and not this line's original one: a switching single row was the plan's own guess at avoiding two *chip* rows, and a tab rail is a lighter weight that avoids it without hiding either axis. **Pulled up from `P25.18`**, and its design gate was settled from the mock and then twice corrected on glass: the mock's row leads with `Anywhere` and has **no all-cities tab at all**, so nothing showed the whole list — `All` now leads and `Anywhere` moved to the tail; and the rail's trigger is **two tabs that narrow differently**, not two cities, since one city beside placeless saves is three lists and a city count would have stranded them. **The tab rail went to `ui/components/` on its first caller**, which is the kind-not-count rule the same day it was written down *(after `M14.7`)*. **Three facts to start from, established rather than assumed:** `TravelWishlistItemDto` **does not carry `city`** at all, nothing having read it; `city` is **null on every wishlist item of the `before` fixture**, which is Lisbon & Porto — the multi-city destination the axis exists for; and agent-side it is `COALESCE(w.city, p.city)`, where the destination a place is filed under is *deliberately* never guessed from Google's city because Google reports a Tokyo ward rather than the city. **The density question is now answered from the agent's source rather than from staging**: nothing back-fills `wishlist.city` and the travel skill never tells the agent to set it, so the axis draws Google's value — right on a country destination of distinct cities (`Lisboa`, `Porto`), wrong on a big-city one, where wards become several tabs for one city. **Accepted by the owner**, the remedy being an instruction to the agent rather than a client change. Reasoning in ARCH §9, Stage 25
  - [x] **M14.12** Day tags in the frame — a day-level label ("beach", "rest day") as chips inside the pinned frame, above its rows, each opening its description on tap. **The mock's T3, chosen over three alternatives**, and the reason is scale: a tag is the one thing the frame can hold several of, and chips are the only placement that wraps without costing a line of chrome per tag. **The agent ships first, and that is the wire rather than a preference** — `days[].tags` is new on `jarvis-agent`'s `feat/travel-day-tags`, and since that branch first sent bare strings where the client declares objects, the two shapes cannot overlap in time: a client shipped early fails to parse the *whole* tile. `fake_agent` is what makes the slice buildable before then. **The branch's review is what set the payload's shape**: `{entry_id, title, notes}` rather than a bare name, since a name alone cannot be tapped, cannot carry its description, and cannot tell one tag spanning three days from three sharing a name — and it closed a hole where `update` could convert a place-backed row into a titleless tag, which reached the wire as `tags: [null]` and would have failed the parse. **One scrolling line rather than a wrapping block**, reusing `TravelChipStrip` as its third caller — wrapping spent a whole 48 dp line per overflow, so six tags cost ~144 dp of fixed chrome before a booking appeared, where scrolling costs 48 dp for any number. **Every chip answers the press, including one with no description**, which spends the tap closing whatever was open: both of those reverse calls made earlier in the slice, the second on a §7b reading that inverted on glass — chips read as a set, so one *refusing* the touch reads as broken rather than as empty, and the honesty problem moves rather than disappearing. A description-less tag is still never drawn selected, since selected means *this is the description you are reading*. **The frame now draws for tags alone**, which is the commonest tag case rather than an edge one *(after `M14.6`)*
- [x] **B8** Agent answers travel `tile` *(Track B)* — **shipped ahead of this bin**: `travel` is declared in the manifest and `GET tile` answers today, which is why `M14.1` can open against the real agent from its first slice
- [x] **M15** The fitness app — the third app on the grid, read-only over five `GET` entries (`dashboard`, `history`, `session`, `exercises`, `exercise_log`). Verified on glass. Reasoning in ARCH §9, Stage 25. **Built on `travel` rather than `main`**, because the shared scaffolding it needs (`SegmentedSwitch`, `AppNotice`, `AppPill`, the new theme tokens) is `M14`'s and unmerged — so `M15` merges after `M14` does. **The first app that cost the apps surface nothing**: a folder plus one line in `AppCatalog`, no navigation entry, no `when` branch, and `ic_app_fitness.webp` was already in the tree from `M8.0`
  - [x] **M15.0** The app exists and answers — the catalog entry, the DTO, and the four outcome states from `M14.0`'s shared chrome, so the first screen already fails honestly
  - [x] **M15.1** The stats card — one grid over all training, a row per plan beside it. **The grid reads the dashboard's own `marks`/`total_year`, not the plans'**: a per-plan card was built first, then the mock's combined strip restored on the owner's call, and then the summing itself proved structurally wrong — a session on a stopped plan or on no plan appears in no plan's array, so no amount of summing reaches it. **The client briefly ran ahead of the merged agent here**, reading a series that existed only on an agent branch — caught by review rather than by anything failing, since the DTO defaults absorb absent keys and the grid would simply have rendered as nothing. Both sides are now on `main`; see `B10`. Columns are the real calendar months each `week_start` falls in *(after `M15.0`)*
  - [x] **M15.2** Upcoming — the booked-class list. **No registration status and no attending friends**, because the payload carries neither and the agent's plan lists both as designed-ahead-of-the-backend; a WOD Arbox has not posted yet reads as "Not posted yet" rather than blank *(after `M15.0`)*
  - [x] **M15.3** History, the Workouts tab — `SegmentedSwitch` reused unchanged, and paging on the agent's `next_before` **cursor**, so a session logged between two pages cannot shift the second. `summary` is drawn whole: the agent resolved it, and there is no title to pair it with *(after `M15.0`)*
  - [x] **M15.4** The Exercises tab — a browse step (`exercises`) with the log fetched per exercise on open (`exercise_log`), mirroring memory's `list`/`read` split. **The search field landed in `ui/components/` as shared**: it is the second filter-a-visible-list control in the app, and `JarvisTextField` is onboarding's labelled *form* field — a different job, not a different skin. **PB is derived client-side** from the heaviest weight, since the agent computes none *(after `M15.3`)*
  - [x] **M15.5** The states the mock does not draw — no plans, no upcoming, no history, no lifts at all, and the whole tile empty. **"No lifts logged" and "no lift matched your search" are kept apart**, since collapsing them tells a first-time reader their search failed *(after `M15.4`)*
  - [x] **M15.7** What the payload carries and the mock never drew — a field-by-field audit against the real contract, after the mock had been followed closely enough to hide the gaps. **Five fields were arriving and being discarded**: `source` (Arbox vs logged by hand — the mock *did* show it, and it went out with the friends line), `last_logged_at` (without which the browse list's newest-used-first order reads as arbitrary), `cardio.notes` (a run's own note, a different column from the session's, and one of the two was being lost), `prehab_notes` (the flag said it happened and threw away what), and `plan_id` (which plan a session counted toward). **`tracking_mode` was cut instead of drawn** — nothing branches on it, and the case it distinguishes is already told by a null target. **The sheet also read none of the answer's own `status`/`scheduled_time`**, taking them from the tapped row and never reconciling, so a class resolved between the list load and the tap kept insisting on the stale value
  - [x] **M15.8**–**M15.17** What glass found after the slices closed, all of it the stats card: the combined grid, the year read from the agent rather than summed from plans, the card sized from the chart, a scrollbar in place of the bottom fade, and the tagline held in the top bar. Plus three fields cut for having no reader, and `SearchField` raised to the 48dp bar
  - [x] **M15.6** The session sheet — `session` behind a tap on any upcoming or history card, in **`M14.10`'s `BottomDrawer`**, rebased onto rather than rebuilt. **One response shape, not two**: a class that has not happened returns the same object with everything unlogged, which is how *nothing logged yet* is told from *logged, nothing recorded* — so nothing branches on "upcoming". The heading is carried from the tapped row rather than the answer, so the drawer names the session before the payload lands instead of blanking and jumping *(after `M15.5`, rebased onto `M14.10`)*
- [x] **B9** Agent declares `fitness` and answers its five entries *(Track B)* — **merged to `jarvis-agent`'s `main`** and registered in `gateway/apps/specs.py`. So `M15` had a contract to *read* rather than propose, and `docs/plans/archive/FITNESS_APP_PLAN.md` in that repo is its source of truth
- [x] **B10** Agent carries the plan-independent year, and the two streak corrections *(Track B)* — **merged to `jarvis-agent`'s `main` and deployed to prod.** `dashboard` returns top-level `total_year`/`marks` counting all completed training (`P25.35`); the streak counts back from *last* week, so an unfinished week no longer reads as a broken run; and each week is judged against the target **in force during that week**, via a new `plan_target_history` table — the durable fix rather than freezing a number at the moment a goal changes, so raising a goal never rewrites whether an elapsed week counted. **This was `M15`'s one hard gate and it is gone**
- [ ] **P25.3** An apps response cache — **trigger is a measurement, and it was never taken**; take it on staging before building anything
- [x] **P25.19** A better shared app-state notice — **two changes in `ui/apps/`, both inherited by every app**: a wait with nothing behind it takes the whole area below the header instead of the chrome of a listing that never came — **failures on arrival included, since the argument is the same** — and the waiting glyph is now chat's Orbit Core rather than a second, unrelated spinner. **Not `P25.8`**, which is memory's skeleton-rows idea and cannot be shared
- [ ] **P25.5** Hide an app from the grid — needs a place to un-hide from, so it is a surface of its own, not a flag on `M8.2`'s drag; reasoning in ARCH §9, Stage 25

**Travel app enhancements** *(planned, not now — `M14` ships the read-only screen)*
**Six of these are one unbuilt mechanism wearing six different buttons**: travel's entry is a `GET`, so each is either a write (`P25.2`) or a sentence pushed into the composer (`P25.10`). **The mock draws all six and the build ships none** — a button that opens chat without the pre-fill is §7b's lie in miniature, so each affected screen must read as complete with the button removed. Reasoning in ARCH §9, Stage 25.
- [ ] **P25.12** Schedule a wishlist place into the trip — the mock's **Schedule to trip**; a write, so it needs `P25.2`'s POST entry first
- [ ] **P25.13** Modify an itinerary item from its card — the mock's **Modify in chat**. **A day tag is this same item with nowhere to put the button, and not a seventh one**: agent-side a tag is an ordinary itinerary row that `reschedule`, `update` and `remove` already handle through their generic paths, so nothing new is needed *behind* the control. What is new is only *where it hangs* — a tag has no card, its chip is ~22 dp, and its description slip sits in a frame that is capped fixed chrome, so none of the three surfaces has room the way a card does. `M14.12` carries `entry_id` into the DTO precisely so this stays reachable
- [ ] **P25.14** "Add something" on an empty day — the empty day is **designed with it and ships without it**
- [ ] **P25.15** "Find stays" on a day with no lodging — and **whether the "No stay booked" placeholder should exist at all**: an empty lodging list can mean staying with friends, not a gap
- [ ] **P25.16** "Set a time in chat" on an untimed item — the family's most defensible member, since the drawer's items are defined by the thing it would fix
- [ ] **P25.26** "Plan a trip" on the no-trip screen — the mock's only control there, and **the state ships without it**: `M14.8` gives the panel a subtitle, which is the weight the button was carrying. The one member of this family that would be the *first* thing on its screen rather than an addition to it
- [x] **P25.28** The trip's month view — **shipped in three slices** as the mock's **W2**: the trip's weeks as columns with Sunday–Saturday down the side, reached from a mark pinned to the date strip, each cell carrying the bed, a tag and the day's stops, and a tap opening that day in a sheet that steps back into the itinerary. **The invariants that outlived the bin are in [apps.md](design/apps.md)** — a lens over one tile rather than a pushed destination; one derivation of a date's bed, shared with the day frame; a grid that pages the trip's own weeks because `tile` carries no other month; and why the cell shows one tag and the pinned mark no word. **The bin's plan file is deleted** — the commits are the record. **This line's own opening claim was overturned before any code**: it said the cells carry *only the bed and the day's tags, no stops, no times*, written while the mock's five turns were still open, and W2 carries both. Mock: `Jarvis Travel - Month Overview.dc.html`. **Filed on `M14.12`'s back**, since tags are half of what it draws. **No agent work was implied and none was done**: every field it draws was on the wire already, which is what let the whole bin stay client-side
- [ ] **P25.37** The overview's page resets on rotation — ***review-found, not glass-found***: the visible page is `rememberSaveable`d on the **page count**, and rotating changes how many columns fit, so a trip long enough to page returns to its default page rather than the weeks you had walked to. **Only reachable at three or more week columns**, which is why the bin's own glass checks never met it — the fixture and the trip they ran against both fit two. **The reset is deliberate and the key is what is wrong**: a raw page index names different weeks at a different column count — page 1 is weeks 3–4 at two columns and weeks 5–8 at four — so carrying the number across would show the wrong part of the trip, which is worse than starting over. **Anchoring on the first visible week was built and reverted, and that is the part worth not repeating**: it stops the reset but not the drift, because a page's first week is a *boundary* and boundaries move with the column count. Rotate while anchored on the last week and that week lands mid-page; page from there and the anchor is retaken from a different alignment, so each rotate-page-rotate cycle walks backwards through the trip. **Glass-found on a seven-week trip**, which is also the first thing to test any future attempt against. **The remedy that removes the class is a sliding window** — hold the leftmost week rather than a page, so the anchored week is always leftmost at any column count and there are no boundaries to realign to. **Deferred by the owner**: a window that slides by a screenful reads as odd screens rather than pages, and a screen with room for more columns should be filling them. Filed at `P25.28`'s close, where its own plan file had claimed the page survives rotation
- [ ] **P25.17** Rank the wishlist by `priority` — **blocked on a question, not on effort**: sorting by it is only honest if it is the owner's own ranking rather than something inferred. `M14.7` orders by title; the field is not carried
- [ ] **M14.9** Time grounding — the resume refresh and the "now" line. **Keeps its bin name though it now lives here**, so that every pointer already aimed at it — ARCH §10's, `P25.25`'s, the bin plan's — stays true rather than being chased across three docs *(moved here from the bin)*. **Parked with no decisions taken on any part of it**, including the half that looked easy. **Three facts established before it was parked**, so whoever picks it up does not re-derive them: *the payload-driven half is already shipped* — the travel screen reads no device clock anywhere, so "in X days" and which day is today need nothing; *the refresh cannot reuse `load()`*, which flips to `Loading` and would blank the trip and lose the chosen tab on every resume, so a silent path is a prerequisite rather than a refinement; and *the "now" line needs `TravelTripDto` to grow a `timezone`*, a field nothing has ever read, on top of **the “now” line itself being undesigned**: a marker showing where in the day you currently are, drawn between rows and only ever on the day that `is_today`, still needing its form chosen and its behaviour at the ends decided — before the first item, after the last, and on a day whose items are all untimed and so offer no clock positions to sit between. The one question it dies on is what a **failed** silent refresh does to a screen already showing a trip

- [ ] **P25.24** The transit route's arrow still sits low — *glass-found, and deliberately parked rather than chased*. Folding origin, arrow and destination into one text run fixed the gross drop (as three `Text`s, a substituted font's metrics centred the arrow below the words), but it still reads low beside the place names: `→` is absent from the monospace face, so whichever face supplies it draws it on that face's own idea of the mid-line, which a shared baseline cannot correct. **Two candidate remedies, and choosing between them is the item**: a `baselineShift` on the span, which is a hand-tuned number that may not hold across device fonts, or a vector glyph in `res/drawable` like every other travel mark — exact, but it costs the two ends their independent ellipsis. Reasoning in ARCH §9, Stage 25

- [ ] **P25.25** Grey out an itinerary item the clock has passed — **blocked on `M14.9`, not on effort**: nothing here knows *now* until that slice converts the device clock through `trip.timezone`, and a past-item rule run on the device's own zone is wrong exactly when it is read, which is abroad. **Two questions are the item.** *What counts as passed* — an item with both times is behind its `end_time`, but one with only a start is not past at 20:05 because dinner was 20:00, so it needs a grace period nobody has chosen. And *where the rule applies* — on today it narrows a single day, but on any earlier day every item qualifies, and a wholly grey timeline reads as failed-to-load rather than finished. **The honesty risk is the real constraint (§7b)**: itinerary rows carry **no completion state** — `done_at` exists on the wishlist and nowhere else — so grey can only ever mean *the clock is past this*, never *you did it*, and a treatment that reads as "done" would have the app claiming something it cannot know. Reasoning in ARCH §9, Stage 25

**Fitness app enhancements** *(planned, not now — `M15` ships the read-only screen)*
**The first two are the same unbuilt mechanisms as travel's family**, wearing fitness's labels: the entry is a `GET`, so one is a write (`P25.2`) and one is a composer pre-fill (`P25.10`). The mock draws all three buttons and the build ships none. **The last two are client work blocked on the payload**, not on effort. Reasoning in ARCH §9, Stage 25.
- [ ] **P25.36** Cancel a class registration — the mock's **Cancel registration**, its confirm step and its toast. **Not simply `P25.2`**: every write filed so far edits something Jarvis owns, and this one reaches a third-party booking system and frees a spot someone else can take, so the confirm step is load-bearing in a way a memory edit's is not
- [ ] **P25.29** The fitness composer pre-fills — the header **Ask**, and **Ask Jarvis to modify / about this** on a session. `P25.10`'s mechanism; two entry points, one sentence pushed into the composer
- [ ] **P25.31** Show a workout's title instead of its summary — **blocked on the payload, and the reason is visible on glass**: `history` carries no title, so `summary` is the whole row, and because the agent derives `summary` as `wod_result` → `notes` → the posted WOD, tapping a row headed *"18:24 Rx"* opens a sheet whose Result block reads *"18:24 Rx"*. The detail earns nothing at its top. Needs `P25.33` first, and a decision about who writes the title — the gym's posted name, the agent's own summarisation, or the owner
- [ ] **P25.32** Show a personal best on the collapsed exercise row — **blocked on `P25.34`**. Today the best is derived from `exercise_log`, which is one relay round trip *per exercise*, so it can only be drawn once a row is expanded. **It should probably replace `log_count` rather than join it**: "3 entries" says how much has been logged, "140 kg" says how it is going, and the row has space for one number

**Fitness contract refinements** *(Track B — the payload's shape, not the client's drawing of it)*
**No client work reaches these**: each is a fact the payload cannot carry or carries in only one place. Reasoning in ARCH §9, Stage 25.
- [ ] **P25.30** Carry `source` on `history` and `session`, not `dashboard.upcoming` alone — the column is on every `workouts` row and only one of the three queries selects it, so **the same class says "Arbox" today while it is booked and says nothing next week once it is logged**. Nothing changed in the database; the client stopped being told. Two words of SQL, and no client change — the sheet already draws `source` wherever it is given one. **Client workarounds were considered and rejected**: caching it from an upcoming row makes provenance appear on some history rows and not others depending on when the app was last open, and inferring it from `session_type` prints a guess as a fact
- [ ] **P25.33** A `title` column on `workouts` — the storage `P25.31` waits on. Whoever picks it up also decides who writes it
- [ ] **P25.34** Carry a best weight on the `exercises` entry — the payload `P25.32` waits on. The entry returns `exercise_name`, `last_logged_at` and `log_count` only, and the best is exactly the number a browse list is scanned for
- [x] **P25.35** Count the year over all training, not over active plans *(agent-side, on `B10`'s branch)* — **`total_year` and the grid both count `WHERE plan_id = ? AND status = 'completed'` across `active` plans only**, so a class with a null `plan_id` (which the payload explicitly permits), a session still sitting at `scheduled` because attendance was never resolved, and *every session of a paused or completed plan* are all missing from it. **History filters differently** — `completed`/`missed`, no plan filter — so the list on that same screen can visibly hold more sessions than the total above it claims. Fixed by a plan-independent weekly series and total on `dashboard` (`B10`); the client consumes it directly and combines nothing

**Travel contract refinements** *(Track B — the payload's shape, not the client's drawing of it)*
**None is a screen**: each is a state the payload can express or a fact it cannot carry, and no client work reaches any of them. Reasoning in ARCH §9, Stage 25.
- [ ] **P25.22** A transit leg carries both endpoints or neither — **the client is guarding a state the payload should not express.** `from_location` and `to_location` are independently nullable, so a half route is legal; `M14.5` draws whichever endpoint it has, with no dangling arrow
- [ ] **P25.23** The wishlist's hidden-saves count — the mock's *"N saves for Rome stay hidden"*, which **no client work can reach**: the payload carries only the current trip's wishlist, so the count does not exist on this side at all. Recorded here because `M14`'s plan file is deleted at its close and this would go with it
- [ ] **P25.27** Saved places outlive the trip they were saved for — the mock's `SAVED PLACES` list on the no-trip screen, grouped by city. **Sibling of `P25.23`, and unreachable for the same reason stated outright in the agent's source**: the wishlist is selected `WHERE w.destination_id = ?`, so a trip-less answer has no destination to hang saves off and returns `wishlist: []`. The design assumed a wishlist that spans trips; the payload has one that belongs to a destination

**Memory app enhancements** *(the app exists now; these are what using it asked for)*
- [x] **P25.11** Select and copy text in the file reader — both views
- [x] **P25.20** The app footer tip — **cut, not moved.** It was first pinned to the screen's bottom edge, which fixed a short folder pulling it up under the last row where it read as a remark about that row; on glass the standing band of text turned out to be the objection rather than its position, so the line went from **both** apps and `footer` left `AppCatalogEntry` and `AppScreenArgs` with it — a field nothing reads is not carried
- [ ] **P25.21** The picker header jumps when you enter a folder — *glass-found*. `PickerHeader` draws the `‹ All files` pill only below the root, so crossing that boundary moves the header twice: the label shifts right by the pill's width, and the row grows from the label's own height to the pill's 48 dp touch target, taking the divider and the whole listing down with it. **The 48 dp is not the bug** — that is the touch-target rule working — so the fix reserves the space at the root rather than shrinking the control
- [ ] **P25.1** Search inside the memory app — *moved here from the bin's top level; it was always about this app*
- [ ] **P25.2** A POST entry point — editing memory from the app; brings the `SOUL.md` write-confirmation rules with it. **This is "let me edit my memory"** — the hard half is agent-side, and the item already carries it *(moved here)*
- [ ] **P25.8** A loading state better than a bare spinner. **The remedy is deliberately not chosen here** — skeleton rows and keeping the previous listing under a refresh hint are both plausible, and which reads better is a judgement to make against the screen rather than in a checklist
- [ ] **P25.9** Choose which files are pinned, rather than taking this build's list. **Sibling of `P25.5`** (hiding an app): both are the owner overriding a client-side default, both need somewhere to *un*-choose from, and both ask whether the choice is client-local like the app order or deserves to outlive a reinstall. Whoever builds one should read the other
- [ ] **P25.10** Send context from an app into the chat composer — the design's **Ask** button and *discuss this selected text* are two entry points to one mechanism, so they are one item. Built apart they would become two ways to start a sentence from an app, with two answers to what happens when a turn is already running
- [ ] **P25.6** `heartbeat_state.json` is not served usably — **agent-side**, so no pinned card appears for it. The client already refuses to draw a card for a file the listing does not carry, which is why this shows up as an absence rather than a broken tile *(Track B)*
- [ ] **P25.7** A full breadcrumb trail in the memory picker — every ancestor tappable. `M8.4` ships the mock's back-pill instead, which is enough at two levels; **trigger is the tree getting deeper**, reasoning in ARCH §9, Stage 25

- [ ] **P25.4** A `too_large` error code — an oversized memory file currently answers `invalid_request`/422, which is the least-wrong code in a closed set of two. **Trigger: the day it actually fires**; reasoning in ARCH §9, Stage 25

---

# ═══ DEFERRED ═══

**Not planned** (architecture §10): these may never be built, and a box here is not a commitment. It exists so the deferred list can be reviewed in one pass alongside the planned work, and so an item that *is* picked up has somewhere to be ticked.

**The reasoning, the trade accepted, and any revisit trigger live in ARCH §10 — one entry per code, mirrored here by code, never by position.** Codes are append-only; a new deferred item gets the next `D<n>` in both places.

- [ ] **D2** Search match-stepping arrows
- [ ] **D3** `GET /v1/messages?around_id=`
- [ ] **D4** Per-device server-side read cursor
- [ ] **D5** Client-side action outbox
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
- [ ] **D22** Network-state banners — dropped, not deferred-with-intent
- [ ] **D23** Hide-previews setting — MVP notifications show content on the lock screen
- [ ] **D24** A `system` notification channel
- [ ] **D25** Voice-note waveform on a received note — wire-carried; cross-referenced with P14.9
- [ ] **D26** A scroll indicator for the composer's staged-file row
- [ ] **D27** Block the same attachment twice on one message
- [ ] **D28** Real file-type icons — blocked on a dependency
- [ ] **D29** Any control over auto-downloading inbound media
- [ ] **D30** The `+` command sheet — the browsable twin of the `/` menu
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

The bars themselves are defined in the archived [JARVIS_APP_IMPL.md](archive/JARVIS_APP_IMPL.md) (*Standing quality bars*, and each phase's *Verify*). These are just the boxes.

- [ ] Hub: contract tests green
- [ ] Android: demoed against `fake_agent.py` before the real stack
- [ ] Android: quality bars held — theme tokens · `sp` typography · 48 dp targets · landscape · StrictMode
- [ ] Track B phases: Telegram regression + gateway conformance review before merge
