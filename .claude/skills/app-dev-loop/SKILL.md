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

## Local Hub + `fake_agent`

Full throwaway scripts live in gitignored `hub/.dev-hub/` (see `hub/.dev-hub/README.md`).

1. **Start stack:** `hub/.dev-hub/dev_stack.sh start` — starts local hub on `:8000` + `adb reverse` (idempotent). Use `seed` / `seed-voice` for test threads (`seed --days 550` ≈ 2,200 messages for deep-history tests); `status` / `stop` as needed.
2. **Onboard debug app to local hub:** `jarvisapp://connect?base_url=http://localhost:8000`, login `demo` / `demo-pass-4207`.
3. **Inject a single agent message:**
   ```bash
   curl -s -X POST http://127.0.0.1:8000/bot/v1/messages \
     -H "Authorization: Bearer dev-agent-token-local" \
     -H "Content-Type: application/json" -d '{"text":"hi"}'
   ```
4. **Run `fake_agent` for echo/fixture replies** (as a background task):
   ```bash
   cd hub && .venv/bin/python scripts/fake_agent.py \
     --base-url http://127.0.0.1:8000 --token dev-agent-token-local
   ```
   **Restart `fake_agent` after any DB/queue wipe** (`seed` wipes it) — a stale offset otherwise false-acks.

## Headless Android Emulator

- **Start/stop/capture:** `hub/.dev-hub/emulator.sh start|stop|status|serial|shot <out.png>` (boots AVD `jarvis-pixel-36` headless under `sg kvm` and configures its own `adb reverse tcp:8000`).
- **Always pin serial:** `adb -s emulator-5554 ...` and `ANDROID_SERIAL=emulator-5554 ./gradlew installDebug --no-daemon` so commands never hit the user's connected phone by mistake.
- **Memory safety (~11 GB RAM):** Never run the emulator and a Gradle build simultaneously — build (`./gradlew assembleDebug --no-daemon`), run `./gradlew --stop`, then boot/drive the emulator.
- **Use Android 36 image** (Android 37's `surfaceflinger` crashes in headless graphics mapper; keep `disk.dataPartition.size=6G` in AVD `config.ini`).
- **Emulator quirks:**
  - Dismiss boot-time `"System UI / Pixel Launcher isn't responding"` dialogs via `uiautomator dump` + `input tap`.
  - `input text` mangles spaces — type single tokens (`word_word`) and read back from UI dump before trusting.
  - Start swipes on empty left-edge space (starting on an image opens the viewer; starting on the composer focuses input).

## Cleanup & Gotchas

- Stop background `fake_agent` and run `hub/.dev-hub/dev_stack.sh stop` when finished.
- If `dev_stack.sh stop` misses an orphaned uvicorn, inspect with `pgrep -af "uvicorn jarvis_app_backend"`.
- **Wiping local DB** (`rm -f hub/.dev-hub/storage/*.sqlite*`) revokes device sign-in (`401` loop): sign out in Settings or `adb -s <serial> shell pm clear com.jarvis.app.debug` and re-onboard.
- **`adb reverse` is tied to the transport:** after any ADB reconnect/sleep, re-run `adb -s <serial> reverse tcp:8000 tcp:8000`.
- **No `sqlite3` CLI binary** on this host — inspect SQLite DBs via `hub/.venv/bin/python -c "import sqlite3; ..."`.
