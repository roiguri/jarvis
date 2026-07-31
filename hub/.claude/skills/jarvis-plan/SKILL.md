---
name: jarvis-plan
description: Slice a phase of jarvis-app into vertical slices and write docs/plans/<phase>.md. Use when opening a phase, before any code.
---

# Plan

Turn one phase of `docs/JARVIS_APP_IMPL.md` into slices the user can approve. You write no code.

## Read

The phase in IMPL — what it builds, what it **starts from**, how it is **verified** — and the architecture sections it cites. IMPL's *Starts from* for each phase already carries what it imports, what it adapts and why, and what to read before rewriting; no phase past M5 imports anything, since the last one landed there.

**Two docs describing the same phase differently is a finding, not a puzzle.** IMPL is the build spec and wins (`CLAUDE.md`). Make fixing the stale doc **slice zero**, ahead of any code — a doc that reads like an instruction sheet and isn't true is how this project last went wrong.

**When the correction touches a claim the contract or another phase leans on, it gets an independent conflict check before it lands** — not an inline edit you make and move past. Route it through `/jarvis-amend` (which enumerates what the change collides with) and have a blind reviewer confirm nothing else depends on the old wording. The parts of this plan lean on each other in ways that are not local; a "small" correction to a load-bearing claim is exactly where a silent break hides.

## A slice is vertical

It ends with something that **runs** and something that is **tested**. Not "write the models" then "write the routes": a slice that cannot be exercised cannot be reviewed.

One sitting, one commit. A slice that needs its own branch was two slices.

**A phase carrying several distinct subtle things is several slices.** Count the things a reviewer must hold in their head at once — a crypto primitive, a state machine, a trust boundary, a pagination rule each count as one — and when a single diff would carry more than one, split it. The security surface least tolerates being skimmed. The send/read line and the primitive/route line are natural cuts.

For each, in `docs/plans/<phase>.md`:

- **Goal** — one sentence.
- **Files** — what it touches.
- **Done-when** — a command that **actually selects the tests it names**. Prefer the test file (`pytest .../test_x.py`); a `-k` filter is honest only if the keyword appears in the test names, or it greens on the wrong tests — worse than "works correctly".
- **Observable** — what someone can see once it lands. A scaffold legitimately shows nothing; say so rather than inventing something.

## Size it by what it touches, not by what it is

**A doc fix is sized by its citations.** Scope it by grepping the *claim* across every doc, not by opening the section. One stale section looked like a paragraph and was fifteen edits, because everything downstream had come to cite it.

**A deletion is sized by what it orphans.** Enumerate what exists *only* in the thing you are removing, before you remove it. One file was named nowhere else and would have dropped silently out of the plan.

**An import is sized by its comments.** Scrubbing an imported file's pointers to a repo that isn't here takes longer than the code around it. Every time.

## Keep it live

Append to the plan doc as the phase runs:

- **Decisions taken** that no doc answered — candidates for a doc edit at the retro.
- **Deferrals raised**, and the phase they went to. A deferral reaches the receiving phase's doc **before the slice lands**.

The file is deleted when the phase merges — but it is **committed to git until then**, and its history stays in `main` after the `--no-ff` merge. So the plan doc obeys every rule the code does (`CLAUDE.md`): **no host identifiers, and no username.** The old app's package name embeds the username — write `com.‹username›.jarvis`, never the real one, exactly as you would in a source file. A placeholder in a plan doc that reads "citing the rule two words later" is how M1 shipped the username into history.

## Finish

Show the user the slice plan and stop. He approves the slicing before anyone writes code.
