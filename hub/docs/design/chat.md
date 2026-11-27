# Client chat — invariants

The Android chat pipeline: the message cache and its reconciliation rule, the send
outbox, the live SSE stream, how a thread is scoped to an identity, where text handed in
from outside the composer lands, and the composer's `/` command menu. What follows is what
must stay true, and what breaks if it changes — not a walkthrough.

## One cache, one lock, one reconciliation path

Every writer — a send being staged, a `message_created` over SSE, a `since=` page from
catch-up, a Paging refresh — goes through `MessageCache`, and every public method that
writes holds the **one `Mutex`**. A user scrolling up while a reply arrives is not exotic;
two writers reconciling the same thread at the same instant is the exact race the Matrix
iOS SDK shipped as store corruption. The lock is the whole design. Do not add a write path
that skips it.

## Dedupe by identity, never by content

A message legitimately arrives twice — once live over SSE, once in a `since=` page fetched
by a catch-up that fired at the same moment. Both are matched and **merged onto one row**,
never appended:

- a **hub** message by its `serverId`;
- **our own** message by its `clientMsgId` — the idempotency key we minted before sending,
  which is how a row we are already showing recognises itself when the hub hands it back
  wearing its canonical `id`.

The unique indices on both columns are the backstop: a code path that slips past this class
fails the insert loudly instead of silently doubling a message. `client_msg_id` **is** the
send-reconciliation key (architecture §5) — adopt the canonical server `id`, never insert a
second row for a message we already staged.

## The delivery states mean specific things, and one of them is a rejection only

`QUEUED` (clock) → `SENT` (✓, the hub accepted it) → `DELIVERED` (✓✓, the agent received it).
`FAILED` is a **hub rejection only** — a 4xx. Offline does **not** fail: the outbox holds a
`CONNECTED` constraint, so an offline send never reaches the network and sits at `QUEUED`
(architecture §4). A 5xx or a network error is `Deferred` and retried, never `FAILED`. The
old app's third state was *failure*; this one is *delivery*, and conflating them is how a
transient blip would start lying that a message was lost.

The state is **derived, not stored twice**: `DELIVERED` iff `delivered_at` is present, and
the transition is monotonic — an update never drags `DELIVERED` back to `SENT`. The ✓✓ tick
is UI-gated on `isUser`; the hub never stamps `delivered_at` on an assistant row, so the
guard is belt-and-suspenders, but it is asserted, not enforced — keep the gate.

## A missing serverId is the "the hub never saw this" signal

Two rules key on it, and both matter:

- **Cursors come only from rows that have a `serverId`.** `syncAnchor` (`since_id`) and
  `backCursor` (`before_id`) select `WHERE serverId IS NOT NULL`. An unsent row must never
  become a cursor — hand the hub a client-minted id as a `since_id` and it answers a message
  it has never heard of.
- **`resetHistory` keeps what the hub never accepted.** It deletes `WHERE serverId IS NOT
  NULL` — so `QUEUED` (still trying) and `FAILED` (rejected) rows both survive, because both
  are the user's own words that exist nowhere else. Keying on `sendState != 'FAILED'` would
  spare the rejected row and silently drop the still-queued one, which is no less lost.
  `clear()` (sign-out) takes everything, unsent included — there is no one left here to owe
  those words to.

## The cache is destructive forever, and re-syncs by cursor

It holds nothing but a view of hub state plus the handful of not-yet-accepted rows above, so
Room is `fallbackToDestructiveMigration` in both directions (architecture §7c) — and it
**stays** that way: Room is a cache, re-synced from the hub by cursor, so it never migrates.
A7 gave the *hub* forward migrations; the client did not need them.

**Rebuilt-hub detection (A7.4, shipped — D20).** A hub *rebuilt* underneath the client reuses
ids from 1, and `GET /v1/messages` returns no error for an unknown `since_id`, so a naive client
would merge stale rows with new. The client detects this by **history epoch**: the hub serves a
`history_epoch` on `/v1/health` (minted once per database), and on the connect edge the client
compares it against the last-synced epoch — a change means a different database lineage, so it
drops cached history (`resetHistory()`) and re-syncs from newest. Id reuse cannot fool an
identity keyed to the database itself. The old lost-anchor recovery that fired on a `400` the
hub never sends was **retired** — it was always inert. (The reset→reload rests on Room's
PagingSource invalidation; that glue has no red-test guard — accepted, proven on glass.)

**A rebuild is a second, independent trigger for the visit reset §6c otherwise scopes to a
foreground return — and it can fire mid-visit, with the chat continuously foreground the whole
time.** `ChatViewModel.onReconnectHealthCheck` runs off `EventStream.reconnected`, not off any
lifecycle edge, so no foreground return is coming to reset the divider snapshot, the landing flag,
the position input to the landing decision, or the advance guard on its own — they would otherwise
go on naming an id-space `resetHistory` just discarded, and the landing decision would sit on
`Wait` forever (`dividerIndex` never resolves against a boundary drawn from ids the new history can
never exceed, and `hasReadAnchor` reads false-positive against it too). `onHistoryRebuilt` resets
exactly those four, sharing `onChatForegroundReturn`'s null-first re-snapshot for the same
race-closing reason — and pinning the position input back to "left from the bottom", since a
rewrite invalidates whatever history a stale scrolled-up booking once pointed into just as
thoroughly as it invalidates the divider (see "A visit is a foreground return" below for what that
input is and why it exists at all). **It does NOT call `EventStream.beginSession`, though, and
that is deliberate, not an oversight**: `reconnected` fires only after THIS connection's own
attach, by which point `run()` has already carried `caughtUp` past its catch-up and set it `true`
for the rest of that connection's life — resetting it here would leave nothing left to raise it
again. Nothing needs it raised again anyway: the rebuilt hub's history is recovered by Paging's own
REFRESH, which the cache invalidation above
already triggers, not by a second catch-up over an anchor that no longer means anything.

## SSE reconnect is refetch-then-attach, never mid-stream resume

The hub's fan-out is ephemeral: a message published while we were disconnected is gone from
the stream. So a reconnect is **catch up by cursor, then attach** (architecture D20) — fetch
`since=` the newest synced id, walk forward while `has_more`, merge each page onto the one
cache, and only then start reading the socket. Resuming the stream mid-flight would silently
lose the gap. The initial load owns the first fetch, so an empty cache catches up nothing.

**Catch-up finds new rows; it can never find a changed one.** A `message_updated` (✓✓, a block
resolution) changes a row already below the cursor, so one missed while detached is gone for good
unless the client asks again. It asks for exactly the rows that can still change — the **open** ones:
a synced user row still at `SENT`, or a row with an unresolved block — re-reading each by id
(`before_id=<id+1>&limit=1`, no dedicated endpoint) and applying it as an update. Normally zero rows,
or the message just sent. The pass runs after catch-up (before attach), in the closed-app `syncOnce`,
and **once more right after the attach**: refetch-then-attach has a window between the two, and a
queued offline send lands its ✓✓ inside it — the agent acks within a second of the send flushing,
while the stream is still reconnecting. Every update is monotonic (✓✓ never reverts, a resolved
block never reopens), so the pass and a live event can apply in either order — and the cache
enforces both, since a refetch read before an update can land after it. *Break it* — drop the
post-attach pass — and offline sends sit at ✓ until the next foreground. **No test pins that pass**:
it lives inside `listen()`, past the socket attach no unit test reaches, so it is checked on device
(airplane mode → send → back online reaches ✓✓ without leaving the chat). The whole scheme leans on
architecture §5's invariant that every update leaves an open state the client can see.

## The reachability banner clears on the attach, because only the attach proves the hub answered

A failed Paging `RemoteMediator` REFRESH raises the "couldn't reach the hub" banner, and a
failed REFRESH clears only on an explicit `retry()` — the catch-up's own Room writes invalidate
the local `PagingSource` but never re-drive the mediator. So a reconnect has to *tell* the
banner to retry, through a non-latching `reconnected` edge on `EventStream`. It fires inside
`listen()` **after the socket attaches**, never after `catchUp()`: catch-up is best-effort and
returns normally whether the hub answered or not, so emitting there fires once per reconnect
interval through a *sustained* outage and blinks the banner. The attach either happened or it
did not. It is an edge (a `SharedFlow`), not a level — clearing a stale error happens once per
recovery — and is deliberately **separate from `caughtUp`**, the per-visit `StateFlow` the
landing logic reads: `caughtUp` latches and must not be repurposed as a repeat "just reattached"
signal. The banner itself stays event-driven — shown only on a real failed refresh, cleared when
`reconnected` proves reachability — so it never becomes the ambient network indicator D22 rejected.

## The stream is foreground-only, and cancelling a blocked read must close the socket from a sibling

The connection lives only while the chat is foregrounded (`LifecycleStartEffect`:
connect + Paging refresh on start, disconnect on stop) — a background socket is a battery
and a leak, and §6b's foreground sync is the same refresh. The load-bearing subtlety:
`EventSource.readMessage()` **blocks**, and `invokeOnCompletion` does not fire while a
coroutine is blocked in a native read. So cancellation cannot close the source from the
reading coroutine — a **sibling coroutine** (`launch(Dispatchers.IO, start = UNDISPATCHED) {
awaitCancellation() finally close() }`) does. Without it, `disconnect()` returns but the socket
stays open, and every foreground cycle leaks another connection. This was a real bug caught in
review and verified fixed on-device (connection count returns to baseline on background).

**That sibling needs both halves of its declaration, and each guards a different failure.**
`UNDISPATCHED` runs the body inline as far as `awaitCancellation()`, which is what has the closer
*installed* before the read below begins — win the race the other way and the close arrives after
the read has already blocked, which is the deadlock the sibling exists to avoid. `Dispatchers.IO`
is where the resume after cancellation lands, and closing a socket is network work: this whole
stream is launched from `viewModelScope`, so without it the teardown runs on the main thread and
StrictMode logs a `NetworkViolation` on every background. The dispatcher reads like noise beside
`UNDISPATCHED` and is not.

**The same applies to the close in `listen`'s own `finally`**, which runs after the `IO` block has
returned and is therefore back on the main thread too. It is wrapped in `NonCancellable` as well as
`IO` — the usual way to reach that `finally` *is* cancellation, and a plain `withContext` in a
cancelled scope throws before closing anything, leaking the connection the block exists to release.

## The "Jarvis is thinking" indicator rides the newest row — it is not a list item

The indicator is sourced from `EventStream.thinking` — a `SharedFlow<Long>` of `ttl_ms`, one value
per `agent_thinking` frame, parsed and emitted straight off the wire inside `listen()`. It bypasses
`ChatEventHandler` on purpose: the handler decodes every frame as a `MessageDto` before dispatching,
and a beat is not one — routing it through there would have the frame silently dropped on the failed
decode rather than reaching the indicator at all.

**Beat-driven, TTL-retired.** The agent re-asserts "working" on a cadence for the life of a turn;
nothing on the wire announces the end. `ChatViewModel.onThinkingBeat` restarts a `ttl_ms` countdown
on every beat it sees, and lets the flag drop when that countdown lapses with no next beat — this is
what clears it within `ttl_ms` when the agent is killed mid-turn, with no timeout to guess and
nothing hub-side to notice the death.

**It is drawn inside the newest message row, not as a row of its own, and that is load-bearing.**
`ChatScreen` renders it beneath the bubble of whichever row is newest, gated on that row being the
user's own. The obvious alternative — an `item {}` of its own ahead of the thread rows — was built
and abandoned: this screen derives scroll anchoring, the unread-divider landing, the jump-to-newest
targets, the sticky day pill **and the read cursor** from list positions, so an extra item renumbers
all of them at once — the same reason dividers are headers carried by a message rather than items
(*The cache is newest-first*). Built that way once, it cost a set of row-space/list-space
conversions at nine sites, and missing one silently advanced the read cursor onto the wrong message. Riding an
existing, already-keyed row costs none of it: there is no index to shift, and nothing is inserted or
removed at the edge `reverseLayout` anchors against.

**`isThinking` is a permission to draw, not a position.** Because the indicator follows whichever row
is newest, nothing has to agree with Paging about *when* a reply reached the screen. When the reply
lands it becomes the newest row, so the indicator stops being drawn in the *same composition* that
draws the reply — one layout change, with no timing coordinated between two systems. An earlier
version hid the row off the `message_created` event instead, which over-corrected: the Room write is
done by then, but Paging still has to invalidate, reload and recompose before the reply is on screen,
so the row vanished and the message appeared a moment later — two separate shifts on the phone.
That is now structural rather than synchronised, and `ChatViewModel.onMessageArrived` can retire the
flag straight off the SSE event again: clearing it a few frames early costs nothing visible, and
leaving it set would let the next send skip its own grace window.

**The cost is that an agent still working after sending a message shows nothing**, because the newest
row is no longer the user's. It under-claims rather than over-claims, which is the side of §7b to err
on. A second, unrelated inbound `message_created` mid-turn still retires the flag early — the client
cannot ask which turn a message belongs to, the missing correlation key §5 records as deliberately
absent (`meta.turn_id`) — but the turn's next beat re-raises it within one cadence, so the row hides
something true rather than ever showing something false. Sending a *second* message mid-turn is not
affected: that row is the user's own and the newest, so the indicator simply follows it.

**A sub-second turn must not flash the row**, the same problem `ChatViewModel`'s confirmation tap
already solves with `CONFIRMATION_AWAITING_GRACE_MS`: `onThinkingBeat` delays the visible show by
`THINKING_SHOW_GRACE_MS`, and `onMessageArrived` cancels that pending show outright if the reply
beats the grace window, so an effectively-instant turn shows nothing at all rather than a one-frame
flicker.

**Foreground-only, never persisted, never a `ThreadRow`.** The indicator lives only while `connect()`
holds the stream open — `disconnect()` cancels its jobs and drops the flag, so a backgrounded chat
never carries a stale "thinking" into its next foreground session; a still-running turn's next beat
re-raises it within one cadence of returning. It is never written to `MessageCache` or Room — there
is no row to persist, no cursor, nothing a reconnect's refetch-then-attach needs to recover, because
the beat itself is the recovery. It is not a `ThreadRow` either (see that type's own KDoc on why
furniture stays out of the cache and the cursor): it is chrome drawn inside a row, not a row.

## What the thinking indicator draws, and what must stay true of it

The indicator is an `OrbitCore` glyph beside a rotating spell. The numbers live in
`ui/components/OrbitCore.kt` and `ui/chat/ThinkingIndicator.kt`, where they read as
what they are; the rules below are the part that a future edit can break without
breaking a test, and they came from a design the repo no longer contains — variant
`5g` of the owner's `Jarvis Thinking` design file, staged in-thread by a companion
file whose glyph matched it keyframe for keyframe.

**Reduce-motion freezes the glyph; it never merely slows it.** This is the most
animation-heavy thing in the app and the only one that never stops on its own, so a
slowed version keeps exactly the perpetual motion the setting exists to remove.
`Motion.kt` already commits to "every entrance here degrades to *just appear*", and
this is the strictest reading of that. The frozen frame holds every dot at full
presence rather than wherever its pulse happened to be — a glyph caught mid-fade
reads as broken rather than as stopped. The word still rotates when motion is
reduced: it is the movement that is unwanted, not the content.

**`speed` is one clock for the whole glyph, the pulse stagger included.** Every
duration multiplies by it. Scaling the rings but leaving the stagger at its raw
value drifts the orbiting dots out of step with the ring carrying them, and the
drift grows for as long as the turn runs. **Lower is faster** — the ladder's numbers
count *down* as a turn runs longer.

**Elapsed time drives hue and speed together, and the whole row escalates as one.**
The word takes the tier's hue alongside the glyph. What the tier does *not* touch is
*which* spell is drawn: the pool and its weighting are identical at every tier. A
word left at the resting hue beside an escalated glyph reads as a state half-finished
rather than one chosen.

**The tier outlives the burst that produced it, deliberately.** Clearing `isThinking`
only *starts* the row's exit animation — the glyph keeps drawing for the length of
that fade, and resetting the tier in the same breath repaints an escalated turn back
down the ladder in front of the user. It is worst on a turn that died, where the top
rung is the one thing worth showing. The clock stops on teardown; the rung stands.
Nothing reads the value while no turn runs, and arming the next burst sets it back to
the resting tier before the row is drawn again. *(Three unit tests once asserted the
reset, so every run agreed with the bug — it took a look at a real turn to catch.)*

**The elapsed clock lives in the ViewModel, and starts at the turn's first beat.**
Not in the composable, or a rotation mid-turn restarts the ladder at the bottom. Not
at the grace-delayed show either: the beat is the earliest instant the client has any
evidence a turn is running, and counting from the show discards the whole grace
window — worse after a reconnect delays it further.

**The spell pool is a curated list, not the corpus.** It is `dariusk/corpora`'s
spell list (CC0) minus rows dropped for four different reasons, recorded per row in
`ThinkingSpellbook.kt` rather than as one blanket note. Two of the drops are the
owner's taste with no rule behind them, and are pinned by a test precisely because
they are the ones that cannot be re-derived from a reason. Two real English words
were ruled *in* and are pinned for the same reason, so a later reader does not "fix"
them to match the ones cut for being ordinary English. The pick is weighted by set
membership, never a number per row, so the list stays a list.

**The row must never jump as the word changes.** Spells run from three characters to
twenty-one. The glyph sits first in the row and the word after it, and Compose
transforms affect drawing rather than measurement — so nothing the word does to
itself can move the glyph. Each character is its own composable rather than the word
being one `Text`, which is what lets a multi-word spell keep its spaces while every
character still carries its own staggered settle.

## A thread is scoped to (server, account), together

The identity that owns a thread is the pair `(baseUrl, userId)` — **not** `deviceId`, not
`displayName`. Re-pairing the same account after a token loss keeps the thread; signing in as
a different user, or the same user on a different server, wipes it; sign-out wipes everything.
The clear happens only after the new session is safely persisted, so a failed switch strands
nothing. `baseUrl` is compared trimmed of a trailing slash — untrimmed input reaches this
layer, and a stray `/` must not read as a different server and throw away a live thread.

## The cache is newest-first, and the list is its absolute positions

The paged read (`MessageDao.pagingSource`) orders **newest-first** — position 0 is the newest
row. `reverseLayout` puts position 0 at the bottom, and scrolling toward older walks toward
*higher* positions — Paging's ordinary **APPEND** edge. A cold load is anchored at position 0, so
a thread that opens at the newest message needs position 0 to *be* the newest, or Paging loads
older pages relentlessly from the wrong end and strands the view.

**There is one pager, with placeholders on, and it is never rebuilt.** The pager's source is
Room's own generated one, which already reports the total count and supports jumping, so every
message has a stable absolute position and an unloaded one is a null slot rather than a missing
row. The list is `items(count, key)` straight over that, so **list position = message position**:
a position means the same message before and after any reload, and a reload can only change what
is *loaded* at a position, never what the position *is*. This is the invariant everything below
leans on. The earlier design rendered a floating window of loaded rows with placeholders off, so
an index meant a different message every time the window was rebuilt — the cause of both the
landing bug and the fling loop (below), and the reason nothing derived from a list index could be
trusted across a reload. `maxSize` is about 500 rows: memory holds the neighbourhood being read,
the disk keeps everything, and an evicted page is a placeholder that refills from Room in
milliseconds. Raise it and a long session carries the whole thread in memory; drop it under
Paging's floor and the pager refuses to build.

Three consequences carry weight:

- **Older history backfills on the APPEND edge, and REFRESH must leave pagination open.** The
  mediator pages the history older than the oldest synced row (`before_id`) on `APPEND`; the
  `PREPEND` edge is a no-op (the live tail enters via `cache.adopt`, never a paging load). A
  REFRESH that reported `endOfPaginationReached` would mark *both* edges ended and APPEND would
  never fire — so REFRESH reports it **false**, and the true top of history is detected in
  APPEND (an empty or `!has_more` before_id page). Paging sees the reader through `items(count)`
  itself — reading an item at a position *is* the access that arms prefetch — so there is no
  manual hint, no map from list rows to paging indices, and nothing for a future edit to forget
  to keep in step. A backfill's own write invalidates the source and Paging reloads around the
  reader's position, which is now stable in absolute terms, so a scrolled-up view is never
  re-windowed from under the reader.
- **Two orders, tied both ways.** `pagingSource` is `... serverId IS NULL DESC, serverId DESC,
  localId DESC`, floating unsent rows to position 0 (newest/bottom) with the latest-queued of them
  first; `MessageDao.all` stays oldest-first for the tests to read against. Each keys its
  `localId` tiebreak the same direction as its `serverId`, or multiple unsent rows stack
  backwards. The cursors (`newestSynced`/`oldestSynced`) are value queries — order-independent.
- **The count query for a message's position and `pagingSource`'s `ORDER BY` are one fact in two
  places.** The position of a message is the number of rows that sort before it in that order;
  off by one lands the reader on the neighbour rather than failing loudly. Change either and
  change both.

**Why the deep fast-fling flicker cannot form.** With the old relative window, a backfill's
write invalidated the source, REFRESH rebuilt the window to `initialLoadSize` rows, and a deep
reader was clamped onto the new window's older edge — which re-fired the backfill: a
self-sustaining APPEND↔REFRESH loop that snapped the reader newer and flickered toward the oldest
message, only when deep *and* fast. The loop needs the reset to move the reader's index. With
absolute positions the reader's index is the message's position, a refresh reloads *around* it
(Room's refresh key is the reader's own position, in the same coordinates as the list), and the
access that re-fires the backfill comes from a position that has not moved — so the second pass
finds nothing new to ask for and the chain ends. `prefetchDistance = 2×PAGE_SIZE` stays; it
widens the margin and was never the cause. An `initialLoadSize` tune and a drag-gated
loop-breaker were tried and rejected before this (the latter stalled at the loaded edge).

**Dividers are headers carried by a message, not rows between messages.** The list has exactly as
many items as there are messages, because an extra item per divider would put list position and
message position out of step again — the original sin. A day divider or the unread divider is a
header drawn *above* the message it belongs to, decided by a pure `decorate` of that message
against its **older** neighbour (newest-first, so the next position): a day change or the frozen
unread boundary. Because the decision needs the older neighbour, **a header waits while that
neighbour is still a placeholder** — drawing a day header against an unknown neighbour would show
a date break that vanishes on load, and a header popping in must never move what is being read,
so it appears above the message without shifting it. The oldest message in the cache has no
older neighbour and carries its day header unconditionally. A message whose date will not parse
carries none rather than guessing.

**A placeholder is a quiet skeleton and is never treated as a message.** An empty slot draws a
faint bubble-shaped block in the chip colour with no fake text lines — it is rarely seen, since a
page loads from Room in milliseconds, and anything louder would flash. It has no `serverId`, so it
is **never advanced over as read**; it is **never part of a selection run** (a run stops at one,
as it does at a header); the **sticky day pill hides** while the topmost visible slot is empty,
because no date is known for it and a guessed one would be wrong half the time; and the
follow-bottom and thinking-row logic, which read the newest position, treat a null there as "not
yet" rather than as "no newest message".

**`buildThreadRows` is gone as a concept**: nothing interleaves furniture into a message list, so
there is no oldest-first walk, no reversed view and no list-space/row-space conversion left to
get wrong.

## Landing on a message far back walks the cache to it; it never windows around it

A search hit, a pin or a reply's quote names a message id, and the thread has to be showing it.
It gets there by repeating the ordinary `before_id` backfill until the cache holds it — **not**
by fetching a page centred on the target.

**The reason is contiguity, and it is load-bearing for four other things.** The cache is one
unbroken newest-first range (*The cache is newest-first*), which is exactly what lets the back
cursor alone answer *"do we hold this yet"*. A window fetched around the target would leave the
tail, a gap, and an island — and the APPEND cursor, the day dividers, the unread divider and
the read cursor all assume adjacency. Every one of them would then be deriving from a list with
a hole in it. One round trip per page is the price of not having that hole. The walk is needed
at all because **an uncached message has no position**: the position is a count over rows that
are not there until they are fetched.

**The walk has exactly one stop condition: the back cursor must move.** Not *"the page came
back empty"* — that is only one of the ways a trip can fail to get closer, and the rule built
on it loops forever on the others. A page holding nothing older than where it started leaves
the cursor exactly where it was, whether it came back empty, held only rows already cached, or
did something no one has thought of yet. Testing the cursor asks the only question that
matters — *did this trip get us closer* — so it covers all three without enumerating them.

**A target the walk cannot reach is said out loud, and it is not the same as a failure.** Out
of reach is final: the thread stays where it is and reports it, because retrying cannot change
the answer. A network failure keeps whatever the earlier pages already merged, so a retry
resumes from where it stopped rather than starting the walk again.

**A landing is: walk if uncached → absolute position from Room → scroll → confirm.** Once the
row is cached its position is a single count query, and the list is scrolled to that position
with one `scrollToItem`; the pager is not touched and nothing is waited for to "become present",
because every *cached* position exists in the list. **Except straight after a walk:** the walk's
pages are in Room before the list has re-read its own length, so for a moment the target's
position lies past the end of a list that is still the old, shorter one. The landing therefore
waits — bounded, like every wait here — until the list covers the position **and** that slot has
loaded, and never reads "past the end" as an answer: doing so spent the attempt at once and left
the scroll clamped to the old end, which on a phone over a slow link landed hundreds of messages
short (seen on glass; on the emulator the list caught up too fast to show it). This is the part that was got wrong once, on glass, with
every test green: the old landing rebuilt the pager around the target, and a target that was
*already* in the shown window matched in the **old** snapshot (row 134 of 184); the rebuilt
snapshot then replaced it (the target at row 18 of 313) and the list kept index 134, landing
about 116 rows too old. Search, pins and reply quotes were all affected. A patch that accepted a
snapshot only when its newest id stayed within a predicted bound was tried and rejected — it hung
on a repeat tap and on an arrival during the landing, and still mis-landed with unsent rows in
the cache. Detection was the wrong layer: a window that can be rebuilt under the reader will
eventually be, and the cure is for position to mean the same thing before and after.

**The confirm step is what makes the landing always resolve.** A live arrival between the count
and the scroll shifts every older message one position down, so the position just computed is
one short. After the scroll the landing checks that the message at the target position *is* the
target and, if not, **re-queries once** and scrolls again. The retry is bounded — one — because a
second arrival inside that few-millisecond window moves the reader by a row, not a hundred, and
an unbounded loop is a way for a busy thread to hold the landing forever. A second tap on a
different target cancels the first landing outright.

**A landed message sits near the middle of the screen**, with context before and after it. The
old landing put it at an edge, which answers "where is it" and not "what was around it" — and a
search hit or a quoted message is read in its context. Reverse-layout `scrollToItem` anchors to
the bottom, so the scroll is offset to centre the row rather than relying on the default.

**The request is raised by the thread and cleared by the screen, and that split is deliberate.**
Only the screen knows whether the scroll actually happened. Clearing it in the ViewModel would
drop a landing that never occurred; leaving it uncleared would re-land on every recomposition and
fight the reader from the moment they scrolled.

**The landed message is picked out until the first press anywhere.** The landing is an answer
to a tap, and after a five-hundred-day jump nothing else on screen says which row is the
answer. It borrows the selection tint rather than inventing a second highlight language, and
the clearing press is observed at the Initial pass and never consumed — clearing is a side
effect of whatever the press was for, never a tap the reader loses. A rotation drops it
deliberately: the reader is already looking at the thread, and re-painting the highlight would
re-answer a question they stopped asking.

**Nothing pins the window, so nothing has to release it.** There is no anchored state to leave:
the FAB, a hand-scroll to the present and a landing are all a scroll on the same list, and the
follow-scroll is suppressed or not by `followBottom` alone, never by how the reader got there.

**The trip moves nothing else.** Not the read cursor, not the sync anchor, not the unread
divider, not the jump-FAB — it only makes rows present that were already the reader's history.

## The list follows the newest message down, keyed on identity

At the bottom, a new message (a send, or an SSE reply) scrolls into view; scrolled up, it must
not (§6c). The follow-scroll keys on the **identity of the newest row** (`localId` at
position 0; a still-empty slot there reads as "not yet", never as a new newest), not the item count — a robust signal for *who is newest*, gated on a `followBottom`
flag that flips only on a settled user scroll. A user's own send force-sets that flag, because a
deliberate send is a "show me what I wrote" even if you had scrolled up — **and scrolls to the
newest itself.** It cannot leave that to the identity effect: from deep in history the newest slot
is not loaded, reads as "not yet", and nothing loads it while the reader stays there, so the effect
never sees the send. Seen on glass, sending from three hundred days back.

## The read cursor is a monotonic scalar, dropped on a wipe

Read state is one integer — `last_read_id`, how far down the thread the reader has actually
reached — held in a **single-row `read_state` table** (always id 0), not DataStore. The table is
the point: the unread count is then one SQL query joining it against `messages`, and Room re-runs
that query whenever *either* table changes — which is what makes the jump-FAB's badge live. The
write is monotonic **at the SQL layer** (`SET lastReadId = MAX(lastReadId, :id)` /
`WHERE :id > lastReadId`), so it is atomic with no read-modify-write race and no new lock, and a
stale mark — a scroll back up, a late catch-up — can never rewind it (§6c). A fresh or just-wiped
box needs **no seed row**: every read of the cursor is `COALESCE((SELECT lastReadId …), 0)`, so
the absent row reads "nothing read, everything unread" for free.

It resets to 0 on **both** `clear()` (sign-out) and `resetHistory()` (rebuilt hub / lost anchor) —
a surviving cursor would mis-mark ids the hub reused from 1. The schema-wipe path drops the table,
so a destructive migration resets it for nothing (§7c).

## Pins die with the read cursor, and the reader judges their expiry

`pins` is a table of this cache keyed by hub `serverId`, and it is cleared **in the same
transaction as `read_state`** in both `clear()` and `resetHistory()` — for the same reason: a
rebuilt hub reuses ids from 1, so a surviving pin would name some other message. A schema bump
drops it too (architecture §7 accepts that). **Never add a third wipe path that clears one and
not the other.**

The store holds an expiry, never a verdict: whether a pin is live is judged by the reader against a
clock (`Pin.isActive`), on an in-process timer to the next lapse **and** again on every foreground
return — the timer runs on the uptime clock, which stops in deep sleep, so it alone would let a
pin outlive its expiry by however long the phone slept. Order is the thread's (`serverId`
descending), never when the pin was made; nothing records that.

## Only a received, hub-accepted message can be unread

The count is `WHERE serverId IS NOT NULL AND role != 'user' AND serverId > cursor`. All three
clauses carry weight: an **unsent** row (null `serverId`) is not yet the hub's to count; the
reader's **own** row (`role == 'user'`) is not unread the instant it earns a `serverId` — without
that clause a sent-and-acked message counts against you; and only rows past the cursor remain. In
the newest-first cache the unread rows are therefore a **contiguous prefix** (indices `0..k`) — a
cleaner shape to reason about than counting from the far end.

## A visit is a foreground return, and the divider is frozen for its length

The unread divider marks "everything below this you have already read" and must **hold its place
for the whole visit** — it cannot slide down as you read past it, or it stops meaning anything.
"Visit" means exactly what §6c says it does: the chat becoming **interactively foreground**, not
navigation. So `readSnapshot` (`cache.lastReadId()` before any advance) is re-captured by
`ChatViewModel.onChatForegroundReturn` on **every genuine foreground return**, not once at
ViewModel construction — a rotation is the only case that holds the boundary exactly where it was;
every other return, however brief, re-draws it. Elapsed time was tried as the discriminator here
and rejected: see the position rule below for why.

`ReadSession` — plain Kotlin, holding no clock at all — decides WHETHER a pause/resume pair is a
genuine return: `onBackground` books when the chat left, and where the reader was standing at that
moment, skipped entirely on a configuration change so a rotation can never look like a departure;
`onForegroundReturn` simply asks whether a pause was booked at all — there is no elapsed time to
measure against. `ChatScreen` wires this to `LifecycleEventEffect(ON_PAUSE)` for the former (paired
with `isChangingConfigurations`, read there rather than at `ON_STOP` for the same hardware-timing
reason the voice-take teardown already reads it there) and to `LifecycleStartEffect` for the
latter — sharing the same `ON_START` edge `connect()` and the Paging refresh already use,
deliberately: `EventStream.beginSession` (below) has to run **before** `connect()` restarts the
stream, and only the same effect body, in order, guarantees that.

**Whether a return moves the reader keys on where they left from, never on how long they were
gone (§6c).** Elapsed time was tried first and rejected: attaching a photo, taking a picture or
opening a link parks the chat for longer than any plausible threshold, and returning from something
the chat itself launched is not a departure, while a ten-second glance at another app genuinely is.
Position answers the question time only approximates, and needs no number. `ChatViewModel.followBottom`
— not a composable `remember`, for the same reason `hasLanded` already is not — is what
`onChatBackgrounded` reads at the moment the chat leaves and hands to `ReadSession.onBackground`;
`ReadSession.onForegroundReturn` hands it straight back as the visit's own `leftAtBottom`, and
`ReadSession.decideLanding` checks it first: left scrolled up in history answers
`LandingVerdict.KeepPosition` outright, before the divider or the catch-up state are even
consulted — there is nothing to move to, so nothing else is worth waiting on. Left from the
bottom — or the very first visit, which has no "left from" yet to honour — falls through to the
ordinary divider-or-bottom decision below. The divider still re-snapshots either way; only whether
the return *scrolls* anywhere depends on the position. **An explicit intent to see a particular
message overrides this** — a notification tap or a jump-to-message is a request to be moved, not a
passive return. A notification tap is that override's first caller and carries it through the
landing verdict itself; see *"Landing at the bottom is a no-scroll verdict — except when it is
forced"* below for the mechanism and why the unforced path must stay a no-op. A jump-to-message
(`D8`) will be its second.

**The re-snapshot race recurs on every visit, not just the first.** Both the fresh snapshot and a
still-turning advance-on-read effect could in principle race the instant a return begins; a stale
non-null `readSnapshot` left standing across that gap would let the landing decide against
yesterday's boundary before the fresh read lands — the "jumps to a stale divider" bug. So
`onChatForegroundReturn` does not merely re-fetch `readSnapshot` on a genuine return, it **nulls it
first** — the landing-decision effect already treats null as "wait", which closes the gap for free
— and `markRead` still waits for the (now current) snapshot before writing, the same ordering
`chat.md` has always required, holding on every visit instead of only the first.

**The cursor advances only inside a landed session.** `ChatViewModel.hasLanded` — not a composable
`remember`, which a rotation would reset at exactly the wrong moment — drops on every genuine
return alongside the snapshot, and both the follow-scroll and the advance-on-read effects in
`ChatScreen` re-arm off it via `collectLatest` rather than a one-shot `first { it }`: a landing not
yet decided must not let the rows a return newly measures get marked read by the act of returning,
and a one-shot gate would only ever protect the very first visit.

**The divider is pinned to a message id, frozen at visit start.** It is the header carried by the
oldest unread message, and that id is resolved from Room — the oldest received, synced message
past the snapshot (`firstUnreadId`) — together with its absolute position. It is resolved at visit
start and re-read **once**, when the visit's catch-up completes, against the same frozen snapshot:
the unread messages a visit opens on usually land just after it starts, and a boundary resolved
only before that merge would be missing or a few rows short. The re-read can fill in or shift the
position; it never follows the live cursor, so the band never moves to a newer message. It is shown **whenever a real boundary
exists, however far back**: because positions are absolute, a boundary beyond the loaded window
is still a known position, so the divider no longer has to wait for backfill to cross the mark.
It is decided from Room's cache-wide read anchor, not from what happens to be loaded, because a
divider that appeared only once pages arrived would **jump upward** as they did. **With no read
anchor at all (a fresh or just-wiped cache, the `M17.8` case) there is still no divider**: with
nothing known to be read, a boundary would be a guess, and the account opens already-read rather
than hundreds of messages back with a badge to clear. Never above an unsent row — only a received
message can be unread.

## The visibility scan exists only while resumed, and pairs by key, never by index

Two features share one derivation over `listState.layoutInfo.visibleItemsInfo`: the sticky
day-pill (keyed off the topmost visible row) and advance-on-read
below (keyed off the newest visible row the hub has seen). Two structural rules hold for both
— learned from a live defect no JVM test caught, because it lives in the interaction between a
stopped Activity's lifecycle and Compose's own composition coroutines, invisible to a diff and to
a test run on the JVM alike.

**A STOPPED activity freezes layout, not composition.** Android freezes recomposition and layout
the moment an activity is stopped (backgrounded, not killed) — `visibleItemsInfo` stops moving —
but composition's own coroutines keep running regardless of window state. Paging's collector lives
in composition, so an FCM tickle that merges new messages into Room while the phone sits in a
pocket still delivers the new generation into the live row list; only the layout reporting *which
positions* are on screen is frozen.

**Visibility side-effects therefore exist only while RESUMED — `hasLanded` alone does not close
this.** `hasLanded` stays `true` across a background (only a genuine foreground RETURN drops it,
and none has happened yet while merely stopped), so a collector gated on it alone goes on running
with the layout frozen underneath it. The advance-on-read and follow-scroll collectors in
`ChatScreen` are instead scoped inside `lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED)`
— they do not exist at all outside that window, a deletion of the exposure rather than a guard
against it. The ordering this buys on every return is a platform contract, not a race:
`onChatForegroundReturn`'s reset runs at `ON_START` (`LifecycleStartEffect`), a
`repeatOnLifecycle(RESUMED)` block does not exist again until `ON_RESUME`, and `ON_START` always
precedes `ON_RESUME` — so the reset is provably complete before either collector can see a frame.
`hasLanded` still gates the resumed-but-not-yet-landed window from inside it (a return that is
resumed but has not decided its landing yet must not advance the cursor either) — the two
mechanisms compose; neither subsumes the other. The landing effect itself needs no RESUMED
scoping: it is already keyed and session-gated the same way (`hasLanded` true across a background
is exactly what makes it a no-op there), and it decides once per visit rather than going on
watching a live flow.

**The scan pairs a visible layout slot to a row by its stable KEY, never by its frozen `.index`.**
Every item in the list is already keyed — the message's `localId`, or a placeholder's position
(`ChatScreen`'s own `rowKey`). `resolveVisibleMessages`
resolves each frozen `visibleItemsInfo` entry's `key` against the CURRENT row list instead of
indexing into it. This is what makes the freeze harmless: a stale key still names the message it
named when the layout froze, or resolves to nothing if that row has since scrolled out of the
loaded window — it can never resolve to a *different*, newly-arrived message that happens to have
taken over the same numeric slot. Indexing does not have that property: the newest message sits at
position 0, and a live merge landing a new newest message while the layout is frozen makes index 0
resolve to that new arrival instead of whatever was actually on screen — which is exactly how a
message nobody had looked at got treated as read. A key that names a placeholder resolves to nothing: an empty slot is **never** a message the
reader has seen, so advance-on-read cannot mark it read however far the cursor would otherwise
reach.

## Advance-on-read follows the reader down; open lands the oldest unread at the bottom

The cursor advances to the newest **visible** message's `serverId` as you scroll — off the one
shared topmost/bottommost-visible-row derivation above, not a private scan — so what you scrolled
past is read and reaching the bottom marks all read. Monotonic in the cache, so a scroll back up
never rewinds it, and neither does a new visit: `ReadSession.advance`'s own guard is deliberately
not reset by `onForegroundReturn` — an older visit's advance is already a write the cache has seen,
so there is nothing to spare by forgetting it.

This is the divider-or-bottom branch of `ReadSession.decideLanding` — reached only when the reader
left from the bottom (see the position rule above; a return that left them scrolled up in history
never gets here at all, it holds position outright). Opening with unread lands **at the divider,
never past it** (§6c): the oldest unread anchored at the bottom edge, read history above, newer
unread off-screen below — the same shape a fresh open uses for the newest message, just anchored a
run back (reverse-layout `scrollToItem` already anchors to the bottom). The target is the divider
message's **absolute position from Room**, so the open lands on it even when it lies beyond the
first page, and the verdict takes that position and the cache-wide read anchor rather than
anything read off the loaded window. The landing is
**catch-up-aware**: the unread that decide it usually arrive via the SSE catch-up (`GET since_id`),
not Paging's own load, so the effect waits on `EventStream.caughtUp` (reset every visit by
`onChatForegroundReturn`, the same edge that resets the snapshot) and reads the unread count
**directly from Room at decision time** (`ChatViewModel.unreadCountNow`) — never a collected copy
of the count flow, and **not** Paging `loadState`. The collected copy is display-only (the FAB
badge): it lags `caughtUp` by a requery hop, so on a foreground return it still reads the previous
visit's zero in exactly the frame the landing decides — and "caught up, zero unread" is the
land-at-the-bottom verdict, over messages the catch-up had already merged. `caughtUp` is set only
after the merge completes, so a read made after seeing it true is post-merge by construction. And
it must still fire when the divider is **suppressed**: a fresh or far-behind account has no read
anchor, so the divider can never appear, and gating the landing on it would strand the reader
forever.

**Landing at the bottom is a no-scroll verdict — except when it is forced.** Every ordinary caller
of `LandingVerdict.AtBottom` reaches it with the viewport already at index 0 by construction (a
fresh visit's list state defaults there; a genuine return that left the reader at the bottom never
moved it away), so `ChatScreen` only calls `land()`, no scroll. A notification tap (§6c) breaks
that assumption on purpose — an explicit ask to be shown the thread overrides a reader left
scrolled up in history, and the viewport it is overriding was never at the bottom to begin with.
`LandingVerdict.AtBottom.forced` (`ReadSession.decideLanding`'s own `forced` input, carried
through) is what tells the two apart: only a forced `AtBottom` scrolls (`scrollToItem(0)`, the
same plain non-animated jump `AtDivider` already uses to open) and sets `followBottom` back to
true. Scrolling unconditionally would reintroduce the exact yank M17.3 exists to prevent — a
reader who scrolled up mid-catch-up getting pulled back down by an ordinary, unforced return.

## The jump-FAB is a two-stage tap keyed on the live cursor

The FAB shows whenever the newest row (index 0) is off-screen — a plain scroll-to-newest
affordance, **not** gated on unread. Its badge (the live unread count, capped `99+`) shows only
when unread > 0 and **doubles as the new-message indicator**: an arrival while you are scrolled up
bumps the count and pulses the disc once per burst (reduced-motion-aware). The tap is two-stage —
first to the **live oldest-unread** (Room's first unread past the *current* cursor, asked at tap time, **not** the
frozen entry divider, which drifts as you read), second to the newest, re-arming to oldest-unread
when you scroll back up. Nothing unread → straight to the newest. Keying stage one on the live
cursor rather than the snapshot is deliberate: the divider is frozen for legibility, but "take me
to my oldest unread" must track where you have actually read to.

## A composing surface's text has exactly one owner, and producers write into it

Two surfaces hold outbound text: the composer's **draft** and the media preview's **caption**. Each
is a single `TextFieldState` owned by the ViewModel, and that object *is* the text — there is no
second copy for the field to be seeded from and mirrored back to. The screen only renders them. A
producer arriving with words (`ComposerRequest.text` — a share, and nothing else today) writes
**into** the owning field, through the same append semantics typing at the end would give
(`appendedDraft`), never a raw set, so nothing already there is overwritten.

This is not stylistic. A `TextFieldState` seeds from its initial value **once**, so a later write to
a ViewModel-held mirror never reaches the glass. While the caption had two copies, a share landing
on an *already-open* preview set the ViewModel's copy, the field went on rendering empty, and the
words were then either **sent unseen** (send read the ViewModel copy) or **destroyed by the first
keystroke** (the field's mirror-up overwrote them). Both are §7b failures; both are unrepresentable
once the field is the only copy.

What must stay true:

- **`stage()` owns attachments, not text.** It routes picks to a landing and reports what it
  refused. It must never report *whether it took the text*, because it never takes it — a boolean
  travelling back out to say where words went is exactly the seam this rule removes, and the seam is
  where both of the above bugs lived.
- **Send reads the field the user is looking at**, never a copy that may have diverged from it.
- **The draft is restored from disk before anything reads or writes it, silently.** The ViewModel
  reads the saved copy once, when it is created, and starts saving only after — saving the empty
  field first would erase the draft about to be read back. `stage()` and the call that applies a
  request wait for that read, so a share, a pick or the photo preview's lend sees the restored text
  and anything arriving lands after it. Silent means no notice, no keyboard, and no slash menu
  opened by a restored `/`: the ViewModel keeps the restored text as a marker, reports whether a
  text is still that untouched restore, and forgets it at the first edit that changes the text. Disk
  is the only source — see ARCH §9, `P18.7`. **The link preview is the one exception, by choice**:
  a restored draft previews its link as a typed one would, which means a fetch when the chat opens
  (ARCH §9, `P18.8`).
- **Send clears the draft in the field and on disk at once**, whitespace-only included, rather than
  leaving the saved copy to the batched save: a process lost right after a send must not bring the
  sent words back. An unchanged field is never written, so a clear (a sign-out) cannot be undone by
  a save of text that did not change.
- **The slash menu's accept is a ViewModel call that writes the draft** — the menu offers a command,
  it does not touch the field.
- **The caption field is created when the preview opens and lives as long as the preview does**,
  owned beside the picks rather than remembered in the composition: send reads it, and a rotation
  must reopen on the caption as typed rather than reseed it.
- **Which surface receives the words is decided in one place, and it is the ViewModel** — preview
  up → caption, otherwise the draft. One call takes the whole request: it stages the attachments,
  then places the words, so no caller learns where they went and none writes text itself. Never
  inferred by a caller from `ComposerLanding`, which says where the *attachments* go: a
  preview-landing request may open a fresh preview or append to one already up, and those are
  different destinations for its text. The screen claims a request, and then only reports what was
  refused and focuses the composer; the claim stays there, because the ViewModel outlives the chat
  being on screen and would consume a share before the user was routed back to it.

## Links in the composer: the accent, the preview, and the fetch behind it

The composer draws a typed link the way the sent message will, and shows a preview of the first
one — inside the pill while drafting, at the top of your own bubble once sent. Reasoning: ARCH §9,
`P18.5` and `P18.8`.

What must stay true:

- **The accent asks the renderer, not a second link finder.** `liveLinks` runs the renderer's own
  parser, extensions and allowlist included, with source positions on; the composer accents exactly
  those ranges. A test pins the agreement against `parseMessageBlocks`. The accent only adds spans —
  the stored draft is what was typed, and the link is inert in the field.
- **One preview, for the first `https` link not dismissed.** Never `http`, `mailto` or a link in code.
  A dismissal lasts while that link is in the draft and is forgotten once it leaves. A changed or
  removed link hides the inset at once; a new one is fetched only after a pause in typing, and
  loading shows only once a fetch outlasts a short grace, so a dead link never twitches the pill.
  A failure removes the inset — there is no stand-in card.
- **Only your own messages fetch.** A sent bubble's card comes from `bubblePreviewUrl`, which is
  null for anything but `role == "user"`; Jarvis's links are drawn and never fetched. A card the
  phone has in memory draws on the bubble's first frame; after a restart it lands from disk a
  moment later and the bubble grows — accepted over reserving a blank card.
- **The fetch is a security boundary, and nothing about it is shared with the hub's networking.**
  The preview clients are built from scratch — never from the app's client, which is a builder away
  from the auth interceptor — and thumbnails load through their own image loader, never the
  attachment loader. A gate on the socket refuses every non-public address at connect, so IP
  literals and every redirect hop meet it, not only names that go through DNS. Redirects are
  followed by hand and capped; the page and image reads are capped; the head is read by a linear
  scan, never a regex over the page, which a hostile body can make backtrack. Every way a fetch can
  fail — including errors that are not network errors — ends as no preview, never as an exception
  reaching the composer or the thread.
- **The preview cache is its own database.** A version bump of the chat database wipes the
  transcript and the pins; a preview table must never be the reason for one.

## Replying: the quote inset, and a started reply survives with the draft

A reply is chosen with `Reply` on the selection bar and shows as a quote inset in the composer
pill, then as a quote at the top of the sent bubble. Reasoning: ARCH §9, `M19`. What must stay true:

- **`Reply` is offered exactly where Pin is: one selected message the hub has accepted.** The quote
  is addressed by hub id, which an unsent row does not have. Unlike Pin it stays offered on a pinned
  message.
- **The quote takes the link preview's slot and sits above it.** Same container, same ✕ (a 48 dp
  target around a 26 dp disc, the press feedback moved back onto the disc by the shared interaction
  source). The ✕ cancels the reply; it never touches the link preview's own dismissal. It hides
  while a voice take holds the pill, as the link preview does. **Sharing the slot must never share
  the image loader**: `QuoteInset` fetches hub attachments (`/v1/attachments/{id}`) through the
  hub-authenticated `attachmentImageLoader`, never `linkPreviewImageLoader` (which is
  credential-free and built for third-party hosts, so hub fetches fail with 401), and
  `QuoteThumbnail` keeps the decoded `blur_preview` as its `error` fallback as well as its
  placeholder.
- **The bubble draws from the hub's snapshot alone.** `meta.reply_to` carries id, role, excerpt and
  the one thumbnail, so a reply whose original was never loaded here still draws its card. The
  quote is never looked up in the cache at draw time. A queued reply draws a quote built from the
  cached original (`replyQuoteOf`) until the hub's snapshot replaces it on adoption.
- **A reply is staged with its quote, and the outbox reads the target id from the staged row** —
  the quote is a column of the row, not a work-request input, so a reply queued offline keeps its
  link across a restart for the same reason its pending attachments do.
- **A started reply is saved beside the draft text and restored with it.** The saved value is the
  snapshot, not an id: the original may not be cached when the draft comes back. It is written at
  once (one tap, not a stream of edits), restored from disk only, and silently — no focus, no
  keyboard — like the text; a reply started while the read was in flight wins over the saved one.
  It is independent of the text, so an empty draft can hold a reply.
- **Send and ✕ clear it on screen and on disk at once**, for the reason a send clears the text at
  once: a process lost straight after must not bring a spent reply back. Every send path spends the
  started reply, whatever produced it (text, staged documents, a media preview, a voice note).
  Sign-out clears the whole draft, reply included.
- **The Room version bump wipes cached quotes with the transcript**, as it does the pins; the hub
  re-supplies them by cursor.

### The swipe to reply, and what it yields to

A message dragged sideways toward the middle starts the same reply `Reply` does (`startReply`, then
the composer focused — one entry, two doors). Reasoning: ARCH §9, `M19`. What must stay true:

- **Direction is the role's.** Your bubbles drag left, Jarvis's messages right; the other way does
  nothing. Release past 72 dp replies; shorter does not. The content is drawn at most ~104 dp from
  rest, resisted past the threshold.
- **Only the content moves** — the bubble or Jarvis's body with everything inside it. The time line
  and the day/unread headers do not. The reply glyph (theme-tinted, no coloured band) fades in
  in the gap and is full at the threshold.
- **One buzz per gesture**, when the drag first crosses the threshold; jitter around the line does
  not repeat it. Release springs the content back whether or not it replied; reduced motion snaps.
- **It claims a touch only when nobody else has.** It claims once the horizontal travel alone
  reaches the touch slop — the threshold a sideways scroller claims at — so a scroller's claim
  lands first or in the same event, and a change already consumed by one ends the attempt. A code
  block, table or form that scrolls sideways therefore keeps its own touch, as does the thread's
  vertical scroll; the guarantee rests on those scrollers using the platform touch slop. A first
  movement that is not clearly sideways (more than twice as far across as along) or goes the wrong
  way ends the attempt. A touch that starts in the system's edge gesture zones is never looked at,
  so the back swipe stays the system's. Accepted edge: a system cancel after a claim arrives as a
  release, so a cancel past the threshold replies.
- **Taps and long-press keep their meaning.** The drag only consumes after claiming, so a tap on a
  link, block button, media or the quote card, and a long press into selection, are untouched; a
  claimed drag consumes its touch, so it cannot also tap or long-press.
- **Off while selecting, and wherever `Reply` is not offered** — an unsent row has no hub id to
  quote. Turning off, a rotation or a resize mid-drag or mid-spring returns the content to rest at
  once.
- **Only the pure decisions are unit-tested** (direction, threshold, latch, curve, enablement).
  Yielding, consumption and the edge zones are checked on glass.

**A clearly sideways drag the wrong way is held to its release, unmoved.** Nothing else claimed it — a
sideways scroller would have, first — and the bubble's long-press detector cancels on consumption,
not on travel, so a slow wrong-way drag left unconsumed became a long-press and selected the message
(seen on glass). Holding it costs nothing: no other gesture wanted that touch. A diagonal or vertical
drag is not held — the thread's scroll takes it.

## The slash-command menu

The `/` command menu — the agent-declared command list, its popover above the composer, and the
composer's inline ghost-text completion. The long-press message menu is a separate surface
(selection-menu.md).

### The commands are the agent's, never the APK's

The menu renders exactly what `GET /v1/commands` returns — whatever the agent last posted to
`POST /bot/v1/commands` — and **nothing is baked in**. An empty list until an agent declares is the
correct, honest state (§7b), not a failure to paper over: a swapped-in agent that has declared
nothing must show nothing, not Jarvis's commands (ARCH §4). So there is **no hardcoded fallback**
anywhere, and a fetch failure leaves the cache empty and retryable, not populated with a guess.

### Fetch once, cache for the process, do not chase re-declares

`CommandsCache` fetches the list the first time the menu could open and serves every later call
from memory — no refetch on each open, and nothing listens for a live re-declare. A menu opened
long after a mid-session agent redeploy can therefore lag the agent's real set; that is **accepted**
for a single-user app. Two refinements were weighed and deferred as post-MVP, not built:
refetch-on-open backed by the cache, and an SSE-driven refresh (the archived IMPL §M3.2). The cache field is
`@Volatile` because the fast-path read sits outside the `Mutex`.

### One accept path, and it never auto-sends

Every way of accepting a command — a popover-row **tap** and the single-match ghost **swipe** —
funnels through the *same* callback, which inserts `/<name> ` (trailing space, cursor at the end)
into the composer and closes the menu. It **never sends**. The reason is the contract: `Command` is
`{name, description}` only, so the app cannot know which commands take an argument — a uniform insert
is the only honest behaviour. Do not add a second insert path, and do not special-case auto-send for
a subset. If command arguments ship (**P18.1**), whether a no-argument command should send on
selection is the decision that reopens **here**.

### The ghost is display-only, and single-match only

When exactly one command matches the typed `/prefix`, the composer shows the completion suffix in
tertiary gray. It is **rendered, never stored** — the ghost string is never written into the
`TextFieldState`; only the accept path mutates the draft. It appears **only** on exactly one match:
a "top match" among several is undefined, so there is nothing unambiguous to complete to, and none
is shown.

### The popup and the composer must not fight for touches

Two properties of the popover exist to keep the composer's gestures intact, and removing either
breaks the feature:

- **Non-focusable window.** A row tap must not steal the composer's focus, or the keyboard drops on
  every selection. Because a non-focusable window never receives the BACK key, back is handled by an
  explicit `BackHandler`, not the window.
- **No dismiss-on-outside-touch.** If the popup dismissed on any outside touch, a finger-down on the
  composer (which is "outside" the popup window) would fire the dismiss, flip the menu closed, and
  unmount the ghost + swipe detector **before** a horizontal drag could resolve — so the swipe could
  never land. Dismissal is instead: system **back**, and a **tap-dismiss layer over the message area
  only** — a sibling of the composer that never overlaps it. Consequence: tapping the top bar no
  longer dismisses the menu (accepted).

### The entrance animates once; filtering updates in place

The rise-in plays on the closed→open transition only. The "already entered" flag lives in the
**stable composer scope**, not inside the popup's own window-composition — otherwise narrowing the
filter (which churns the popup content) replays the animation and reads as close→reopen. A real
close resets the flag, so the next open animates again.

### The card is bounded, scrolls, and fades at a scrollable edge

The popover grows to its rows, then caps at `MAX_HEIGHT` (~five rows) and scrolls — an agent's
command list is unbounded, and without the cap a long one outruns the space above the composer
(worst case: landscape with the keyboard up). Nothing is dropped to a subset: hiding declared
commands the user typed toward would be the dishonest fix (§7b); scroll keeps every command
reachable. A **soft edge fade** into the card's own surface colour marks whichever edge still hides
rows — top when scrolled down, bottom when there is more below — and is the only cue touch has,
since there is no hover state and no scrollbar. Each fade shows only when that direction can actually
scroll, so a list that fits shows neither. The 1 dp border is painted **last**, as an overlay over
the fades: a `border` modifier draws behind a Box's children, so the bottom fade would otherwise
paint over its stroke.

### The logic is pure; the UI holds none of it

`SlashMenuState` decides open / which matches / dismissed, and `ghostSuffix` decides the completion
— both pure, both unit-tested against `fake_agent`'s declared commands. The composer and popover
only render what these return. Filtering is prefix-match on the command **name**, case-insensitive;
the menu closes on a space, on no match, or on the draft no longer starting with `/`; any draft edit
clears the dismissed flag. Keep this split: UI that re-derives the open/match rule is a second copy
that will drift.

## What M2 did not build

Rich text and the long-press menu are separate surfaces with their own docs (richtext.md,
selection-menu.md); the slash menu's invariants are above. Same-minute timestamp collapsing was
deferred to post-MVP.
