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

## 10. A message notifies at most once — a persisted, monotonic cursor

`NotifiedCursorStore` holds the id of the newest assistant message already posted, and
`messagesToNotify` filters `syncOnce()`'s merge to `role == assistant && id > lastNotifiedId`.
**Persisted** (DataStore), because a process restart between two tickles is exactly when a closed
app is woken, and an in-memory cursor would re-notify everything the sync re-merges. **Monotonic
within a world, reset across worlds.** `markNotified` never rewinds — protection against a *stale
tickle callback* landing after a newer one already advanced the cursor mid-world — and that guard
stays untouched by the reset below; they are two different operations, not one weakened into the
other. The cursor advances whether or not the post itself succeeded — a failed `notify` is logged,
never retried into a loop.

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
**twice** in `Notifier.notify`: once after the body is decided (a suppressed post costs nothing
past that), and again immediately before `manager.notify`, because the best-effort image fetch can
await up to five seconds and the chat can foreground during it — only the second check catches a
`cancelAll()` that fired mid-fetch.

**Sign-out is the shade's other clearing edge, and it is not optional.** A notification already
posted survives foregrounding the chat only until `cancelAll()` runs there — but it survives
sign-out entirely unless something else clears it, because sign-out never goes through Chat's own
foreground entry. `MenuViewModel.signOut` calls it directly, right after `SessionRepository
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

## 13. The body is derived on the client, once, and synthesised when absent

The notification body is the message's markdown reduced to plain text (`markdownToPlainText`) at
construction — no server-side field, no second derivation (architecture §5). A `Spanned` emphasis
reduction was tried and does not render on-device (`D49`). When `text` is absent the body is
synthesised from what the message *does* carry (`📷 Photo`, `🎤 Voice message`, a `confirmation`'s
own question); these are plain labels, not markdown, so nothing reduces them a second time.

## 14. One channel, grouped by the OS, permission asked once

One `messages` channel (a channel's behaviour is the user's own in system settings, so the app
builds no UI for it). Notifications share one **group key** and the OS bundles them on its own
(`minSdk` 35) — **no explicit summary notification**, since its `contentTitle` does not surface at
this API level. `POST_NOTIFICATIONS` (Android 13+) is requested **once per install**, the first
time a signed-in user reaches Chat — asking before anything can notify would be a dead affordance.

## 15. The image is best-effort and never fails the notification

An image message decodes a `BigPictureStyle` picture (and a collapsed `setLargeIcon` thumbnail)
via the app's existing Coil loader, bounded by a five-second timeout and wrapped so no thrown
fetch escapes. Anything short of a decoded bitmap — no session, a slow or failed fetch — falls
back to the plain body line and still posts. A bad fetch for one message must not cost that
message its notification, let alone the rest of a tickle's batch.
