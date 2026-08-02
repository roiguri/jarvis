---
name: jarvis-promote
description: Promote jarvis-app's main to prod — deploy the prod hub and install the release APK back-to-back, minimizing the update-freeze window. Use after a change is proven on staging and merged to main.
---

# Promote

Ship `main` — staging-proven — to **prod**. Prod runs `main`. This is the production cutover:
`jarvis-stage` earned `main`, this skill ships it.

`CLAUDE.md` binds you. **Stop means stop**, and **prod is where stopping matters most.**

## Precondition — do not skip

The change is **proven on staging and merged to `main`** (`jarvis-stage`). Never promote code
that has not been through staging. If you cannot point at the staging proof, you are not ready
to run this.

## The split — prod is the operator's

A production cutover is the **operator's by default** (`CLAUDE.md`): you write the exact
commands and run the read-only verifies; the operator runs anything that changes prod. Never
run a prod-mutating command yourself.

## Load-bearing, before you start

- **Hub and app move together (`§7c`).** A contract change freezes the phone (the "Update the
  app" tripwire) from the moment the hub restarts until the new APK is installed. So deploy the
  prod hub and install the release APK **back-to-back** — the freeze window is exactly the gap
  between them; keep it to seconds.
- **Migrations are forward-only — a one-way door.** There is no down-migration. A code rollback
  (`checkout` the old `main`) is clean **only if the deploy had no schema change**; once a
  migration has run, the old code may not fit the new DB. The safety net is that `jarvis-stage`
  already ran this exact migration on staging's data. If one still breaks prod, recovery is
  *forward* (a new migration) or a re-baseline — the transcript is recoverable (agent history;
  `D51`), which is why that is tolerable, not catastrophic.
- **One agent per hub.** The prod agent polls prod and only prod.

## Run it

1. **Deploy the prod hub** — *operator runs, you write + verify.* Point prod's checkout at
   `main`: `fetch → checkout main → pip install -e → restart the prod unit`. The migration runs
   on **real data** on start. Then **you verify, read-only:** `/v1/health` carries `main`'s
   `contract_version` + `history_epoch`; `schema_migrations` advanced; **prod's data is intact.**
   Paste the checks.
2. **Build + install the release APK** from `main`, on the phone — **immediately after step 1**
   to close the freeze window. Release signs with the debug keystore (a personal app never on
   Play Store needs no real keystore); it installs over the existing release build in place.
   Contract matches `main` → no tripwire.
3. **If the contract changed, hand off the prod agent.** Same handoff `jarvis-stage` produced,
   now for the prod agent: the `contract_version` diff + what to update and test. The agent's
   own repo runs its deploy; you do not.
4. **Verify prod end-to-end.** Send a message on the release build → the prod agent replies.
   Paste/observe it; the looks-right verdict is the user's.

## Rollback

- **No schema change:** `checkout` the previous `main` SHA + restart — clean, the DB never
  moved.
- **Schema change:** the DB has already migrated — **do not** roll the code back against a
  migrated DB. Fix forward (a new migration) or re-baseline. This is the forward-only cost,
  named above; the staging rehearsal is what keeps it rare.

## Stop and ask

The `CLAUDE.md` triggers, and specifically: **anything about the deploy surprises you on
staging's twin that it did not on staging** (a migration behaving differently on real data, a
health check that will not go green) — stop and show the user before continuing the cutover.
Never "work around" a prod anomaly.
