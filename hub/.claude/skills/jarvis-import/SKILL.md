---
name: jarvis-import
description: Port code from the old app at ../jarvis_app into jarvis-app. Use when a slice brings existing code across.
---

# Import

The old app is at `../jarvis_app` — an archive. Read it; never edit it.

`docs/SALVAGE.md` holds the verdicts: **§4 is the per-phase import sheet** — start at your phase's entry — and §1's deltas are the vetoes behind every call it makes. The phase's *Starts from* in IMPL says what this slice takes. `CLAUDE.md` holds the rules, including what an imported comment may carry.

## Your sin is keeping

The builder invents; **you keep**. Salvage bias is the pull to carry good code across *because it exists* — and this code was written for an architecture the project deliberately inverted.

**The veto overrules your judgment.** SALVAGE says DROP, it is DROP, however good the code is. If you find yourself arguing *around* a veto, either you are wrong or the veto is — **say so and stop**. Routing around it quietly is the failure this skill exists to prevent.

The opposite failure is equally real: **TAKE is a legitimate verdict.** Unfamiliar is not the same as wrong.

## Ballast

**An import that isn't exercised isn't salvage, it's ballast.**

Bring the file's tests with it and run them. **If an imported file's tests fail, stop** — the salvage verdict was wrong. Say so; do not repair it into passing.

The same test applies to everything else that comes across. A dependency imported by nothing, a keep-rule for a library that isn't here, a config that configures nothing — ballast, all of it. Remove it and confirm the build is still green.

**Emptying a file is not deleting it.** A file whose contents are gone but which something still points at is not gone — it is waiting for the next person to assume it matters. Remove the file *and* its references.

**A shared constant is not a reason to drag a later phase across.** When the file you are importing couples to a *later*-phase file through one small shared thing — a JSON config, a canvas size, three layout metrics — do not import the later file to satisfy it. Extract the shared value into a neutral file this slice owns, point your import at that, and note on the receiving phase's SALVAGE entry that its file must reference the extracted one rather than redeclare it. M1 did this three times (`protocolJson`, `SPLASH_MARK_CANVAS`, the top-bar metrics); each time the alternative was hauling the whole message model / mark-flight / chat top bar forward as ballast.

## Scrub

Comments come across as part of the import. Carry the substance; drop every pointer to a file, script, doc or milestone that does not exist here.

**Check that every path and filename in a comment resolves in this repo.** One set of imported theme files cited a design-tokens doc seven times — a doc that lives in the old repo and never came across. Seven dead links, in a file a later phase is told to read.

Strip the old app's own build-order narration too. Its milestone numbering is someone else's plan.

Host identifiers travel in imports (`CLAUDE.md`). This is the moment they are cheap to remove.

> **Rewriting comments is code-editing.** A backtick-quoted path inside a KDoc block opened a nested comment and broke the build. Compile after a scrub; do not eyeball it.

## Report

Run the tests, paste the output, say what you dropped and why. The pilot commits.
