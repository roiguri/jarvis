---
name: deploy-stage
description: >-
  Deploy a jarvis monorepo branch to staging (Agent on LXC 106, Hub on the Hub LXC,
  and/or Android Debug APK in-place), prove it live, and merge to main via PR.
  Use when testing or staging a change before promoting to prod.
---

# Deploy · stage (Monorepo)

Prove a pushed feature branch on **staging** before merging to `main`.
Staging runs the branch; prod runs `main` only. **Never touch prod here.**

**Approval gate:** Never deploy or restart staging services without explicit user approval. Once approved, you may run staging deploy, restart, health checks, log inspection, and Debug APK install directly. Local tests and CI guards can run anytime; always confirm before pushing or merging.

## Preconditions

1. **Tests & contract checks green on the current commit** *(fast guards — `check_boundaries.py`, Ruff, `check_paths.py`, `check_channel_agnostic.py`, `check_timezone_anchors.py` — already ran in `.githooks/pre-commit`; skip any suite below that already passed on this exact commit)*:
   - **If `agent/` changed:**
     - `cd agent && venv/bin/pytest -q`
     - `cd agent && venv/bin/python scripts/ci/check_command_replies.py`
   - **If `hub/` changed:**
     - `cd hub && .venv/bin/pytest tests -q`
     - `cd hub && .venv/bin/python scripts/export_contract.py --check`
   - **If `android/` changed:**
     - `cd android && ./gradlew testDebugUnitTest lintDebug assembleDebug`
2. **Contract gate (check both surfaces):**
   - **Bot API (`/bot/v1/*` or `agent/gateway/channels/jarvis_app/`):** If payload shape or bot routes changed, stage **both** Hub staging and Agent staging together before proving.
   - **Client contract (`docs/contracts/client_contract_version.txt`):** If this hash changed *at all*, the Debug APK freezes (`D50` tripwire) the instant staging Hub restarts until you reinstall the Debug APK in-place.
3. **Evals (when Agent behavior changed):** If prompts, `SKILL.md`, tool docstrings, model, or heartbeat logic changed, remind the user to run `cd agent && venv/bin/python -m evals.run` (or `--case`).

## Steps

1. **Push the branch** *(ask first)*:
   ```bash
   git push origin <branch>
   # or --force-with-lease after rebasing onto origin/main
   ```

2. **Pre-build Debug APK & verify ADB** *(when `android/` or `docs/contracts/client_contract_version.txt` changed — do this BEFORE restarting staging Hub so the Debug app doesn't freeze during a 2–3 minute Gradle build)*:
   ```bash
   cd android && ./gradlew assembleDebug --no-daemon
   ~/Android/Sdk/platform-tools/adb devices -l
   ```
   Confirm the phone is online and note its `<serial>` (see the `android-device` skill).

3. **Stage Hub** *(when `hub/` changed; requires user approval)*:
   - Prepare & smoke-check on the Hub LXC (runs as `jarvisapp`, read-only deploy key pinned via `core.sshCommand`, never restarts):
     ```bash
     ssh jarvis-app "/opt/jarvis-hub-staging/repo/hub/deploy/deploy-staging.sh <branch>"
     ```
     *(Add `--reinstall` if forcing an editable `pip install -e ./hub`.)*
   - Restart staging Hub (via Proxmox host or operator `sudo`):
     ```bash
     ssh pve "pct exec <hub-ctid> -- systemctl restart jarvis-hub-staging.service"
     ```
   - Verify staging Hub health (confirm expected `contract_version` and preserved `history_epoch`):
     ```bash
     ssh jarvis-app "curl -sf http://127.0.0.1:8003/v1/health && echo"
     ```
   - *(Note: If staging Hub's DB was ever wiped, restart staging Agent afterwards so its in-memory `bot_updates` poll offset resets.)*

4. **Install pre-built Debug APK immediately in-place** *(when `android/` or `docs/contracts/client_contract_version.txt` changed; requires user approval on phone — run right after step 3 to prevent `D50` freeze)*:
   - See the `android-device` skill. **Always install in-place — never uninstall first** (uninstalling wipes the device token and forces re-onboarding):
     ```bash
     ~/Android/Sdk/platform-tools/adb -s <serial> install -r android/app/build/outputs/apk/debug/app-debug.apk
     ```

5. **Stage Agent** *(when `agent/` changed; requires user approval)*:
   - Prepare & smoke-check on LXC 106 (auto-drops to `jarvis_user`, checks `import main` under `JARVIS_ROOT=/app/jarvis_staging` + `check_paths.py` + systemd unit, never restarts):
     ```bash
     ssh pve "pct exec 106 -- /app/jarvis_staging/code/agent/deploy/deploy-staging.sh <branch>"
     ```
   - *(If `agent/deploy/jarvis-staging.service` changed, copy it to `/etc/systemd/system/jarvis-staging.service` and run `systemctl daemon-reload` first.)*
   - Restart staging Agent and verify provenance:
     ```bash
     ssh pve "pct exec 106 -- /app/jarvis_staging/code/agent/scripts/jrestart-staging.sh"
     ```
     Confirm the `Running code:` block shows:
     - `branch : <branch>` and the expected commit SHA (clean, not `(uncommitted)`)
     - `root   : /app/jarvis_staging`
     - `proactive : heartbeat=off reminders=off webhook=off`

6. **Prove live on staging:**
   - User sends a test message from the Debug APK (`com.jarvis.app.debug`, pointed at staging `:8443`) and/or staging Telegram bot and confirms the reply and behavior.
   - Inspect live logs if needed:
     ```bash
     ssh pve "pct exec 106 -- journalctl -u jarvis-staging -n 100 --no-pager"
     ssh pve "pct exec <hub-ctid> -- journalctl -u jarvis-hub-staging -n 100 --no-pager"
     ```

7. **Open PR & merge to `main`** *(only after staging proves it; ask before merging)*:
   - Rebase onto `origin/main` first (`main` branch protection requires up-to-date branches).
   - `gh pr create --base main --fill`
   - Wait for **`CI Gate`** to pass green (path-filtered jobs: `Boundaries`, plus triggered `Agent` / `Hub` / `Android`). Never merge red or use admin bypass to skip a failing check.
   - Merge via `gh pr merge`, then hand off to `deploy-promote` to ship `main` to prod.
