---
name: jarvis-pilot
description: Drive one jarvis-app task to done — triage small vs large, build local, prove on staging, ship to prod. Post-MVP entry point for any change.
disable-model-invocation: true
---

# Pilot

Steer; delegate the work. `CLAUDE.md` holds the rules and stop-and-ask triggers — cite, never restate. **Never commit or push without the user's explicit approval, every time.**

## Where it runs (three tiers)

- **Local** (`jarvis-dev-loop` + debug app on localhost, `fake_agent`, **uncommitted** code) — where you **build, iterate, and do the hand-in-hand walkthrough**. Fast; deterministic replies.
- **Staging** (`jarvis-deploy-stage`, committed branch, **real agent + real edge**) — where you **prove** what local can't: the real agent's behaviour, a migration on real-shaped data, a contract round-trip. The pre-merge gate.
- **Prod** (`jarvis-deploy-promote`) — ship. Claude never interacts with prod (that skill's rule).

## Steps

1. **Pick the task** — a bin from `docs/JARVIS_APP_CHECKLIST.md` (reasoning in ARCH §9), or an ad-hoc change. State it and what *done* looks like.
2. **Look for work that already exists** — `git branch -a`, `git worktree list`, `git stash list`, and open PRs, **before triaging**: an unmerged branch can hold a whole built bin with its `docs/plans/<name>.md` still on it, which is a different task from the one the checklist describes. **A branch name is the intent it was cut for, not what it carries.** Measure rather than judge by staleness — `git log main..<branch>`, then probe the merge (`git merge-tree --write-tree --name-only main <branch>`) for the real conflict cost. **Revive, rebase or drop is the user's call**, and a drop takes the branch's ARCH edits and settled decisions with it, not just its code — surface those before asking.
3. **Triage — large if ANY:** touches the contract · spans multiple slices/files · needs on-glass across several states · risky or hard to reverse. Else **small**.
4. **Build + verify locally.** Small → invoke `jarvis-build` yourself, run tests, verify in the **local dev loop** (`jarvis-dev-loop` + `jarvis-dev-device`), walk the user through it, commit on approval. Large → cut a branch, `jarvis-plan` (stop for approval), then per slice `jarvis-build` → `jarvis-verify` → local verify → walk the user → commit; `jarvis-verify` (branch mode) before merge.
5. **Prove on staging** (`jarvis-deploy-stage`) **when correctness depends on the real agent, a migration, or the contract** — i.e. what `fake_agent`/local can't prove. A purely local-provable client tweak may skip straight to merge. Staging runs before the merge.
6. **Ship** — merge to `main` **through a green PR** (`main` is protected and strict; `jarvis-deploy-stage` step 7 owns the how), then `jarvis-deploy-promote`. Contract change → the gate + agent handoff run inside those deploy skills.
7. **Close** — on a large task, delete its `docs/plans/<name>.md`. Move completed items out of `docs/JARVIS_APP_CHECKLIST.md` into `docs/archive/JARVIS_APP_CHECKLIST_COMPLETED.md` (no `[x]` sub-slice diaries or post-mortems in the live checklist); keep every live entry **one line**, file new items in Track 1 (App-only) or Track 2 (Cross-repo), and put reasoning in `ARCH §9` / invariants in `docs/design/*.md`. After a merge, if a decision or footgun recurred that no skill/doc covers, **ask the user whether to update a skill or doc** — if yes, its own commit before the next task.

## Rules

- **Delegate build/verify/device to roles** on a large task; the pilot steers, talks to the user, decides, commits. On a **small** task the pilot may build inline — the one exception.
- **Hand-in-hand:** the user's understanding is a gate alongside approval — explain what/why/meaning and show it running (locally) before you commit. Never hand them "done, tests pass" and move on.
- **Prove through a role, never infer** — a role pastes what it printed; you relay it.
- Stop-and-ask (CLAUDE.md): the plan is wrong · a decision the docs don't answer · the contract must change · anything security · a new dependency.
