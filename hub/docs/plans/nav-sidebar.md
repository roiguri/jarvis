# nav-sidebar

The apps drawer replaces the full-screen menu. Chat is never popped, so it is always one
tap away, and an app is one level deep from the thread.

Mock: `Jarvis Nav - Side Panel.dc.html`, variant **6b** (drawer from the left).

---

## N0 — `docs/design/navigation.md`, describing today · `independent` · docs only

**Goal.** Navigation has no design doc; its invariants live in `JarvisNavHost`'s comments
and, for the by-namespace route, in `apps.md`. Write them down **as they are today**, before
N4 rearranges them — so N4 amends a doc rather than authoring one for code that does not
exist yet, and so the rules it must not break are on paper first.

**Carries.** The onboarding stack and what clears it · `toStartDestination`, decided from
persisted state before the first frame · the pairing deep-link's `launchSingleTop` +
`popUpTo<ConnectConfirm>` rule and what a second link to a different host does · Chat as
the signed-in landing · `AppScreen` as one route parameterised by namespace, and how a
path/file deepens within it · what sign-out pops and why popping less strands a screen
holding a revoked session.

**Files.** New `docs/design/navigation.md` · `docs/design/apps.md` (the by-namespace route
paragraph **moves**, it does not get copied) · `CLAUDE.md` is unchanged — the doc table
already routes `docs/design/*.md` by subsystem.

**Done when.** Every claim in it is checked against the code, not against the comment that
asserts it; nothing in it duplicates a rule `apps.md` or `chat.md` still owns; no slice
below cites it yet, because none of N1–N3 touches navigation.

---

## N1 — One boundary under every top bar · `independent`

**Goal.** The chat's top bar and every app screen's header separate from their content the
same way — the mock's hairline plus a soft downward shadow — defined once rather than
hand-drawn in one place and a `HorizontalDivider` in the other.

**Files.** `ui/components/TopBarMetrics.kt` (the shared boundary lands beside the shared
metrics) · `ui/chat/ChatBar.kt` · `ui/chat/ChatComponents.kt` (`ChatTopBar` drops its own
`drawRect`) · `ui/apps/AppHeader.kt` (drops its `HorizontalDivider`) · `ui/theme/Theme.kt`
if the shadow needs a token.

**Done when.** Chat, memory, travel and fitness all draw the identical boundary; it spans
edge to edge under the bar's full un-padded bounds in portrait **and** landscape; no
caller of `borderDivider` / `borderHairline` outside these two bars changed.

---

## N2 — Apps become a list, not a grid · `after N1` · **shipped**

**Goal.** The mock's single-column rows — 38dp icon, name, one axis — replace the 4-column
grid, still inside today's full-screen menu panel. Hold lifts a row, rows swap under the
finger, and the order persists as it does today.

**Files.** New `ui/apps/AppsList.kt` · delete `ui/apps/AppsGrid.kt` and
`ui/apps/AppsEditMode.kt` · `ui/menu/MenuPanelScreen.kt` · `ui/menu/AppsSection.kt` ·
`ui/menu/MenuViewModel.kt` · `ui/navigation/JarvisNavHost.kt` · new `AppsListTest.kt`.

**Done when.** The row-index-from-offset helper is extracted and unit-tested at its
boundaries (above the first row, below the last, exactly on a row edge); `AppOrderTest`
still passes untouched; on glass a hold reorders and the new order survives a force-quit.

**Two changes to the slice, both the owner's, both taken mid-build.** The mock's drag
handle is **not built** — a hold is the only way to move a row. That left edit mode with
nothing on screen announcing it while it silently disabled every tap, so **edit mode is
deleted too**: no mode, no Done, no greyed footer. A tap always opens.

**One criterion could not be met here and moves to N4:** *a vertical drag before the hold
scrolls instead of reordering*. The gesture is built for it, but the panel's card sizes to
its contents and the catalog holds three apps, so there is nothing to scroll until the
drawer owns the list.

---

## N3 — The top bar turns around · `after N1`

**Goal.** Menu button on the leading edge, Jarvis mark and wordmark on the trailing edge.
It still opens the full-screen menu — only the geometry moves — so the drawer in N4
arrives from the side its own button is already on.

**Files.** `ui/chat/ChatComponents.kt` (`ChatTopBar`) · `ui/menu/MenuPanelScreen.kt` (its
header mirrors the chat bar's geometry and follows it) · `ui/components/TopBarMetrics.kt`
if the leading slot's width stops being the contract.

**Done when.** The DEBUG badge still sits with the wordmark and still cannot reach a
release build; `SelectionBar` is unmoved and still swaps in at the same height with no
shift in the thread below; the 48dp menu target is on the box, with the ripple on the
glyph.

---

## N4 — The drawer replaces the menu screen · `after N0, N2, N3`

**Goal.** The apps list, sign-out and the account line move into a left drawer over chat.
The `Menu` destination and `MenuPanelScreen` are deleted. Opening an app closes the drawer
and pushes `AppScreen` over chat; back from an app lands on the thread where it was left.

**Files.** `ui/navigation/JarvisNavHost.kt` · `ui/navigation/Destinations.kt` (`Menu`
deleted) · new `ui/menu/AppsDrawer.kt` · delete `ui/menu/MenuPanelScreen.kt` ·
`ui/menu/AppsSection.kt` (the card, dashed border and `APPS` heading are panel furniture;
the empty state survives, narrowed) · `ui/menu/MenuViewModel.kt` · `ui/chat/ChatScreen.kt`
(`onOpenMenu` → `onOpenDrawer`) · `MenuViewModelTest.kt`.

**Done when.**
- **The apps refresh still runs on every open.** One `MenuViewModel` now outlives the
  drawer instead of being rebuilt per navigation, so the refresh is re-hung on the open
  event and covered by a test that opens twice and asserts two reads.
- Opening is **button-only** — `gesturesEnabled = false`, because Android's gesture
  navigation owns both screen edges. Nothing in the UI offers a swipe.
- The drawer's width is its longest app name, clamped to the mock's range, and holds in
  landscape and at the largest font scale.
- Back closes an open drawer before it does anything else; with it closed, back from chat
  still leaves the app.
- A vertical drag *before* the hold fires scrolls the list instead of reordering — N2's
  one deferred criterion, testable here because the drawer is what gives the list a scroll.
- Sign-out keeps its confirmation dialog and still clears the whole signed-in stack —
  verified by signing out and pressing back. It is **no longer** taken out of reach during
  a drag: N2 deleted edit mode, and a `clickable` cannot fire from a press that started on
  another row.
- No Settings row: it is still unimplemented, and a dead row is what the drawer is not.
- **The docs move first, in their own commit, before the code.**
  `docs/design/navigation.md` gains what N0 could not know: the drawer is **state inside
  Chat, never a destination** — which is what keeps chat un-poppable — the back order
  (reordering → drawer → app → chat → out), and why opening is button-only.
  `docs/design/apps.md` keeps the registry rule and reworks "re-reads on every menu open"
  to name the drawer.

---

## Close

Delete this file. Add the bin to `docs/JARVIS_APP_CHECKLIST.md`.
