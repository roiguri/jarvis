# M-push — slice plan

FCM data-tickle → background sync → local notification. The **last MVP milestone**. The
authority for *look and copy* is the design brief `Jarvis Notifications.dc.html` (claude.ai
design project "Jarvis Android app design brief"); the build spec is `IMPL §M-push`; the
hub-side invariants it stands on are `docs/design/push.md`. Where the design and `IMPL §M-push`
disagree, the design wins on rendering and **slice zero reconciles the doc** (`CLAUDE.md`).

## Scope, as ruled with the user

- **Plain notification, not MessagingStyle** (design DECISION): `BigTextStyle` expand,
  `BigPictureStyle` for an image, and OS-bundled grouping on the shared group key (the design's
  `InboxStyle` summary was cut — see slice 6). MessagingStyle is where inline reply lands later
  (M10) — strings survive that move, assembly does not.
- **Confirmation shade action-buttons → DEFERRED to M10.** A confirmation still *renders*
  (its subject as the title, `Jarvis needs your confirmation` as the body) and tap-opens the
  chat; it carries **no** answer buttons. The BroadcastReceiver + `POST /v1/actions`-from-the-shade
  ride with M10's inline-reply work.
- **`BigPictureStyle` image preview → IN.** Best-effort bitmap; degrades to the body line.
- Four things `IMPL §M-push` already names ship too: `POST_NOTIFICATIONS` (after sign-in),
  one `messages` channel, grouping, in-app suppression. Notifications **never write read
  state** (§6c); tap opens the chat at its normal position — the **oldest unread** (deep links deferred, D8);
  `VISIBILITY_PUBLIC` on the lock screen (hide-previews deferred, §10).

## Two icons, per the model confirmed with the user

The status-bar/header **small icon** is a flat alpha silhouette Android tints one colour, so
it cannot be the detailed mark — it is a **silhouette traced from the Jarvis mark's head**
(produced via claude design, glass-approved before it lands). The **large icon** is the
**full-colour mark** (the launcher asset), where detail is allowed. Accent `#5B7893` tints the
small icon + app label only.

## Decisions

- **`google-services.json` and CI** (slice 1) — **settled: GitHub Actions secret.** The file is
  gitignored (project id/number + a package-restricted key — a project-identifier rule); CI
  writes it from a secret so `assembleDebug` is green and it never enters git. Still
  **plan-and-ask before applying** the mechanics (`CLAUDE.md`, it touches CI + a secret).
- **`POST_NOTIFICATIONS` placement** (slice 3) — **settled: ask once per install**, when a
  signed-in user first reaches Chat un-asked, covering both sign-in paths.
- **Block-bearing notifications** — **settled at slice 4.** `card`/`buttons`/`form` are
  `UnknownBlock` until Stage 21 (only a `summary`), so the honest MVP body is that `summary`
  (as the unknown-block chip does, M5.5) rather than the design's per-kind strings, titled with
  the block's own type name (capitalised) rather than left title-less.

## Verification is per-slice, not deferred

Every build slice ends with its **own** device/glass pass before it is committed — the pilot
loop, not a drill saved for the end. The checks the design and IMPL name are distributed to the
slice that builds each one (closed-app sync + first notification → slice 3; the synth bodies
across kinds → slice 4; grouping → slice 6; suppression → slice 7). The one genuinely late-only
round-trip,
`UNREGISTERED → prune`, rides with **slice 3** — slice 2 proves the token *registers*, but
killing a real token to prove the prune costs a re-onboard, so it batches with slice 3's device
pass rather than forcing one at slice 2. The phase close re-confirms the IMPL Verify; it never
first-proves anything.

---

## Slice 0 — Doc reconciliation

- **Goal.** `IMPL §M-push` catches up to the design: plain-notification styles, the two-icon
  model, the title rule, the synth-body table, group summary **"5 new messages"** (design F,
  reversing IMPL's "Jarvis · 5 messages"), `VISIBILITY_PUBLIC`, BigPicture in, confirmation
  shade-actions out (→ M10). **The `card`/`buttons`/`form` block-body question is left open for
  slice 4** — not reconciled here.
- **Starts from.** `IMPL §M-push`, `ARCH §5 (Text)`, `docs/design/push.md`, the design brief.
- **Load-bearing → route through `/jarvis-amend` + a blind reviewer.** The synth strings live
  in `ARCH §5`, which the confirmation work and Track B lean on; the deferrals touch `ARCH §10`
  and **M10's** scope. Enumerate collisions before editing (`jarvis-plan`).
- **Deferrals land in their receiving docs this slice** (before any code): confirmation
  shade-actions → M10 (IMPL + checklist); hide-previews / `VISIBILITY_PRIVATE` and the
  post-MVP MediaStyle voice player (design §I) → `ARCH §10` if not already there.
- **Files.** `docs/JARVIS_APP_IMPL.md`, `docs/JARVIS_APP_ARCHITECTURE.md`,
  `docs/JARVIS_APP_CHECKLIST.md`, possibly `docs/design/push.md`.
- **Done-when.** `grep` shows no surviving "Jarvis · 5 messages", no "four things ... nothing
  more" contradicting the shipped scope, and every deferral present in its receiving doc.
- **Observable.** Nothing on glass — a doc slice.

## Slice 1 — Firebase + Gradle scaffold, CI green

- **Goal.** Firebase is wired into the build — plugin, deps, CI — and the app still builds
  green. **Build wiring only, no notification behaviour.** The `FirebaseMessagingService` +
  its `<service>` registration move to **slice 2** (where the service first has a job,
  `onNewToken`); the `POST_NOTIFICATIONS` permission moves to **slice 3** (the spine, with the
  runtime ask). Declaring either here is code nothing exercises for three slices.
- **Operator / external (Google console, the user's):** register **both** app variants
  (`com.jarvis.app` and the `.debug` suffix) in the existing Firebase project (A4.5 created the
  project + the LXC service-account credential), download the merged `google-services.json`.
  Pilot writes the exact console steps; the user runs them.
- **Starts from.** Greenfield: no plugin, dep, config, or gitignore line (map). `A4.5` gave us
  the project and the hub credential.
- **Files.** `android/build.gradle.kts`, `android/app/build.gradle.kts`,
  `android/gradle/libs.versions.toml`, `.github/workflows/ci.yml` (materialise
  `google-services.json` from the `GOOGLE_SERVICES_JSON` secret), `.gitignore` (**the ignore
  line before the file lands**). No manifest, no service, no permission.
- **Done-when.** `./gradlew :app:assembleDebug` **and** `testDebugUnitTest` green with the
  plugin applied and the local `google-services.json` present; CI green on push once the secret
  is set.
- **Observable.** None — scaffold. Say so.

## Slice 2 — Register the FCM token

- **Goal.** The device's FCM token reaches the hub: `onNewToken` and a register-on-start/after-
  sign-in both `POST /v1/push/register`.
- **Starts from.** No client push code. Contract `POST /v1/push/register`
  `{platform:"android", token_or_topic}`, bearer-authed, no response body
  (`docs/CONTRACT.md:3110`). Mirror `ActionsApiImpl` (`http.execute` → `NetworkOutcome<Unit>`).
  Deps reached via `(applicationContext as JarvisApplication).container`.
- **Files.** `data/push/PushApi.kt` (+ impl), `messaging/JarvisMessagingService.kt`
  (`onNewToken`), the register-on-sign-in hook near `JarvisNavHost` Success, `AppContainer.kt`.
- **Done-when.** `./gradlew :app:testDebugUnitTest --tests "*PushApi*"` — asserts the request
  shape (path, `platform` const, token in body, bearer header).
- **Observable.** A `push_registrations` row appears on the hub after sign-in. **Verified on
  device (M-push.2):** the app POSTs `204` and the row lands (1 `android` row confirmed in the
  hub DB). **The `UNREGISTERED → prune` half is carried to slice 3** — it needs a *dead* token
  (uninstall / clear-data → re-onboard), so it rides with slice 3's device pass rather than
  forcing a re-onboard here.

## Slice 3 — Closed-app tickle → sync → a plain notification *(the spine)*

The phase's whole reason for being, in one vertical slice: a message arriving while the app is
closed **visibly notifies you**. The notification appearing is itself the proof the sync ran, so
this replaces the old invisible-sync / standalone-permission / notification split (former slices
3–5) with one glass-verifiable unit. Carries the `UNREGISTERED → prune`.

- **Goal.** An FCM data tickle (`{"type":"sync"}`) with the app **closed** runs a UI-independent
  catch-up, and each newly-synced **assistant** message posts a plain-text notification —
  `messages` channel, small silhouette icon + full-mark large icon + `#5B7893` tint, **no
  title**, body = `markdownToPlainText(text)`, `BigTextStyle`, tap → Chat (normal open — oldest unread),
  `VISIBILITY_PUBLIC`. `POST_NOTIFICATIONS` is asked once per install (both sign-in routes),
  honest denied path.
- **Starts from.** `EventStream.catchUp` + `reconcileUnresolvedBlocks` are foreground-only
  (map) — expose a `syncOnce()` needing only `sessionRepository`/`messageCache`/`historyApi`,
  off the main thread, respecting the single-loop rules. `markdownToPlainText` /
  `DISPLAY_TEXT_ONLY` (`PlainText.kt:37`) is ready for the body. Permission pattern to mirror:
  `cameraPermissionLauncher` / `recordAudioPermissionLauncher` in `ChatScreen.kt`.
- **Icon first, glass-approved:** produce the Jarvis-head **silhouette** (claude design) → user
  approves on glass → add as a `VectorDrawable` (`res/drawable/ic_notification.xml`,
  white-on-transparent) + the **full mark** as the large-icon bitmap. Notification code is judged
  only after the icon is approved.
- **The two subtle things** a reviewer must hold: the **UI-independent `syncOnce`** (threading,
  no ViewModel) and the **which-to-notify** rule (assistant role, not already notified). The rest
  — permission flow, channel, icons, notification-building — is mechanical. If the review headful
  overloads, split the build into two commits under this one slice (sync+notify, then
  permission); the verifiable unit stays "tickle → notification".
- **Files.** `data/events/EventStream.kt` (or a thin `PushSync` wrapper),
  `messaging/JarvisMessagingService.kt` (`onMessageReceived` → `syncOnce`),
  `messaging/Notifier.kt` (channel + build + post), the drawable + bitmap assets,
  `ui/navigation/JarvisNavHost.kt` (the permission ask), `AndroidManifest.xml`
  (`POST_NOTIFICATIONS`, launch intent), `AppContainer.kt`.
- **Done-when.** `--tests "*PushSync*"` (sync entry pulls a `since_id` page + merges, `HistoryApi`
  stubbed, refuses the main thread), `--tests "*Notifier*"` (Robolectric: channel created; a text
  message → no title, plain-text body), `--tests "*NotificationPermission*"` (the pure
  grant/denied/already-asked fn).
- **Observable — glass, end to end.** Grant the permission; close the app (process killed);
  `fake_agent` sends a text → **a notification appears** with the plain body; tap → chat at the
  bottom. Deny the permission → no notification (honest). **UI slice → glass checklist + user
  pass before commit.**
- **Plus the carried `UNREGISTERED → prune` (from .2):** kill this device's token (uninstall /
  clear-data), `fake_agent` sends an agent message → the hub's FCM send returns `UNREGISTERED`
  and prunes the `push_registrations` row (0 rows after) → then re-onboard for the rest.

## Slice 4 — Synthesised bodies + titles

- **Decide first, with the user:** the `card`/`buttons`/`form` block-body question left open
  from slice 0 — the design's per-kind strings need the Stage 21 structural decode we don't
  have, so the honest MVP body is the block `summary` (M5.5's precedent). Settle this before the
  builder writes the payload table; reconcile the doc in the same slice.
- **Goal.** A text-less message gets the design's body/title: `📷 Photo` · `🎤 Voice message` ·
  `📎 {filename}` (fallback `📎 Attachment`) · `📷 N photos` (n≥2, `📷 Photo` stays n=1);
  `confirmation` → title = subject, body = `Jarvis needs your confirmation`;
  `card`/`buttons`/`form` → body per the decision above. Precedence text → attachments → block.
- **Starts from.** `Message.text.isBlank()` = no text; `Attachment.kind`/`filename`;
  `ConfirmationBlock.payload.title`; every `Block.summary` present (map).
- **Files.** `messaging/NotificationBody.kt` (pure), wired into `Notifier`.
- **Done-when.** `./gradlew :app:testDebugUnitTest --tests "*NotificationBody*"` — a
  table-driven test over every payload row in design §D.
- **Observable.** Photo / voice / file / several-images / confirmation each read the right body.
  **Glass checklist across kinds.**

## Slice 5 — `BigPictureStyle` image preview

- **Goal.** An image message best-effort fetches its bitmap and previews it on expansion;
  absent bytes fall back to the `📷 Photo` line, nothing broken.
- **Starts from.** Coil + the attachment cache already fetch/serve image bytes; reuse, do not
  re-invent. Off the main thread; never blocks the notification post.
- **Files.** `messaging/Notifier.kt`, an image-fetch helper.
- **Done-when.** `./gradlew :app:testDebugUnitTest --tests "*Notifier*BigPicture*"` — present
  vs absent bitmap with the loader stubbed.
- **Observable.** Image message → expanded notification shows the picture; un-downloaded → line
  only. **Glass.**

## Slice 6 — Grouping

- **Goal.** One group key per conversation so Jarvis never stacks past one card; children
  individually dismissible; dismissing marks nothing read. **Shipped without an explicit summary
  notification:** the design's `InboxStyle` **"5 new messages"** summary was built, then found not
  to surface on `minSdk` 29 (the OS builds the collapsed header from the children itself), so the
  summary node was removed as dead weight and grouping rides the shared group key alone.
- **Starts from.** `NotificationManager` / `setGroup` platform APIs; the notifier from slice 3.
- **Files.** `messaging/Notifier.kt`.
- **Done-when.** `./gradlew :app:testDebugUnitTest --tests "*Notifier*"` — child group key set,
  and **no** notification carries `FLAG_GROUP_SUMMARY`.
- **Observable.** Several messages collapse to one OS-bundled card. **Glass.**

## Slice 7 — In-app suppression

- **Goal.** No OS notification while the chat is foregrounded; foregrounding cancels any already
  posted. SSE already delivered it — buzzing the screen you are reading is noise.
- **Starts from.** Chat foreground is known via the same lifecycle that drives
  `EventStream.beginSession` (map). Cancel via `NotificationManager` on foreground.
- **Files.** `messaging/Notifier.kt` (suppress-at-post), the chat lifecycle hook (cancel).
- **Done-when.** `./gradlew :app:testDebugUnitTest --tests "*Suppress*"` — the
  post-vs-suppress decision fn by foreground state.
- **Observable.** Nothing buzzes while chat is open; opening the chat clears the shade. **Glass.**

## Slice 8 — Notification emphasis (bold / italic) — **dropped**

Added mid-phase from the slice-3 glass exploration. 3A ships the body as plain text; this was
meant to render the emphasis a notification *can* carry.

**Built, then reverted.** The `markdownToSpanned` reduction (`StyleSpan` over bold/italic runs,
`ui/richtext/SpannedText.kt`) was implemented and wired into `Notifier`. **Device-confirmed:
Android does not render a `StyleSpan` in the notification body on the target device** — the
emphasis never showed, collapsed or expanded. An `Html.fromHtml` path would yield the same
non-rendering `Spanned`, so there is no viable alternative left to try. `SpannedText.kt` and its
test were deleted; `Notifier` reverted to `markdownToPlainText` (the 3A behaviour). ARCH §5 and
IMPL §M-push reconciled back to "stripped to plain text"; the finding is recorded as `D49`
(architecture §10, "tried and dropped", not a revisit candidate).

## Phase close (not a slice)

Every check the IMPL Verify names has already been proven on the slice that built it — closed-
app tickle→sync + notification (3), across-kinds bodies (4), grouping (6), suppression (7),
`UNREGISTERED→prune` (3), and "dismiss leaves it unread" (§6c, glass-checked from slice 3 on).
The close **re-confirms the Verify end-to-end on one build**, then runs `jarvis-gate` over the
branch, writes/extends the push subsystem's design doc with any new client-side invariants
(`docs/design/push.md` is hub-scoped — the client half may want its own section), ticks the
phase, and merges `--no-ff`. It first-proves nothing.

---

## Notes kept live (append as the phase runs)

- **Decisions taken** no doc answered → retro candidates.
- **Deferrals raised** and their receiving phase (a deferral reaches the receiving doc *before*
  the slice lands).

### Hub-side FCM must be live for a tickle to send (flagged by the user)

`google-services.json` (slice 1) is only the **receiving** half. For a tickle to fire, the
**sending hub** must run `push_backend: fcm` with the FCM **service-account credential** — a
different secret (the OAuth-minting key, not the client config). That credential already exists
from **A4.5** (on the LXC, live-proved) under the documented model: not under `$HOME`, a
`/opt`·`/etc` path `ProtectSystem=strict` allows, `chmod 600`, its *path* in gitignored
`config.yaml` (`fcm_credentials_path`) — an IMPL §M-push carry and a deploy.md invariant. No new
hub secret to create; two touch-points remain:

- **Local dev hub — by slice 3's verification.** The uvicorn hub the test phone points at needs
  `push_backend: fcm` + the credential locally, or it sends nothing to the device. Part of
  slice 3's device drill.
- **Production LXC — phase close.** Confirm the deployed hub runs `FcmSender` (not
  `NoopSender`) with the credential live, and redeploy the current backend. Operator step — the
  user runs the exact commands the pilot writes.

### Slice 0 (doc reconciliation)

- **Deferrals routed:** `MessagingStyle` migration + confirmation shade action-buttons → **M10**
  (IMPL §M10, ARCH §9 Stage 10, CHECKLIST Stage 10 — all three). Hide-previews /
  `VISIBILITY_PRIVATE` was already ARCH §10 `D23`.
- **Design §I's MediaStyle voice-note player** is already homed at **P14.2** (Stage 14 post-MVP,
  "Background audio playback with a notification", ARCH §9:380) — the plan's "→ §10 if not
  already there" resolved to *already-tracked*; no new §10 entry. The design's "§10" wording is
  the author's shorthand; the repo's live classification (P14.2, below the line) stands.
- **Resolved at slice 4:** ARCH §5 (`:132`) said a `confirmation`'s notification "reads
  `summary`", contradicting §5's own `:147` (`Jarvis needs your confirmation`) — stale,
  pre-existing, out of slice 0's scope at the time. §5:132 now carries `confirmation`'s own
  exception explicitly, and the same slice settled the `card`/`buttons`/`form` open row: title =
  the block's own type capitalised, body = `summary` (M5.5's precedent), both reconciled into
  `IMPL §M-push`.

### Slice 3 (glass exploration, after 3A landed)

- **Notification body stays plain for MVP** (shipped in 3A). A notification can only render
  bold/italic/line-breaks anyway — links are not tappable there, block markdown flattens — so
  rendering just the emphasis was the whole opportunity. Tracked as **M-push.8**, which would have
  reversed §5's plain-text call. **Built at slice 8, then reverted** — `markdownToSpanned`
  (`ui/richtext/SpannedText.kt`) reduced to `android.text.Spanned` via `StyleSpan`, but
  device-confirmed the target device does not render a `StyleSpan` in the notification body; no
  alternative implementation (`Html.fromHtml` yields the same non-rendering `Spanned`) exists.
  Slice 8 is **dropped**, ARCH §5 and IMPL §M-push stay at the plain-text body, and the finding is
  recorded as `D49` (architecture §10).
- **Foreground already suppresses without slice 7's code:** with the chat open, live SSE delivers
  the message and advances the sync anchor, so the tickle's `syncOnce` finds nothing new and posts
  nothing. Slice 7 still earns its place for the cases SSE doesn't cover (app foreground but not on
  chat, SSE down) — noted so 7 isn't mistaken for redundant.
- **Hub push logging is silent — FIXED** (commit `4a6f477`). `app.py` now `basicConfig(INFO)` +
  pins `httpx`/`google-auth`/`urllib3` to WARNING, so `push/notify.py`'s "tickled N, pruned M"
  line reaches `hub.log`. It made the prune drill legible.

### Review of 4–8 (fixes + one deferral)

- **Fixed:** suppression post-vs-cancel race (re-check chat-foreground immediately before
  `manager.notify()`, closing the window where a chat foregrounding during an image's ≤5s fetch
  let the late post survive `cancelAll()`); the plan-narrating comments; the `ChatScreen` SSE-open
  overclaim; a KDoc link.
- **Removed at phase close, not deferred: the explicit group summary.** The `InboxStyle`
  **"5 new messages"** summary was cut in two steps — its transcript lines first (`c4142bf`),
  then the whole summary node. Its `contentTitle` does not surface on `minSdk` 29 (the OS
  generates the collapsed header from the children and ignores it), so the node was a value
  nothing reads; grouping now rides the shared group key alone and the OS bundles it. This also
  retired a would-be `D50` (count stale on a *partial* swipe-dismiss) — with no summary node
  there is no count to go stale.
- **Pre-existing comment-rule violations, swept at the gate** (predate this phase's touch):
  `AppContainer.kt` ("grows one binding at a time as slices land") and `ChatScreen.kt`
  ("form factors are a later phase").
