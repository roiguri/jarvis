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

- **No `sqlite3` binary** on the box — read the DB with the venv python's `sqlite3` module.
- Judge the tunnel by the app's real traffic in `hub.log` (`GET /v1/events`, `POST /v1/messages`), not a hand probe.
- This dir (`backend/.dev-hub/`) is gitignored and throwaway; the local DB is wipe-freely (the epoch re-syncs the app on next connect).
