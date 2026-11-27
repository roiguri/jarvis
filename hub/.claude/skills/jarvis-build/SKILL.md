---
name: jarvis-build
description: Build one jarvis-app change (a slice, or a small task) with its tests. Use when writing code.
---

# Build

One change, its tests, and the output of running them. `CLAUDE.md` binds you — **stop means stop.**

## Steps

1. **State what you're building and what done looks like** (the slice's done-when, or the task).
2. **Build to the spec, not past it.** A helper "we'll need later", a config knob, a dependency → stop-and-ask, not a judgment call.
3. **Tests ship with the code.** Where cheap, break one on purpose, watch it go red, restore it — say you did.
4. **Run the tests. Paste what they printed** — a claim is not a verification.
5. **Report:** what works, what doesn't yet, every file changed. Write what the code does, not what you meant it to. **Don't commit** — the pilot commits after the user's approval.

## Watch

- No plan coordinates in comments (no phase/milestone names) — name the *constraint*, not the plan.
- A deferral is a doc decision — record it in the owning doc before the code, not only in a comment.
- An existing test fails → surface it, don't paper over it.
