---
name: plan
description: >-
  Slice a large Jarvis monorepo task into independently testable vertical slices in
  docs/plans/<name>.md before writing code. Use for multi-slice or cross-component tasks.
---

# Plan (Monorepo)

For large tasks only — small tasks skip this and build directly.

## Steps

1. **Read the owning docs first** (check [`docs/README.md`](../../../docs/README.md) for ownership — e.g. `docs/system/`, `docs/agent/architecture/`, `docs/hub/`, `docs/android/`).
2. **Cut vertical slices** — each independently testable and reviewable, the smallest slice that proves real behavior on its own. Avoid horizontal "models-only / UI-later" layers.
3. **Mark dependencies** — tag each slice `independent` or `after <slice>` and note which components it touches (`agent`, `hub`, `android`, `contract`).
4. **Write `docs/plans/<name>.md`** — concise slice list, each with **goal · files · done-when** and explicit verification gates. Keep durable architectural reasoning in the owning `docs/` file, not only in the temporary plan.
5. **Show the user and stop for approval** before writing code.

The plan file is temporary scaffolding while the task is in flight; archive or delete it once shipped (commits and owning docs are the permanent record).
