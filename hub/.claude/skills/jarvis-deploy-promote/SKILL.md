---
name: jarvis-deploy-promote
description: Promote jarvis-app's main to prod — agent handoff first, then hub deploy + release APK. Use after a change is proven on staging and merged to main.
---

# Deploy · promote

Ship `main` (staging-proven) to **prod**. **Precondition: proven on staging + merged to `main`** — never promote unproven code. `CLAUDE.md` binds you.

**Claude never interacts with the prod env.** Every prod command — deploy *and* verify — is the **operator's**; you write it (run **as `jarvisapp`, never root**), they run it and paste the output. You never curl prod, drive the prod agent, or send a message to it. The **user** does the round-trip check themselves.

## Gate — breaking changes stop here

**Two surfaces, and one change can break either. Check both before anything.**

- **Agent** — does this change the **bot-API surface the agent consumes** (a `/bot/v1/*` endpoint or a bot-consumed model — not a client-only field)? Then it is **breaking for the agent** — hub and agent must move together (§7c). **Stop, raise it, and get the agent handoff prepared and sent first** (contract diff + what to update + a ready-to-run handoff prompt). Do not deploy a hub that breaks the running prod agent.
- **Client** — does `docs/contract_version.txt` change *at all*? Then the release APK is stale the instant the hub restarts, **including for a client-only change the agent gate above waves through**, and the phone is frozen until it is reinstalled (step 3).

## Steps

1. **Agent handoff first** (contract change) — hand the prod agent its update (contract diff before→after, what to update/test) *before* the hub deploy, so the two land together, not the hub then a broken agent.
2. **[operator] Deploy prod hub:** `sudo -u jarvisapp git -C /opt/jarvis-hub/repo fetch origin && … checkout main` → `pip install -e ./backend` → `sudo systemctl restart jarvis-hub`. Migration runs on **real data** on start.
3. **[operator] Install the release APK** (`installRelease`) **immediately after step 2** — the tripwire freeze window is the gap between hub-restart and APK-install; keep it to seconds. **In place; never uninstall first** — that drops the device token and forces a full re-onboard on the phone you actually depend on. Numbered here, ahead of the verify, because the order you read is the order to run it in.
4. **[operator] Verify (they run, you read):** `curl -s http://127.0.0.1:8002/v1/health` → `main`'s `contract_version` + `history_epoch`; `schema_migrations` advanced; **prod data intact**.
5. **User verifies the round-trip** — the user sends a message and confirms the reply on their own device. You do not message the agent.

## Rollback

- **No schema change:** operator `checkout`s the previous `main` + restarts — clean.
- **Schema change:** forward-only — the DB already migrated; **do not** roll code back against it. Fix forward (a new migration) or re-baseline (data recoverable, D51). The staging rehearsal is what keeps this rare.
