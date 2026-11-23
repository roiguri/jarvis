---
name: jarvis-verify
description: Verify a jarvis-app change — a slice diff, or a whole branch before merge. The single review+gate skill. Spawn as a subagent, given the diff/branch and the spec, never the builder's reasoning.
---

# Verify

Two modes, same job: prove the change is right before it lands. Blind — you get the diff/branch and the spec, not the builder's reasoning. End in a verdict.

## Slice mode — one diff (per-slice)

1. Read the diff against its spec (the slice's done-when). Ignore how the builder says it works.
2. Run the tests; **paste** the output.
3. Check: does it meet the spec · overclaims (a test/docstring asserting more than it pins — the recurring defect) · dead code · plan coordinates in comments · host identifiers · on a Compose diff, CLAUDE.md's Android quality bars, the touch-target/ripple pair included — nothing here has a test to fail.
4. Verdict: **LAND** or **HOLD**, findings ranked, each with `file:line`.

## Branch mode — whole branch before merge (was the gate)

1. `git log --oneline main..<branch>` and `git diff main...<branch>` — review the assembled diff, not just the tip.
2. Check across the branch: **secrets/host identifiers across full history** · **doc drift** (docs read true for what shipped) · **checklist truth** (ticks accurate, one-line entries only — no prose/post-mortems or leftover slice lists, completed items archived, new items placed in Track 1 App-only vs Track 2 Cross-repo) · **dead code** · overclaims · no new dependency snuck in.
3. Run the suite(s); paste the result.
4. Verdict: **CLEAR-TO-MERGE** or **HOLD**, findings ranked with `file:line`.

## Rule

A finding goes back to a builder to fix, then re-verify — not fixed by the verifier. Trivial mechanical fixes (a constant, a comment reword) may be applied inline, but re-verification is still delegated.
