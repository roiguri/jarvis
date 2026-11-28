---
name: android-device
description: >-
  Build, install, and troubleshoot the Jarvis Android app (Debug and Release APKs)
  on a physical phone via ADB or headless emulator. Use when installing APKs,
  reconnecting wireless ADB, onboarding to staging/prod, or debugging on device.
---

# Android · device & APK handling (Monorepo)

Build and install the Android app from `android/` and drive it safely on phone or emulator.
Host identifiers are always placeholders — real values live in `~/.ssh/config` and local device state, never in tracked files.

## Core Rules

- **ADB path on this machine:** `~/Android/Sdk/platform-tools/adb` (or `$ANDROID_HOME/platform-tools/adb`). Never mix two different `adb` binaries/servers on the same machine.
- **Side-by-side app IDs:** Debug (`com.jarvis.app.debug`, pointed at staging `:8443` or local `:8000`) and Release (`com.jarvis.app`, pointed at prod `:443`) coexist cleanly on the same phone.
- **Always install in-place — never uninstall first.** `./gradlew installDebug` and `./gradlew installRelease` upgrade over the existing install and preserve DataStore (device token + paired `base_url`). Uninstalling or running `pm clear` drops both and forces a full re-onboard. Use `pm clear` only when a clean slate is explicitly desired.
- **Staging + Debug APK first:** Always prove changes on staging + Debug APK before building/installing Release APK against prod.

## Common Commands

1. **Check connected devices:**
   ```bash
   ~/Android/Sdk/platform-tools/adb devices -l
   ```
   *(If multiple devices/emulators are attached, always pin `ANDROID_SERIAL=<serial>` for Gradle and `adb -s <serial>` for ADB commands so installs never hit the wrong device.)*

2. **Build & install in-place:**
   ```bash
   # Staging / development (Debug APK -> com.jarvis.app.debug):
   cd android && ./gradlew installDebug --no-daemon

   # Production (Release APK -> com.jarvis.app; operator-only for prod cutovers):
   cd android && ./gradlew installRelease --no-daemon
   ```

3. **Run unit tests + lint locally:**
   ```bash
   cd android && ./gradlew testDebugUnitTest lintDebug --no-daemon
   ```

4. **Reconnect dropped wireless ADB:**
   - Discover mDNS pairing/connect port: `adb mdns services` → `adb connect <ip:port>`
   - Reboot-surviving fallback (arm once via USB): `adb tcpip 5555` → `adb connect <phone-tailnet-ip>:5555`
   - Duplicate handles? `adb disconnect <stale-ip:port>` and keep one transport.

5. **Onboard or switch hubs:**
   ```bash
   adb -s <serial> shell am start -a android.intent.action.VIEW \
     -d "jarvisapp://connect?base_url=<hub-url>" com.jarvis.app.debug
   ```
   - Switching hubs re-onboards cleanly; a changed `history_epoch` re-syncs local cache automatically.
   - If a hub DB was wiped and the app loops on `401`, sign out in app Settings (or `adb -s <serial> shell pm clear com.jarvis.app.debug` for a full clean slate) and re-onboard.

6. **Inspect crashes / runtime logs (read-only):**
   ```bash
   adb -s <serial> logcat -d -s AndroidRuntime:E StrictMode:W | tail -n 80
   ```

## Capture Safety (Absolute)

Never capture screenshots (`screencap`) or UI trees (`uiautomator dump`) on the user's phone unless explicitly asked, and always gate any capture on `topResumedActivity` containing `com.jarvis.app` **and** `isKeyguardShowing=false` in the same command immediately before capturing. Delete any temp `/sdcard` artifacts right after pulling.

## Memory Tip (Emulator vs. Gradle)

Never run a headless Android emulator and a full Gradle build simultaneously on a memory-constrained laptop — run Gradle (`./gradlew assembleDebug --no-daemon`), stop daemons (`./gradlew --stop`), and then boot/drive the emulator.
