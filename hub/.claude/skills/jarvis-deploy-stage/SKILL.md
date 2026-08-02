---
name: jarvis-deploy-stage
description: Deploy a jarvis-app branch to the staging hub, prove it against the real staging agent, and merge to main. Use to prove a change before promoting to prod.
---

# Deploy · stage

Prove a branch on **staging**, then merge to `main`. Staging runs the branch; prod runs `main`; prove before you merge. Invariants: `docs/design/deploy.md §7`. **Never touch prod here.** `CLAUDE.md` binds you.

Privilege split: hub-box `sudo` steps are the **operator's** (write the command, they run it, paste output, **as `jarvisapp` — never root**); read-only verifies + local `gradlew`/`adb` on **staging** are yours.

## Gate — breaking changes stop here

Does this change the **bot-API surface the agent consumes** (a `/bot/v1/*` endpoint or a bot-consumed model — not a client-only field)? If yes it is **breaking for the agent**; hub and agent must move together (§7c). **Stop, raise it, and prepare the agent handoff first** (contract diff + what to update + a ready-to-run handoff prompt) — the staging agent gets updated *before* the prove, or there's nothing coherent to prove against.

## Steps

1. **Push the branch** (ask first; on first push, grep the diff for host identifiers).
2. **[operator] Deploy staging hub:** `sudo -u jarvisapp git -C /opt/jarvis-hub-staging/repo fetch origin && … checkout <branch>` → `pip install -e ./backend` (if deps changed) → `sudo systemctl restart jarvis-hub-staging`.
3. **Contract change? Hand off + update the staging agent now** — before proving (per the gate), so the prove runs against a matched hub+agent.
4. **[you] Verify (read-only):** `curl -s http://127.0.0.1:8003/v1/health` shows the branch's `contract_version` + a `history_epoch`; if a migration shipped, `schema_migrations` advanced and staging's rows survived.
5. **Build + point the debug app at staging** (`jarvis-dev-device`, base_url `…:8443`). No "Update the app" banner — if it shows, the build and hub disagree; fix, don't route around.
6. **Prove on glass** — send a message, the real staging agent replies; for a schema change, confirm data intact. The user gives the looks-right verdict.
7. **Merge to `main`** (ask first) — only once staging proved it.

**This is the migration rehearsal** — migrations are forward-only; a prod migration is only safe because it ran here first on staging's data.
