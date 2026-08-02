# Client chat — invariants

The Android chat pipeline: the message cache and its reconciliation rule, the send
outbox, the live SSE stream, and how a thread is scoped to an identity. What follows
is what must stay true, and what breaks if it changes — not a walkthrough.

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
Room is `fallbackToDestructiveMigration` in both directions (architecture §7c). A schema
change is a wipe, not a migration — until A7.

**Known gap, inert by design (§7c, §10):** nothing detects a hub *rebuilt* underneath the
client with ids reused from 1 — `GET /v1/messages` returns no error for an unknown
`since_id`, so the client would merge stale rows with new. The ported lost-anchor recovery
(`recover()` → `resetHistory()`) fires on a `400` the v2 hub never sends, so it is **inert**,
not working machinery. Pre-A7 a hub wipe is a dev event paired with a client wipe; revisit at
A7.

## SSE reconnect is refetch-then-attach, never mid-stream resume

The hub's fan-out is ephemeral: a message published while we were disconnected is gone from
the stream. So a reconnect is **catch up by cursor, then attach** (architecture D20) — fetch
`since=` the newest synced id, walk forward while `has_more`, merge each page onto the one
cache, and only then start reading the socket. Resuming the stream mid-flight would silently
lose the gap. The initial load owns the first fetch, so an empty cache catches up nothing.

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
reading coroutine — a **sibling coroutine** (`launch(UNDISPATCHED) { awaitCancellation()
finally close() }`) does. Without it, `disconnect()` returns but the socket stays open, and
every foreground cycle leaks another connection. This was a real bug caught in review and
verified fixed on-device (connection count returns to baseline on background).

## A thread is scoped to (server, account), together

The identity that owns a thread is the pair `(baseUrl, userId)` — **not** `deviceId`, not
`displayName`. Re-pairing the same account after a token loss keeps the thread; signing in as
a different user, or the same user on a different server, wipes it; sign-out wipes everything.
The clear happens only after the new session is safely persisted, so a failed switch strands
nothing. `baseUrl` is compared trimmed of a trailing slash — untrimmed input reaches this
layer, and a stray `/` must not read as a different server and throw away a live thread.

## The cache is newest-first, and Paging's cold-start anchor is why

The paged read (`MessageDao.pagingSource`) orders **newest-first** — index 0 is the newest
row. This is not cosmetic. Paging (placeholders off) triggers loading only through prefetch,
anchored at index 0 on a cold load; a reverse-layout chat opens at the *newest* message, so
index 0 must be the newest or Paging backfills older pages relentlessly from the wrong end and
strands the view. So: newest-first cache, `reverseLayout` puts index 0 at the bottom, and
scrolling toward older walks toward *higher* indices — Paging's ordinary **APPEND** edge.

Two consequences carry weight:

- **Older history backfills on the APPEND edge, and REFRESH must leave pagination open.** The
  mediator pages the history older than the oldest synced row (`before_id`) on `APPEND`; the
  `PREPEND` edge is a no-op (the live tail enters via `cache.adopt`, never a paging load). A
  REFRESH that reported `endOfPaginationReached` would mark *both* edges ended and APPEND would
  never fire — so REFRESH reports it **false**, and the true top of history is detected in
  APPEND (an empty or `!has_more` before_id page). Scroll **triggers** that APPEND by reporting
  the reader's position: the list renders from a `peek` snapshot, which registers no Paging
  access, so the screen maps the oldest *visible* message row to its paging index and touches it,
  arming prefetch at the APPEND edge — and anchoring the reload each backfill's own DB write
  triggers on the reader, not the far edge, so a scrolled-up view is never re-windowed from under
  you.
- **Two orders, tied both ways.** `pagingSource` is `... serverId IS NULL DESC, serverId DESC,
  localId DESC`, floating unsent rows to index 0 (newest/bottom) with the latest-queued of them
  first; `MessageDao.all` stays oldest-first for the tests to read against. Each keys its
  `localId` tiebreak the same direction as its `serverId`, or multiple unsent rows stack
  backwards. The cursors (`newestSynced`/`oldestSynced`) are value queries — order-independent.

**Known limitation — deep fast-fling flicker (fix deferred post-MVP).** The anchoring above holds
for a *settled* scrolled-up view, but not a *fast fling deep* into history. Each backfill's Room
write invalidates the source, and Paging's REFRESH rebuilds the loaded window to `initialLoadSize`
rows (`getRefreshKey`); with **placeholders off** that window is a floating slice with *relative*
indices, so a deep reader is clamped onto its older edge, the access-hint re-fires from that edge,
and the reload repeats — a self-sustaining APPEND↔REFRESH loop that snaps the reader *newer* and
flickers toward the oldest message. It bites only when *deep* and *fast*; ordinary scrolling is
unaffected and the data is always correct. `prefetchDistance = 2×PAGE_SIZE` *mitigates* it — do not
lower it. The sound fix is **placeholders on**: absolute, stable indices restore position exactly
across the refresh, so the reset loop cannot form. That reverses the whole-snapshot render
placeholders-off buys (`buildThreadRows` + the divider derivation + the sticky pill would take a
`null`-holed sparse list), so it is a deliberate rework, not a tweak — deferred to post-MVP. A
drag-gated loop-breaker was tried and rejected (it stalls at the loaded edge). See M3.1.5.

**`buildThreadRows` still walks oldest-first.** It is fed a reversed *view* of the newest-first
snapshot and its result reversed back for the list — two O(1) views. The alternative, walking it
backward natively, was the higher-risk change (two independent reviews said so); the view bridge
keeps the tested oldest-first walk untouched. So the day-divider logic did not change.

## The list follows the newest message down, keyed on identity

At the bottom, a new message (a send, or an SSE reply) scrolls into view; scrolled up, it must
not (§6c). The follow-scroll keys on the **identity of the newest row** (`localId` at snapshot
index 0), not the item count — a robust signal for *who is newest*, gated on a `followBottom`
flag that flips only on a settled user scroll. A user's own send force-sets that flag, because a
deliberate send is a "show me what I wrote" even if you had scrolled up.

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

## Only a received, hub-accepted message can be unread

The count is `WHERE serverId IS NOT NULL AND role != 'user' AND serverId > cursor`. All three
clauses carry weight: an **unsent** row (null `serverId`) is not yet the hub's to count; the
reader's **own** row (`role == 'user'`) is not unread the instant it earns a `serverId` — without
that clause a sent-and-acked message counts against you; and only rows past the cursor remain. In
the newest-first cache the unread rows are therefore a **contiguous prefix** (indices `0..k`) — a
cleaner shape to reason about than counting from the far end.

## The divider is frozen on entry, and suppressed until its boundary is loaded

The unread divider marks "everything below this you have already read" and must **hold its place
for the whole visit** — it cannot slide down as you read past it, or it stops meaning anything. So
it is drawn from a `readSnapshot` captured **once on nav-entry** (`cache.lastReadId()` before any
advance), not from the live cursor. This races the advance: both fire the instant the chat opens,
and if the advance wins, the snapshot reads the already-advanced value and the divider is drawn
from "everything read" and never appears. `markRead` therefore **waits for the snapshot to be
taken first** — the ordering is load-bearing, not incidental.

`buildThreadRows` places the divider directly above the first message with
`serverId > snapshot && role != 'user'` — but **only when a read anchor is also loaded** (some
`serverId <= snapshot` is on hand). That proves the boundary sits inside the loaded window. Until
backfill crosses the mark — while the whole window is still unread — the true first-unread may be
older than anything loaded, so a divider at the top of the window would be a guess that **jumps
upward as older pages arrive**. Suppress it until the mark is reached (interacts with the APPEND
backfill above). Never above an unsent row — only a received message can be unread.

## Advance-on-read follows the reader down; open lands the oldest unread at the bottom

The cursor advances to the newest **visible** message's `serverId` as you scroll — off the one
shared topmost/bottommost-visible-row derivation, not a private scan — so what you scrolled past
is read and reaching the bottom marks all read. Monotonic in the cache, so a scroll back up never
rewinds it.

Opening with unread lands **at the divider, never past it** (§6c): the oldest unread anchored at
the bottom edge, read history above, newer unread off-screen below — the same shape a fresh open
uses for the newest message, just anchored a run back (reverse-layout `scrollToItem` already
anchors to the bottom). The landing is **catch-up-aware**: the unread that decide it usually
arrive via the SSE catch-up (`GET since_id`), not Paging's own load, so the effect waits on
`EventStream.caughtUp` (per-visit) and on the Room-backed unread count (which updates on the merge,
ahead of Paging's reload) — **not** on Paging `loadState`. And it must still fire when the divider
is **suppressed**: a fresh or far-behind account has no read anchor, so the divider can never
appear, and gating the landing on it would strand the reader forever.

## The jump-FAB is a two-stage tap keyed on the live cursor

The FAB shows whenever the newest row (index 0) is off-screen — a plain scroll-to-newest
affordance, **not** gated on unread. Its badge (the live unread count, capped `99+`) shows only
when unread > 0 and **doubles as the new-message indicator**: an arrival while you are scrolled up
bumps the count and pulses the disc once per burst (reduced-motion-aware). The tap is two-stage —
first to the **live oldest-unread** (past the *current* cursor via `lastReadIdFlow`, **not** the
frozen entry divider, which drifts as you read), second to the newest, re-arming to oldest-unread
when you scroll back up. Nothing unread → straight to the newest. Keying stage one on the live
cursor rather than the snapshot is deliberate: the divider is frozen for legibility, but "take me
to my oldest unread" must track where you have actually read to.

## What M2 did not build

Rich text and the long-press/slash menus are later phases. Same-minute timestamp collapsing was
deferred to post-MVP.
