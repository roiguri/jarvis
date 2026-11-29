# Jarvis Monorepo Migration Plan & Progress Tracker

> **Status: Completed & Archived.** The monorepo migration and post-migration polish roadmap are complete. This document is kept in `docs/archive/` for historical reference only; live architecture and operational docs live under `docs/system/`, `docs/agent/`, `docs/hub/`, and `docs/android/`.

> **Source of truth for migration progress.** Each phase ends with a verification gate and stops for user confirmation before proceeding.
> **Core Principle — Prove As-Is First, Redesign Second:** Phases 1–5 are strictly lift-and-shift (zero wire-contract or behavioral changes). Every live rollout proves **staging + Debug APK** before touching **prod + Release APK**. Phase 6 (Contract Split) starts only after the monorepo is proven in CI, staging, and prod.

## Source Baseline & Audited Facts (Old Repos Read-Only Until Phase 5 Archive)

- `jarvis-agent` (`main`): `09b4af5`
- `jarvis-app` (`main`): `c0e2f32`
- Rebuilt monorepo merge commit: `70e8b10d` (preceded by initial merge `aa08c8c9`; all 1,461 imported commits carry `Original-Repo:` + `Original-Commit:` trailers)
- **GitHub signature image (`agent/tools/github/issues.py:21-31`):** Safe — uses globally public `https://github.com/user-attachments/assets/ae9ed3b2-8f81-4099-a87f-a6dcd9056d5e`; source `agent/docs/assets/jarvis-signature.jpg` preserved.
- **Two-LXC topology:** Agent runs on **LXC 106** (`jarvis_user`); Hub runs on a **sibling LXC** (`jarvisapp`) with a per-repo read-only SSH deploy key via `core.sshCommand`.
- **Complete gitignored local-asset inventory** *(excluding venvs, caches, Gradle builds)*:
  - `jarvis-agent`: `.claude/` (6 skills + `settings.local.json` + `runtime-refactor-oracle.md`), `.agents/` symlink, `.env`, `evals/results/` (26 runs).
  - `jarvis-app`: `.agents/` symlink, `.claude/scheduled_tasks.lock` (ephemeral), `android/app/google-services.json` *(copied)*, `android/local.properties`, `backend/.dev-hub/` (`dev_stack.sh:19`, `seed_dev_voice_notes.py:54`, `.dev-hub/config.yaml`).

## Monorepo Conventions (Summary)

- **Canonical areas:** `agent`, `hub`, `android`, `contract`, `cross`, `repo`
- **Commit format:** `<type>(<scope>): <imperative ≤72 chars, no period>` + durable *why* in body + optional permanent GitHub Issue footer (`Closes #N` / `Fixes #N` / `Refs #N`) ONLY. **Never** add `Plan:` footers or reference temporary plans/phases/checklists in commits (pointers go one-way: plans → commits/PRs/issues).
- **Prod deploy tags (staging never tagged):** `agent-deploy-YYYY-MM-DD-N`, `hub-deploy-YYYY-MM-DD-N`, optional `android-release-YYYY-MM-DD-N` (always query with `--match '<component>-deploy-*'`).
- **Issue/PR labels:** `area:{agent,hub,android,contract,repo}` + `type:*` + `priority:*`.

---

## Phase 1: Initial Local Merge & Unit-Test Baseline *(Completed)*

- [x] Clone `jarvis-agent` (`main`) and rewrite history into `agent/` via `git filter-repo`
- [x] Clone `jarvis-app` (`main`) and rewrite history into `hub/` (`backend/` + `docs/` + `scripts/` + root files) and `android/`
- [x] Merge both histories into `<workspace>/jarvis` (`main`, commit `aa08c8c9`)
- [x] Add minimal root `.gitignore` and commit this live tracker (`docs/plans/MONOREPO_MIGRATION_PLAN.md`)
- [x] Apply minimal subdirectory path fixups (`85e78b07`): `android/app/build.gradle.kts`, `hub/tests/test_contract_drift.py`, `hub/tests/test_fake_agent.py`
- [x] Split `android/.gitignore` out of `hub/.gitignore` and fix `backend/` prefixes (`90b911c1`)
- [x] **Phase 1 Verification Gate:**
  - [x] `git log --follow` verified on files in `agent/`, `hub/`, and `android/`
  - [x] `agent/` full `pytest` suite passes in isolated `agent/venv` (697 passed)
  - [x] `hub/` full `pytest` suite (605 passed) + `export_contract.py --check` pass in isolated `hub/.venv`
  - [x] `android/` `./gradlew testDebugUnitTest` passes
  - [x] 6 parallel read-only semantic audits completed

---

## Phase 1b: Provenance Rebuild, Local Semantic Fixes & Deployable Binary Parity *(Completed)*

- [x] Rebuild local `jarvis` merge via `git filter-repo` appending `Original-Repo:` + `Original-Commit:` trailers to all 1,461 imported commits (`497` agent + `964` app); re-apply non-code scaffolding cleanly on top (`70e8b10d`, `9c7fa973`, `ae5ed70b`)
- [x] Fix `agent/main.py:169` (`git status --porcelain -- .`) so sibling edits don't falsely mark `agent` `(uncommitted)` (`58e76abd`)
- [x] Create local gitignored `android/local.properties` (`sdk.dir=<ANDROID_SDK>`) and verify Python `3.11.12` in `agent/venv` for CI/prod parity
- [x] **Deployable Binary & Boot-Smoke Parity (local — zero server/phone deploys):**
  - [x] Build `./gradlew assembleDebug` + `./gradlew assembleRelease` in both `jarvis/android/` and `jarvis-app/android/`; diff unpacked manifests, `classes*.dex`, `resources.arsc`, signing certs, and `BuildConfig.CONTRACT_VERSION` (`b4798d761570821e`)
  - [x] Install `jarvis/hub` in isolated `hub/.venv`, boot against scratch SQLite DB, assert `GET /v1/health` returns `service: "jarvis-app-hub"` and `contract_version: "b4798d761570821e"`
  - [x] Run `agent/` pre-restart smoke (`JARVIS_ROOT=<tmp> python -c "import main"`) + all 4 `agent/scripts/ci/check_*.py` guards (`check_paths.py`, `check_channel_agnostic.py`, `check_command_replies.py`, `check_timezone_anchors.py`)
- [x] **Phase 1b Verification Gate:**
  - [x] Sample `git log` confirms `Original-Repo:` + `Original-Commit:` trailers
  - [x] Binary-diff & boot-smoke parity results verified
  - [x] User review of uncommitted diff & confirmation received before committing

---

## Phase 2: Boundary Enforcement, Local Hooks & Path-Filtered CI *(Completed)*

- [x] Create private GitHub repo `roiguri/jarvis`, set `secrets.GOOGLE_SERVICES_JSON`, and push `main`
- [x] Add root baseline `ruff.toml` + `agent/ruff.toml` (`TID251`-only) + `hub/ruff.toml` (`TID251` banned-imports for all 23 top-level `agent/` modules; drop stale `"android"` exclude) and add `ruff` to dev-only dependencies (`agent/requirements-dev.txt`, `hub/pyproject.toml`)
- [x] Add `scripts/ci/check_boundaries.py` to enforce dependency manifests (`agent/requirements*.txt`, `hub/pyproject.toml`), Ruff `TID251` module completeness, and Android cross-directory path guard
- [x] Fix `agent/scripts/ci/check_timezone_anchors.py:71` to skip `".venv"`
- [x] Add root `.githooks/pre-commit` (staged-file-aware replacement for `agent/.githooks/pre-commit`) + `.githooks/commit-msg` (enforcing `<type>(<scope>):` with no `Plan:` footers), configure `core.hooksPath = .githooks`, delete stale `agent/.githooks/`
- [x] Create path-filtered `.github/workflows/ci.yml` (`changes`, `boundaries`, `agent`, `hub`, `android`, and single `CI Gate` aggregator; excludes pure docs while preserving runtime prompts/skills/tests and Hub contract files)
- [x] Delete stale `agent/.github/` & `hub/.github/` workflows and set `main` branch protection requiring `CI Gate` (admin bypass allowed, force-push & deletion blocked)
- [x] **Phase 2 Verification Gate:**
  - [x] Pre-upload security/privacy scan clean (zero secrets, real IPs, tailnet names, or unrelated project refs; local machine paths scrubbed from this tracker)
  - [x] Prove an intentional cross-import fails both `ruff` (`TID251`) and isolated `pytest` (both directions), and unlisted top-level modules fail `check_boundaries.py`
  - [x] Green CI on `roiguri/jarvis` (run `46079728767`) with zero behavioral changes
  - [x] User confirmation received before Phase 3

---

## Phase 3: Two-LXC Staging Deploy & Debug APK Live Proof *(Completed)*

- [x] Update all 4 `deploy-*` → `agent-deploy-*` consumers in lockstep (`697b9d66`):
  - [x] `agent/deploy/deploy.sh` & `agent/deploy/deploy-staging.sh`
  - [x] `agent/deploy/rollback.sh` (also scope `[format-change]` `git log` & `git status` with `-- .`)
  - [x] `agent/deploy/backup_state.sh:148` (tag prefix + parameterize `CODE_DIR="${JARVIS_CODE_DIR:-$ROOT/jarvis_code}"`) + `agent/tests/test_backup_prune.py`
  - [x] `agent/main.py:165,172` (`git describe --tags --exact-match --match "agent-deploy-*" HEAD` + `startswith("agent-deploy-")`)
- [x] Update `agent/deploy/jarvis.service` & `jarvis-staging.service` (`WorkingDirectory` → `.../agent`, `venv` → `.../agent/venv`)
- [x] Add `hub/deploy/deploy.sh` & `hub/deploy/deploy-staging.sh` (`34848c2f`; local `hub-deploy-*` tags keeping Hub LXC deploy key read-only; verifies `JARVIS_APP_CONFIG`, `--no-proxy-headers`, and absolute `storage_dir`)
- [x] ~~Add optional two-LXC transactional coordinator `deploy/deploy-lockstep.sh`~~ *(deferred to Phase 6 when `/bot/v1/*` lockstep changes arrive)*
- [x] Mint fresh per-repo SSH deploy keys for `roiguri/jarvis` (`jarvis-hub-lxc-ro` read-only; `jarvis-agent-lxc106-rw` read-write) and pin `core.sshCommand` on both staging checkouts
- [x] Re-point staging checkouts on both LXCs to `roiguri/jarvis` (reversible move-aside + fresh full clones), rebuild Agent staging Python 3.11 venv + reinstall Hub editable `-e ./hub`, deploy & restart staging
- [x] Build & install **Debug APK** (`./gradlew installDebug --no-daemon`, in-place) from `jarvis/android/` onto Pixel 11 Pro
- [x] Write unified operational skills in `.claude/skills/` (`deploy-stage`, `deploy-promote`, `deploy-rollback`, `android-device`) while staging/rollback/device details are fresh
- [x] **Phase 3 Verification Gate:**
  - [x] Staging `/v1/health` + live round-trip on phone (Debug APK ↔ staging hub ↔ staging agent, mini-app relay, FCM push) verified
  - [x] User confirmation received before next phase

---

## Phase 4: Docs & Scripts Architecture Review, `CLAUDE.md`, Skills & Issues Setup *(Completed)*

- [x] **Interactive Docs & Scripts Conventions Review (before moving files):**
  - [x] Audit every doc in `agent/docs/` and `hub/docs/` (the 12 `design/*.md` files span 5 Android-only, 2 Hub-only, 2 Hub+Android, 3 Agent+Hub+Android) plus scripts (`extract_app_icons.py`, `export_contract.py`, `fake_agent*.py`, `agent/scripts/`)
  - [x] Decide unified root `docs/` (`contracts/`, `system/`, `agent/`, `hub/`, `android/`, `plans/`, `archive/{agent,app}/`), per-component `scripts/`, lean `CLAUDE.md` + `docs/README.md` ownership table
  - [x] Execute mechanical file moves & path updates on `main` (`aa787928`, including moving `hub/scripts/extract_app_icons.py` → `android/scripts/extract_app_icons.py`)
- [x] Write root `README.md`, `docs/README.md`, thin root `CLAUDE.md`, updated `agent/CLAUDE.md` & `hub/CLAUDE.md`, new `android/CLAUDE.md`, and clean up stale paths in live docs *(PR #1 — `35bca256`)*
- [x] Consolidate remaining skills into root `.claude/skills/` (`pilot`, `plan`, `build`, `verify`, `app-dev-loop`, `agent-code-review`, `agent-cost-review`, `agent-heartbeat-assert`, `pr-review-sorter`), add tracked `.agents/skills` symlink, move `.claude/settings.json` to root, remove `hub/.claude/`, update `agent/.env.example` (verified via `check_env.sh`), add `hub/config.example.yaml` *(PR #2 — `bf289010`)*
- [x] Copy gitignored local dev assets (`agent/.env`, `agent/evals/results/`, `hub/.dev-hub/` with path updates)
- [x] Create 13 monorepo labels (`area:*`, `type:*`, `priority:*`) on `roiguri/jarvis`; add `.github/ISSUE_TEMPLATE/`, multi-language `.github/workflows/todo-issues.yml`, and dry-runnable `scripts/migration/transfer_issues.py` *(PR #3 — `ec228502`)*
- [x] **Phase 4 Verification Gate:**
  - [x] Review and merge Phase 4 PRs (#1, #2, #3) and dry-run issue-transfer output
  - [x] Confirm green CI and no dangling old-repo paths remain
  - [x] User confirmation received before Phase 5

---

## Phase 5: Two-LXC Prod Cutover, Release APK, Issue Transfer & Archive *(Completed)*

- [x] Operator configures fresh SSH deploy keys on prod checkouts (agent LXC 106 + hub sibling LXC), re-points prod checkouts to `roiguri/jarvis`, rebuilds prod venvs, runs prod deploys (zero wire-contract changes required)
- [x] Operator installs/verifies **Release APK** (`./gradlew installRelease`, in-place) as needed and confirms prod `/v1/health` + live phone round-trip
- [x] Run scripted `gh issue transfer` for all 43 open issues (39 agent + 4 app) into `roiguri/jarvis`, apply normalized labels + rewrite body `#N` cross-refs, commit remapped `TODO(#N)` markers + live doc `#N` refs *(PR #48)*, and wire up GitHub Project #2 (`Jarvis`) + deterministic form-parser & `cross-stack` triage workflow *(PR #49, PR #51, PR #53)*
- [x] **Pre-archive unmerged branch audit** (decided: leave both archived in old repos):
  - [x] `jarvis-agent` — `feat/arbox-registration` (`8b206b3`: confirmation-gated Arbox class registration, UNFINISHED — writes 403)
  - [x] `jarvis-app` — `notifications-inbox` (`547c8e5`: M21.0 notifications inbox decisions in ARCH and plan)
- [x] Archive `roiguri/jarvis-agent` and `roiguri/jarvis-app` on GitHub (read-only)
- [x] **Phase 5 Verification Gate:**
  - [x] Prod running cleanly from `roiguri/jarvis` with identical behavior
  - [x] All 43 open issues live (`#5`–`#47`) with clean `area:*`/`type:*`/`priority:*`/`cross-stack` labels, Project #2 `Topic` groupings, and verified form-triage automation
  - [x] Old repos archived (`roiguri/jarvis-agent`, `roiguri/jarvis-app`)
  - [x] User confirmation received before Phase 6

---

## Phase 6: Contract Split (`packages/bot-contract` + Structural `/v1/*` Contract) *(Completed)*

*Starts only after the monorepo is fully proven in CI, staging, and prod. Cross-component `tests/integration/` moved to Phase 7 per user decision.*

- [x] **PR 1 (`#54`):** Scaffold `packages/bot-contract` (`pyproject.toml` depending only on `pydantic`, `ruff.toml`, `/bot/v1/*` models + route constants + structural `BOT_CONTRACT_VERSION` stripping `description`/`title`/`examples`, `docs/contracts/BOT_CONTRACT.md`, unit tests, CI `bot-contract` job)
- [x] **PR 2 (`#55`):** Update `hub/` to import `/bot/v1/*` models + `BOT_CONTRACT_VERSION` and expose `bot_contract_version` on `GET /v1/health`; refactor `hub/jarvis_app_backend/contract.py` → `/v1/*`-only structural hash (`docs/contracts/CLIENT_CONTRACT.md` + `docs/contracts/client_contract_version.txt`); update `android/app/build.gradle.kts`, `hub/scripts/fake_agent*.py`, `hub/deploy/deploy*.sh`, and CI triggers
- [x] **PR 3 (`#56`):** Update `agent/gateway/channels/jarvis_app/` to import from `jarvis_bot_contract`, retire `PINNED_CONTRACT_VERSION` + `test_quote_reply.py:89-90` pin, delete stale `docs/agent/architecture/channels/jarvis-app/contract.md`, update `agent/deploy/deploy*.sh` and CI `Agent` install
- [x] **Phase 6 Verification Gate:**
  - [x] Docstring edit produces zero hash change on both contracts
  - [x] `/bot/v1/*` change leaves `client_contract_version.txt` untouched
  - [x] `bot-contract`, `hub`, `agent`, and `android` CI jobs all pass
  - [x] Deployed via pre-build APK → deploy → `adb install -r` to **staging + Debug APK** first, then **prod + Release APK**
  - [x] User confirmation received before Phase 7

---

## Phase 7: Documentation Hygiene, Consolidation & g3doc-Style Docs Site

*Post-migration polish — each of Phases 7–10 has its own verification gate.*

- [x] Audit, consolidate, and refresh all live docs under `docs/{system,agent,hub,android}/`, root, and component `CLAUDE.md`/`README.md` (retire/replace working `JARVIS_APP_ARCHITECTURE.md`, trim/deduplicate long `agent/CLAUDE.md` and `agent/DEVELOPMENT.md`, fix stale paths/links) *(PR #57 `70fa8150`, PR #58 `a2bb4303`, PR #59 `f187f9ad`)*
- [x] Evaluate and adopt a lightweight g3doc-style markdown site renderer (MkDocs Material with Jarvis brand theme, top tabs, breadcrumbs, search, Mermaid, `./scripts/docs.sh`, and path-filtered strict CI build) *(PR #60 `88ee2fb2`)*
- [x] Add automated doc-health checks in CI (`scripts/ci/check_docs.py`: broken relative links, stale paths, orphan/unindexed docs, Mermaid semicolon trap + unit tests) *(PR #59 `f187f9ad`)*
- [x] **Phase 7 Verification Gate:**
  - [x] Consolidated docs reviewed & merged via small focused PRs, g3doc-style site renders cleanly, CI doc-health guard green
  - [x] User confirmation received before Phase 8

---

## Phase 8: Checklist → GitHub Issues Migration

- [x] Audit open items in `docs/hub/JARVIS_APP_CHECKLIST.md` and `JARVIS_APP_ARCHITECTURE.md §§9–10` (plus `EMAIL_CHANNEL_PLAN.md` and `TESTING_AND_EVALS_PLAN.md`) and deduplicate against live issues `#5`–`#47` *(closed superseded `#44`, folded `P14.10` into `#8` and `D7` into `#159`)*
- [x] Create remaining real items in `roiguri/jarvis` Issues + **Project #2** with `area:*`, `type:*`, `priority:*` (including new `priority:nit`), `cross-stack`, `Topic` (added `Media & Voice`, `Notifications & OS`), and `Next Up` shortlist column *(PRs `#81`, `#99`, `#111`, `#121`, `#139`, `#158`, `#169` — 149 total open issues)*
- [x] Archive `JARVIS_APP_CHECKLIST.md` into `docs/archive/app/`, remove migrated `EMAIL_CHANNEL_PLAN.md` & `TESTING_AND_EVALS_PLAN.md`, and update doc index, `mkdocs.yml`, `hub/CLAUDE.md`, and skills *(PR #169 `406eb406`)*
- [ ] **Phase 8 Verification Gate:**
  - [x] All active backlog items live in `roiguri/jarvis` Issues + Project #2; checklist archived
  - [ ] User confirmation received before Phase 9

---

## Phase 9: Test Enhancements & Cross-Component Integration Tests

- [ ] Add `tests/integration/` testing real `agent/` gateway (`JarvisAppChannel` + `JarvisAppInboundRouter`) against real `hub/` FastAPI `TestClient` in-process + CI `Integration` job
- [ ] Audit missing unit/integration tests and high-risk untested failure modes across `agent/`, `hub/`, and `android/` and close the top gaps
- [ ] **Phase 9 Verification Gate:**
  - [ ] `tests/integration/` green in CI; targeted unit/integration test gaps closed across components
  - [ ] User confirmation received before Phase 10

---

## Phase 10: Software Factory, Security & Quality Gates

- [ ] Triage and resolve Dependabot dependency alerts on `roiguri/jarvis` (staging → prod verification for any runtime bumps)
- [ ] Design & adopt "software factory" guardrails (discuss & select):
  - [ ] Broader Ruff lint/format rules (`E`, `F`, `I`, `UP`, `B`) on `agent/ruff.toml`
  - [ ] Static type checking (`mypy` / `pyright`) for Python (`packages/bot-contract`, `hub/`, `agent/`)
  - [ ] Kotlin/Android static analysis (`detekt` / `ktlint`)
  - [ ] Secret & dependency scanning (`gitleaks`, `pip-audit`) in pre-commit / CI
  - [ ] Agent development/verification workflow polish (`pilot` / `plan` / `build` / `verify` skills, automated checks, PR hygiene)
  - [ ] Decide keep vs. skip on optional `agent/src/jarvis_agent/` repackaging
- [ ] **Phase 10 Verification Gate:**
  - [ ] All chosen software-factory gates green in CI, security hygiene complete, prod verified if deps changed
  - [ ] User confirmation received; archive this migration plan (and optionally clean up `*.old-jarvis-*` LXC backups)

---

## Gate Evidence Log

### Phase 1 (2026-11-27)
- **Commits:** `aa08c8c9` (history merge), `5e20d10b` (root `.gitignore` + tracker), `85e78b07` (3 relative path fixups), `90b911c1` (split `android/.gitignore` & fix `hub/.gitignore`)
- **`git log --follow`:** `agent/agent.py` (63 commits), `hub/jarvis_app_backend/app.py` (19 commits), `android/app/build.gradle.kts` (24 commits)
- **`hub/` isolated venv (`hub/.venv`):** `605 passed` + `scripts/export_contract.py --check` current
- **`agent/` isolated venv (`agent/venv`):** `697 passed` (696 passed in parallel run + `tests/test_triggers.py` `27 passed` solo after CPU-contention misfire)
- **`android/`:** `./gradlew testDebugUnitTest --no-daemon` `BUILD SUCCESSFUL` (with gitignored `android/app/google-services.json` copied from `jarvis-app`; remember `GOOGLE_SERVICES_JSON` secret in Phase 2 CI)
- **Read-only semantic audits:** 6 parallel audits completed (`android/`, `hub/`, `agent` core, `agent` deploy/scripts/parity, `agent` gateway/tools/tests, docs/skills/workflows/git metadata)
- **Old repos untouched:** `jarvis-agent` (`09b4af5`) and `jarvis-app` (`c0e2f32`) clean and unmodified.

### Phase 1b (2026-11-27)
- **Rebuilt baseline commits:** `70e8b10d` (provenance-tagged merge), `9c7fa973` (root `.gitignore` + split `android/.gitignore`/`hub/.gitignore`), `ae5ed70b` (`docs/plans/MONOREPO_MIGRATION_PLAN.md`)
- **Provenance trailers:** Verified 1,461/1,461 imported commits (`497` `jarvis-agent` + `964` `jarvis-app`) carry `Original-Repo:` + `Original-Commit:` trailers (0 missing)
- **Committed fixes:** `2e78bec5` (`android/app/build.gradle.kts`, `hub/tests/test_contract_drift.py`, `hub/tests/test_fake_agent.py`), `58e76abd` (`agent/main.py`)
- **`agent/` (`agent/venv`, Python `3.11.12`):** `697 passed` (`pytest -q`); `import main` + scratch `.env` smoke passed; `git -C agent status --porcelain -- .` isolates `M agent/main.py` from sibling `hub/`/`android/` edits; all 4 CI guards (`check_paths.py`, `check_channel_agnostic.py`, `check_command_replies.py`, `check_timezone_anchors.py`) exited 0
- **`hub/` (`hub/.venv`, Python `3.12.3`):** `605 passed` + `scripts/export_contract.py --check` current; live uvicorn `/v1/health` returned `{"service": "jarvis-app-hub", "contract_version": "b4798d761570821e", "history_epoch": "6f12b542e57a4f1a9f82d45f62c2afed"}`
- **`android/` (`local.properties` -> `<ANDROID_SDK>`, `google-services.json` copied):** `./gradlew testDebugUnitTest assembleDebug assembleRelease` `BUILD SUCCESSFUL`; Debug APK (`333/333` ZIP entries SHA-256 identical) & Release APK (`220/220` ZIP entries SHA-256 identical) match `jarvis-app/android/` with identical `apksigner` SHA-256 `09e6a4f61507ec7fea841a5cd6998a786cc80536505eee76b2d21ce9981c12e8`, identical `aapt2 dump badging`, and `BuildConfig.CONTRACT_VERSION = "b4798d761570821e"`
- **Old repos untouched:** `jarvis-agent` (`09b4af5`) and `jarvis-app` (`c0e2f32`) clean (`git status --porcelain` empty).

### Phase 2 (2026-11-28)
- **Commits:** `17b4dd0c` (Ruff `TID251` configs, dev deps, `scripts/ci/check_boundaries.py`, `.venv` skip in `check_timezone_anchors.py`), `5de7c1ef` (root `.githooks/pre-commit` + `.githooks/commit-msg`, removed `agent/.githooks/`), `4fae9c4d` (path-filtered `.github/workflows/ci.yml` + `CI Gate`, removed `agent/.github/` and `hub/.github/`), `7da85069` (scrubbed local paths + tracked optional Agent Ruff follow-up)
- **Pre-upload security & privacy scan:** 1,135 tracked files + full git history scanned — 0 leaked secrets/keys/tokens, 0 sensitive files in history, 0 real IPs or `.ts.net` tailnet hostnames, 0 non-test security smells, 0 unrelated project references.
- **Negative boundary & hook proofs:** `agent` -> `jarvis_app_backend` and `hub` -> `gateway` each failed both `ruff` (`TID251`) and isolated `pytest` (`ModuleNotFoundError`); simulated unlisted `agent/` module failed `check_boundaries.py`; `.githooks/commit-msg` rejected freeform/trailing-period/`Plan:` messages and passed all 4 Phase 2 commits live.
- **GitHub repo & CI:** Private `roiguri/jarvis` created (`roiguri/jarvis-archive` untouched); `secrets.GOOGLE_SERVICES_JSON` set; full CI run `46079728767` succeeded (`Detect Changed Areas` 7s, `Boundaries` 7s, `Hub` 51s, `Agent` 1m11s, `Android` 16m44s + `apk-debug` artifact, `CI Gate` 4s).
- **Branch protection (`main`):** Required status check `CI Gate` (strict), PRs required (0 approvals), `enforce_admins: false`, `allow_force_pushes: false`, `allow_deletions: false`.

### Phase 3 (2026-11-28)
- **Commits:** `697b9d66` (Agent `agent-deploy-*` tags, rollback `-- .` scoping, `backup_state.sh` `JARVIS_CODE_DIR` + tests, `jarvis*.service` `.../agent` paths), `34848c2f` (Hub fail-closed `hub/deploy/deploy-staging.sh` + `deploy.sh`)
- **CI run `46128943196`:** `Detect Changed Areas` (12s), `Boundaries` (7s), `Hub` (53s), `Agent` (1m7s), `Android` skipped (0s), `CI Gate` (2s) — all passed.
- **Deploy keys (`roiguri/jarvis`):** `jarvis-agent-lxc106-rw` (read-write, LXC 106) and `jarvis-hub-lxc-ro` (read-only, Hub LXC); pinned via `core.sshCommand` on staging checkouts only (prod keys/checkouts untouched).
- **Hub staging cutover:** Moved old `repo` aside (`repo.old-jarvis-app`), fresh clone of `roiguri/jarvis`, ran `hub/deploy/deploy-staging.sh main --reinstall` (`34848c2f`), restarted `jarvis-hub-staging.service` (`active`); `/v1/health` before & after identical: `service: "jarvis-app-hub"`, `contract_version: "b4798d761570821e"`, `history_epoch: "2ca25ba4f6ed55c1a5fadbd4303f3f9b"` (zero DB/data loss).
- **Agent staging cutover (LXC 106):** Moved old `code` aside (`code.old-jarvis-agent`), fresh clone of `roiguri/jarvis`, built Python `3.11.2` venv in `code/agent/venv`, installed updated `jarvis-staging.service`, ran `agent/deploy/deploy-staging.sh main` + `jrestart-staging.sh` (`active`, `branch: main @ 34848c2f`, `root: /app/jarvis_staging`, `proactive: all off`, `190 MB` file store preserved, `declared 13 slash commands` + `declared 4 apps` to staging Hub).
- **Debug APK:** `./gradlew installDebug --no-daemon` installed in-place on Pixel 11 Pro (`BUILD SUCCESSFUL`).
- **Operational skills:** Added unified `.claude/skills/{deploy-stage,deploy-promote,android-device}/SKILL.md`.

### Phase 4 & Phase 5 (2026-11-28)
- **Phase 4 PRs:** `#1` (`35bca256` root README, docs index, lean `CLAUDE.md`), `#2` (`bf289010` consolidated skills, `.agents/skills` symlink, root `.claude/settings.json`, env/config templates), `#3` (`ec228502` issue templates, multi-language `todo-issues.yml`, `transfer_issues.py`).
- **Prod Hub cutover (Hub LXC):** Preserved `/opt/jarvis-hub/repo` -> `repo.old-jarvis-app`, fresh full clone of `roiguri/jarvis` (read-only deploy key), ran `hub/deploy/deploy.sh --reinstall` (`hub-deploy-2026-11-28-1` on `f89094e2`, mirrored to `origin`), restarted `jarvis-hub.service` (`active`); `/v1/health` before & after identical (`contract_version: b4798d761570821e`, `history_epoch: 8a44c297d378e62fc92c1852983865da`).
- **Prod Agent cutover (LXC 106):** Preserved `/app/jarvis_code` -> `jarvis_code.old-jarvis-agent`, fresh clone of `roiguri/jarvis` (read-write deploy key), rebuilt Python `3.11.2` venv, updated `jarvis.service`, ran `agent/deploy/deploy.sh` (16M pre-deploy backup, `agent-deploy-2026-11-28-1` on `f89094e2` proving zero tag collision with `hub-deploy-*`, `check_env.sh` clean), restarted via `jrestart.sh` (`active`).
- **Release APK & live prod check:** `./gradlew installRelease --no-daemon` installed in-place on Pixel 11 Pro (`BUILD SUCCESSFUL`). User verified live chat, mini-app (`fitness/dashboard -> ok`), reminder scheduling, and FCM push (`tickled 1 device(s), pruned 0`) with zero warnings/errors in either service log. Updated deploy skills (`PR #4` `b52a7f53`) to pre-build APK before Hub restart (`assemble*` -> deploy Hub -> `adb install -r`).
- **Issues, Project v2 & deterministic triage:** Removed 10 redundant default GitHub labels (leaving 13 taxonomy labels + auto-managed `cross-stack`), natively transferred all 43 open issues (`#5`–`#47`), rewrote `#N` cross-refs in 14 issue bodies, merged `PR #48` (`bd0425df` remapping 6 `TODO(#37)` code markers + 2 `GATEWAY.md` refs), created & populated GitHub Project #2 (`Jarvis`, `JARVIS_PROJECT_NUMBER=2`) with `Topic` single-select field, merged `PR #49` & `PR #51` (`f6d456ee` deterministic zero-LLM form-parser + `cross-stack` sync + Project `Topic` sync), and verified end-to-end live smoke test (`#52` -> labels + `cross-stack` + `Topic: Chat & UX` + 1-line comment -> deleted cleanly).
- **Archive:** Left `feat/arbox-registration` and `notifications-inbox` archived in old repos per user decision; archived `roiguri/jarvis-agent` (`isArchived=true`) and `roiguri/jarvis-app` (`isArchived=true`).

### Phase 6 (2026-11-28)
- **PRs:** `#54` (`c0a4f617` scaffold `packages/bot-contract`, `BOT_CONTRACT_VERSION=6cf6cfe8fd0be674`, `docs/contracts/BOT_CONTRACT.md`, CI `Bot Contract` job), `#55` (`9f90de43` Hub adopts `jarvis-bot-contract`, `/v1/*`-only structural `CLIENT_CONTRACT.md` + `client_contract_version.txt=55bcfdcc4488d70c`, `GET /v1/health.bot_contract_version`, Android Gradle path update, `fake_agent.py`, Hub deploy scripts), `#56` (`0941d2a4` Agent `jarvis_app` channel adopts `jarvis-bot-contract`, retires `PINNED_CONTRACT_VERSION` + stale `docs/agent/architecture/channels/jarvis-app/contract.md`, Agent deploy scripts + CI).
- **Programmatic parity proofs:** 9/9 live FastAPI `/bot/*` routes == `BOT_ENDPOINTS`; 22/22 `BOT_CONTRACT_MODELS` byte-identical to Hub schemas; all 13 registered commands, 4 app manifests, 5 `BotSendRequest` shapes, 4 `AppQueryResult` shapes, `BotPatchRequest`, and `BotEvent` 100% byte-identical before/after validation.
- **Staging + Debug APK (`0941d2a4`):** Pre-built `app-debug.apk` (`CONTRACT_VERSION=55bcfdcc4488d70c`), deployed Staging Hub (`/v1/health` identical `history_epoch`, `contract_version=55bcfdcc4488d70c`, `bot_contract_version=6cf6cfe8fd0be674`), instant `adb install -r`, deployed Staging Agent (zero `bot_contract_version` warnings). User verified live chat, typing events, FCM push (`tickled 1 device(s)`), and all 4 mini-apps (`memory`, `fitness`, `collections`, `travel`) with zero errors/warnings.
- **Prod + Release APK (`0941d2a4`):** Pre-built `app-release.apk` (`CONTRACT_VERSION=55bcfdcc4488d70c`), deployed Prod Agent (`agent-deploy-2026-11-28-2`, 16M backup, `check_env.sh` clean), deployed Prod Hub (`hub-deploy-2026-11-28-2` mirrored to `origin`, identical `history_epoch`, `contract_version=55bcfdcc4488d70c`, `bot_contract_version=6cf6cfe8fd0be674`), instant `adb install -r` Release APK (~2s), Prod Agent reconnected cleanly with zero `bot_contract_version` warning and re-declared 13 commands + 4 apps.
