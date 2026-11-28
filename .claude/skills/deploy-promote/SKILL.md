---
name: deploy-promote
description: >-
  Promote staging-proven, CI-green main to production (Agent on LXC 106, Hub on the
  Hub LXC, and/or Android Release APK in-place). Use after a change is proven on
  staging and merged to main with green CI.
---

# Deploy · promote (Monorepo)

Ship `origin/main` (staging-proven, **`CI Gate`** green) to **production**.
**Precondition: proven on staging + Debug APK and merged to `main`.** Never deploy a feature branch to prod.

**Approval gate:** Never touch prod unprompted. Once the user explicitly requests or approves promoting to prod, you may run the prod deploy, restart, health check, and in-place Release APK install commands directly via SSH/ADB. Always leave live prod chat verification to the user on their own device — never message the prod bot yourself.

## Gate — Breaking Changes

Check **both** contract surfaces before promoting:
1. **Bot API (`/bot/v1/*` or `agent/gateway/channels/jarvis_app/`):** Coordinate prod Hub and prod Agent so both move together onto the same `main` SHA.
2. **Client contract (`docs/contracts/client_contract_version.txt`):** If this hash changed *at all*, the Release APK on the user's phone freezes (`D50`) the instant prod Hub restarts. Always **pre-build the Release APK first** (`assembleRelease`) and confirm ADB connectivity before restarting Hub, then `adb install -r` immediately (~2s) so the gap stays in seconds.

## Promote Steps *(require explicit user request / approval)*

1. **Confirm `origin/main` has green `CI Gate`** on the target SHA and local `main` is synced to it.

2. **Pre-build Release APK & verify ADB** *(when `android/` or `docs/contracts/client_contract_version.txt` changed — do this BEFORE restarting prod Hub so the phone never sits frozen during a 2–3 minute Gradle build)*:
   ```bash
   cd android && ./gradlew assembleRelease --no-daemon
   ~/Android/Sdk/platform-tools/adb devices -l
   ```
   Confirm the phone is online and note its `<serial>` (see the `android-device` skill).

3. **Promote Agent prod on LXC 106** *(when `agent/` changed)*:
   - Run fail-closed prod deploy (snapshots state under `agent-deploy-YYYY-MM-DD-N`, pulls `--ff-only origin main`, pushes `agent-deploy-*` tag, syncs `requirements.txt` if changed, runs `import main` + `check_paths.py`, checks systemd unit — never restarts):
     ```bash
     ssh pve "pct exec 106 -- /app/jarvis_code/agent/deploy/deploy.sh"
     ```
     *(If prod is on a rolled-back detached HEAD, pass `--force` intentionally.)*
   - Restart prod Agent and verify provenance:
     ```bash
     ssh pve "pct exec 106 -- /app/jarvis_code/agent/scripts/jrestart.sh"
     ```
     Confirm `Running code:` shows `branch : main`, expected SHA, `deploy : agent-deploy-YYYY-MM-DD-N`, `root : /app`.

4. **Promote Hub prod on the Hub LXC** *(when `hub/` changed)*:
   - Run fail-closed prod deploy (runs as `jarvisapp` with read-only deploy key, pulls `--ff-only origin main`, creates local `hub-deploy-YYYY-MM-DD-N` tag, runs `pip install -e ./hub` if needed, validates absolute `storage_dir` + `import jarvis_app_backend.app` + systemd `--no-proxy-headers` — never restarts):
     ```bash
     ssh jarvis-app "/opt/jarvis-hub/repo/hub/deploy/deploy.sh"
     ```
   - Restart prod Hub (migrations run on real data at startup):
     ```bash
     ssh pve "pct exec <hub-ctid> -- systemctl restart jarvis-hub.service"
     ```
   - *(Optional)* Mirror the local `hub-deploy-YYYY-MM-DD-N` tag to GitHub from the laptop using the one-liner printed by `deploy.sh`.

5. **Install pre-built Release APK immediately in-place** *(when `android/` or `docs/contracts/client_contract_version.txt` changed — run right after step 4 to keep the gap to seconds)*:
   ```bash
   ~/Android/Sdk/platform-tools/adb -s <serial> install -r android/app/build/outputs/apk/release/app-release.apk
   ```
   **Always install in-place — never uninstall first** (keeps the device token and paired hub URL on the user's primary phone).

6. **Verify prod health & hand off live check:**
   - Check prod Hub health (`contract_version`, `history_epoch`, intact data):
     ```bash
     ssh jarvis-app "curl -sf http://127.0.0.1:8002/v1/health && echo"
     ```
   - User sends a live message on prod and confirms the reply and normal logs (`journalctl -u jarvis -f` / `journalctl -u jarvis-hub -f`).

7. **(Optional) Park staging back on `main`:**
   ```bash
   ssh jarvis-app "/opt/jarvis-hub-staging/repo/hub/deploy/deploy-staging.sh main"
   ssh pve "pct exec <hub-ctid> -- systemctl restart jarvis-hub-staging.service"
   ssh pve "pct exec 106 -- /app/jarvis_staging/code/agent/deploy/deploy-staging.sh main"
   ssh pve "pct exec 106 -- /app/jarvis_staging/code/agent/scripts/jrestart-staging.sh"
   ```

## If Prod Misbehaves
Use the **`deploy-rollback`** skill immediately for Agent and Hub rollback runbooks.
