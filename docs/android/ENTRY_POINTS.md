# Android Verification Entry Points

Compact map for cold-starting the local Hub + Android Debug APK via [`scripts/app_verify.py`](../../scripts/app_verify.py) and jumping straight to a screen without manual coordinate taps.

## Quick Loop

```bash
python3 scripts/app_verify.py up --seed thread --emulator --onboard
python3 scripts/app_verify.py nav collections
python3 scripts/app_verify.py capture collections_home --out /tmp/jarvis-verify
python3 scripts/app_verify.py down --emulator
```

All disposable state (SQLite DB, `config.yaml`, PIDs, logs) lives in gitignored `hub/.dev-hub/`.

## Debug Routes (`scripts/app_verify.py nav <route>`)

Single source of truth: [`DebugRoute.kt`](../../android/app/src/main/java/com/jarvis/app/ui/navigation/DebugRoute.kt) (verified 1:1 against `scripts/app_verify.py` and this table in CI via `scripts/ci/test_app_verify.py`). Gated on `BuildConfig.DEBUG` and requires a signed-in `Chat` root on the back stack.

| Route | Destination | Owning Screen | Unit / Visual Tests |
|---|---|---|---|
| `chat` | `Chat` | `ui/chat/ChatScreen.kt` | `ChatViewModelTest`, `ScreenshotRegressionTest` |
| `search` | `Search` | `ui/search/SearchScreen.kt` | `SearchViewModelTest`, `UnreadBackButtonUiTest` |
| `settings` | `Settings` | `ui/settings/SettingsScreen.kt` | `SettingsViewModelTest`, `NotificationSettingsTest` |
| `collections` | `AppScreen(ns="collections")` | `ui/apps/collections/CollectionsScreen.kt` | `CollectionsViewModelTest`, `CollectionsFilesTest` |
| `fitness` | `AppScreen(ns="fitness")` | `ui/apps/fitness/FitnessScreen.kt` | `FitnessViewModelTest` |
| `memory` | `AppScreen(ns="memory")` | `ui/apps/memory/MemoryScreen.kt` | `MemoryViewModelTest`, `MemoryReaderViewModelTest` |
| `travel` | `AppScreen(ns="travel")` | `ui/apps/travel/TravelScreen.kt` | `TravelViewModelTest` |

## Evidence Bundle (`scripts/app_verify.py capture <name> --out <dir>`)

- `<name>.png` — device screenshot (`screencap`)
- `<name>_ui.xml` — accessibility / Compose node hierarchy (`uiautomator dump`)
- `<name>_strictmode.txt` — `StrictMode:W` + `AndroidRuntime:E` logcat slice (command exits non-zero on any `StrictMode policy violation`)
- `<name>_hub_health.json` — local Hub `/v1/health` snapshot

## Live 3D Avatar Debug Broadcast (`BuildConfig.DEBUG`)

While `LiveScreen` is open on a debug build, you can drive `JarvisAvatar3D` states directly via ADB without a live audio stream:

```bash
adb shell am broadcast -a com.jarvis.app.debug.AVATAR_TEST \
  --es mode THINKING --es crop BUST_CHAT --es gesture WAVE
adb shell am broadcast -a com.jarvis.app.debug.AVATAR_TEST --ez reset true
```

See [Live Voice](../system/live.md) for the full Live call architecture.
