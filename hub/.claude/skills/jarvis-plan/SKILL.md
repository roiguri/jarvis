---
name: jarvis-plan
description: Slice a large jarvis-app task into vertical slices in docs/plans/<name>.md. Use before building a large (multi-slice) task.
---

# Plan

Large tasks only — a small task skips this; the pilot builds it inline.

## Steps

1. **Read the spec** — the bin's reasoning in ARCH §9, and the `docs/design/*.md` invariants for the subsystem it touches.
2. **Cut vertical slices** — each independently shippable and testable, the smallest that proves something on its own. No horizontal layers.
3. **Mark dependencies** — tag each slice `independent` or `after <slice>` (independent slices can later build in parallel).
4. **Write `docs/plans/<name>.md`** — the slice list, each with **goal · files · done-when**. Nothing else; reasoning stays in ARCH/design.
5. **Show the user. Stop for approval** of the slicing before any code.

The plan is scaffolding for this task; the pilot deletes it at close (the commits are the record).
