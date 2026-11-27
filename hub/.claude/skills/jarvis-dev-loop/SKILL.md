---
name: jarvis-dev-loop
description: Run the local dev hub + fake_agent for fast jarvis-app iteration. Use to build/test against a local backend before staging.
---

# Dev · loop

The fast inner loop: a local hub on `:8000` (via `adb reverse`) with `fake_agent` for deterministic replies, running your **uncommitted** code. Full detail: `backend/.dev-hub/README.md`. Pair with `jarvis-dev-device` for the phone side.

## Steps

1. **Start:** `backend/.dev-hub/dev_stack.sh start` — local hub on `:8000` + reverse tunnel (idempotent). `seed` / `seed-voice` for a test thread; `status` / `stop` as needed.
2. **Onboard** the debug app to the local hub: deep link `base_url=http://localhost:8000` (`jarvis-dev-device`). Login `demo` / `demo-pass-4207`.
3. **Inject an agent message:** `curl -s -X POST http://127.0.0.1:8000/bot/v1/messages -H "Authorization: Bearer dev-agent-token-local" -H "Content-Type: application/json" -d '{"text":"hi"}'`.
4. **Echo replies:** `scripts/fake_agent.py --base-url http://127.0.0.1:8000 --token dev-agent-token-local` (run as a tool-managed background process). **Restart it after any queue wipe** (`seed` wipes it) — a reset offset otherwise false-acks.

## Cleanup

- **Stop `fake_agent`** (the tool-managed background process) — a stray one keeps acking updates.
- **Stop the stack:** `backend/.dev-hub/dev_stack.sh stop` (frees `:8000` + drops the reverse tunnel).
- **Local DB is wipe-freely** — delete `backend/.dev-hub/storage/*.sqlite*` (and `storage/attachments/*`) for a clean slate; the app re-syncs on next connect (the epoch changes). Never carry stale dev rows into a test.
- Delete any device capture artifacts (`jarvis-dev-device`'s rule) if you drove the phone.

## Watch
- **Wiping the local DB revokes every device's sign-in.** The app then gets `401` on every call and shows "Couldn't reach the hub" (a known §7b gap, `P16.5`); the connect link does not re-prompt while it thinks it is paired. Sign out in Settings, then re-onboard. `pm clear` also works but wipes the debug app's local state.
- **A reverse belongs to the adb transport it was made on.** Whenever the phone's adb link resets (sleep, reboot, a reconnect), `adb reverse` is gone and the app reports the hub unreachable — while pushes still arrive and wake it into a sync that fails. Re-create it with `adb -s <phone> reverse tcp:8000 tcp:8000` after any reconnect.
- **The hub must run the branch's backend.** A client built from one branch against a hub running another can show "Update the app" (contract mismatch) or 422s; restart the hub on the branch under test. `dev_stack.sh stop` can miss a hub it did not start — find the process with `pgrep -af "uvicorn jarvis_app_backend"` (never `pkill -f` a pattern your own shell's command line also contains).
- **`seed --days N`** makes a deep thread (`--days 550` ≈ 2,200 messages) — enough to exercise landings, the history walk and memory eviction.

- **No `sqlite3` binary** on the box — read the DB with the venv python's `sqlite3` module.
- Judge the tunnel by the app's real traffic in `hub.log` (`GET /v1/events`, `POST /v1/messages`), not a hand probe.
- This dir (`backend/.dev-hub/`) is gitignored and throwaway; the local DB is wipe-freely (the epoch re-syncs the app on next connect).
