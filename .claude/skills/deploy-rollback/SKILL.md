---
name: deploy-rollback
description: >-
  Roll back production Agent (LXC 106) or production Hub (Hub LXC) to a previous
  deploy tag, including state tarball restore when [format-change] commits are undone.
  Use when production misbehaves after a deploy or restart.
---

# Deploy · rollback (Monorepo)

Revert production code cleanly to a previous deploy tag.

**Approval gate:** Never roll back or restart production without explicit user request or approval. Once approved, you may execute the rollback, state restore (if explicitly confirmed), restart, and health/log checks directly via SSH. Always leave live prod chat verification to the user.

## Agent Rollback (LXC 106)

1. **List recent `agent-deploy-*` tags:**
   ```bash
   ssh pve "pct exec 106 -- /app/jarvis_code/agent/deploy/rollback.sh"
   ```

2. **Check out the target tag** *(detaches HEAD + writes `.rollback-marker`; never restarts; scopes `[format-change]` detection to `agent/` commits)*:
   ```bash
   ssh pve "pct exec 106 -- /app/jarvis_code/agent/deploy/rollback.sh <agent-deploy-tag> \"<reason>\""
   ```

3. **Check for `[format-change]` warning:**
   - If `rollback.sh` prints a **`FORMAT CHANGE UNDONE`** banner, the old code cannot safely read new-format state. Confirm with the user and restore the matching pre-deploy state tarball **before** restarting:
     ```bash
     ssh pve "pct exec 106 -- /app/jarvis_code/agent/deploy/backup_state.sh --restore <tarball>"
     ```
     *(Moves current `jarvis_memory`/`jarvis_data` aside to `*-superseded-<ts>` before unpacking, so nothing is permanently deleted.)*

4. **Restart prod Agent and verify provenance:**
   ```bash
   ssh pve "pct exec 106 -- /app/jarvis_code/agent/scripts/jrestart.sh"
   ```
   Confirm `Running code:` reports the rolled-back `agent-deploy-*` tag and `[DETACHED]` / rollback marker.

5. **Resuming normal deploys later:**
   - `agent/deploy/deploy.sh` intentionally refuses to run while prod is on a detached rollback HEAD so a routine deploy can't silently undo a rollback. Once fixed on `main`, pass `--force` explicitly:
     ```bash
     ssh pve "pct exec 106 -- /app/jarvis_code/agent/deploy/deploy.sh --force"
     ```

## Hub Rollback (Hub LXC)

First check whether the deployed commits included a new SQLite schema migration under `hub/jarvis_app_backend/migrations/`.

- **No schema migration shipped (clean code rollback):**
  ```bash
  # List recent local hub-deploy-* tags on the Hub LXC:
  ssh jarvis-app "git -C /opt/jarvis-hub/repo tag -l 'hub-deploy-*' --sort=-creatordate | head -10"

  # Check out the target tag (detaches HEAD):
  ssh jarvis-app "git -C /opt/jarvis-hub/repo checkout <hub-deploy-tag>"

  # Reinstall editable if pyproject.toml changed between tags:
  ssh jarvis-app "/opt/jarvis-hub/.venv/bin/pip install --quiet -e /opt/jarvis-hub/repo/hub"

  # Restart prod Hub and verify health:
  ssh pve "pct exec <hub-ctid> -- systemctl restart jarvis-hub.service"
  ssh jarvis-app "curl -sf http://127.0.0.1:8002/v1/health && echo"
  ```
  - When resuming normal deploys later, pass `--force` to `hub/deploy/deploy.sh`.
  - If `docs/contracts/client_contract_version.txt` also changed, note the Release APK may need a matching in-place `installRelease`.

- **DB schema migration shipped:**
  - Hub migrations are **forward-only** (`hub/CLAUDE.md`). Do **not** roll Hub code back against an already-migrated SQLite schema.
  - Ship a forward fix migration (proven on staging first) instead.
