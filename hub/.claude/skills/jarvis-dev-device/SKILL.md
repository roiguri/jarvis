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

## The emulator — Claude's own closed loop

The phone is the owner's: final checks happen there, on their go. **Iterate on the headless emulator instead** — install, drive, screenshot and read logs there freely, and hand over only once it works.

- **Start/stop:** `backend/.dev-hub/emulator.sh start|stop|status|serial|shot <out.png>` (gitignored, with the rest of `.dev-hub/`). It boots AVD `jarvis-pixel-36` headless under `sg kvm` (the user is in the `kvm` group; a shell older than that needs `sg`) and sets the emulator's own `adb reverse tcp:8000`.
- **Address it by its serial, always** (`adb -s emulator-5554 …`, `ANDROID_SERIAL=… ./gradlew installDebug`): the phone shares the adb server, and an unqualified command or a Gradle install hits both.
- **Use the Android 36 image.** 37's display service (`surfaceflinger`) crashes in the graphics mapper seconds after boot and takes the system services down with it. Give the AVD a large data partition (`disk.dataPartition.size=6G` in its `config.ini`) — the default fills before the debug APK fits.
- **Expect "System UI / Pixel Launcher isn't responding" dialogs** after boot — dismiss with *Wait* (or *Close app* for the launcher) via `uiautomator dump` + `input tap`; they are emulator noise, not the app.
- **Typing:** the emulator keyboard mangles `input text` — spaces, a leading letter doubled, a long word cut. Type words without spaces (`input text 'word_word'`), clear a field with `input keycombination 113 29` then `KEYCODE_DEL`, and read the field back from a dump before trusting it.
- **Swipes start on empty space** (the left edge): a swipe that begins on an image opens the viewer, and one that begins on the composer types into it.
- **Memory (11 GB): never run the emulator and a Gradle build at once** — build, `./gradlew --stop`, then boot. Both together stalled the machine and crashed the IDE.

## Capture safety (absolute)

Gate **every** `screencap` and `uiautomator dump` on `topResumedActivity` containing `com.jarvis.app` **and** `isKeyguardShowing=false` **in the same command**, immediately before the capture. Delete every artifact from the device (`/sdcard`) after pulling. On any doubt, verify via `dumpsys`/`logcat`, not the screen.

## On the box

Run git as the service user, never root: `sudo -u jarvisapp git -C … …` (root triggers dubious-ownership and misses the deploy key).
