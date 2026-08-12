# M17 — Read/unread, refactored

Scaffolding for this bin only. Deleted at its close; the commits are the record.

Nine slices under **Stage 17**, listed in working order. Reasoning lives in ARCH §6c/§9 and
`docs/design/chat.md`, `push.md`, `navigation.md` — not here. Two decisions were taken with the
owner before slicing and are recorded in ARCH by `M17.0`: **a visit is a foreground return**
(`P17.2`), and **off-chat a message both notifies and shows an in-app badge**. `P17.1` stays open
and is `M17.8`.

Built sequentially, one slice at a time: build → blind `jarvis-verify` → install → the owner
asserts on glass → commit. Commit scope is the slice coordinate: `M17.0`, `M17.1`, …

---

## M17.0 — The docs say what is true · *independent, first*

**Goal.** Correct the drift, then write the decisions down, so the code that follows has
something to comply with. ARCH §10 `D8` and `push.md` invariant 12 both claim a notification tap
opens the chat at the oldest unread; it resumes whichever screen was on top. ARCH §6c gains
`P17.2`'s answer — a visit is a foreground return — and the rule that the cursor advances only
while the chat is the **visible, interactive** screen. ARCH §9 gains the bin's own reasoning.

**Files.** `docs/JARVIS_APP_ARCHITECTURE.md` · `docs/design/push.md` · `docs/design/chat.md` ·
`docs/design/navigation.md` · `docs/JARVIS_APP_CHECKLIST.md`

**Done when.** No doc claims behaviour the code does not have. §6c states the foreground-return
rule and the interactive gate. The checklist records `P17.2` resolved and points `P17.1` at
`M17.8`. Docs only — no code in this commit.

---

## M17.1 — *(closed with nothing built; the analysis behind the closure was wrong, and M17.3 builds the gate after all)*

The closure argued a lifecycle gate was a no-op: layout does not run while the window is stopped,
so the cursor advances on the return. Glass disproved it. Layout freezes but **composition
coroutines do not** — Paging keeps delivering into the stopped composition, the visibility
derivation paired frozen layout *indices* with the live row list, and the advance collector from
the previous visit was still armed, so a background sync marked its own messages read with nobody
looking. Two structural fixes land in `M17.3`, both deletions of exposure rather than new guards:
visibility side-effects are scoped to `RESUMED` (they do not exist while backgrounded — the
platform's own boundary, not a hand-rolled flag), and the visibility derivation pairs by **row
key**, never by index, so a list shifting under a frozen layout cannot re-point old positions at
new messages. The session rule (`hasLanded` gating the advance) was also needed — it covers the
resumed-but-not-yet-landed window on return — but it was never the whole fix.

---

## M17.2 — The read session gets an owner · *after M17.0*

**Goal.** A pure move (`M11.2`'s rule). The entry snapshot, the landing verdict and the advance
policy leave `ChatScreen` for a `ReadSession` owned by `ChatViewModel`; the screen **reports what
is visible** and the owner decides what that means. No behaviour change. This is the seam
`M10`'s mark-read-from-a-notification, `D8` and jump-to-message all need, and it is why this
logic gets its first tests: today it is a composable's derivation and has none.

**Files.** new `ui/chat/ReadSession.kt` · `ui/chat/ChatViewModel.kt` · `ui/chat/ChatScreen.kt` ·
new `test/.../ui/chat/ReadSessionTest.kt`

**Done when.** Landing, divider and advance behave exactly as before on glass. The three verdicts
(land at the divider · land at the bottom · wait for Paging) and the advance rule are covered by
JVM tests. `ChatScreen` holds no read policy. `P17.4` (the eager cursor) becomes a one-place
change afterwards — note it, do not build it.

---

## M17.3 — A visit is a foreground return · *after M17.2*

**Goal.** `P17.2`, built — and `M17.1`'s honesty fix with it, because they are one rule. Re-snapshot
the divider boundary and re-decide the landing each time the chat becomes interactively foreground;
`EventStream.beginSession` moves onto that same edge instead of ViewModel construction; **and the
cursor advances only inside a landed session**, so the rows a return newly measures are not read
by the act of returning. Today `readSnapshot` is frozen at construction while `hasLanded` is a
plain `remember`, so a nav return or a rotation re-lands against a boundary that can be days old —
the "jumps to the divider" glitch — while a background return marks the new arrivals read on its
first layout pass. **Whether a return moves the reader keys on where they left from** (§6c): from
the bottom → land on the oldest unread; scrolled up → keep the position and let the FAB badge
carry the count. A configuration change is not a return at all (`isChangingConfigurations`, as
`ChatScreen`'s voice take already reads it). There is **no elapsed-time threshold** — it was built
and cut: a photo pick parks the chat past any plausible number without being a departure.

**Also here:** the unread predicate itself (`serverId > cursor && role != "user"`, `ChatScreen`'s
`oldestUnreadIndex`) moves onto `ReadSession`. `M17.2` moved the *decisions* and left the predicate
inline; this slice changes what it reads anyway, so it is cheaper to move it while changing it than
to move it twice. It is the same rule the unread-count query owns — one statement of it, not two.

**Files.** `ui/chat/ReadSession.kt` · `ui/chat/ChatViewModel.kt` · `ui/chat/ChatScreen.kt` ·
`data/events/EventStream.kt` · `test/.../ui/chat/ReadSessionTest.kt`

**Done when.** Nav into an app and back no longer lands at a stale divider. Rotation holds
position. A background-and-return **from the bottom** with new messages lands on the oldest unread
with the divider above it, and those messages are **still unread** — the FAB badge counts them, and
the shade having been cleared by `onChatForegrounded` is the correct disagreement (§6c). The same
return **from scrolled-up history** keeps its position and shows the count on the badge instead.
JVM tests cover the re-snapshot, the advance's session gate, the position rule both ways, and the
configuration-change case. No change to the `read_state` table, its monotonic write, or the count
query.

**Staging the rebuild path on glass — how, since the naive way destroys its own precondition.**
The epoch check needs a *surviving session* over a *rebuilt history*. A full dev-DB wipe kills the
`devices` row, so the client just 401s forever (which surfaced its own finding, **not yet filed as
an item**: a dead token renders identically to an unreachable hub — silent 401 retries behind the
same "couldn't reach the hub" banner, no recovery offered — a §7b gap to file at the bin's close,
likely beside `E1`'s reachability work), while every recovery re-onboard
resets the client's stored epoch, leaving nothing to mismatch. The surgical version: stop the hub ·
in `storage/jarvis.sqlite` delete `messages` rows and the `history_epoch` row **keeping `users`,
`devices`, `push_registrations`** · start (a missing epoch row re-mints) · re-seed · restart
`fake_agent`. The client's next reconnect then exercises `onReconnectHealthCheck → resetHistory →
onHistoryRebuilt` under a valid session, mid-visit — the exact path the JVM tests pin.

---

## M17.7 — Unread is visible from inside an app · *after M17.3*

**Goal.** From an app screen there is no in-app sign a message arrived — only a shade buzz for a
thread one back-press away. The back affordance every app screen wears (`AppHeader`) carries the
live unread count. The owner's call: off-chat both notifies **and** badges.

**Files.** `ui/apps/AppHeader.kt` · `ui/navigation/JarvisNavHost.kt` · `AppContainer.kt` · a badge
in `ui/components/` only if a second caller earns it

**Done when.** The badge tracks `unreadCountFlow` live and caps at `99+` like the FAB's. The 48 dp
target and the moved-ripple are honoured **as a pair** (CLAUDE.md). Landscape and reduced motion
unaffected. Verified on glass by the owner.

---

## M17.5 — One place that says where the app should go · *after M17.0*

**Goal.** A pure move. Three unrelated holders decide navigation today — `pendingPairing` (a
`MainActivity` field), `composerRequests.pending` (an `AppContainer` holder), and nothing at all
for a notification tap. The nav host becomes the one routing authority, with a typed consume-once
intent holder for **events** (a pairing link; next slice's notification tap; later `D8` and
jump-to-message) — *as built, the composer share stays outside it*: content-waiting is a **level**
re-checked from its own source of truth on destination change, and the first attempt at folding it
into the event slot lost a share to an overwrite (the review's finding; `navigation.md` now states
the distinction as the rule).

**Files.** new `data/navigation/NavigationIntents.kt` · `MainActivity.kt` · `AppContainer.kt` ·
`ui/navigation/JarvisNavHost.kt` · `data/composer/ComposerRequests.kt` · new
`test/.../data/navigation/NavigationIntentsTest.kt`

**Done when.** A pairing link and a share behave exactly as before on glass, the allow-listed
destination rule (`navigation.md`) is stated once, and consume-once is covered by JVM tests —
including the replay a rotation would otherwise cause, which is why both holders exist as they do.

---

## M17.6 — A tapped notification lands on the thread · *after M17.5*

**Goal.** The `PendingIntent` carries a navigation intent instead of a bare `MainActivity`, so a
tap from any screen — an app, a media preview, the drawer — routes to Chat rather than resuming
what happened to be on top. The activity is `singleTask`, which is the whole reason it does not
today, and is the same failure `M11.1` fixed for shares. Deep-linking to the message that fired
stays `D8`.

**And it forces the landing.** `M17.3` keeps a scrolled-up reader's position across a return, which
is right for a passive one and wrong here: a tap is an explicit ask to be shown the message that
fired. Without this, tapping a notification while scrolled up in history leaves the reader in old
history with a badge — the shade's promise unkept (§7b). §6c states the override; this is its first
caller, and `D8`'s jump-to-message will be its second.

**Files.** `messaging/Notifier.kt` · `MainActivity.kt` · `ui/navigation/JarvisNavHost.kt` ·
`test/.../messaging/NotifierTest.kt`

**Done when.** On glass: tap a notification while on the fitness screen and land on the chat at
its normal open position. A cold-start tap is unchanged. `D8` and `push.md` §12 — corrected in
`M17.0` — now describe the code again.

---

## M17.4 — The notified cursor resets with the world it describes · *reopened with a measured case*

**The measured case the downgrade demanded.** Instrumented on-device (2026-08-12): the phone's
`lastNotifiedId` sat at 108, poisoned from an older thread; dev messages with ids 45–77 arrived,
merged, and were filtered as already-notified — `merged=1 … eligible=0`, silence, no error
anywhere. The app keeps three monotonic id-ceilings, and two of them already reset when the world
changes: `read_state` clears on sign-out and rebuild by original design, and `ReadSession`'s
advance guard learned the rebuild reset in `M17.3` after the same class of bug. The notified
cursor is the third and never resets — it survives sign-out, hub switches, and `D20` rebuilds,
after which every id under the old ceiling is silently swallowed until ids climb past it.

**Goal.** Reset `lastNotifiedId` **wherever the thread resets** — the rule is the world, not a
list of call sites. Three moments qualify today, and the build found the third by auditing where
`read_state` already clears: **sign-out** (beside the shade-clear `M17.6` added — same "no one
left to owe" reasoning), the **rebuild path** (beside `onHistoryRebuilt`), and an **identity
switch** (`signIn()` to a different account or server without a sign-out — the path that wipes
the thread per chat.md's session-scoping rule, and the likeliest origin of the measured 108).
No eligibility redesign — the merged-batch scoping stays exactly as it is, and it is what makes
a reset storm-proof: eligibility only ever sees what one tickle's sync newly merged, never the
backlog, so a cursor at 0 cannot re-notify history.

**The contract nuance that needs its doc.** `push.md` invariant 10 says the cursor is monotonic —
that protects against a *stale tickle callback* rewinding it mid-world, and must survive
untouched. The reset is a distinct operation for a *world change*, not a weakening of
`markNotified`: monotonic within a world, reset across worlds. Invariant 10 gains that sentence.

**Files.** `data/push/NotifiedCursorStore.kt` (a `reset()`) · the sign-out and rebuild call sites
(placement is the builder's design — layering matters, see the slice's review) · their tests ·
`docs/design/push.md` invariant 10.

**Done when.** Sign-out resets the cursor (JVM-pinned at the wiring level, the `MenuViewModel`
shade-clear test's pattern). A rebuild resets it (the `ChatViewModelRebuiltHubTest` pattern).
`markNotified` stays monotonic against stale callbacks — its existing guarantee untouched and
still tested. No change to eligibility, suppression, or the send path.

---

## M17.4-history — *(the earlier downgrade, kept for the record)*

**The original premise, and why it no longer justifies code.** The slice was specced to fix
notification eligibility being derived from the list `syncOnce()` happened to merge — a message
merged first by any other writer would be permanently un-notifiable. That race is real in the
code, but **no user-facing instance of it has ever been measured**, and the evidence once read as
supporting it does not. The dev session's zero-notifications (2026-08-11: ~20 tickles, nothing
posted, with `POST_NOTIFICATIONS` granted, the channel enabled, standby bucket ACTIVE, and every
hub-side send returning OK) was attributed to the race plus quota demotion — but the decisive
test contradicts the race half: with the app backgrounded and waiting 90 seconds,
`onMessageReceived` **never ran at all**. That is *non-delivery*, which the race cannot produce —
the race requires the tickle to arrive and find its work already done. Meanwhile **prod delivers
notifications instantly**, per the owner — so with real FCM latency the tickle's sync is
effectively always the first merger for a background arrival, and the foregrounded case wants no
notification anyway (invariant 11). The dev loop's non-delivery is an **environment question**
(the debug registration, dev config, or the device's treatment of a sideloaded app), not an
app-code defect, and the owner declined adding app complexity against an unmeasured hazard.

**What remains of the slice.** During the staging trip `M17.6` needs anyway: watch real
notification behaviour — background arrivals, multi-message bursts, an arrival while the chat is
open followed by a quick background. If a genuinely missed notification is measured, reopen this
with that case as the spec. Otherwise it closes with nothing built, and the merged-first race
stays what it is today: a known, bounded property of the design, not a bug anyone has met.

---

## M17.8 — *(closed with no code: the contradiction it was filed against did not exist)*

`P17.1` was filed as "a fresh box marks the whole backlog read — at odds with §7c". Opening the
section settled it: **§7c is the backward-compatibility posture and says nothing about unread**,
and the sentence actually meant lives in §7's Room-migration note (*"a wipe costs `last_read_id`,
everything reads unread once"*) as a **parenthetical describing an accepted consequence**, never a
requirement. The mis-citation had been carried through the checklist, the architecture's Stage 17
notes, this plan, and several of this session's own summaries — nobody, including the sessions
that repeated it, had opened the section.

Judged on its own merits the behaviour is right and is now stated as a decision in §6c: an
anchorless cache opens already-read, because the overwhelmingly common cause is the same person
reinstalling onto messages they have already read, and treating the backlog as unread would open
them hundreds of messages back with a badge to clear. The Room note was corrected to describe what
the app actually does.

**The lesson worth keeping:** a citation is a claim, and this one survived four documents because
each reader trusted the last. Check the section, not the quote.

---

## M17.9 — The app-screen badge enters with motion · *after M17.7 · owner request*

**Goal.** The unread badge on `AppHeader`'s back arrow pops into existence on the frame the count
goes 0→n. Give it an entrance, and a cue for a count that grows while it is already up.

**The owner chose the quiet entrance over the conventional pop**, and the reason is the moment it
fires in: a message arriving while the reader is deliberately doing something else. A spring
overshoot in the corner of an app screen is a demand for attention a badge should not make. It is
also the FAB badge's existing vocabulary — the two are the same component since `M17.7`, and one
question should not have two answers.

- **Entrance (0→n):** fade in with a subtle scale, matching `JumpToNewestOverlay`'s own
  `fadeIn() + scaleIn(initialScale = 0.9f)` — reuse that pairing rather than restating numbers.
- **Increment (n→n+1 while visible):** one subtle pulse, the cue the FAB already gives for the
  same reason — a second arrival otherwise changes only a digit, which is close to invisible.
  `ChatScreen`'s FAB pulse (an `Animatable` scale nudged when the count grows *and* the button was
  already on screen) is the precedent; whether that logic can be shared or is cheaper restated
  locally is the build's call — say which and why.

**Files.** `ui/apps/AppHeader.kt` · possibly `ui/components/UnreadBadge.kt` if the entrance belongs
to the badge rather than its host (deciding factor: whether the FAB should adopt the same wrapper,
or keep its own `AnimatedVisibility` at the overlay level).

**Done when.** A message arriving while an app screen is up fades the badge in; a second arrival
pulses it. Judged on glass by the owner. Reduced motion degrades to *just appear* and *no pulse* —
`Motion.kt`'s standing commitment, not a new rule. A count already nonzero when the screen composes
does **not** animate: entering fitness with unread present shows the badge at rest, because an
entrance is for arrival, not for existing. Landscape unaffected; no measurement change (the badge
sits in an unclipped box whose size must not move — `M17.7`'s own constraint).
