---
name: jarvis-deploy-stage
description: Deploy a jarvis-app branch to the staging hub, prove it against the real staging agent, and merge to main. Use to prove a change before promoting to prod.
---

# Deploy · stage

Prove a branch on **staging**, then merge to `main`. Staging runs the branch; prod runs `main`; prove before you merge. Invariants: `docs/design/deploy.md §7`. **Never touch prod here.** `CLAUDE.md` binds you.

Privilege split: hub-box `sudo` steps are the **operator's** (write the command, they run it, paste output, **as `jarvisapp` — never root**); read-only verifies + local `gradlew`/`adb` on **staging** are yours.

## Gate — breaking changes stop here

**Two surfaces, and one change can break either. Check both.**

- **Agent** — does this touch the **bot-API surface the agent consumes** (a `/bot/v1/*` endpoint or a bot-consumed model — not a client-only field)? Then it is **breaking for the agent**; hub and agent must move together (§7c). **Stop, raise it, and prepare the agent handoff first** (contract diff + what to update + a ready-to-run handoff prompt) — the staging agent gets updated *before* the prove, or there's nothing coherent to prove against.
- **Client** — does `docs/contract_version.txt` change *at all*? Then the debug APK is stale the instant the hub restarts, **including for a client-only change the agent gate above waves through**. The rebuild is part of this deploy (step 4), not a follow-up.

## Steps

1. **Push the branch** (ask first; on first push, grep the diff for host identifiers).
2. **[operator] Deploy staging hub:** `sudo -u jarvisapp git -C /opt/jarvis-hub-staging/repo fetch origin && … checkout <branch>` → `pip install -e ./backend` (if deps changed) → `sudo systemctl restart jarvis-hub-staging`.
3. **Contract change? Hand off + update the staging agent now** — before proving (per the gate), so the prove runs against a matched hub+agent.
4. **Contract changed? Rebuild + reinstall the debug APK** (`jarvis-dev-device`, `installDebug`, base_url `…:8443`). Here, beside the agent update, because step 2 opened *both* freeze windows and these two are what close them. `D50` freezes the *whole* chat, not just sending, so keep the gap short. **The banner is expected until the APK lands**: it is the tripwire working, not a fault. It is a defect only if it *survives* a matching rebuild — then fix the mismatch, don't route around it. **Install in place; never uninstall first** — that drops the device token and forces a full re-onboard. The skew is symmetric (`ContractGuard` compares hashes for equality, with no notion of newer), so an app built *ahead* of the hub is blocked exactly as one left behind it.
5. **[you] Verify (read-only):** `curl -s http://127.0.0.1:8003/v1/health` shows the branch's `contract_version` + a `history_epoch`; if a migration shipped, `schema_migrations` advanced and staging's rows survived.
6. **Prove on glass** — send a message, the real staging agent replies; for a schema change, confirm data intact. The user gives the looks-right verdict.
7. **Merge to `main` through a PR** (ask first) — only once staging proved it. `main` is protected: **rebase onto `main` first** (protection is strict — a branch behind `main` cannot merge), `gh pr create`, then wait for **both** checks green — `Backend (lint + pytest)` and `Android (unit tests + debug APK)` — before `gh pr merge`. **The green PR is the gate, not paperwork:** CI runs on `main` and PRs *only*, so this is the first and last time a branch is checked before it lands, and `main` going red has nothing left underneath it to catch it (that is how a formatter failure sat on `main` for four days). A red check is fixed on the branch and re-pushed. **Admin bypass exists and is not for this** — merging red because the failure "looks unrelated" is how an unrelated failure becomes yours.

**This is the migration rehearsal** — migrations are forward-only; a prod migration is only safe because it ran here first on staging's data.
