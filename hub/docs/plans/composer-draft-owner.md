# P18.7 — the draft lives beside the caption

Scaffolding for this bin only; deleted at its close — the commits are the record. Reasoning lives in
ARCH §9 (Stage 18, `P18.7`) and `docs/design/chat.md` (*A composing surface's text has exactly one
owner*). No user-visible change: every `D21` and `P18.6` behaviour holds throughout.

**Order: S0 → S1 → S3 → S2.** `S3` needs only the field to be in the ViewModel; `S2` then rewrites
an already-clean `stage()`.

## What every slice keeps true

- **The restore is awaited by every path that reads or writes the draft** — a share, the photo
  picker, the camera, the lend. A pick can land on a ViewModel whose restore is still in flight: the
  picker sends the app to the background, and a process reclaimed there delivers its result to a
  fresh one.
- **`stage()` owns attachments, not text** (`chat.md`). Moving text between the draft and the caption
  is an internal transfer, never something `stage()` reports.
- **Tests that observe the field pump snapshot apply notifications** (`Snapshot.sendApplyNotifications()`)
  and advance the scheduler. Without a composition nothing sends them, and a test waiting on the
  field's `snapshotFlow` would hang or pass without exercising anything.
- **Nothing resaves an unchanged field after a clear**, so sign-out cannot bring back the words it
  just cleared while the chat is still on its way off the stack.

## Slices

### S0 — ARCH records the restore decision · first

**Goal.** ARCH §9's `P18.7` says the draft restores from disk alone, not "`SavedStateHandle` or disk".

**Files.** `docs/JARVIS_APP_ARCHITECTURE.md`

**Done when.** The paragraph states disk-only and its accepted cost (the caret lands at the end after
a system kill), and no code has been written yet.

### S1 — The draft lives in the ViewModel · after S0

**Goal.** `ChatViewModel` owns the draft's `TextFieldState` and its whole life — restore from disk at
creation, batched saves, send, the slash menu's accept, the restored-text marker. The screen only
renders it.

**Files.** `ui/chat/ChatViewModel.kt` · `ui/chat/ChatScreen.kt` · `ui/navigation/JarvisNavHost.kt`
*(the factory takes `ComposerDraft`; `ChatScreen` stops taking it)* · a shared test helper for the
`ComposerDraft` parameter, used by the six `ChatViewModel*Test.kt` construction sites ·
`ChatViewModelTest.kt` · `docs/design/chat.md`

**Done when.**
- `rememberTextFieldState`, `draftRestored` and `untouchedRestore` are gone from `ChatScreen`; it
  renders `viewModel.draft`.
- The ViewModel restores from `ComposerDraft` once, at creation, and starts saving only after.
  `stage()` and the request collector wait for it inside the ViewModel; the screen holds no wait of
  its own.
- `stage()` loses its `draft` parameter and reads the ViewModel's own field.
- `send()` takes no text: it reads the field and clears it — a whitespace-only draft included, as the
  screen does today — and clears the saved copy at once rather than waiting for the batched save, so
  a process lost straight after a send cannot bring the sent words back.
- The slash menu's accept is a ViewModel call that writes the field.
- The ViewModel owns the restored-text marker: it reports whether a text is the untouched restore,
  and forgets it at the first edit that changes the text. The screen's slash collector asks it. The
  re-seed when the commands load stays screen logic, proven on glass.
- ViewModel tests: the restore fills the draft; nothing is saved before the restore completes; a
  `stage()` that runs before the restore completes still lends the restored text; send clears the
  field and the saved copy, whitespace-only included; the marker holds until the first changing edit;
  after a clear, an unchanged field writes nothing. The three `vm.send("")` tests are rewritten to put
  their text in the field first.
- `chat.md`'s one-owner section names the ViewModel as owner of both fields, and records that the
  restore comes from disk, before anything reads the draft, silently.
- Glass: `D21`'s checks, a system kill reopened from recents included, and a restored `/` with the
  menu closed through a rotation.

### S3 — P18.6's lend and return are the ViewModel's · after S1

**Goal.** Lend on open, clear on send, caption-as-left on discard or removing the last photo — all
inside the ViewModel.

**Files.** `ui/chat/ChatViewModel.kt` · `ui/chat/ChatScreen.kt` · `ChatViewModelTest.kt`

**Done when.**
- `sendMediaPreview`, `closeMediaPreview` and `removeCurrentMediaPreviewPick` settle the draft through
  `draftAfterPreview`; the screen's `endPreview` is gone.
- ViewModel tests: a send clears a lent draft; a discard returns the edited caption; removing the last
  photo is a discard; a preview that borrowed nothing leaves the draft alone.
- Glass: `P18.6`'s six checks.

### S2 — Text routing is the ViewModel's · after S3

**Goal.** A request's words reach the draft or the caption inside the ViewModel — one call, no
boolean back out.

**Files.** `ui/chat/ChatViewModel.kt` · `ui/chat/ChatScreen.kt` · `ChatViewModelTest.kt` ·
`docs/design/chat.md`

**Done when.**
- A new call, named for what it does (not `stage`), takes a whole `ComposerRequest`: it calls
  `stage()` for the attachments and places the words itself — preview up → caption, otherwise the
  draft — after the restore. `stage()` still returns only its `StagingOutcome`.
- `offerTextToCaption` is private. The screen's collector writes no text; it only focuses the composer
  when no preview is up, and not during a voice take.
- Every producer of words goes through the new call — a share today, and the in-app producers filed
  after it (`P25.10`, `P11.2`) — so none needs its own path to the draft.
- The caption-routing tests are rewritten against the new call. New: a share arriving before the
  restore completes lands after the restored text; a share during a voice take still reaches the
  draft.
- `chat.md`'s routing rule says the one place is the ViewModel.
- Glass: a cold-start share appended to a saved draft; a share over an open preview.
