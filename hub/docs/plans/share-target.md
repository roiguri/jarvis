# M11 — Share target

The share target, built on a composer-request seam any surface can call. Reasoning for the
decisions behind the slicing lands in ARCH §9, Stage 11 (slice 0 writes it); the attachment
pipeline's own invariants are in `docs/design/attachments.md`, the composer's in
`docs/design/chat.md`.

---

## 0 · The doc says something we are no longer building — `independent`

**Goal** — ARCH §9, Stage 11 promises the share payload *"has to survive an unauthenticated
launch — held across sign-in and landed pre-attached in the composer."* That is deferred, so the
sentence is wrong and gets fixed before any code. The same commit records what this stage decided:
routing per kind, append-never-replace, appear-for-`image/*`-and-refuse-by-name, how a mixture is
handled *(revised by slice 5 — see there)*, and that video rides the file path until M12 makes it
first-class media.

**Files** — `docs/JARVIS_APP_ARCHITECTURE.md` (§9 Stage 11) · `docs/JARVIS_APP_CHECKLIST.md`
(`P11.1`, the deferred signed-out hold; `M11`'s own line)

**Done when** — no passage in ARCH describes a share behaviour this plan does not build, and
`P11.1` exists as a tracked item rather than as a gap.

---

## 1 · Shared text lands in a focused composer — `independent`

**Goal** — the mechanism itself, with its first real caller. `ComposerRequest` is a value type
(text + attachments + which landing); `ComposerRequests` is a process-scoped holder in
`AppContainer` that survives navigation and is **consumed once** — the `pendingPairing` rule, one
tier up, because a request has to outlive the screen that was showing when it arrived. Sharing
plain text appends it to the draft, focuses the field, and puts the cursor at the end of what was
added. Never replaces: the user's own words are not something an outside app may destroy.

`landing` is a field on the request, not something derived from the attachments' kinds — a
SAF-picked image stages into the **chips** while a shared image opens the **preview**, so the
producer decides and the kind cannot. The draft stays a `rememberTextFieldState` private to
`ChatScreen`, which collects the request and applies it; hoisting it into the ViewModel is `D21`'s
work, not this slice's.

**Files** — `AndroidManifest.xml` (`ACTION_SEND` + `text/plain`) · `data/composer/ComposerRequest.kt`
(new) · `data/composer/ComposerRequests.kt` (new) · `AppContainer.kt` · `MainActivity.kt` ·
`ui/chat/ChatViewModel.kt` · `ui/chat/ChatScreen.kt` · `ui/chat/ChatInputBar.kt` (a
`FocusRequester` seam — the composer has none today)

**Done when** — sharing a link from Chrome onto an empty composer lands it focused with the
cursor at the end; onto a half-typed draft it appends and loses nothing; a rotation mid-share
keeps it and does **not** replay it; sharing twice lands twice. Covered: the holder's
consume-once semantics, the text-intent parse, and the append rule, each as a pure unit.

---

## 2 · One staging entrance, and the three pickers moved onto it — `after 1` · **pure move**

**Goal** — before share becomes a fourth producer, make there be one path to become a producer
*of*. Staging an attachment today is orchestrated inline in `ChatScreen`, three times over: the
Photo Picker (cap → toast → `openMediaPreview`), the Camera (a slimmer copy), and Files
(partition unsupported → toast, partition oversize → toast, `addStagedDocuments` → cap toast).
Share needs the Files ladder verbatim, so without this it ships as a second copy of a sequence
that is untested precisely because it lives inside a composable.

Every producer instead builds a `ComposerRequest` and hands it to one applier, which returns a
`StagingOutcome` naming everything it refused — so the "say it out loud" (§7b) messages are
written once rather than per picker. **Lifted unchanged, M14.0's rule**: the existing paths
already refuse at *different moments* (Files at pick time, the Photo Picker at the preview's send
FAB), and unifying that here would make the move unreviewable. Preserving it is also what makes
share consistent for free — a shared image then behaves exactly like a picked image, a shared file
exactly like a picked file.

**Files** — `data/composer/ComposerStaging.kt` (new — the pure partition/outcome half) ·
`ui/chat/ChatViewModel.kt` (the applier; `openMediaPreview` and `addStagedDocuments` become its
internals) · `ui/chat/ChatScreen.kt` (three callbacks collapse to three request builds + one
outcome renderer)

**Done when** — the three pickers behave identically on glass to how they behave today, including
which refusal fires when; every existing test stays green; and the refusal ladder now has unit
coverage it could not have while it lived in a composable.

---

## 3 · Shared bytes become ours, and files land in the chips — `after 2`

**Goal** — the ingest, and the fact that forces it: a share intent's `EXTRA_STREAM` grant is
**task-scoped and not persistable**, so `takePersistableUriPermission` cannot save it and a send
that uploads later — from WorkManager, after the sharing app's task is gone — would read a URI it
no longer may. Shared bytes are therefore **copied into app-owned cache on receipt**, and the pick
is built from our own `FileProvider` URI, the path a camera capture already takes (which is why
`createFromCapture` skips the persist). Files — PDF, video, anything else on the allowlist — land
as chips via slice 2's applier; with text, the draft is filled and focused alongside them.

**Two refusals are the ingest's own rather than the applier's, because both have to happen before
the copy.** A stream over the 50 MB cap is refused by name off the provider's `SIZE`, spending no
disk proving what the hub would reject anyway. A stream shared **with no session** is refused the
same way: copying it would leave files on the device with no account to send them to and no sweep
to reclaim them if onboarding is abandoned, which is why shared *text* is held across sign-in and
a shared stream is not (`P11.1`). The copy already runs off the main thread, so both gates sit on
a path that is asynchronous anyway.

**Files** — `AndroidManifest.xml` (`application/pdf`, `video/*`, the rest of the allowlist) ·
`res/xml/file_paths.xml` · `data/composer/ShareIntake.kt` (new — parse pure, copy on IO) ·
`ui/chat/attachments/PendingAttachmentFactory.kt` (a shared-stream builder beside
`createFromCapture`)

**Done when** — a shared PDF becomes a chip and sends; a shared video becomes a chip (kind
`file`) and sends; **the app can be killed between the share and the send and the upload still
succeeds** — the one observation that proves the copy, since a task-scoped grant would be gone by
then; a 200 MB video is refused by name with nothing copied; a file shared while signed out is
refused by name with nothing copied, while shared text in the same state is still held; a HEIC is
refused by name, through slice 2's ladder rather than a second one. Covered: the parse, the
classify, and both pre-copy gates.

---

## 4 · Images land in the preview, with the caption already written — `after 3`

**Goal** — image shares route to `MediaPreviewScreen`, which is already a focused composer for
media (carousel, caption field, send FAB, discard confirm) — so this slice seeds it rather than
building anything new, and it reaches it through slice 2's applier, so a future change to the
preview cannot reach back into the share target. Shared text riding with the images becomes the
caption, focused, cursor at the end. Over the per-message cap, the first ten land and the rest are
named by the applier's own outcome.

**Files** — `data/composer/ComposerRequest.kt` (a seeded caption) · `ui/chat/ChatViewModel.kt` ·
`ui/chat/attachments/MediaPreviewState.kt` · `ui/chat/attachments/MediaPreviewScreen.kt` (caption
focus)

**Done when** — one shared image opens the preview; four open a carousel of four; a Chrome
"share page with image" arrives with its text as a focused caption; thirteen images land ten and
say so; a rotation inside the preview keeps picks, page and caption.

---

## 5 · The combinations are honest — `after 4` · **closed with no code**

**Goal** — was a pure classifier with a refusal branch for a mixed image-and-file share. Both of
its premises turned out to be false, so it closes as a decision rather than as code.

A sender labels a mixed bundle with the fully-wildcard mime type, which matches none of the
filters declared here, so the app never appears in that share sheet — checked on the platform. And
the one case that could still arrive (a bundle mislabelled `image/*` carrying a document) already
resolves well: slice 4 decides the landing from the whole bundle, so a mixture takes the chip row
and sends as one message with nothing split and nothing dropped. Refusing it would block a send
that works, to avoid photos arriving as file chips.

**Files** — `docs/JARVIS_APP_ARCHITECTURE.md` §9 Stage 11, rewritten to say this.

**Done when** — no passage claims a refusal the code does not perform.

---

## 6 · A second caller — `after 1` · **undecided, deliberately**

**Goal** — one real in-app caller ("ask Jarvis about this" on an app screen, or a quote-and-reply
on the message menu), proving reuse with a producer that is not the share target.

**Left open by the owner's decision, not by omission.** Either candidate is a feature of its own
surface and neither is in this bin. Note that slice 2 changes what this slice would be worth: the
three existing pickers become callers of the same seam, so it is already exercised by four
producers before any new surface is written — and the **Quick Settings tile**, `M11`'s other half,
is the natural fifth.

**Files** — decided with the scope.

**Done when** — decided with the scope.
