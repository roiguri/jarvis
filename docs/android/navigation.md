# Navigation — invariants

The client's screen graph: what stacks on what, what pops it, and who answers the back
press. What follows is what must stay true, and what breaks if it changes.

Two neighbouring docs own the parts this one deliberately does not. **`onboarding.md`**
owns the connect flow's own rules — confirm-before-credential, the pairing link as an
event, the ordered session swap, and why startup routing runs before the first frame.
**`apps.md`** owns the app registry and who owns an app's data. This doc owns only the
shape of the stack.

## One flat graph, entered at a computed root

Every destination is a sibling in a single `NavHost`. There are no nested graphs, and the
route type is the destination (`kotlinx.serialization`, already a dependency), so a
destination that takes an argument takes it in its constructor rather than in a string.

**The root is variable.** `toStartDestination` resolves the persisted session to `Welcome`,
`SignIn` or `Chat` before the first frame, and the graph is built with that as its start.
So "the start destination" is not a screen — it is whichever of the three this launch
computed.

## The onboarding pops name the graph's start destination, never a screen

`popUpTo(navController.graph.startDestinationId)` is written that way in every onboarding
pop, and it must stay that way. Because the root is variable, naming `Welcome` outright
would be correct only for a user who has never paired. A `NeedsSignIn` user — signed out,
or a pairing interrupted before sign-in finished — is rooted at `SignIn`, and a pop aimed
at a `Welcome` that is not on their stack clears nothing.

The `inclusive` flag is what separates the two uses, and they are not interchangeable:

- **Inclusive** on reaching `Chat` — from sign-in success, and from a confirm screen for a
  server the user is already signed in to. The onboarding stack is gone, so back from the
  chat does not walk into sign-in.
- **Not inclusive** on "edit the address" from a failed verify. The flow returns to
  wherever it *began* rather than to the failure, whether that is `Welcome` or the
  `SignIn` a deep link arrived over — which is also the case that has no `ConnectUrl`
  behind it to pop back to at all.

## Chat is the signed-in landing, and that is a seam

Every path into a signed-in session lands on `Chat`: a fresh sign-in, an already-paired
device confirming a known server, and a cold start straight into it. That makes the `Chat`
composable **the one place that needs to know a session now exists**, which is why the push
token registration and the once-per-install `POST_NOTIFICATIONS` ask hang off it rather
than off each entry path.

*Break it* — add a fourth way into a session that does not land here — and both of those
run for some users and not others, with the failure being a device that silently never
receives a notification.

## Where to go next is decided off the destination, not by it

Two unrelated producers can decide the app needs to route somewhere while no screen is
watching for it, and they are not the same shape. A pairing link (read off an `Intent`
before the `NavHost` even exists) — and a tapped notification, the same way — is an
**event**: it fires once, and once acted on there is nothing left to re-check. A share
landing in the composer's inbox is a **level**: a standing fact ("is there content, and is
an app screen currently on top of it") that has to be re-evaluated every time either half
changes, because the answer can flip back to true after being false — cancelling an
unrelated pairing confirmation and returning to the same app screen, with the share still
unclaimed, is exactly that flip.

`NavigationIntents` holds events only: one consume-once slot on the container that the
pairing link and the notification tap route through. `onboarding.md` still owns the pairing
link's own rules (confirm-before-credential, the event-not-state consumption); this doc owns
only where the seam is allowed to send a share. The composer routing does **not** live in
`NavigationIntents` — it reads `ComposerRequests.pending` directly, re-checked against the
current destination on every change to either, the same shape the level always needed.

**The launch intent is read only on a fresh launch.** The system keeps the intent that started
the task and hands it back every time it rebuilds the activity — after a process death, or a
relaunch from recents — and nothing the app does to its own copy reaches the system's. Stripping
the extras once read only stops a replay inside one process. So a rebuilt activity (it carries
saved state) and a launch from history skip the share, pairing-link and notification-tap readers
altogether: otherwise a link shared and sent comes back into the composer as an unsent draft, and
a pairing link already confirmed asks again. An intent delivered to a running task arrives
through `onNewIntent`, which the system never replays, so that path reads unconditionally. **The
cost:** a launch intent read but not yet acted on when the process dies is lost with it rather
than replayed — for a share, the same loss held text already accepts across a process death (architecture §9,
`P11.1`).

**Converting a level into an event loses the information the level was holding.** A
composer signal that fires once and is then consumed cannot tell a later recomposition that
the content is still waiting; only re-reading the level itself can. `D8`'s deep links and
jump-to-message will both want to land in this seam — check which shape each one actually is
before wiring it in, rather than assuming everything that triggers a navigation belongs in
`NavigationIntents`.

**A notification tap has two readers, and only one of them may claim it.** The routing
collector navigates to Chat off the live value alone, without consuming — safe to leave
unclaimed, since a repeat navigate to an already-current Chat is a no-op — because the
second reader, Chat's own foreground-return effect, has the stricter need: it must know,
synchronously and before it decides where to land, whether *this* return is the tap, to
apply §6c's override (a tap forces the landing at the normal open position even over a
reader left scrolled up in history). `NavigationIntents.consumeNotificationTap` is that
narrower claim — it takes only a pending `NotificationTap`, leaving a `Pairing` in the same
slot for the ordinary `consume` to find. Folding this back into one collector calling one
`consume` would restore the race this split exists to avoid: whichever of the two claimed
first would leave the other reading an empty slot.

**A pending share routes the user back to Chat from an app screen or from search.** Chat claims
a share directly, the moment it is composed — routing here exists solely for the case Chat is
*not* composed when the content arrives, which happens whenever a signed-in destination covers
it: `AppScreen`, `Search` or `Settings`. Routing pops that destination, so a search in progress or an open Settings screen is closed
the same way an app screen is. The surfaces are named rather than the onboarding ones, and the
direction matters: an unlisted **onboarding** destination would send a share into a chat with no
session behind it. The cost is that **a signed-in destination added later must be added to
`routesWaitingShareToChat`** — one left off holds a share unseen, which is exactly what search
did when it arrived after this rule was written.

## An app is one route, and only a file is a destination

`AppScreen` carries a namespace and resolves the screen through `AppCatalog`. There is no
route per app: registering one stays a single catalog entry instead of also growing the
destination list and the graph.

**A folder is in-screen state; a file is a destination.** An app that browses a tree walks
it inside its own screen and intercepts back to walk back up, so a path is not a stack of
destinations. The cost is paid where it falls: the folder is no longer restored by the
platform, so the screen saves it itself (`rememberSaveable`) and replays it into its model.

A namespace the catalog does not know **pops itself** rather than drawing an error. It is
not reachable by tapping — the list only ever navigates with a namespace it drew — so the
only way to arrive at one is a restored back stack naming an app this build no longer
registers.

## Sign-out pops the whole signed-in stack

Sign-out is pressed on `Settings`, which sits over `Chat`, and navigates to `Welcome` with
`popUpTo(Chat) { inclusive = true }`: that pops `Settings` and `Chat` together. Popping less —
just the screen sign-out was pressed on — strands `Chat` behind it, still holding the
session that was revoked a moment ago, one back-press from re-appearing.

The revocation itself is `SessionRepository.signOut`'s, and its rules are `onboarding.md`'s.

## Transient state answers back before the screen does

A mode that lives inside a screen takes the back press ahead of the screen popping, via
`BackHandler` gated on that mode being active. This is the pattern across the app, not a
local choice: message selection, the slash-command popover, the attachment sheet, the
fullscreen image viewer, an unsaved media preview, and a folder inside the memory app.

Two things make it non-optional. A user's model of back is *undo the last thing that
changed the screen*, and a mode that ignores it drops them out of a screen when they meant
to leave a state. And a popup drawn in its own window — the slash menu — never sees the
press at all unless something inside it asks for it.

The rule composes downward: the innermost active mode wins.

**The best version of this rule is not to have the mode.** Rearranging the apps list was
one of these — a hold put the list into an edit mode, which then needed a `BackHandler`, a
Done button and a disabled footer to get back out of. It now begins and ends with the hold
itself, so there is no state to leave and nothing to intercept. Reach for a `BackHandler`
when a mode has to outlive the gesture that started it, not as the standard cost of one.

## The apps drawer is state inside Chat, never a destination

This is the rule the whole layout rests on. The drawer is a `ModalNavigationDrawer` wrapped
around the `Chat` composable, so opening it **navigates nowhere**: chat is never popped,
never re-created, and never loses its scroll position. Opening an app from it closes the
drawer and pushes `AppScreen` straight over chat, so an app is **one** level from the
thread and back always lands on the thread where it was left.

*Break it* — make the drawer a destination again — and chat goes back to being two levels
away from an app, which is exactly what this replaced: a full-screen menu pushed over chat,
with `AppScreen` pushed over that.

Scoping it to `Chat` rather than to the whole graph is deliberate. A drawer wrapped around
the `NavHost` could be opened over an app screen, over sign-in, or over the pairing
confirmation — surfaces that have no menu and, in onboarding's case, no session to draw one
from.

**Opening is button-only; closing is not.** Android's gesture navigation owns both screen
edges, so a swipe-to-open would be competing with the system's own back gesture — the
drawer would open on some swipes and the app would exit on others. The mock's "a left-edge
swipe does the same" is the one part of it deliberately not built, and nothing in the UI
offers it, so nothing has to lie about it (§7b).

Getting only that half is the fiddly part. `ModalNavigationDrawer`'s `gesturesEnabled`
governs **both** the swipe and whether tapping the scrim dismisses, so switching it off
outright takes tap-to-close with it — a modal panel you cannot dismiss by tapping outside.
It is therefore enabled **only once the drawer is opening** (`targetValue == Open`, not
`isOpen`, which lags until the slide-in settles). Closed, nothing can swipe it open; open,
the scrim dismisses and the sheet can be swiped away, neither of which competes with
anything, because the drawer is covering the screen by then.

Back closes it too, and that needs no code of ours: the component installs its own
predictive-back handler while open. A second handler would only race it.

**Back closes an open drawer before it does anything else**, then behaves as it always did:
with the drawer closed, back from chat leaves the app. This is the same rule as the section
above — the drawer is a mode inside a screen.

## Settings is one level over the thread, like an app

Settings is a destination, not drawer state: its row sits on the drawer's non-scrolling floor
and opening it closes the drawer and pushes `Settings` straight over `Chat`, exactly as an app's
row does. Back therefore lands on the thread, never on an open drawer. It takes the apps' push
motion (see below) because it is somewhere else rather than a lens over the thread. It is
a signed-in surface, so it is in `routesWaitingShareToChat`.

Its two stateful actions are the theme choice and sign-out. The theme choice recreates the
activity, because it changes the configuration's night mode. Nothing here depends on the
activity surviving: the stack and the drawer are saved state, and a pending share, pairing link
or notification tap lives on the container, not on the activity.

Sign-out is the screen's floor — an account action, not an app, so it left the drawer's floor
for this one: a bar pinned below the scrolling content, holding the sign-out row and the version
caption, so it stays at the bottom whatever the content's height. Its navigation is the section
above.

## An app pushes the thread out; search slides over a thread that does not move

Two boundaries out of the chat, and the difference is what the arriving screen *is*. An app is
somewhere else — going there reads as travel, so `Chat` and `AppScreen` push against each other,
the thread easing back a fraction as the app covers it. Search is a lens over the thread you are
already in: the surface takes the same slide in, but `Chat` declares **`ExitTransition.None`** and
holds completely still beneath it — a card over a frozen page, not travel and not a dissolve.

Three motions were tried on glass before this one held, and each failure is a rule. The default
cross-fade put two top bars and two bodies at half opacity over each other — and so did a
fade-in overlay, for the length of its entrance, which is why the overlay *slides*: an opaque
surface covers what it passes and the bars never overlap translucently. Giving search the apps'
full push moved the thread under a surface that is supposed to sit on top of it. And **`None` and
`null` are different answers** — `null` falls back to the `NavHost` default fade, so a screen that
must hold still has to say `None` explicitly; half a declared pair is half a transition.

**An overlay destination paints its own background** — the covered screen stays composed beneath
it while it arrives, and a transparent root shows the messages through the results.

Everything else keeps the fade, and two of those are deliberate rather than merely unhandled. **Onboarding** keeps it because a fade suits a sequence of unrelated full-page
steps. **Movement inside an app keeps it too** — a memory file opening over its listing is the same
app going deeper, and pushing it makes a file read as far away as a whole app.

*The obvious simplification is wrong, and it type-checks.* A single "is this the chat or an app"
predicate reads better than testing the two sides separately, and it also matches **both ends of an
app-to-app move** — so a file would push. The sides are tested apart for that reason alone.

The guards also carry a case that has nothing to do with apps: **signing out leaves the chat too**,
and must not animate as though it were going one level deeper.

Reduced motion degrades to no transition rather than a faster one, matching what `Motion.kt`
already commits to for every other entrance.

## What re-reads the app list

The registry rule is `apps.md`'s: a list is re-read on every open, because the hub forgets
its registry on restart and a stale list would draw a working row for an agent that has
gone away.

**Where that gets dangerous is here.** It used to be free: `Menu` was a destination, so
every open built a fresh `MenuViewModel` and its `init` did the read. A drawer lives inside
`Chat` and its view-model now outlives every open, so nothing re-runs on its own. The
refresh is hung on the open event explicitly, and it is tested — a view-model that quietly
stops refreshing looks completely normal until an agent goes away.
