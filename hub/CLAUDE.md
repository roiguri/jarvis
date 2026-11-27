# jarvis-app

A personal-agent hub (FastAPI, SQLite) plus an Android client, replacing Telegram as the way Roi talks to Jarvis. The plan is finished and heavily reviewed. **This file is the ambient truth every agent needs. The build loop lives in the skills — they cite these rules and never restate them.**

## The documents

| Doc | Holds | Authority |
|---|---|---|
| `docs/JARVIS_APP_ARCHITECTURE.md` | The *what and why* — locked decisions (§4), the contract (§5), accepted risks (§7), standing principles (§7b, §7c), deferred work (§10) | **Highest.** Code that disagrees with it is wrong until a human says otherwise |
| `docs/JARVIS_APP_CHECKLIST.md` | Progress and ordering **only** | The one place progress is recorded |
| `docs/design/*.md` | Subsystem invariants — what must stay true for each subsystem | Owned by whoever last touched the subsystem |

**Post-MVP there is no standing build spec.** A bin's *how* is written fresh by `jarvis-plan` into `docs/plans/<name>.md` when the bin opens, and deleted at its close — scaffolding for the one bin, not a permanent companion doc next to ARCHITECTURE and CHECKLIST. Track B — the agent-side adapter — lives in the **`jarvis-agent`** repo; coordination with it runs through the deploy skills' handoff prompts, not a plan file kept in this repo.

**The old app is gone — this repo is the source of truth.** It was an archive read during the phases that imported from it, the last of which was M5; each phase's own *Starts from* in the archived **[JARVIS_APP_IMPL.md](docs/archive/JARVIS_APP_IMPL.md)** carries what it took and why, and the few decisions that leaned on it for prior art (ARCH §10 `D18`, `D46`, and `P21.3`'s field taxonomy) were rewritten to state that prior art outright rather than cite a file. **So a pointer to it is not a broken link to chase — it is a claim to disbelieve.** Nothing outside this repo is authoritative, and anything describing the old app is history, not a place to look.

**`docs/CONTRACT.md` is generated from the Pydantic models. Never hand-edit it.**

**Before writing a fact down, name the doc that owns it — and check whether that doc already says it.** The table above is a routing rule, not just a reading order. Two failures it prevents, both of which happened: architecture written into the checklist, which holds progress and ordering *only*, so reasoning ended up in a tracker and had to be moved out again; and a second design doc for a subsystem whose existing doc was already titled for it, duplicating one of its rules verbatim. The instinct to write where you are already working is the drift itself, and the guard costs one glance at the table.

## Rules that do not bend

- **No backward compatibility** (§7c): no API or DB versioning, no dead code keeping an old option alive. **A schema change ships a forward migration** (`migrations/NNNN_*.sql`, since A7) — the DB is carried forward, never silently wiped, and migrations are **forward-only** (no down-migration). Deleting a *local dev* DB to start fresh still works (it rebuilds via the baseline + migrations). *(Pre-A7 the rule was the opposite — a schema change meant deleting the file — which is why older doc passages describe wipe-and-recreate; that is history, not the current rule.)*
- **Never carry a field — or a table — nothing reads.** Four fields were cut from the contract for exactly this. A table nothing selects from gets no test either — there is nothing to assert about it — so it lands with the phase that first reads it, not before. §7c is what makes that cheap: a table arrives the day something first reads it — a wipe-and-recreate before A7, one migration after.
- **Never commit a hostname, IP, tailnet name, container ID, or username** — not in code, comments, docs, or commit messages. Placeholders only. The old app has at least one container ID in a source comment: **scrub imported files on the way across.**
- **Nothing blocking or CPU-bound on the event loop** (§4). One uvicorn worker means the loop *is* the server — stall it and every SSE stream and every long-poll stalls with it.
- **Honest UX** (§7b): never ship a feature that has to lie about its own limitations.
- **Android quality bars, applied to a file as it is imported**: theme tokens (no hardcoded colour) · `sp` typography · touch targets ≥ 48 dp · landscape doesn't break · StrictMode in debug.
- **A touch target is not a shape, and that is two rules.** When a control is smaller than 48 dp the target goes on an invisible box around it — **and** the press feedback must then be moved back onto the control by hand (one shared `MutableInteractionSource`; `indication = null` on the box, `Modifier.indication(source, ripple())` on the clipped shape). Miss the first and the drawn shape inflates at rest; miss the second and the target's rectangle is painted on press. Both have now been missed separately on the same control, so **fixing one is not evidence the other holds** — check them as a pair.
- **A comment explains the code, never the plan.** No phase or milestone names, no "arrives at A1", no "deferred to M1", no build-order narration — that is what the docs are for, and a comment that duplicates them is a second copy to drift. Write the *constraint* the code cannot show on its own (why this order is load-bearing, what breaks if it changes). The one exception is a `TODO:` — and it earns its place **only where the file looks broken without it**: a manifest with no permissions, a theme with no launch style, a placeholder palette that invites nudging. Where absence reads as *complete* (a CI pipeline that gates everything there is to gate; an empty activity that is obviously a scaffold), the plan already tracks the work and the comment is a second copy. Every `TODO:` cites the doc that owns the work, and never restates it. **Imported comments are part of the import**: carry their substance, drop every pointer to a file, script, or doc that does not exist in this repo.

## Commits

```
<scope>: <imperative, ≤72 chars, no period>

<why it exists — the constraint the diff cannot show>
<what it costs or accepts, if anything>
```

**Scope is the plan coordinate:** `S0.2` / `A1.3` / `M2.1` for a slice · `A1` / `M2` for phase-level work · `docs` / `skills` / `ci` / `repo` for what is not a phase.

**The subject says what changed — not what you concluded.** *"The platform is android-37.0, not android-37"* is an aphorism; *"ci: fix the android platform id to 37.0"* is a subject. A log is skimmed, and a log of conclusions tells you nothing about what happened. **The lesson goes in the body's first line**, where it has room and costs nothing.

The body's length tracks the reasoning, not the diff. A one-token fix needs no body at all.

**A subject you cannot write in the imperative is usually a commit that should be split.**

No attribution trailers.

## Stop and ask — never decide, never work around

The plan is wrong · a decision is needed the docs don't answer · the contract must change · anything touching security · a new dependency · **an imported file's tests fail** (that means the salvage verdict was wrong — say so, don't fix it up).

**A doc that silently drifts from the code is how the last plan ended up pinned to a contract that no longer existed.** When the plan is wrong: fix the doc first, in its own commit, then write the code.
