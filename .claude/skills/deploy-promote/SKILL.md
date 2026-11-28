---
name: deploy-promote
description: >-
  Promote staging-proven, CI-green main to production (Agent on LXC 106, Hub on the
  Hub LXC, and/or Android Release APK in-place) and handle prod rollbacks.
  Use after a change is proven on staging and merged to main.
---

# Deploy · promote & rollback (Monorepo)

Ship `origin/main` (staging-proven, **`CI Gate`** green) to **production**.
**Precondition: proven on staging + Debug APK and merged to `main`.** Never deploy a feature branch to prod.

**Strict prod boundary:** The assistant **never** runs commands against prod, curls prod, or messages the prod bot. Every prod deploy, restart, rollback, and verification step is run by the **operator** — you provide the exact commands and review pasted output.

## Gate — Breaking Changes

Check **both** contract surfaces before promoting:
1. **Bot API (`/bot/v1/*` or `agent/gateway/channels/jarvis_app/`):** Coordinate prod Hub and prod Agent so both move together onto the same `main` SHA.
2. **Client contract (`hub/docs/contract_version.txt`):** If this hash changed *at all*, the Release APK on the user's phone freezes (`D50`) the instant prod Hub restarts. Keep the gap between Hub restart and `installRelease` to seconds.

## Promote Steps (Operator Runbook)

1. **Confirm `origin/main` has green `CI Gate`** on the target SHA.

2. **[operator] Promote Agent prod on LXC 106** *(when `agent/` changed)*:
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

3. **[operator] Promote Hub prod on the Hub LXC** *(when `hub/` changed)*:
   - Run fail-closed prod deploy (runs as `jarvisapp` with read-only deploy key, pulls `--ff-only origin main`, creates local `hub-deploy-YYYY-MM-DD-N` tag, runs `pip install -e ./hub` if needed, validates absolute `storage_dir` + `import jarvis_app_backend.app` + systemd `--no-proxy-headers` — never restarts):
     ```bash
     ssh jarvis-app "/opt/jarvis-hub/repo/hub/deploy/deploy.sh"
     ```
   - Restart prod Hub (migrations run on real data at startup):
     ```bash
     ssh pve "pct exec <hub-ctid> -- systemctl restart jarvis-hub.service"
     ```
   - *(Optional)* Mirror the local `hub-deploy-YYYY-MM-DD-N` tag to GitHub from your laptop using the one-liner printed by `deploy.sh`.

4. **[operator] Install Release APK in-place** *(when `android/` or `hub/docs/contract_version.txt` changed — run immediately after step 3)*:
   ```bash
   cd android && ./gradlew installRelease --no-daemon
   ```
   **Always install in-place — never uninstall first** (keeps the device token and paired hub URL on your primary phone).

5. **[operator] Verify prod health & live round-trip:**
   - Check prod Hub health (`contract_version`, `history_epoch`, intact data):
     ```bash
     ssh jarvis-app "curl -sf http://127.0.0.1:8002/v1/health && echo"
     ```
   - User sends a live message on prod and confirms reply + normal logs (`journalctl -u jarvis -f` / `journalctl -u jarvis-hub -f`).

6. **(Optional) Park staging back on `main`:**
   ```bash
   ssh jarvis-app "/opt/jarvis-hub-staging/repo/hub/deploy/deploy-staging.sh main"
   ssh pve "pct exec <hub-ctid> -- systemctl restart jarvis-hub-staging.service"
   ssh pve "pct exec 106 -- /app/jarvis_staging/code/agent/deploy/deploy-staging.sh main"
   ssh pve "pct exec 106 -- /app/jarvis_staging/code/agent/scripts/jrestart-staging.sh"
   ```

## Rollback Runbook

### Agent Rollback (LXC 106)
```bash
# List recent agent-deploy-* tags:
ssh pve "pct exec 106 -- /app/jarvis_code/agent/deploy/rollback.sh"

# Check out a previous tag (detaches HEAD + writes .rollback-marker, never restarts):
ssh pve "pct exec 106 -- /app/jarvis_code/agent/deploy/rollback.sh <agent-deploy-tag> \"<reason>\""

# Restart and verify detached rollback notice in Running code:
ssh pve "pct exec 106 -- /app/jarvis_code/agent/scripts/jrestart.sh"
```
- **If an undone `agent/` commit carries `[format-change]`:** `rollback.sh` prints the matching pre-deploy state tarball. Restore it **before** restarting:
  ```bash
  ssh pve "pct exec 106 -- /app/jarvis_code/agent/deploy/backup_state.sh --restore <tarball>"
  ```
- **Returning to `main` later:** `agent/deploy/deploy.sh` refuses to run on a detached rollback HEAD until you explicitly pass `--force`.

### Hub Rollback (Hub LXC)
- **No DB schema migration shipped:** Check out the previous `hub-deploy-*` tag (or commit SHA) as `jarvisapp`, reinstall editable if `pyproject.toml` changed, and restart `jarvis-hub.service`:
  ```bash
  ssh jarvis-app "git -C /opt/jarvis-hub/repo tag -l 'hub-deploy-*' --sort=-creatordate | head -10"
  ssh jarvis-app "git -C /opt/jarvis-hub/repo checkout <hub-deploy-tag>"
  ssh pve "pct exec <hub-ctid> -- systemctl restart jarvis-hub.service"
  ```
  *(To resume deploys later, pass `--force` to `hub/deploy/deploy.sh`.)*
- **DB schema migration shipped:** Migrations are **forward-only** — do **not** roll Hub code back against an already-migrated SQLite schema. Ship a forward fix migration instead (staging-proven first).
