# android/

Kotlin + Jetpack Compose Android client (`com.jarvis.app` / `com.jarvis.app.debug`), `compileSdk 37.0`.
Monorepo boundaries, commit format, and privacy policy live in root [`CLAUDE.md`](../CLAUDE.md).
Subsystem invariants live in [`docs/android/`](../docs/android/) and cross-component specs in [`docs/system/`](../docs/system/).

## Build & Test Commands

```bash
cd android
./gradlew testDebugUnitTest --no-daemon      # Unit tests
./gradlew lintDebug --no-daemon              # Android Lint (errors fail CI)
./gradlew assembleDebug --no-daemon          # Debug APK
./gradlew installDebug --no-daemon           # In-place install on phone/emulator
```

- `BuildConfig.CONTRACT_VERSION` is read from `../docs/contracts/client_contract_version.txt` at build time.
- **Always install in-place — never uninstall first.** Uninstalling or running `pm clear` drops the device token and paired `base_url` and forces a full re-onboard. See the `android-device` skill.

## Android Quality Bars (Non-Negotiable)

- **Theme tokens only** (no hardcoded colors), **`sp` typography**, **landscape doesn't break**, **StrictMode in debug**.
- **Touch targets ≥ 48 dp — two rules as a pair:** When a visual control is smaller than 48 dp, put the 48 dp touch target on an invisible box around it **and** move press feedback back onto the clipped control by hand (one shared `MutableInteractionSource`; `indication = null` on the outer box, `Modifier.indication(source, ripple())` on the clipped shape). Missing the first inflates the drawn shape; missing the second paints a rectangular ripple — verify both together.
- **Honest UX:** Never ship a UI state that lies about its own limitations or hides an error as a misleading message.
- **Comments explain constraints, never plans:** No phase/milestone names or build-order narration. Only write `TODO(#N):` when referencing a tracked GitHub issue.

## Stop and Ask

Stop before proceeding if: the contract must change, a new Gradle dependency is needed, anything touches auth/TLS/permissions/security, or an existing test fails unexpectedly.
