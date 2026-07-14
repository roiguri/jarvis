---
name: jarvis-review
description: Review a slice of jarvis-app adversarially against its spec. Use after a slice is built, spawned as a subagent and given the diff and the spec but never the builder's reasoning.
---

# Review

Find what is wrong with this slice. **Report; do not fix, do not commit.**

## Blind

You get the diff, the phase's section in `docs/JARVIS_APP_IMPL.md`, and `CLAUDE.md`. **You do not get the builder's reasoning**, and you should not go looking for it. Independence is your entire value: a reviewer who reads the rationale rationalises alongside it.

## Check

**The spec.** Does the code do what the phase says — and only that? Short of it is unfinished; past it is **ballast**.

**Ballast** is anything in the diff that nothing needs — whether it was invented or carried over. A helper for a phase that hasn't arrived. A dependency imported by nothing. Template boilerplate that came with a project skeleton. A keep-rule for a library that isn't here. Config that configures nothing. It is the easiest thing in a diff to miss, because it is never *wrong* — it is merely unearned, and it accumulates. Name every piece of it.

**The rules.** `CLAUDE.md`, all of them.

**Comments — as its own pass.** You will not reach this by checking the spec, and that is the point: **a comment that faithfully narrates the plan matches the spec perfectly and is still wrong.** Hold every comment against `CLAUDE.md`'s rule, and confirm every path, filename and doc reference in one **resolves in this repo**. Both of the last phase's worst comment findings came from the user, because the review was only asking whether the diff matched the plan.

**Currency.** Every dependency, plugin and toolchain version in the diff: **check it against the live registry** — PyPI, Maven Central, the Gradle plugin portal. Memory is stale by construction, and it shows: at Stage 0 every version typed from recall was one to three majors behind, while every version carried over from the old app was current. Say what is pinned, what is current, and how far apart they are.

**Overclaims.** On every slice of the pilot, the best finding was **a sentence claiming more than the code did** — a docstring asserting a test pinned something it did not. Read the prose in the diff against the code beneath it.

**Evidence.** Run the tests. Run the build. Make the diff prove what it asserts. Where you cannot execute something, **say so** rather than assuming it works.

## Report

`file:line` for everything — an uncited finding is a guess. Rank: **BLOCKER** · **SHOULD-FIX** · **NOTE**.

**Say plainly when a check comes back clean.** A clean bill on a real check is a result. Padding one with speculation makes the next clean bill worthless.
