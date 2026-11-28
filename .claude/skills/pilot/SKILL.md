---
name: pilot
description: >-
  Drive a Jarvis monorepo task (agent, hub, android, or cross-component) to done —
  triage small vs large, plan slices, build & verify locally, prove on staging, and
  ship to prod. Entry point for non-trivial changes.
disable-model-invocation: true
---

# Pilot (Monorepo)

Steer; delegate execution where appropriate. Root `CLAUDE.md` and component `CLAUDE.md` files hold the rules and stop-and-ask triggers — cite, never restate. **Never commit, push, or touch prod without the user's explicit approval.**

## Three Tiers

- **Local** — unit tests, `check_boundaries.py`, and for Hub/Android changes the **`app-dev-loop`** skill (local hub `:8000` + `fake_agent.py` + **headless Android emulator first** before touching the physical phone).
- **Staging** (`deploy-stage` skill) — committed feature branch on real staging Hub (`:8443`), real staging Agent (`/app/jarvis_staging`), and in-place Debug APK. The pre-merge gate whenever behavior depends on the real agent, a DB migration, or a wire contract.
- **Prod** (`deploy-promote` skill) — ship `origin/main` (staging-proven, **`CI Gate`** green) on explicit user request/approval.

## Steps

1. **Pick the task** — a GitHub Issue, an item from `docs/hub/JARVIS_APP_CHECKLIST.md` (historical reasoning in `docs/archive/app/JARVIS_APP_ARCHITECTURE.md`), or an ad-hoc request. State clearly what *done* looks like.
2. **Check for existing work first** — `git branch -a`, `git worktree list`, `git stash list`, and `gh pr list`. Measure any existing branch (`git log main..<branch>`) before deciding with the user whether to revive, rebase, or drop it.
3. **Triage — large if ANY:** touches the wire contract (`docs/contracts/`) · spans multiple components or slices · needs multi-state UI verification · touches migrations/auth/security/state formats · hard to reverse. Else **small**.
4. **Build + verify locally:**
   - **Small:** invoke `build` inline, run component tests + `check_boundaries.py`, verify locally (`app-dev-loop` for Hub/Android), walk the user through it, commit on approval.
   - **Large:** cut a feature branch, run `plan` (stop for approval), then per slice: `build` → `verify` (slice mode) → local verify → walk the user → commit; run `verify` (branch mode) before merge (and `agent-code-review` if `agent/` changed).
5. **Prove on staging (`deploy-stage`)** whenever correctness depends on the real agent, a SQLite migration, push notifications, or a contract change. Staging proves the branch *before* merging to `main`.
6. **Ship:** Merge to `main` via a green PR (**`CI Gate`** passing — rebase onto `origin/main` first; never merge red), then promote to prod via `deploy-promote` on user approval.
7. **Close:** Archive/delete temporary `docs/plans/<name>.md` once shipped, update owning docs in `docs/` (`docs/README.md` routing table), and if a recurring footgun surfaced that no skill/doc covers, ask the user whether to update a skill or doc.

## Rules

- **Hand-in-hand:** explain *what*, *why*, and show verification output before committing.
- **Prove, never infer:** paste real command output; never claim tests passed without running them.
- **Stop and ask** on: wrong plan · ambiguity not answered by docs · contract changes · security/auth · new dependencies · unexpected test failures.
