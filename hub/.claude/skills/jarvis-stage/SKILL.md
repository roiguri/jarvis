---
name: jarvis-stage
description: Deploy a jarvis-app branch to the staging hub, prove it against the real staging agent, and merge to main. Use to prove a change on staging before it can be promoted to prod.
---

# Stage

Prove a branch on **staging**, then merge it to `main`. Staging runs the branch; prod runs
`main`; **you prove before you merge.** This skill earns `main`; `jarvis-promote` ships it.

`CLAUDE.md` holds the rules and the stop-and-ask triggers — they bind you here too. **Stop
means stop.**

## What this is for

A change is ready to leave the local loop and be proven against the real staging environment
(the real agent, the real edge, the migration run on staging's own data). Staging is
**Funnel-public on 8443, never backed up, the migration test bed** (`docs/design/deploy.md §7`).

**You do not touch prod here.** Nothing in this skill runs against the prod hub or the release
build.

## The split — who runs what

The staging hub is on a root-owned `/opt` tree with no passwordless sudo, so **every `sudo`
step is the operator's**: you write the exact command, they run it and paste the output. The
**read-only verifies are yours** (over SSH), as is the local `gradlew`/`adb`. This is the
pilot's `Prove it` discipline — *execute, never infer; a role pastes what it printed.*

## Load-bearing, before you start

- **One agent per hub.** The staging agent polls staging and only staging. If a second agent
  ever points at staging, its shared bot-API offset corrupts — do not let that happen.
- **Contract must match, or the tripwire is telling the truth.** The debug build bakes a
  `CONTRACT_VERSION`; build it from the same branch the staging hub runs. An "Update the app"
  banner against staging means the build and the hub disagree — fix the mismatch, never route
  around it.
- **This is the migration rehearsal.** Migrations are forward-only (no down-migration). The
  only thing that makes promoting one to prod safe is that it ran here first, on staging's
  data. So the migration check below is not a formality — it is the safety net.

## Run it

1. **Push the branch.** Ask before pushing (`CLAUDE.md`: never push without approval). On a
   branch's **first** push, grep its whole diff against `origin/main` for host identifiers
   (IPs, tailnet names, usernames, tokens) — after a push they are expensive to remove.
2. **Deploy the staging hub** — *operator runs, you write + verify.* `fetch → checkout <branch>
   → pip install -e (only if deps changed) → restart the staging unit`. Then **you verify,
   read-only:** `/v1/health` carries the branch's `contract_version` **and** a `history_epoch`;
   if the change shipped a migration, `schema_migrations` advanced **and staging's existing rows
   survived it**. Paste the checks — this is the drill.
3. **Build + install the debug build** from the branch and point it at staging (re-onboard via
   the deep link to staging's `base_url`). No "Update the app" banner (see load-bearing above).
4. **Prove on glass.** Send a message → the real staging agent replies (clock → ✓ → ✓✓ →
   reply). Exercise whatever the change touches. For a schema change, re-confirm staging's data
   reads back intact. The looks-right verdict is the **user's** — hand it to them; do not assume.
5. **If the contract changed, emit the agent handoff.** The agent (Track B, its own repo and
   box) must move with the hub (`§7c`). Produce a handoff for the agent-repo session: the
   `contract_version` **before → after**, *which* models/endpoints changed, and *what the
   staging agent must update and test*. You do **not** deploy the agent — its process lives in
   its own code; this skill only says what and why.
6. **Merge to `main`** — the graduation. Ask first. Only merge once staging has proven it. `main`
   is now the canonical, staging-proven code that `jarvis-promote` will ship.

## Stop and ask

The usual `CLAUDE.md` triggers, and two that bite here: **an imported/existing test fails on the
branch** (surface it, don't fix it up), and **a migration alters or drops existing staging data
in a way you did not expect** — that is the rehearsal doing its job; stop and show the user
before it ever reaches prod.
