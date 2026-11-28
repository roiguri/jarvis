# Push — invariants

The push subsystem end to end: hub-side, a `PushSender` seam, its FCM backend, and the rule
that wakes a phone when the agent speaks; client-side (from *Client side*, below), the tickle
becoming a background sync and a local notification. What each invariant protects, and what
breaks if it changes. Scoped to the subsystem, not to FCM — FCM is the one live backend, an
example inside the general shape, not its subject.

## 1. Push is an accelerator, never the source of truth

A tickle exists to make a **closed** app sync sooner. The transcript is reconstructed by
cursor sync regardless (`since_id`), so a **dropped or failed tickle means a message is
late, never lost** (architecture §6b). Everything else here follows from that one fact:

- A push failure is **swallowed and logged, never raised, never retried**, and above all
  never touches the request that triggered it. `notify_new_message` wraps its whole body in
  a catch that only logs.
- Nothing about push may **stall or fail the agent's `POST /bot/v1/messages`**. If push
  were on the response path, a slow FCM call would hold the agent's turn hostage — the
  opposite of an accelerator.

Change this — make a caller wait on a tickle, or surface its failure — and you have coupled
the durable path to the best-effort one, which is the mistake the whole design avoids.

## 2. The `PushSender` seam is the extensibility; a backend is not

One interface — `async send(token, data, *, high_priority) -> PushResult` — selected by
`config.push_backend`. Three implementations ship: `NoopSender` (the **default**, so a hub
with no push configured has an unaffected send path), `RecordingSender` (records its calls,
so the fire path is visible in the log and in tests), and `FcmSender` (the one live
backend). A second network backend (ntfy, deferred `D48`) is a **drop-in added the day it is
selected**, with a real reader and its own config — not carried speculatively. The seam,
not any one class, is what keeps that cheap.

`PushResult` is `OK` / `UNREGISTERED` / `ERROR`. Only `UNREGISTERED` acts (invariant 5);
`OK` and `ERROR` fall through to nothing — an `ERROR` is transient and must **never** prune a
live registration.

## 3. Fired on an agent message, never the user's own

The tickle fires on `message_created` **only for `role != "user"`**. A user's own send must
never wake their phone about the sentence they just typed. Two guards, deliberately
redundant (architecture §A4's "two cheap guards on a silly failure"): the **only** call site
that schedules a push is the agent-send path (`routes/bot.py`, which hardcodes
`role="assistant"`), **and** `notify_new_message` itself early-returns on `role == "user"`.
The guard is on the exact string `== "user"`, not `!= "assistant"` — the latter would wake
the phone for every future role.

## 4. Fire-and-forget, off the response path

The tickle is scheduled with `asyncio.create_task` **after** the response is built, its task
**retained in a set** (a bare `create_task` can be garbage-collected mid-flight) and dropped
by a done-callback that logs any exception (an un-retrieved task exception is a silent
failure). This is what makes invariant 1's "never stall the caller" true in code.

## 5. Cleanup is skip-at-send, not cascade

`logout` and `revoke-device` are **soft-deletes** (`revoked_at`), so a signed-out device's
row survives and its `push_registrations` row with it — the `ON DELETE CASCADE` never fires
on those paths. So the guarantee that a revoked phone is never woken lives in the **send**:
`get_active_registrations` reads only registrations whose device has `revoked_at IS NULL`.
The guard runs every send; it does not depend on the table staying tidy. The FK cascade
still exists, but it covers **only a hard delete** of a user or device (still the load-bearing
`foreign_keys=ON` test — SQLite ignores the cascade in silence without the pragma). There is
**no unregister endpoint**: a revoked registration goes inert by the filter, and a dead FCM
token is pruned by invariant 6.

A registration is **per-device, upserted** (`device_id` is the PK) — a token rotation
replaces the row rather than growing a second.

## 6. A dead token prunes its own row

When a send returns `PushResult.UNREGISTERED`, the notify layer **deletes** that
registration — the one place a row leaves this table outside a hard-delete cascade. The
sender stays pure (it reports a result; it does not touch the table); the **notify layer
owns pruning**. Only `UNREGISTERED` prunes — an `ERROR` is a transient failure and pruning on
it would evict a live device.

## 7. FCM specifics (the one live backend)

- **Data-only:** the body carries `data` (`{"type":"sync"}`) and **no `notification` key** —
  a `notification` key would let the OS auto-display it instead of handing the payload to the
  app for a silent sync (architecture §6b).
- **`android.priority` is `"HIGH"` — uppercase.** FCM v1's `AndroidMessagePriority` enum is
  parsed **case-sensitively**; a lowercase `"high"` is rejected or silently downgraded to
  normal, defeating the one property push exists for (a reminder at 18:00, not 19:40). A
  mocked transport cannot catch this — it echoes whatever bytes it is given — so this is
  proven only by a live send (the slice-5 proof: real FCM accepted the `HIGH` body and
  complained only about the token).
- **Auth:** a service-account credential mints an OAuth token (scope
  `https://www.googleapis.com/auth/firebase.messaging`), cached and refreshed **off the event
  loop** — `google-auth`'s refresh is a blocking network call, threadpooled like any other
  (§4), including the first cold-start mint (there is no cached token to skip it with).
- **The credential is a secret on the box**, its *path* in gitignored `config.yaml`
  (`fcm_credentials_path`), never in git — the `agent_token` model. On the hardened LXC unit
  it must **not** live under `$HOME` (`ProtectHome=yes` makes it invisible to the service); a
  path under `/opt`/`/etc` that `ProtectSystem=strict` still allows reading.

## 8. Nothing blocks the loop

Every blocking hop is threadpooled: the registration reads/writes and the delete
(`run_in_threadpool`), and the `google-auth` token refresh. The FCM send is async on
`httpx`. This is the general §4 rule; push is the first subsystem that dials *out*, so it is
the first to hold a token and an outbound client — both handled so the one uvicorn worker is
never parked on a network round-trip.

**Known limitation:** the `FcmSender`'s `httpx.AsyncClient` is process-lifetime and not
explicitly closed on shutdown. Benign — it dies with the worker, which `Restart=always`
brings straight back — but a graceful shutdown would close it.

---

# Client side

The Android half: a data tickle wakes the app, the app reconciles by cursor, and a notification
is what the user sees. Everything here follows from invariant 1 — the tickle is an accelerator,
so the notification is a *view of synced state*, never a carrier of content off the wire.

## 9. The tickle triggers a sync, and notifies from what synced — never from the payload

`onMessageReceived` runs `EventStream.syncOnce()` (UI-independent, off the main thread) and posts
notifications for what that sync merged — the tickle's own `{"type":"sync"}` carries **no message
content** to display. A data tickle with no `notification` key is what keeps this true (invariant
7): the OS hands the payload to the app rather than auto-displaying it, so the shade never shows a
message the transcript hasn't reconciled. A dropped tickle is a late notification, never a missing
message — the next sync (a later tickle, or the chat opening) still reconciles it.

## 10. A tickle alerts at most once — a persisted, monotonic cursor

There is one conversation card (§14), not one notification per message, so `NotifiedCursorStore`
no longer names *what has a shade entry* — it narrows to **the alert gate**: has anything arrived
since the last time this app buzzed the phone. `messagesToNotify` still filters `syncOnce()`'s
merge to `role == assistant && id > lastNotifiedId`; when it comes back non-empty,
`JarvisMessagingService` triggers **one** `Notifier.notifyConversation()` rebuild for the whole
tickle batch — never a per-message loop, since there is only one card to update — and advances the
cursor **once**, to the batch's own newest id. An empty result reposts nothing: a tickle that
merged nothing new must not re-buzz a card that hasn't changed.

**Persisted** (DataStore), because a process restart between two tickles is exactly when a closed
app is woken, and an in-memory cursor would re-notify everything the sync re-merges. **Monotonic
within a world, reset across worlds.** `markNotified` never rewinds — protection against a *stale
tickle callback* landing after a newer one already advanced the cursor mid-world — and that guard
stays untouched by the reset below; they are two different operations, not one weakened into the
other. The cursor advances whether or not the rebuild's own post succeeded — a failed `notify` is
logged, never retried into a loop.

**Reposting the same notification id re-alerts (sound/vibration) unless the build explicitly says
otherwise.** A tickle-triggered rebuild is always a genuinely new message, so it always wants that
— no suppressing flag is set on this path. A repost that is not a new arrival (a shade action
echoing its own effect back) is a different path with a different answer, stated wherever that
path is built.

**The rule is not a list of call sites — it is that the cursor resets wherever the thread
resets.** Enumerating sites is exactly how this cursor was first missed: `read_state` and
`ReadSession`'s advance guard already reset on every occasion the thread does, and the cursor
has to match that, not a hand-picked subset of it. Three call sites follow from `chat.md`'s own
"a thread is scoped to (server, account), together": **sign-out**
(`SessionRepositoryImpl.signOut()`, unconditional like every other local clear there), an
**identity switch on sign-in** (`SessionRepositoryImpl.signIn()`, in the same
`previousIdentity != newIdentity` branch that already clears `messageCache` — a same-identity
re-pair keeps the thread and must keep the cursor with it), and a **`D20` hub rebuild**
(`ChatViewModel.onHistoryRebuilt`, beside `ReadSession`'s own advance-guard reset). All three
are moments the id space itself changes meaning — a fresh account, a fresh server, or a rebuilt
hub restarts ids from 1 — so a cursor left at the old ceiling would silently swallow every early
id as "already notified" until ids climbed back past it. `messagesToNotify`'s merged-batch
scoping is what makes the reset storm-proof: eligibility only ever sees what one tickle's own
sync newly merged, never the backlog, so a cursor at 0 cannot re-notify history on its own.

**The clears are ordered cache-first, cursor-second at every site, and that ordering is what
makes the reset race-free rather than merely narrow.** A tickle landing mid-reset reads its
`lastNotifiedId` before syncing; because the cache is emptied first, that tickle's own
`catchUp` hits its empty-anchor guard and merges nothing, so a stale ceiling can never be
applied against a batch from a world it does not describe.

## 11. Foreground suppression, re-checked across the async gap

A notification is never posted while the chat is foregrounded (`EventStream.foreground` is the one
source of truth), and foregrounding the chat `cancelAll()`s what is already in the shade — SSE has
the message live, so buzzing the screen you are reading is noise. The foreground check runs
**twice** in `Notifier.notifyConversation`: once on entry, so a suppressed post costs nothing
beyond that one read, and again immediately before `manager.notify`.

**The second check is not belt-and-braces — it is what makes the gap safe, and the gap moved.** It
was written for a five-second image fetch that no longer runs here (§15); the awaits it now brackets
are the card's own Room reads, which are shorter and no less real. A `cancelAll()` firing between
the first check and the post would otherwise leave a card standing that the foreground entry had
already cleared. **The invariant is "re-check after every await before posting", not "re-check after
the fetch"** — whatever the awaits happen to be that day.

**Sign-out is the shade's other clearing edge, and it is not optional.** A notification already
posted survives foregrounding the chat only until `cancelAll()` runs there — but it survives
sign-out entirely unless something else clears it, because sign-out never goes through Chat's own
foreground entry. `SettingsViewModel.signOut` calls it directly, right after `SessionRepository
.signOut()` — unconditionally, the same way the token, the connection and the message cache are
all cleared regardless of whether the server revoke reached it (`chat.md`'s own "no one left here
to owe those words to"). A signed-out phone still showing Jarvis message content in the shade is
wrong on its own terms, independent of what tapping it would do. **The routing seam deliberately
carries no session check on top of this** — `NavigationIntent.NotificationTap` (§12) would
otherwise need to guard against a tap surviving into an unauthenticated Chat, a case this makes
structurally unreachable rather than a case to detect and refuse.

## 12. Read state is never *inferred* from the shade — only asked for

Tapping does **not** deep-link to the message that fired (deferred, `D8`) — but it does reach the
chat, from anywhere: the `PendingIntent`'s `Intent` carries a marker `MainActivity` reads and hands
to the navigation seam as a `NavigationIntent.NotificationTap`, which routes to Chat regardless of
what screen the tap actually resumed (the activity is `singleTask`, the same reason `M11.1` fixed
a share the same way) and forces the landing at the normal open position even over a reader who
left scrolled up in history — an explicit ask to be shown the message that fired overrides the
ordinary position-keeping return (architecture §6c).

**Nothing about the shade's own lifecycle marks a message read.** Not a swipe, not a tap, not the
batch being dismissed, not the `cancelAll()` that fires when the chat foregrounds (§11). Every one
of those is a gesture about the *surface*, and a notification having been on screen is not the
thread having been read — a swipe is how people clear a shade they never looked at.

**A deliberate action button is the one exception, and it is a different act.** A press on
**Mark read**, or a reply sent from the shade — answering a message is reading it — is a stated
intent rather than a byproduct of clearing a surface. It writes the thread's own `read_state`
cursor through the same monotonic `markRead` the transcript uses: one cursor, one write path, a
stale id still refusing to rewind it. There is no second cursor for the shade and no read state
derived from what the shade is currently showing.

So the line this invariant draws is **deliberate versus incidental**, not *in-app versus shade*.
Draw it the other way — let the shade's own clearing mark anything — and a phone cleared in a
pocket silently marks read a thread nobody opened, which is the failure the absolute version of
this rule existed to prevent.

**Mark read, and a reply sent from the shade, both advance to the true newest unread — not the
newest displayed line — and that can destroy the unread divider, which is accepted.** The card
shows at most 8 lines (§14); either action means *all* of it, matching what `markRead` already
means everywhere else in this app (the composer's own advance-on-read is never capped to what's
on screen). A reply's own newest-unread id is read from the exact same snapshot its captured
display lines come from (§14's reply exception), not a second query — a content-less newest
message that never earned a line is still unread, and would be stranded permanently unread if
either action derived its id from what was drawn instead of what the query actually returned.
With a backlog past 8, the cursor advances past messages the reader never actually scrolled
past — the next chat open then has no divider to draw on that run, and lands at the bottom as if
it had all been seen. This is the first mechanism in the app that advances the cursor over unseen
content: every other advance-on-read path (`chat.md`, `ReadSession.advance`) earns each step by
actually scrolling it past. Deliberate, not an oversight — it's what a mark-read button (and
answering a message) means in every messaging app. The rejected alternative — advancing only up
to the newest *displayed* line — was considered and dropped: the card would immediately repost
the remainder on the next tickle-triggered rebuild, reading as a button that undoes itself.

**Read and handled are different facts.** Mark read cancels the *conversation* card only
(`Notifier.cancelConversation`), never `cancelAll()`. A future per-block card (a dedicated
confirmation/form notification, out of scope today) must survive a mark-read on the conversation
card — a pending confirmation still needs answering regardless of whether the surrounding thread
is "read." Nothing built for this distinction yet, since there is exactly one card, but it is why
mark-read's own cancel is already scoped narrower than `cancelAll()` rather than a shortcut that
happens to coincide with it today.

## 13. The body is derived on the client, once, and synthesised when absent

The notification body is the message's markdown reduced to plain text (`markdownToPlainText`) at
construction — no server-side field, no second derivation (architecture §5). A `Spanned` emphasis
reduction was tried and does not render on-device (`D49`). When `text` is absent the body is
synthesised from what the message *does* carry (`📷 Photo`, `🎤 Voice message`, a `confirmation`'s
own question); these are plain labels, not markdown, so nothing reduces them a second time.

**Text wins the line, but a message carrying both words and an attachment marks itself** —
`📷 here is the chart`, `🎤 listen to this`, `📎 the contract`, the same symbols and the same kind
precedence the synthesised labels use, so `📷` means one thing wherever it appears. The words still
win, and should: the agent's own sentence beats a label this file made up. But without the mark a
captioned photo read *exactly* like a message that carried no photo at all — the shade said less
than had arrived, which is §7b's problem in miniature and was found on glass, not in review. A line
the attachment already won needs no mark: it is the attachment's own label, and marking it would
only say `📷` twice.

`Notification.MessagingStyle` ignores `setContentTitle` outright, so a block's own title (a
confirmation naming itself, a form asking for input) has nowhere left to render as a title the way
it did under `BigTextStyle`. `MessageLine.of` folds it into the line itself instead —
`"$title: $body"`, plain text like every other synthesised label here, no `Spanned` bolding for the
same reason emphasis itself isn't bolded. Text and attachment lines carry no title to fold, so
they degrade to the plain body unchanged.

**`MessageLine.of` is also the pinned bar's and the pin drawer's line** — one reduction for every
place a message is named in a single line, so a change to it here changes what a pin reads as too.

## 14. One conversation card, one shortcut, one channel, permission asked once

Every Jarvis message becomes lines on **one conversation notification** —
`Notification.MessagingStyle`, posted at a constant `CONVERSATION_NOTIFICATION_ID`, never
`message.id`, since there is one shade entry to keep current rather than N to post.
`Notifier.notifyConversation()` rebuilds it from Room on every tickle with something new (§10): it
reads the unread rows fresh, never `extractMessagingStyleFromNotification`, which exists precisely
to avoid owning a transcript — this app already owns one in Room, and a shade-sourced card can
drift from it and dies with a swipe.

**A reply sent from the shade is the one deliberate exception to "rebuilt from Room."**
`Notifier.repostAfterReply` does not re-query Room for the card it posts — by the time it runs,
`NotificationActionReceiver` has already marked the thread read to the same true-newest id §12's
Mark read uses, so a fresh unread query would come back empty and the card would go blank. It
reposts the exact lines an atomic pre-write read already captured (`Notifier.captureUnread`, one
`unreadForNotification` call read into both the display lines and the true-newest id, never two
reads with a `markRead` write between them — a message arriving in that gap would otherwise be
marked read by the second read's cursor while never having appeared on the card), with the reply
appended as the reader's own line and `setOnlyAlertOnce(true)` so the user's own reply landing
back on the card doesn't re-buzz them (§10's re-alerting rule — a repost that echoes the user's
own action back, not a new arrival). Never cancelled, per Google's own guidance: a cancel here
would cost the user a second reply from the same card. The next tickle-triggered rebuild (§10)
reverts the card to a true view of unread on its own — this is a deliberate, self-healing
departure from "the card is a view of unread," not a second, competing definition of it.

**The card shows at most 8 lines, and states the true unread count when there are more.** The
query behind it fetches a wider window (32 rows) before dropping content-less ones, so an ordinary
run of skippable messages does not starve the display below 8. **It is a margin, not a guarantee** —
25 content-less rows among the newest 32 would still leave fewer than 8 lines while older
content-bearing unread sit outside the window. That is 25 consecutive genuinely-empty assistant
messages, which nothing in the contract produces today, and the honest fix if it ever happens is a
wider window rather than a claim that the window is enough.
`Notification.MessagingStyle.MAXIMUM_RETAINED_MESSAGES` (25) and the platform's own truncation were
always going to cap the card before this app's own number mattered — 8 exists only so a rebuild
does not map a long backlog (and, from the point images rejoin the card, fetch that many) for a
card that draws a handful. The overflow figure — a `setSubText` reading `"N unread"`, present only
past 8 — is **the same query behind `unreadCountFlow` and the jump-FAB badge**, never a second,
narrower definition of "unread": the shade and the in-app badge must always agree on how many
messages are waiting.

**A conversation notification needs a shortcut, and it stays.** `MessagingStyle` alone renders the
bubble-shaped card; the conversation *section*, bubbles, and conversation-specific system
affordances need a valid long-lived shortcut wired via `setShortcutId()` —
`ShortcutManager.pushDynamicShortcut`, idempotent and cheap enough to push alongside the channel on
every post. It adds a permanent "Jarvis" entry to the launcher's long-press menu on every device
this app now runs on — the accepted, intended cost of doing conversation notifications the Android
way, not a risk to design around.

Two fixed `Person`s back every line: the reader's own (a bare name — nothing in this app names the
signed-in user beyond that) as `MessagingStyle`'s own constructor argument, and a second, fixed
"Jarvis" `Person` (icon from the app's own notification icon) every Jarvis-authored line's
`setPerson()` carries — both built once and reused across rebuilds, not minted fresh each time.

One `messages` channel still (a channel's behaviour is the user's own in system settings, so the
app builds no UI for it), and one group key, shared by the one card that ever posts under it —
invisible for a party of one (the OS bundles a lone group member exactly like an ungrouped
notification) but the mechanism a future per-block card will need to bundle under the conversation
card the day one exists; removing it now only to re-add it later would be churn on a zero-cost
line. `POST_NOTIFICATIONS` (Android 13+) is still requested **once per install**, the first time a
signed-in user reaches Chat — asking before anything can notify would be a dead affordance.

## 15. A single, caption-less image message carries its picture; every other line is text

An image message's line is built as `"📷 Photo"` (§13) and then given a picture through
`MessagingStyle.Message.setData(mimeType, uri)` — the documented path for media in a conversation
notification, taking a content URI rather than a decoded bitmap.

**The message carries both, and the platform draws one.** Observed on device: where the data URI
resolves, the shade renders the picture *in place of* that message's text — expanded shows the
image alone, collapsed a thumbnail beside the card. So the `"📷 Photo"` text is not a caption
shown alongside; it is what the same message falls back to when there is no picture to draw. That
is why the fallback below is a real fallback and not a belt-and-braces nicety: it is the only
thing that line ever renders as, in every case where the image does not arrive. **An earlier
version of this section claimed the picture was "additive, never a replacement" and that both
would show. That was wrong, and only glass could say so** — the tests assert the `Message` object's
text and data, which are both genuinely set, and cannot see which one System UI picks.

Only the one message shape whose line already reads as a bare `"📷 Photo"` is eligible: text still wins the line over an attachment (§13's own precedence), and two or more
images fold into one summary line (`"📷 N photos"`) rather than either drawing a picture — a
captioned image or a multi-image message never gets one.

**`NotificationImageMaterializer` is the one collaborator that owns fetch, then write, as a
unit** — `Notifier` itself asks it for a `Uri` and knows nothing else about Coil or the hub's base
URL. It fetches the image through the app's one Coil loader (the same request shape, and so the
same disk-cache key, every inline surface in the thread already fetches through — populating
Coil's own disk cache as a side effect), then copies those bytes out to the app's existing
attachment cache file (`materializeAttachmentImage`, the same helper Share and the fullscreen
saver already read through) and resolves a `content://` URI for it through the app's one
`FileProvider`. No second cache layout, no second provider.

**The rule that governed the old picture still governs the new one**, and it is the reason this
section exists rather than being folded into §13: whatever the card shows for an image is
best-effort and must never cost that message its line, nor the rest of the batch its card. A fetch
that is slow, unauthenticated, failed, or unwritable falls back to the text line and still posts —
a bound (5s, covering the fetch **and** the write) exists only so one slow or dead hub cannot stall
the rest of a tickle's own card, never as a real budget. That was true of the bitmap and must be
true of the URI.

**A partially-written file is never handed to `setData`, and that takes a deliberate step —
`materializeAttachmentImage`'s own copy is not atomic.** It streams straight into its destination,
so a write interrupted by an `IOException`, or by the process dying mid-copy (a real possibility:
this runs on `JarvisMessagingService`'s own background scope, which the OS may kill at any moment,
the exact case this bound exists for), can leave a truncated file at the path the next rebuild's
own cache check would read as complete. `NotificationImageMaterializer` closes that gap itself:
it materialises into a same-directory temp file and renames it into place, one filesystem
operation, so the real cache file is only ever fully absent or fully written — never partial,
whatever kills the process in between.

**At most one fetch per eligible message, and the display cap (§14) already bounds how many of
those a rebuild ever attempts** — a message contributes at most one line, so at most one image, and
only §14's 8 displayed lines are ever candidates; there is no second, image-specific cap to keep in
step with it.
