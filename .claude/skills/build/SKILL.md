---
name: build
description: >-
  Implement one Jarvis monorepo change (a slice or a small task) with its tests and
  verification output. Use when writing code in agent/, hub/, or android/.
---

# Build (Monorepo)

One focused change, its tests, and pasted output of running them. Root `CLAUDE.md` and the component `CLAUDE.md` bind you — **stop means stop.**

## Steps

1. **State what you're building and what done looks like** (the slice's *done-when* or task goal).
2. **Build to the spec, not past it.** Extra helpers, unrequested knobs, or new dependencies → stop and ask first.
3. **Respect component boundaries:** never cross-import `agent/` ↔ `hub/`; if adding a new top-level Python module/package, update the sibling `ruff.toml` `TID251` blocklist so `python3 scripts/ci/check_boundaries.py` passes.
4. **Tests ship with the code.** Where cheap, confirm a new test fails before the fix (or break it momentarily) to prove it actually pins the behavior.
5. **Run the relevant isolated test & lint suites and paste the output:**
   - Always: `python3 scripts/ci/check_boundaries.py`
   - `agent/`: `cd agent && venv/bin/ruff check . && venv/bin/pytest -q` (+ CI guards if touching paths/gateway/commands/timezones)
   - `hub/`: `cd hub && .venv/bin/ruff check . && .venv/bin/ruff format --check . && .venv/bin/pytest tests -q && .venv/bin/python scripts/export_contract.py --check`
   - `android/`: `cd android && ./gradlew testDebugUnitTest lintDebug --no-daemon`
6. **Report accurately:** what works, what doesn't yet, every file changed. **Don't commit** until the user approves (or the pilot commits after verification).

## Watch

- Never put plan/phase/milestone coordinates in code comments or commit messages — document the *constraint*, not the plan.
- Only add `TODO(#N):` comments when tied to a real GitHub issue.
- If an existing test fails unexpectedly, surface it immediately — never paper over it.
