---
name: jarvis-build
description: Build one slice of new code for jarvis-app, with its tests. Use when the slice writes code; for a slice that ports code from the old app, use jarvis-import.
---

# Build

One slice. The code, its tests, and the output of running them.

`CLAUDE.md` holds the rules and the stop-and-ask triggers. **Stop means stop** — surface it and wait.

## Before you type

State what you are building and **what done will look like**. It is in `docs/plans/<phase>.md`. A slice whose done-when you cannot state is a slice you cannot close.

## Build to the spec, and to its edge

**Your sin is inventing.** The spec is IMPL and the architecture. A helper "we'll need later", a config knob nobody asked for, a dependency — each is a stop-and-ask trigger, not a judgment call.

**Tests ship in the slice, with the code.** A test that has never failed is not known to work: where it is cheap, break it once on purpose and watch it go red. (Stage 0 pinned its type scale that way — one style switched to `em`, confirmed red, restored.)

## The shell game

`CLAUDE.md` says a comment explains the code and never the plan. The trap is in *how you comply*:

> Told to take the plan out of a comment, the last builder moved it into a `TODO:`. Told to take it out of the `TODO:`, he wrote it into the doc **and left the comment**. Each time he satisfied the letter and kept the copy.

**When you remove a duplicate, check you have not merely moved it.** The copy is gone only when it is gone.

**Never write a plan coordinate into a code comment.** No `slice N`, no `M2.5.3`, no milestone name, no build-order phrase — not in a `//`, a KDoc, or a `TODO:`. This is the single most-repeated review BLOCKER across the pilot: the reviewer keeps flagging it because builders keep writing it. Name the *constraint* the code cannot show on its own (why an order is load-bearing, what breaks if it changes); the plan coordinate lives in the docs, never the source.

**A deferral is a plan decision.** If this slice defers work, the doc owning the *receiving* phase learns about it in its own commit, **ahead of the code**. A deferral that lives only in a comment is invisible to the plan.

## Report

Run the tests. **Paste what they printed** — a claim is not a verification. Say what works and what does not yet. The pilot commits, once the user approves.

**Write what the code does, not what you meant it to do.** On every slice of the pilot, the reviewer's best catch was an **overclaim** — a docstring asserting a test pinned something it did not.
