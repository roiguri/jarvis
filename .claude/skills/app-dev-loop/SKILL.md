---
name: app-dev-loop
description: >-
  Run the local dev hub (:8000) + fake_agent + headless Android emulator for fast
  Hub/Android iteration before touching the physical phone or staging.
---

# App · local dev loop & emulator (Monorepo)

Fast inner loop for Hub and Android changes using **uncommitted** code against a local throwaway hub (`:8000`) and deterministic `hub/scripts/fake_agent.py`.

## Policy — Emulator First, Phone Second

1. **Always iterate and verify on the headless Android emulator first** against the local dev hub + `fake_agent.py` before installing experimental changes on the user's physical phone.
2. **Only when a change truly needs verification on the physical phone against `fake_agent`:**
   - Wire `adb -s <phone-serial> reverse tcp:8000 tcp:8000`
   - **The assistant must onboard the Debug APK via ADB deep link** (see `android-device` skill):
     ```bash
     adb -s <phone-serial> shell am start -a android.intent.action.VIEW \
       -d "jarvisapp://connect?base_url=http://localhost:8000" com.jarvis.app.debug
     ```
     *(The user cannot manually type `http://localhost:8000` in the app's UI because manual onboarding only accepts `https://` URLs.)*

## Local Hub + `fake_agent` + Emulator (`scripts/app_verify.py`)

Use the tracked CLI [`scripts/app_verify.py`](../../../scripts/app_verify.py) (all runtime state, SQLite DBs, PIDs, and logs stay in gitignored `hub/.dev-hub/`). See [`docs/android/ENTRY_POINTS.md`](../../../docs/android/ENTRY_POINTS.md) for the full route and test map.

1. **Start stack (+ optional seed & headless emulator):**
   ```bash
   python3 scripts/app_verify.py up --seed thread --emulator --onboard
   ```
   - Starts local Hub on `127.0.0.1:8000` (login `demo` / `demo-pass-4207`), restarts `hub/scripts/fake_agent.py` cleanly, boots AVD `jarvis-pixel-36` under `sg kvm`, wires `adb -s <emulator> reverse tcp:8000 tcp:8000`, and opens debug deep-link onboarding.
   - Re-seed anytime with `python3 scripts/app_verify.py seed --days 550` (deep-history test); restart `fake_agent` after a DB wipe via `up`.
2. **Jump straight to a screen (debug APK only):**
   ```bash
   python3 scripts/app_verify.py nav collections   # chat | search | settings | collections | fitness | memory | travel
   ```
3. **Capture reviewable evidence bundle (screenshot + UI XML + StrictMode check + Hub health):**
   ```bash
   python3 scripts/app_verify.py capture collections_home --out /tmp/jarvis-verify
   ```
4. **Inject a single agent message (optional):**
   ```bash
   curl -s -X POST http://127.0.0.1:8000/bot/v1/messages \
     -H "Authorization: Bearer dev-agent-token-local" \
     -H "Content-Type: application/json" -d '{"text":"hi"}'
   ```
5. **Stop stack:**
   ```bash
   python3 scripts/app_verify.py down --emulator
   ```

## Headless Android Emulator Notes

- **Always pin serial:** `scripts/app_verify.py` auto-selects `emulator-*` and never touches a physical phone unless `--serial` is passed. For Gradle installs, pin `ANDROID_SERIAL=emulator-5554 ./gradlew installDebug --no-daemon`.
- **Memory safety (~11 GB RAM):** Never run the emulator and a Gradle build simultaneously — build (`./gradlew assembleDebug --no-daemon`), run `./gradlew --stop`, then boot/drive the emulator.
- **Use Android 36 image** (Android 37's `surfaceflinger` crashes in headless graphics mapper; keep `disk.dataPartition.size=6G` in AVD `config.ini`).
- **Emulator quirks:**
  - Dismiss boot-time `"System UI / Pixel Launcher isn't responding"` dialogs via `uiautomator dump` + `input tap`.
  - `input text` mangles spaces — type single tokens (`word_word`) and read back from UI dump before trusting.
  - Start swipes on empty left-edge space (starting on an image opens the viewer; starting on the composer focuses input).

## Cleanup & Gotchas

- Run `python3 scripts/app_verify.py down --emulator` when finished (check `scripts/app_verify.py status` or `pgrep -af "uvicorn jarvis_app_backend"` if unsure).
- **Wiping local DB** (`rm -f hub/.dev-hub/storage/*.sqlite*`) revokes device sign-in (`401` loop): sign out in Settings or `adb -s <serial> shell pm clear com.jarvis.app.debug` and re-onboard.
- **`adb reverse` is tied to the transport:** after any ADB reconnect/sleep, re-run `adb -s <serial> reverse tcp:8000 tcp:8000`.
- **No `sqlite3` CLI binary** on this host — inspect SQLite DBs via `hub/.venv/bin/python -c "import sqlite3; ..."`.
