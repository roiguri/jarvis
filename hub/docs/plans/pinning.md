# P8.2 — Pin a message

Spec: ARCH §9 `P8.2` and §7 (the schema-bump wipe). Invariants: `design/chat.md` (cache, wipe,
landing walk), `design/selection-menu.md` (set-based actions, `ChatBar`), `design/apps.md`
("Where a shared thing goes"). Mock: `Jarvis Chat - Pinned Messages.dc.html` (claude_design).

Client-only: no contract, no hub, no agent change — local-provable, so no staging step.

## S1 — Pin a message, with a chosen duration · `independent`

**Goal.** Long-press one synced message → **Pin** in the selection bar → the duration drawer →
the row shows its *Pinned* mark. The store exists and is cleared with the read cursor.

**Files.**
- `data/cache/` — `pins` table (`serverId` key, `expiresAt?`), its DAO queries,
  `ChatDatabase` 6 → 7; cleared inside `MessageCache.clear()` and `resetHistory()`, under the
  same lock as `read_state`.
- `ui/components/` — the **drawer option row** (label + trailing detail, ≥56 dp, bordered), a
  generic primitive on first use. Relative "until" formatter beside `MessageTime.kt`'s own if
  none fits.
- `ui/chat/` — Pin action in `SelectionBar` (single selection, synced only; hidden when the one
  selected message is already pinned), the duration drawer on `BottomDrawer` (title, message
  preview as subtitle, four options with their *Until …* detail, the quiet-expiry line, its own ×
  — no Cancel), the *Pinned* mark in the row's meta line.

**Done when.** JVM tests: pin/unpin/expiry queries; `clear()` and `resetHistory()` both empty
`pins`; the action's enablement (none, multi, unsent, already-pinned). On glass: pin with each
duration, the mark appears, survives an app restart, gone after sign-out.

## S2 — The pinned bar · `after S1`

**Goal.** One row under the top bar showing the newest (by thread position) unexpired pinned message, with
the `2/3` chip when more than one exists; absent when none; dimmed and inert while selecting.

**Files.**
- Lift `NotificationBody.lineFor` to a shared one-line reduction both callers use (no behaviour
  change for notifications).
- `ui/chat/` — `PinnedBar` (the fraction chip on an existing chip if one fits), its slot in
  `ChatScreen` above the thread; the ViewModel's pin flow (join to `messages`, expiry filtered
  against a clock that re-emits at the next expiry, so a pin vanishes while you watch).

**Done when.** JVM tests: ordering by thread position (newest message first), expiry drops a pin at its moment, chip text and
its absence at one pin, the reduction is unchanged for notifications. On glass: 0 / 1 / 3 pins,
a 24 h pin expiring (clock moved forward), landscape, the day pill unharmed below the bar.

## S3 — Tap to jump, then step back through pins · `after S2` (built after S4, the owner's order)

**Goal.** A tap lands the shown pin through `focusMessage` (search's walk and tint), then the bar
shows the next-older pinned message in the thread; wraps after the oldest.

**Files.** `ui/chat/` — the bar's cursor (which pin is shown) in the ViewModel; `PinnedBar`'s tap.

**Done when.** JVM tests: the step order and the wrap; a new pin resets the cursor to the newest;
an expiry or unpin under the cursor moves it sanely. On glass: a pin far back is walked to and
tinted; three taps cycle three pins and wrap.

## S4 — Unpin, with Undo · `after S2`

**Goal.** **Unpin** replaces Pin in the selection bar on a pinned message; long-pressing the bar
selects the shown pin without scrolling; unpinning shows a toast with **Undo**, which restores
the pin with its original `expiresAt`. Pinning shows its confirmation ("Pinned for 7 days") on the
same toast.

**Files.**
- `ui/components/` — the **action toast** (message + optional action, a generic primitive; only
  pinning uses it — the rest is `P17.10`).
- `ui/chat/` — Unpin action, the bar's long-press, undo wiring.

**Done when.** JVM tests: Undo restores the same `expiresAt`; Unpin's enablement.
On glass: unpin from a row and from the bar's long-press, Undo returns it to the same place in
the stack, the toast sits above the composer and the keyboard rather than under them, ≥48 dp targets with press feedback on the
drawn shape (CLAUDE.md's pair).

## S5 — Ship · `after S3, S4`

Branch-mode `jarvis-verify`, PR to `main`, `jarvis-deploy-promote` (release APK only). Delete this
file at close.
