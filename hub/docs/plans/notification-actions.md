# Notification shade actions — plan

`M10`, partial: the `MessagingStyle` migration, inline reply (`RemoteInput`), and a mark-read
action, on regular messages. **Out of scope, staying in the `M10` line:** confirmation shade
action-buttons, and the `confirmations` channel split.

Hub-side: **nothing**. No contract change, no migration, no new dependency — `Notification
.MessagingStyle` and `android.app.RemoteInput` are framework APIs well below `minSdk` 29, and
`Notifier` already builds on framework `Notification.Builder`.

---

## M10.1 — The doc stops forbidding what we are about to build · `independent`

**Goal.** `push.md` §12 currently reads *"A notification never writes read state"* and closes
*"Read state is the transcript's alone; the shade is a disposable view of it."* It was written
against a **swipe** — an ambiguous gesture — and a deliberate button press is not that. Narrow it:
a swipe still marks nothing, read state is still never *inferred* from the shade, and an explicit
shade action writes the same monotonic cursor the transcript writes. No code in this commit.

**Files.** `docs/design/push.md`

**Done when.** §12 states the narrowed rule and says why the swipe stays excluded; nothing else in
the doc claims the old absolute.

---

## M10.2 — Mark read from the shade · `after M10.1`

**Goal.** The cheapest end-to-end proof of "act without opening the app": a **Mark read** action on
the existing notification, a `BroadcastReceiver` that calls `messageCache.markRead(id)` and cancels
that notification. No style change yet.

**Decision this slice settles.** Whether marking read at message *N* cancels only *N*'s notification
or every Jarvis notification at or below it. The cursor is a thread-level scalar, so every older
notification is stale the instant *N* is marked — leaving them in the shade is the dishonest option
(§7b). Recommend: cancel *N* and everything below it.

**Named risk.** `onReceive` runs on the main thread and its process may be killed the moment it
returns; `markRead` is `suspend`. The receiver must use `goAsync()` with a background scope, not
`GlobalScope`-and-hope. This is the same "nothing blocking on the loop" discipline the hub half has.

**Files.** `android/.../messaging/NotificationActionReceiver.kt` *(new)* ·
`android/.../messaging/Notifier.kt` · `android/app/src/main/AndroidManifest.xml` ·
`android/app/src/main/res/values/strings.xml` · `android/.../test/.../messaging/` *(new test)*

**Done when.** Mark read on a Jarvis notification clears it (and its stale siblings) without opening
the app; the in-app unread divider and jump-FAB count reflect the new cursor on next open; a stale
action for an older id never rewinds the cursor.

---

## M10.3 — The notification becomes a conversation · `after M10.2`

**Goal.** `Notification.MessagingStyle` in place of `BigTextStyle`/`BigPictureStyle` — the shape
inline reply needs (ARCH §9). Everything else holds: §11's double-checked foreground suppression,
§10's persisted cursor, §13's body derivation, §14's one channel and group key, `cancelAll`, and the
tap routing through `EXTRA_NOTIFICATION_TAP`.

**Decision this slice settles — the notification's identity.** Today it is one notification per
message, keyed on the hub id, OS-bundled by group key. `MessagingStyle` invites the opposite: one
conversation notification carrying the last N messages. Recommend **keeping one per message id** —
it preserves §10's cursor, §14's grouping, the dedupe identity `MessageCache` itself uses, and
M10.2's cancel logic, while `MessagingStyle` still buys the conversation shape and lets M10.5's reply appear
inline. Going to a single conversation notification rewrites the id scheme and the grouping for a
shade-cosmetic gain.

**Decision this slice settles — the image (§15).** A notification has one style, so `MessagingStyle`
and `BigPictureStyle` cannot both apply. Two honest answers: (a) write the fetched bitmap to the
cache dir already behind the app's `FileProvider` and hand `MessagingStyle.Message.setData` its
content URI — keeps the expanded picture, costs a file write; (b) keep the picture style for image
messages and use `MessagingStyle` for the rest — a per-message style fork, which is what the code
already does between `BigText` and `BigPicture`. Recommend (a). Either way §15's rule is untouched:
anything short of a decoded bitmap still falls back to the plain body and still posts.

**Files.** `android/.../messaging/Notifier.kt` · `android/.../test/.../messaging/NotifierTest.kt` ·
`docs/design/push.md` *(§13/§14/§15 brought into line with what shipped)*

**Done when.** A Jarvis message renders as a conversation notification with the sender attributed;
an image message still shows its picture, or the doc records what it shows instead; the existing
`NotifierTest` / `NotificationSuppressionTest` assertions still hold; on glass, the foreground
suppression and the sign-out clear both still fire.

---

## M10.4 — The send path leaves the ViewModel · `independent`

**Goal.** A **pure move** (`M11.2`'s rule): `ChatViewModel.stageAndEnqueue` — `cache.stageOutgoing`
then `outbox.enqueue` — is the one path every send funnels through, and it is private to a
ViewModel that a `BroadcastReceiver` has no way to hold. Lift it to an app-scoped collaborator owned
by `AppContainer`, alongside `messageCache` and `outbox`. `ChatViewModel` delegates; no behaviour
changes, no test rewritten to suit the refactor.

**Files.** `android/.../data/outbox/` *(new seam)* · `android/.../AppContainer.kt` ·
`android/.../ui/chat/ChatViewModel.kt` · `android/.../test/.../` *(tests for the lifted seam)*

**Done when.** Every existing `ChatViewModel` send test passes **untouched**; the seam is callable
holding nothing but an `AppContainer`; composer send, voice note, media preview and manual retry all
still go through the one path.

---

## M10.5 — Reply from the shade · `after M10.3, M10.4`

**Goal.** A `RemoteInput` reply action. The receiver reads the typed text and calls M10.4's seam — the
reply gets the same optimistic row, the same durable outbox work, the same `client_msg_id`
reconciliation as a reply typed in the composer. The sent text appears in the notification as the
user's own message, and replying marks the thread read (M10.1's narrowed §12 is what permits this).

**Named risk.** The reply is sent from a process that may have no session warm and may be killed
immediately after. The outbox's `CONNECTED` constraint and unique work already cover offline and
death — this slice must prove that, not re-implement it.

**Files.** `android/.../messaging/Notifier.kt` ·
`android/.../messaging/NotificationActionReceiver.kt` · `android/app/src/main/res/values/strings.xml` ·
`android/.../test/.../messaging/` · `docs/design/push.md` *(the reply invariant)*

**Done when.** With the app force-stopped, a reply typed in the shade lands in the transcript on next
open; replying offline queues and sends on reconnect; the notification shows the reply and the thread
is marked read; a second reply to the same notification does not double-send.
