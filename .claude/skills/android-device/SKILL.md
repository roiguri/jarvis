---
name: android-device
description: >-
  Build, install, and connect to the Jarvis Android app (Debug and Release APKs) on a
  physical device via ADB (including remote Tailscale ADB), in-place upgrades, and
  deep-link onboarding. Use when installing APKs, connecting ADB, or onboarding hubs.
---

# Android · device & APK handling (Monorepo)

Mechanics for building/installing APKs from `android/` and talking to the physical phone via ADB.
Host identifiers are always placeholders — real values live in `~/.ssh/config` and `tailscale status`, never in tracked files.

*(For local dev-hub + `fake_agent` + headless emulator iteration before testing on the physical phone, see the `app-dev-loop` skill.)*

## Core Rules

- **ADB binary:** `~/Android/Sdk/platform-tools/adb` (or `$ANDROID_HOME/platform-tools/adb`). Never mix two different `adb` binaries/servers on the same machine.
- **Side-by-side app IDs:** Debug (`com.jarvis.app.debug`, pointed at staging `:8443` or local `:8000`) and Release (`com.jarvis.app`, pointed at prod `:443`) coexist on the same phone.
- **Always install in-place — never uninstall first.** `adb install -r`, `./gradlew installDebug`, and `./gradlew installRelease` all upgrade over the existing app and keep DataStore (device token + paired `base_url`). Uninstalling or running `pm clear` drops both and forces a full re-onboard. Use `pm clear` only when a clean slate is explicitly desired.
- **Staging + Debug APK first:** Always prove changes on staging + Debug APK before building/installing Release APK against prod.

## Common Commands

1. **Check connected devices:**
   ```bash
   ~/Android/Sdk/platform-tools/adb devices -l
   ```
   *(If multiple devices/emulators are attached, always pin `ANDROID_SERIAL=<serial>` for Gradle and `adb -s <serial>` for ADB commands so installs never hit the wrong target.)*

2. **Build & install in-place:**
   - **Coordinated with a Hub deploy (preferred — avoids a 2–3 min freeze window):** pre-build the APK first, deploy/restart Hub, then install the pre-built APK immediately (~2s):
     ```bash
     # Staging / development (Debug APK -> com.jarvis.app.debug):
     cd android && ./gradlew assembleDebug --no-daemon
     # ... deploy & restart Hub ...
     ~/Android/Sdk/platform-tools/adb -s <serial> install -r android/app/build/outputs/apk/debug/app-debug.apk

     # Production (Release APK -> com.jarvis.app; requires explicit user approval):
     cd android && ./gradlew assembleRelease --no-daemon
     # ... deploy & restart Hub ...
     ~/Android/Sdk/platform-tools/adb -s <serial> install -r android/app/build/outputs/apk/release/app-release.apk
     ```
   - **Android-only change (one-shot convenience):**
     ```bash
     cd android && ./gradlew installDebug --no-daemon
     # or ./gradlew installRelease --no-daemon (prod; requires explicit user approval)
     ```

3. **Run unit tests + lint locally:**
   ```bash
   cd android && ./gradlew testDebugUnitTest lintDebug --no-daemon
   ```

4. **Connect ADB (local Wi-Fi or remote over Tailscale):**
   - **Local Wi-Fi (Android Wireless Debugging, TLS-encrypted):**
     `adb mdns services` → `adb connect <ip:port>`
   - **Remote off-Wi-Fi over Tailscale (`tcpip 5555`):**
     1. Arm once per phone reboot (while connected via USB or local Wi-Fi ADB):
        ```bash
        adb -s <current-serial> tcpip 5555
        ```
     2. Connect from anywhere (including cellular) while Tailscale is up on both devices:
        ```bash
        adb connect <pixel-tailnet-ip>:5555
        ```
        *(Find `<pixel-tailnet-ip>` via `tailscale status`.)*
     3. **Duplicate handles?** If both an mDNS handle and `:5555` appear in `adb devices`, disconnect the stale one (`adb disconnect <handle>`) or pin `ANDROID_SERIAL`.
     4. **Security note:** `tcpip 5555` binds `0.0.0.0:5555` without ADB-layer TLS (WireGuard encrypts Tailscale traffic, and RSA key auth still blocks unknown clients, but untrusted public Wi-Fi could probe `:5555` and pop up an authorization prompt). Toggle **USB debugging** off in Developer Options (or reboot / run `adb usb`) when on untrusted public Wi-Fi or when remote ADB isn't needed.

5. **Onboard or switch hubs (deep link via ADB):**
   ```bash
   adb -s <serial> shell am start -a android.intent.action.VIEW \
     -d "jarvisapp://connect?base_url=<hub-url>" com.jarvis.app.debug
   ```
   - **Important for local `http://localhost:8000` dev hubs:** The phone's manual onboarding UI only accepts `https://` URLs, so whenever the physical phone needs to point at a local `fake_agent` / dev hub (`http://localhost:8000` over `adb reverse`), **the assistant must trigger onboarding via this ADB deep-link command**.
   - Switching hubs re-onboards cleanly; a changed `history_epoch` re-syncs local cache automatically.
   - If a hub DB was wiped and the app loops on `401`, sign out in app Settings (or `adb -s <serial> shell pm clear com.jarvis.app.debug` for a clean slate) and re-onboard.

6. **Inspect crashes / runtime logs (read-only):**
   ```bash
   adb -s <serial> logcat -d -s AndroidRuntime:E StrictMode:W | tail -n 80
   ```

## Capture Safety (Absolute)

Never capture screenshots (`screencap`) or UI trees (`uiautomator dump`) on the user's phone unless explicitly asked, and always gate any capture on `topResumedActivity` containing `com.jarvis.app` **and** `isKeyguardShowing=false` in the same command immediately before capturing. Delete any temp `/sdcard` artifacts right after pulling.
