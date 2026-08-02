# E1 / E2 — slice plan

The chat hub-reachability banner: fix the stale-error bug (**E1**) and move the surface to
the top of the thread, under the top bar. **E2 closes as a decision, not a build** (below).
Build spec is `IMPL §Stage 6.5`; the banner's honesty line is `§7b`, and the reposition is
weighed against the dropped-network-banner decision `ARCH §10 D22`.

## Scope, as ruled with the user

- **E2 is decided: no shared retrofit.** IMPL §E2 asks for one rule across four inline error
  surfaces (composer hub banner · sign-in banner · confirmation failure strip · send-failed
  badge) *before touching any*. The user's ruling: the other three are honest on their own
  terms and stay exactly as they are. E2's deliverable — the shared rule — is therefore
  *"each surface owns its own contract; no cross-surface reconciliation"*, and E1 is the one
  bug that ruling leaves standing (IMPL §E2 anticipates this: "E1 is then either a consequence
  of it or a bug the rule leaves standing"). **No code touches the other three surfaces.**
- **The banner stays event-driven, never ambient (`D22`).** `D22` dropped network-state
  banners; this one survives only because it fires on a *real failed history refresh*, not as
  a standing "offline" indicator. Moving it to the top must not turn it into that — with E1 it
  appears on a failed refresh and vanishes the moment the stream reattaches. It keeps
  tap-to-retry as a "force it now" affordance.
- **Reposition is new scope**, not in any doc — a device-found design change, recorded at close
  as its own line in the Found-on-glass bin.

## Architecture, as ruled with the user (E1)

The clear-signal is **Option A**: a non-latching `reconnected: SharedFlow<Unit>` published by
`EventStream`, re-exposed through `ChatViewModel`, collected in chat to call
`lazyPagingItems.retry()`. Rejected: a richer `StateFlow<ConnectionState>` (would carry
Connecting/CatchingUp/Offline states nothing renders — against `CLAUDE.md`'s "never carry a
field nothing reads" and `§7c`) and a standalone `ConnectionSignal` DI type (premature until a
second consumer exists). The event idiom matches the existing `voiceHapticEvents` /
`voiceStartFailedEvents` `SharedFlow<Unit>` — an edge, not a level, which is exactly what
"clear the banner" is. Promoting A's event to a state model is a clean follow-up *when* a
consumer (a sync spinner) actually exists.

Why the signal is needed at all: the banner is Paging's `RemoteMediator` REFRESH error; the
catch-up that proves reachability is `EventStream`'s own `GET /v1/messages?since_id`, which
writes straight to Room and never re-drives the mediator. A failed mediator REFRESH only clears
on an explicit `retry()`/`refresh()`, so a reconnect must publish a signal something observes to
call it. The existing `caughtUp` latch can't serve — it never lowers on a later reconnect.

## Slices

### Slice 1 — E1: the reconnect signal clears the banner *(logic)*

- **Goal.** `EventStream` publishes a `reconnected` event on every successful reconnect +
  catch-up; chat observes it and clears the banner's Paging refresh-error without a tap,
  foreground return, or send.
- **Files.** `data/events/EventStream.kt` (add `reconnected: SharedFlow<Unit>`, `tryEmit` beside
  `_caughtUp.value = true` in `run()`; emission scoped to the live-socket path only, **not**
  `syncOnce()` — the bug is the foreground stream reattaching, and widening to the background
  tickle changes behaviour no one asked to fix) · `ui/chat/ChatViewModel.kt` (re-expose the flow
  un-transformed) · `ui/chat/ChatScreen.kt` (collect in a lifecycle-scoped effect → `retry()`) ·
  `data/events/EventStreamTest.kt` (test).
- **Done-when.** `./gradlew :app:testDebugUnitTest --tests "com.jarvis.app.data.events.EventStreamTest"`
  — asserts `reconnected` emits on a reconnect **and emits again on a second reconnect** (proves
  it does not latch, the property `caughtUp` lacks).
- **Observable.** After an outage shows the banner, when the stream reattaches and catch-up
  lands, the banner disappears on its own — the E1 defect, gone. (On glass at phase close.)

### Slice 2 — reposition the banner under the top bar *(UI-only)*

- **Goal.** Move the reachability strip from above the composer to a pinned strip directly below
  the top bar, pushing the thread down (not an overlay over the newest message). Behaviour
  unchanged: event-driven appearance, tap-to-retry, E1 auto-clear.
- **Files.** `ui/chat/ChatScreen.kt` (relocate the `InlineBanner` block within the chat
  scaffold; the E1 collector from slice 1 is unaffected — it clears state, not layout).
- **Done-when.** UI-only — no unit test selects a layout position. Gate is the build green and
  the existing chat suite unbroken:
  `./gradlew :app:testDebugUnitTest --tests "com.jarvis.app.ui.chat.*"`. Real verification is
  on glass.
- **Observable.** The banner now renders at the top of the thread, under the menu, instead of
  above the composer.

**Order.** Slice 1 first (the actual bug, full blind review + tests), then slice 2 (a pure move,
thin review, verdict on glass). Per-slice: build → blind review ∥ on-glass capture → user
verifies → commit with the checklist tick.

## Watch items (from the architecture pass)

- **Double-retry race.** Slice 1 adds a third `retry()`/`refresh()` caller alongside the
  existing foreground-refresh (`ChatScreen` `LifecycleStartEffect`) and send-retry. `retry()` is
  a documented no-op when the mediator isn't in error, so this should self-resolve — the
  reviewer confirms no visible flicker or duplicate call when a reconnect races a foreground
  refresh.
- **Emit scope.** `run()` only, `syncOnce()` left alone (above). If a reviewer or glass pass
  argues the background-tickle sync should also clear a stale banner, that is a decision to
  raise, not fold in.

## Decisions taken *(→ retro candidates)*

- E2 closed as a decision (no shared retrofit) — see Scope. If it earns a permanent home it is a
  one-line note at the E2 checklist tick, not a design doc.
- Banner reposition + the event-vs-state architecture (Option A) ruled with the user.

## Deferrals raised

- A `StateFlow<ConnectionState>` connection model (Option B) is the follow-up *if* a sync
  spinner or reconnect toast is ever built — a consumer that needs Connecting/Offline distinct.
  Not scheduled; noted so the next person adding one starts from A, not a fresh design.
- **Post-MVP (glass-found): the banner is edge-triggered on a failed history *refresh*, so a
  hub that goes unreachable while the user sits in the thread is not surfaced until the next
  refresh (foreground return or a send) — the mirror of E1.** Making it appear promptly on a
  sustained stream-drop is not a mechanical add: it revisits the exact line `D22` (ARCH §10)
  draws — D22 dropped ambient network-state banners and *accepts* this as a consequence
  (*"you find out when you send"*). Homed against `D22` at close as a revisit consideration,
  not a scheduled task. User deferred deliberately.
