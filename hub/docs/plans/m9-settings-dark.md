# M9 — Settings screen + dark theme

Slices for `M9`. Reasoning lives in ARCH §9 Stage 9; this file is deleted when the bin closes.

Palette: **3b "Slate · soft blue"** from the design (paper `#12161C`, card `#1B2129`, row `#171C23`,
raised `#252C36`, ink `#E9EDF2` / `#C5CCD5` / `#9DA6B2`, muted `#747E8B`, faint `#59626E`, accent
`#86B2F0`, on-accent `#0D1A2C` / `#1D3556`; widget card = paper + 7 % accent, field = card + 9 %
accent; hairlines = ink at 9–12 %).

## M9.0 — ARCH Stage 9 matches what M9 ships · `independent` · docs only

- **Goal:** Stage 9 names the Settings rows M9 actually ships — Theme (Light / Dark / System),
  a notifications link-out, a profile/connection card with no hostname, an About footer — and
  moves Data/cache out to its own entry. Records the 3b palette choice.
- **Files:** `docs/JARVIS_APP_ARCHITECTURE.md`, `docs/JARVIS_APP_CHECKLIST.md` (the new Data/cache
  item only).
- **Done when:** nothing in ARCH or the checklist promises a Settings row M9 does not build.

## M9.1 — The dark palette, following the system · `after M9.0`

- **Goal:** with the phone in dark mode, every screen (onboarding included) renders 3b. No
  setting yet: the app follows `isSystemInDarkTheme()` rather than being forced light.
- **Files:** `ui/theme/Color.kt`, `ui/theme/Theme.kt` (a real `DarkColors` + a dark
  `JarvisColors`, picked by `darkTheme`; the stale `TODO` goes), `MainActivity.kt` (stop forcing
  light), `res/values-night/themes.xml` (window + splash background so neither flashes cream),
  `RenderPalette` if it holds per-theme values, previews where useful.
- **Done when:** a test asserts every `JarvisColors` field differs between the light and dark sets
  (or is deliberately shared, with a listed reason) · a test asserts the core text/surface pairs
  meet WCAG AA in dark · system bar icons read correctly in both · on glass, in dark: onboarding,
  chat (bubbles, blocks, chips, pinned bar, selection, search), image viewer, Memory, Travel,
  Fitness, apps drawer, the cold-start splash hand-off.

## M9.1b — A dark Jarvis mark · `after M9.1`

- **Goal:** in dark, the mark reads as part of the slate UI rather than a cream tile, in all
  three places it is drawn: the chat top bar, the Welcome screen, and the cold-start system
  splash (whose hand-off lands on the top bar's mark). The launcher icon is untouched.
- **Files:** night-qualified mark artwork (`drawable-night*` or `mipmap-night*`), a splash icon
  resource with a night variant so the system splash stops drawing the cream launcher background,
  `ui/chat/ChatComponents.kt` and `ui/onboarding/welcome/WelcomeScreen.kt` if they need to pick the
  mark by theme, and the `WelcomeScreen` KDoc that describes the splash/mark colours.
- **Done when:** no cream pixel of the mark's ground shows on a dark surface · the light theme
  is pixel-identical to today · on glass in dark: cold start into Chat (splash → top bar hand-off
  without a colour jump) and Welcome.

## M9.2 — Settings screen with the theme picker · `after M9.1`

- **Goal:** the drawer gets its Settings row; it opens a Settings destination whose Appearance
  group holds Theme with three tiles (Light / Dark / System). The choice persists and applies
  at once, including to the splash on the next cold start.
- **Files:** a `ThemePreference` store (DataStore, already a dependency), `ui/settings/*`
  (screen + ViewModel), the nav graph, `AppsDrawer.kt` (the row; the "no Settings row" comment
  goes), `MainActivity.kt` (theme read from the store; `UiModeManager.setApplicationNightMode`
  so the system splash and `values-night` follow the in-app choice), `docs/design/navigation.md`
  if Settings changes a navigation invariant.
- **Done when:** store round-trip test · ViewModel test for the three choices · System follows a
  live system flip · on glass: the choice survives a process kill and the splash matches it ·
  48 dp targets on the tiles · landscape holds.

## M9.3 — Notifications link-out, About, and sign-out moved in · `after M9.2`

- **Goal:** the rest of the M9 screen. A Notifications row opens Android's app notification
  settings. The footer shows the app version and "connected to your hub". **Sign out** leaves the
  apps drawer's floor and sits at the bottom of Settings as the same row — glyph, "Sign out" /
  "Signing out…", the signed-in display name beneath, the same confirmation dialog — with its
  post-sign-out clearing unchanged. The drawer's floor keeps only the Settings row.
- **Files:** `ui/settings/*`, `ui/menu/AppsDrawer.kt` + `MenuViewModel` (sign-out and the display
  name leave them), `docs/design/push.md` (names the caller of the shade clear on sign-out),
  `docs/design/navigation.md` if it places sign-out.
- **Done when:** the link-out intent is asserted (`Settings.ACTION_APP_NOTIFICATION_SETTINGS` with
  the package) · the sign-out tests move with the code, and sign-out from Settings still clears
  token, connection, cache and the shade and lands on Welcome with the signed-in stack popped · on
  glass in both themes · no host identifier rendered anywhere on the screen.
