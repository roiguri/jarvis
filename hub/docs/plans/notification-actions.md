# Notification shade actions — plan

`M10`, partial: the `MessagingStyle` migration to **one conversation notification**, inline reply
(`RemoteInput`), and a mark-read action. **Out of scope, staying in the `M10` line:** a dedicated
per-block action-notification (Confirm, "submit with defaults") and the `confirmations` channel
split — decision 2 below requires the design not preclude either arriving later.

Hub-side: **nothing**. Client-side: **no new dependency either — for a type-hierarchy reason, not
a dependency-count one.** `NotificationCompat.MessagingStyle` pairs only with
`NotificationCompat.Builder`, a different class hierarchy than the framework `Notification.Builder`
this file already posts through, so adopting it would mean converting the whole of `Notifier` — a
rewrite riding inside what is already this plan's biggest slice (M10.2), for zero gain. Framework
`Notification.MessagingStyle` slots straight into the builder in use. `ShortcutManagerCompat` has
nothing to bridge either: `ShortcutManager.pushDynamicShortcut` is `since="30"`, well under the
floor, so the documented push-one-shortcut call is simply available.

**`minSdk` is 35, and that is why this section is now four lines instead of three paragraphs.** An
earlier draft argued at length for `addDynamicShortcuts` over `pushDynamicShortcut`, because the
latter sat one level above a floor of 29 — reasoning that existed only to work around the floor and
died with it. Every API this pass touches is now far below the floor, which does not retire the
habit that found the problem: **any API level this plan or its builder depends on is confirmed
against `api-versions.xml` before use, never restated from recollection.** This file produced one
wrong level from memory (`pushDynamicShortcut` as 25; it is 30) back when one level could still
decide a design.

## Why this plan was rewritten

The previous version of this file sliced against **one notification per message**, OS-bundled by
group key. The owner has since settled on **one conversation notification for the whole thread**
(decision 1 below) — a different identity that mark-read, reply, and the style migration are all
defined against. Rewriting was cheaper than patching: three of the four remaining slices named an
identity that no longer exists.

`M10.1` (`push.md` §12, narrowed from *never writes read state* to *never infers it*) already
shipped against the doc, not the identity, and stands unchanged — its checklist tick folds into
M10.2's commit below, the first slice that lands after this rewrite.

An earlier build of the old M10.2 (per-message mark-read + a per-id cancel sweep) was stashed with
`git stash push -u`, so its untracked files — `NotificationActionReceiver.kt` and
`NotificationActionReceiverTest.kt` — rode along with it and are recoverable from `stash@{0}`'s
own untracked-files commit (`stash@{0}^3`). It is not being *popped* (the rest of that stash's
diff, the per-id cancel sweep chief among it, is superseded by decision 1), but the receiver and
its test are a real starting point, not a clean-room rebuild: `goAsync()` is claimed only after
the id extra is confirmed present (a stray broadcast never holds the process open for nothing),
`PendingResult.finish()` is reached unconditionally because the suspend work runs inside
`runCatching`, the launch rides `AppContainer.appScope` (which needs its existing `private` →
non-private visibility fix carried over, so the receiver can reach it via `JarvisApplication`),
and the receiver is unexported, targeted only by component. M10.3 below **lifts and adapts** that
pair rather than starting from nothing — the one real change is the cancel step, which collapses
from `notificationIdsToCancel`'s per-id sweep to a single `manager.cancel
(CONVERSATION_NOTIFICATION_ID)`, since decision 1 leaves only one id to ever cancel.

---

## The decisions this rewrite settles up front

**1. One conversation notification, constant id.** Replaces one-per-message. The id stops being
`message.id` (the whole reason the old cancel-sweep and the old per-message `PendingIntent`
request codes existed) and becomes a fixed constant, `CONVERSATION_NOTIFICATION_ID`. Every
consequence below follows from this one change.

**2. Conversation notifications need a shortcut — and it stays. Owner's decision.**
`MessagingStyle` alone renders the bubble-shaped card; the conversation *section*, bubbles, and
conversation-specific system affordances need a valid long-lived shortcut wired via
`setShortcutId()`/`setShortcutInfo()`. One thread ⇒ one shortcut, published via
`ShortcutManager.pushDynamicShortcut` — the documented call, and available outright at `minSdk`
35 — idempotent, alongside `ensureChannel()`. **Every device this app now runs on gets the full
conversation treatment**, so there is no degraded tier to design for; the floor raise is what
removed it.

The shortcut does one thing besides that, on every device: **it adds a permanent "Jarvis" entry to
the launcher's long-press menu.** That is not a risk to design around or an alternative to weigh
(cached vs. dynamic shortcuts is not this plan's call to make) — it is the accepted, intended cost
of doing conversation notifications the Android way. It stays on the glass-check list as something
to **look at** once built, not something to reconsider.

**3. The card is rebuilt from Room, not from the shade — capped at 8, and the cap is a build-cost
control, not a display decision.** Every rebuild queries `read_state` and `messages` fresh — never
`extractMessagingStyleFromNotification`, which exists precisely to avoid owning a transcript; this
app already owns one, and a shade-sourced card can drift from it and dies with a swipe.
`Notification.MessagingStyle.MAXIMUM_RETAINED_MESSAGES` is a documented framework constant, **25**
— the most the style itself will retain — and Android's own docs say plainly that "the number
displayed is up to the platform," smaller still and not this app's to choose. So there are three
ceilings in play: what this app builds (8), what the framework retains (25), what the OS actually
draws (the platform's own call, ≤ 25). The OS was always going to truncate before this app's own
number mattered — 8 exists so the app does not map 30 rows and attempt 30 image fetches for a card
that draws six. The SQL fetch itself pulls a wider window (32 rows) before mapping through
`NotificationBody` and dropping content-less rows (§13's existing silent skip), so a run of
skippable messages can't starve the display cap below 8 when 8 *do* have something to say.

**4. The card states the true unread count when it exceeds what's shown — one definition of
unread, not a second one.** The overflow figure is **the same query behind `unreadCountFlow` and
the jump-FAB badge**: every non-user message above the read cursor, content-less ones included.
Not a "how many of these have something to show" count — that would be a second, narrower
definition of unread existing nowhere else in the app, and the shade and the in-app badge would be
able to disagree about how many messages are waiting. Rendered as a short header distinct from any
message line (e.g. `Notification.Builder.setSubText("12 unread")`), present only when the true
count exceeds the 8 shown, absent otherwise.

**5. Reply survives; mark-read cancels.** Google's own guidance: never cancel after a reply, so
the user can send a second one from the same card. Decision 3 says the card is "a view of
unread" — those two are in tension the instant a reply also marks the thread read, because a
plain re-rebuild-from-unread would then show *nothing*. Resolved in M10.6 below by **not**
re-deriving from Room on a reply: the receiver captures the unread lines the card is showing
*before* marking read, appends the reply as the user's own outgoing line, and reposts that —
never cancelled, per Google. Mark-read, by contrast, has nothing left to show once it fires and
**does** cancel — the one call becomes `manager.cancel(CONVERSATION_NOTIFICATION_ID)`, not a
sweep. `push.md` §12 gets a line stating decision 3's exception plainly: unread-view is the rule,
a reply's own echo is the one deliberate departure from it, and it self-heals on the very next
real rebuild (§10's tickle-triggered one), which reverts to true unread contents.

**6. Read and handled are different facts — stated now for later.** Mark-read cancels the
*conversation* card only. A future per-block card (out of scope this pass, decision 2) must
survive a mark-read on the conversation card: a pending confirmation still needs answering
regardless of whether the surrounding thread is "read." Nothing to build for this yet — there is
exactly one card — but the rule is load-bearing for whoever adds the second one, so it is stated
in `push.md` now rather than left to be rediscovered.

**7. `NotifiedCursorStore` narrows; `read_state` takes over card content.** Today `push.md` §10
frames `NotifiedCursorStore` as "the id already posted." Under one conversation card that
framing stops making sense per-message — instead: `read_state.lastReadId` (Room) is what the
card's *lines* are built from (decision 3); `NotifiedCursorStore.lastNotifiedId` (DataStore)
narrows to **the alert gate** — has anything arrived since the last time this app buzzed the
phone, or would a repost right now just be a silent content refresh? `messagesToNotify` keeps its
exact existing filter (`role == assistant && id > lastNotifiedId`); if it comes back non-empty,
`JarvisMessagingService` triggers **one** rebuild-and-post for the whole tickle batch (not a
per-message loop) and advances the cursor **once**, to the batch's own newest id. If empty,
nothing reposts — a tickle that merged nothing new must not re-buzz a card that hasn't changed.

**8. Mark-read's id is the true newest unread, not the displayed one — and reuses the same fetch,
no second query.** The display cap (decision 3) is a rendering concern only. If more than 8
messages are unread, "Mark read" has to mean *all* of it — matching what `markRead` already means
everywhere else in this app (the composer's own advance-on-read is never capped to what's on
screen). The id baked into the Mark-read `PendingIntent` extra (and, in M10.6, the id a reply
advances to) is the max `serverId` among the same 32-row `ORDER BY serverId DESC` fetch decision
3 already runs to build the lines — that window always contains the true newest unread row by
construction, so no separate `MAX()` query is needed. **This is only honest because decision 4
states the true count on the card** — without it, the button would silently dismiss messages the
user was never told existed. That dependency is why decision 4 is not cosmetic and must not be
dropped later without re-examining this one.

**9. Marking read from the shade destroys the unread divider, and that is accepted.** With a
backlog past 8, pressing Mark read (or replying — decision 8 applies to both) advances the cursor
past messages the reader never actually saw. The next chat open then has no divider and lands at
the bottom, with no marker on the run that was never read. **This is the first mechanism in the
app that advances the cursor over unseen content** — every other advance-on-read path earns each
step by actually scrolling it past (`chat.md`, `ReadSession.advance`). Deliberate and accepted: it
is what the button means, and it's what every messaging app's mark-as-read does. The rejected
alternative — mark read only up to the newest *displayed* line — was considered and dropped:
the notification would immediately return with the remainder on the next tickle-triggered
rebuild, and read as a broken button that undoes itself. `push.md` states both the consequence and
the rejected alternative, not just the chosen behaviour.

**10. The group key earns its place, even alone.** `MESSAGES_GROUP_KEY` groups a party of one
today — invisible, since the OS bundles a lone member exactly like an ungrouped notification —
but it is precisely the mechanism a future block card (decision 6) will need to bundle
under the conversation card the day it lands. Removing it now to re-add it later is churn on a
zero-cost, zero-visible-effect line; kept as-is, `push.md` §14 gets one sentence saying a group of
one is inert, not vestigial.

**11. Tap routing loses nothing.** `EXTRA_NOTIFICATION_TAP` still carries no destination (`D8`
unchanged). The `PendingIntent`'s request code, previously `message.id` (needed because there
were N notifications each wanting their own `PendingIntent`), becomes the same constant as
`CONVERSATION_NOTIFICATION_ID` — there is only ever one tap target now. The intent itself carries
no per-message payload today either, so it can be built once and reused across rebuilds; rebuilt
per-post anyway for symmetry with the other actions, which is harmless.

**12. Persons.** `Notification.MessagingStyle(user: Person)` takes the *reader's* `Person` in its
constructor (a bare name is enough — nothing in this app names the signed-in user beyond that).
Every Jarvis-authored line's `Message.setPerson()` gets a second, fixed `Person` — name "Jarvis",
icon built from the existing `R.drawable.ic_notification` — built once and reused across rebuilds.
M10.6's reply line reuses the *same* Person instance the style's own constructor took, so it
renders outgoing without inventing a second identity for "the user."

**13. Block lines: `"$title: $body"`.** `MessagingStyle` ignores `setContentTitle` outright, so
`NotificationBody`'s existing `CONFIRMATION_TITLE`/`FORM_TITLE`/kind-derived title has nowhere to
render as a title. Folded into one plain-text line instead — no `Spanned` bolding (`D49` already
found that doesn't render on-device): `"Jarvis needs your confirmation: Restart the server?"`. A
new `NotificationBody.lineFor(message): CharSequence?` replaces the two-field `(title, body)`
consumption in `Notifier`; text/attachment lines are unaffected (`title` was already `null` for
those, so the combination degrades to plain `body`).

**14. §11's suppression, `cancelAll`, sign-out clear — all hold, unchanged.** The double-checked
foreground suppression now guards one rebuild-and-post instead of N per-message posts, same
timing, same reasoning. `cancelAll()` already cancels *every* notification this app has posted —
true before this pass (one per message) and after it (one, always) — no code change. Sign-out's
explicit `cancelAll()` call is untouched for the same reason.

**15. Alerting is per repost path, stated now rather than left for glass to discover.** Reposting
the same notification id **re-alerts** (sound/vibration) unless `setOnlyAlertOnce(true)` is set on
that build. Two paths repost in this pass, and they need opposite answers: decision 7's
tickle-triggered rebuild (a genuinely new message arrived) must alert — the default, so no flag is
set there. M10.6's reply-echo repost must **not** re-buzz the user over their own reply landing on
the card they just typed into — that repost sets `setOnlyAlertOnce(true)` explicitly. A rebuild
with nothing new never reaches `manager.notify` at all (decision 7's gate already stops it), so
there is no third path that needs a rule.

---

## M10.1 — DONE

`push.md` §12 narrowed from *never writes read state* to *never infers it*. Already shipped,
independent of everything above (it changed the doc, not the identity). Checklist tick folds into
M10.2's commit.

---

## M10.2 — The notification becomes one conversation · `after M10.1`

**Goal.** Replace the per-message `BigTextStyle`/`BigPictureStyle` post with one
`Notification.MessagingStyle` card at `CONVERSATION_NOTIFICATION_ID`, rebuilt from Room on every
tickle that has something new to say (decisions 1, 2, 3, 4, 7, 10, 11, 12, 13, 15). No action
buttons yet — this slice is the shape, mark-read and reply are their own slices on top of it.
Image messages render as their existing `"📷 Photo"` text fallback for now (§15's inline-picture
upgrade is M10.5, deferred so this slice stays reviewable on its own).

**Decisions this slice settles.** 1, 2, 3, 4, 7, 10, 11, 12, 13, 15 above, plus: the shortcut and
channel are both ensured lazily, idempotently, from the same call site (`ensureChannel()`'s
existing pattern extended, not duplicated). All framework APIs (header note) — no Gradle change.

**Named risk.** The shortcut is new surface area with a real, permanent, user-visible side effect
(decision 2's launcher entry) — accepted, not a risk to avoid, but still worth a deliberate glass
check rather than a unit-test-only pass, since it's the one part of this slice a test can't show
the owner directly.

**Files.**
`android/.../messaging/Notifier.kt` (constant id, `MessagingStyle`, shortcut, Persons, group key
retained, subtext overflow count) ·
`android/.../messaging/NotificationBody.kt` (`lineFor`, decision 13) ·
`android/.../messaging/JarvisMessagingService.kt` (batch trigger replaces the per-message loop;
one `notifyConversation()` call, one `markNotified` per tickle) ·
`android/.../data/cache/MessageDao.kt` (new query: assistant rows with `serverId` over the read
cursor, newest-first, `LIMIT 32`) ·
`android/.../data/cache/MessageCache.kt` (exposes the query; a small `CachedMessage → Message`
mapper alongside it) ·
`android/app/src/main/res/values/strings.xml` (shortcut label) ·
`docs/design/push.md` (§10, §13, §14 brought into line: decisions 7, 13, 10) ·
`android/.../test/.../messaging/NotifierTest.kt`, `NotificationBodyTest.kt`,
`MessagesToNotifyTest.kt` (updated) · a new DAO/`MessageCache` test for the capped unread query.

**Done when.** A Jarvis message renders as one conversation card at a constant id; a second and
third message accumulate as additional lines on the *same* card rather than stacking new ones; a
run past 8 unread still shows exactly 8 lines plus a stated true count (decision 4); an image
message still shows its `"📷 Photo"` line (picture itself lands in M10.5); the launcher's
long-press menu carries a "Jarvis" entry and the card lands in the shade's conversation section —
one case now, not two, since `minSdk` 35 leaves no device without it; existing
`NotifierTest`/`NotificationSuppressionTest`/
`MessagesToNotifyTest` assertions still hold in their rewritten form; foreground suppression and
sign-out clear both still fire on glass.

---

## M10.3 — Mark read from the shade · `after M10.2`

**Goal.** A **Mark read** action on the conversation card: a `BroadcastReceiver` that reads the
id extra (decision 8 — the true newest unread, not the capped display count), calls
`messageCache.markRead(id)`, and cancels `CONVERSATION_NOTIFICATION_ID` — the whole card, since
there is nothing else to leave behind yet (decision 6's future exception has nothing to guard
against until a block card exists). Lifted from `stash@{0}^3`'s `NotificationActionReceiver.kt` /
`NotificationActionReceiverTest.kt`, adapted for the single-id identity (see *Why this plan was
rewritten* above): the per-id `notificationIdsToCancel` sweep and its tests are dropped, replaced
by one `manager.cancel(CONVERSATION_NOTIFICATION_ID)` call.

**Decisions this slice settles.** Confirms decision 8's id-carrying rule and decision 9's accepted
divider-destroying consequence end to end, and states decision 6 in `push.md` prose even though
there is only one card to demonstrate it against today.

**Named risk.** `onReceive` runs on the main thread and the process may die the instant it
returns; `markRead` is `suspend`. The lifted receiver's shape is already right for this:
`goAsync()` claimed only after the id extra is confirmed present, the suspend work wrapped in
`runCatching` so `PendingResult.finish()` is reached unconditionally, the launch riding
`AppContainer.appScope` rather than `GlobalScope`-and-hope. `AppContainer.appScope` needs the same
`private` → non-private visibility fix the stashed attempt already made, carried forward as-is.

**Files.** `android/.../messaging/NotificationActionReceiver.kt` *(lifted from `stash@{0}^3`,
adapted)* ·
`android/.../messaging/Notifier.kt` (the action, built fresh on every rebuild with the current
true-newest-unread id) · `android/.../AppContainer.kt` (`appScope` visibility) ·
`android/app/src/main/AndroidManifest.xml` (unexported receiver, targeted by component only) ·
`android/app/src/main/res/values/strings.xml` (`notification_action_mark_read`) ·
`android/.../test/.../messaging/NotificationActionReceiverTest.kt` *(lifted from `stash@{0}^3`,
its per-id-sweep cases replaced with a single-id-cancel case)* plus a `NotifierTest` case for the
action itself.

**Done when.** Mark read on the card clears it without opening the app; the in-app unread divider
and jump-FAB count reflect the new cursor on next open, including the accepted case where a
backlog past 8 leaves no divider at all (decision 9); a stale action (id smaller than what a newer
tickle has since advanced past) never rewinds the cursor.

---

## M10.4 — The send path leaves the ViewModel · `independent`

Unaffected by any decision above — a pure move, unchanged from the prior version of this plan.

**Goal.** `ChatViewModel.stageAndEnqueue` (`cache.stageOutgoing` then `outbox.enqueue`) is the one
path every send funnels through, and it is private to a ViewModel a `BroadcastReceiver` has no way
to hold. Lift it to an app-scoped collaborator owned by `AppContainer`, alongside `messageCache`
and `outbox`. `ChatViewModel` delegates; no behaviour changes, no test rewritten to suit the
refactor.

**Files.** `android/.../data/outbox/` *(new seam)* · `android/.../AppContainer.kt` ·
`android/.../ui/chat/ChatViewModel.kt` · `android/.../test/.../` *(tests for the lifted seam)*.

**Done when.** Every existing `ChatViewModel` send test passes **untouched**; the seam is callable
holding nothing but an `AppContainer`; composer send, voice note, media preview and manual retry
all still go through the one path.

---

## M10.5 — The picture rejoins the card · `after M10.2`, independent of M10.3/M10.4/M10.6

**Goal.** §15's image message upgrades from the `"📷 Photo"` text line M10.2 shipped to an inline
picture via `MessagingStyle.Message.setData("image/*", uri)` — the documented path for media in a
conversation notification, which takes a **content URI, not a decoded bitmap**. §15's fallback rule
is unchanged and is still the whole point: anything short of a written, readable file — no session,
a slow or failed fetch, a failed write — falls back to that message's `"📷 Photo"` line while every
other line on the card still posts. One bad image must never cost the card.

**This section was rewritten after M10.2 landed, because M10.2 deleted what it described.** The
original text said this slice would adapt `AttachmentImageFetcher.fetch`, which "currently returns
an in-memory `Bitmap`", bounded by `BIG_PICTURE_FETCH_TIMEOUT_MS`. **Neither exists.** `MessagingStyle`
replaced `BigPictureStyle`, nothing read the fetcher any more, and CLAUDE.md forbids carrying what
nothing reads — so it and the timeout constant went with the picture machinery. This slice writes
that path fresh rather than adapting one, and the disk write is part of it from the start rather
than bolted onto a bitmap-returning API.

**What already exists and must be reused rather than rebuilt:**

- `attachmentImageLoader` (`AppContainer`) — the app's one Coil loader. Fetching through it is what
  populates Coil's own disk cache.
- `materializeAttachmentImage(destination, coilCache, imageUrl)` (`ui/chat/attachments/AttachmentFileCache.kt`)
  — copies bytes already in Coil's disk cache to a destination file. **Deliberately disk-to-disk: a
  cache miss returns `false` and never fetches** (Share's own never-fetches rule). So it cannot be
  the whole answer here — a message that arrived while the app was closed has never been rendered,
  so its image is not in Coil's cache and the fetch has to happen first. That ordering is the reason
  this slice is more than one line, and it is worth stating rather than rediscovering.
- `attachmentCacheFile` / `attachmentCacheFolder` and `attachmentFileProviderUri` — the existing
  cache layout and the app's one `FileProvider`, whose root is already declared in `file_paths.xml`.
  **No new provider, no second cache directory** — a second layout that could disagree with the
  in-app one is exactly what these helpers exist to prevent.

**The shape, then:** fetch through the Coil loader (populating its disk cache) → `materializeAttachmentImage`
into the attachment cache file → `attachmentFileProviderUri` → `setData`. Every step but the
orchestration already exists.

**Decisions this slice settles.**

- **The bound comes back, and where from.** `BIG_PICTURE_FETCH_TIMEOUT_MS` was deleted with the old
  fetcher, so this slice re-establishes a bound rather than inheriting one. It exists for the same
  reason it did before — not as a real budget, but so one slow or dead hub cannot stall the rest of
  a tickle's own card — and it now has to cover the write as well as the fetch.
- **What `Notifier` takes.** M10.2 narrowed its constructor to `(context, messageCache, chatForeground)`
  when the fetch left. The image needs a loader and a base URL back; decide whether they arrive as
  constructor parameters (matching the pre-M10.2 shape) or behind one collaborator that owns
  fetch-then-materialise as a unit, and say why. Prefer whichever leaves `Notifier` with fewer
  reasons to know about Coil.
- **How many images a rebuild may fetch.** The card draws up to `DISPLAY_LIMIT` (8) lines, so a
  naive implementation fetches up to 8 images per rebuild, on every tickle. Decide the rule and
  state it — this is the cost `push.md` §14 already names as the reason the display cap exists at
  all, and it stops being hypothetical here.

**Named risk.** This is the first disk write on `JarvisMessagingService`'s background scope, and it
runs while the process may be killed at any moment. Bound it, wrap it so one failure cannot escape
into the rest of the card, and do not let a partially-written file be handed to `setData` — a
half-written image is worse than the text line, because it looks like a bug rather than a fallback.

**Files.** `android/.../messaging/Notifier.kt` · a fetch-and-materialise seam under
`android/.../messaging/` *(new — the deleted `AttachmentImageFetcher` is not restored verbatim; it
returned a bitmap and this needs a file)* · `android/.../AppContainer.kt` (wiring) ·
`android/.../test/.../messaging/NotifierTest.kt` · `docs/design/push.md` (§15 brought into line
with what ships — it currently states the card carries no picture, which is true today and stops
being true here).

**Done when.** An image message shows its picture inline on the conversation card; a forced fetch
failure still posts the card with that message's line reading `"📷 Photo"` and every other line
intact; a forced write failure does the same; the bound holds; no second `FileProvider` root and no
second cache layout is introduced.

---

## M10.6 — Reply from the shade · `after M10.3, M10.4`

**Goal.** A `RemoteInput` reply action on the conversation card. The receiver: (1) in one atomic
read (no `markRead` write between the two parts, so a message that arrives in the gap is never
silently marked read without ever getting a line — see *Named risk*), reads both the card's
current unread lines from Room (the same capped fetch M10.2's rebuild uses) **and** the true
newest-unread id (decision 8's same fetch, no second query); (2) calls M10.4's seam with the typed
text, so the reply gets the same optimistic row, the same durable outbox work, the same
`client_msg_id` reconciliation as a composer send; (3) marks the thread read to that true-newest
id — **the same id decision 8 uses for Mark read, not merely the newest of the captured display
lines** (a content-less newest message would be silently dropped from what M10.2 captures for
display but must not be left unread by a reply, any more than by Mark read) — which also means a
reply carries decision 9's same accepted divider-destroying consequence when the backlog runs
past 8; (4) reposts the card built from the captured lines **plus** the reply appended as one
outgoing line under the reader's own `Person` (decision 12), with `setOnlyAlertOnce(true)`
(decision 15) so the user's own reply doesn't re-buzz them — never cancelled (Google's own
guidance, decision 5). The *next* real rebuild (a later tickle) reverts the card to a true view of
unread, per decision 5's stated exception in `push.md`.

**Decision this slice settles.** Decision 5's tension in code: confirms the captured-lines
approach over `extractMessagingStyleFromNotification`, and states in `push.md` that the reply
echo is a deliberate, self-healing departure from "the card is a view of unread." Also confirms
decisions 8/9/15 apply identically to a reply, not just to the Mark-read button.

**Named risk.** The reply is sent from a process that may have no session warm and may be killed
immediately after. The outbox's `CONNECTED` constraint and unique work already cover offline and
death — this slice proves that against the receiver's own entry point, not re-implement it. A
second risk specific to this slice: the captured display lines and the true-newest id must come
from **one** query result, read once before any write — reading them separately, with a
`markRead` write in between, could let a message that arrived in that gap be marked read by the
second read's cursor while never having been part of what the first read captured for display.

**Files.** `android/.../messaging/Notifier.kt` ·
`android/.../messaging/NotificationActionReceiver.kt` · `android/app/src/main/res/values/strings.xml`
(reply hint text) · `android/.../test/.../messaging/` · `docs/design/push.md` (decision 5's
exception, stated explicitly).

**Done when.** With the app force-stopped, a reply typed in the shade lands in the transcript on
next open; replying offline queues and sends on reconnect; the card shows the reply appended as
the user's own line and is **not** cancelled; the reply does not re-alert; the thread reads as
read to the true newest unread id (divider/FAB agree on next open, including the accepted no-
divider case past a backlog of 8); a second reply to the same card does not double-send; the next
tickle's ordinary rebuild replaces the reply-echo state with a true unread view.
