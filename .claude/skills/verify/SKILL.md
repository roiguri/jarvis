---
name: verify
description: >-
  Blind review and verification gate for a Jarvis monorepo slice diff or full PR branch
  before merge. Checks spec conformance, tests, boundaries, privacy, doc sync, and
  component quality bars.
---

# Verify (Monorepo)

Two modes, same job: prove a change is right before it lands. Review blindly against the diff and spec — never trust the builder's summary alone. End in a clear verdict.

## Slice Mode — Single Diff

1. Read the diff against the slice's *done-when* spec.
2. Run the touched component's tests + `python3 scripts/ci/check_boundaries.py`; **paste** the real output.
3. Check for:
   - Spec conformance & edge cases
   - Overclaims (tests/docstrings asserting more than they actually pin)
   - Dead code, accidental new dependencies, or plan coordinates in comments
   - Privacy leaks (secrets, IPs, `*.ts.net` hostnames, personal `/home/` paths, Hub container IDs)
   - **If `android/` changed:** verify `android/CLAUDE.md` UI bars (theme tokens, `sp` typography, ≥48 dp touch target + `MutableInteractionSource`/ripple pair, StrictMode, landscape)
   - **If `agent/` changed:** check `agent-code-review` layer invariants if touching gateway/memory/runtime/heartbeat/observability
   - **If `hub/` changed:** verify no blocking calls on event loop, forward-only migration if schema changed, and `export_contract.py --check` clean
4. Verdict: **LAND** or **HOLD**, ranked findings with `file:line`.

## Branch Mode — Full PR Before Merge

1. Inspect the full assembled branch: `git log --oneline origin/main..HEAD` and `git diff origin/main...HEAD`.
2. Check across the whole branch:
   - Secrets / host identifiers across **all** commits
   - Boundaries (`python3 scripts/ci/check_boundaries.py`), Ruff, and isolated component suites
   - Doc sync: owning docs in `docs/` read true for what shipped (and `docs/hub/JARVIS_APP_CHECKLIST.md` kept one-line/accurate if Hub/Android tasks closed)
   - Dead code, overclaims, or unintended dependency additions
3. Paste test/check output.
4. Verdict: **CLEAR-TO-MERGE** or **HOLD**, ranked findings with `file:line`.

## Rule

Send substantive findings back to the builder to fix, then re-verify — do not silently rewrite logic during verification.
