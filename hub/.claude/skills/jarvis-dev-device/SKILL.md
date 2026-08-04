---
name: jarvis-dev-device
description: Install and drive the jarvis-app Android build on the phone — adb, onboarding, screencap safety. Use to install debug/release or verify a change on glass.
---

# Dev · device

Get the app onto the phone and drive it. Host identifiers are placeholders — real values in `~/.ssh/config`, `backend/.dev-hub/README.md`, and rediscovered via `adb mdns services` / `tailscale status`.

## Rules

- **WSL adb only:** `~/android-sdk/platform-tools/adb` (not on PATH). **NEVER** the Windows `adb.exe` — it runs a second adb server and silently kills the dev tunnel.
- Debug and release install side by side: `com.jarvis.app.debug` vs `com.jarvis.app`.
- **Install in place — never uninstall to reinstall.** `installDebug`/`installRelease` upgrade over the existing app and keep its DataStore, so the device token and the paired `base_url` survive. Uninstalling (or `pm clear`) throws both away and costs a full re-onboard — sign-in and all. Reach for `pm clear` only when a clean start is the actual goal.

## Steps

1. **Install:** `cd android && ./gradlew installDebug` (or `installRelease` — release signs with the debug keystore; personal app, no real keystore).
2. **adb dropped?** `adb mdns services` → `adb connect <ip:port>`. Reboot-surviving alt: `adb tcpip 5555` (arm once via USB) → `adb connect <pixel-tailnet-ip>:5555`; re-arm after each phone reboot. Two handles → `adb disconnect <ip:port>`, keep the mDNS one.
3. **Onboard** to a hub: `adb shell am start -a android.intent.action.VIEW -d "jarvisapp://connect?base_url=<url>" <appId>` → sign in. Switching hubs just re-onboards; the history epoch re-syncs the cache. `pm clear <appId>` for a fully clean start.
4. **Verify on glass** — `dumpsys` foreground, `logcat` for crashes/StrictMode.

## Capture safety (absolute)

Gate **every** `screencap` and `uiautomator dump` on `topResumedActivity` containing `com.jarvis.app` **and** `isKeyguardShowing=false` **in the same command**, immediately before the capture. Delete every artifact from the device (`/sdcard`) after pulling. On any doubt, verify via `dumpsys`/`logcat`, not the screen.

## On the box

Run git as the service user, never root: `sudo -u jarvisapp git -C … …` (root triggers dubious-ownership and misses the deploy key).
