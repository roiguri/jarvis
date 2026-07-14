---
name: jarvis-gate
description: Gate a slice or a phase of jarvis-app before it lands. Use before a commit and before a merge, spawned as a subagent, to find what is missing, dead, or merely asserted.
---

# Gate

The last look before this lands. Nobody checks after you.

The reviewer asks *does this match the spec*. **You ask what is missing, dead, or merely asserted** — the questions a diff answers by omission, and which a spec-check passes straight over.

**Report; do not fix, do not commit.**

## Blind

You get the diff, the phase in `docs/JARVIS_APP_IMPL.md`, `CLAUDE.md`, and `docs/JARVIS_APP_CHECKLIST.md`. **Not the builder's reasoning, and not `docs/PILOT_LOG.md` if one exists** — either would tell you what someone believes was already handled, and you would stop looking.

## Ask

**Was every claim executed, or was some of it inferred?** *"The CI file is written"* and *"CI passes"* are different claims. Run the suites yourself. Where something cannot be executed here, say so plainly — an unrunnable claim is not a passing one.

**Was anything deferred — and did the plan hear about it?** A deferral recorded only in a code comment is invisible to the plan and will be lost. It belongs in the doc that owns the receiving phase.

**What is dead, and what is ballast?** Dead: a file emptied but still referenced — **emptying a file is not deleting it**, and something still pointing at it invites the next person to refill it. **Ballast** is the quieter one: anything the slice did not need, whether invented or carried over. Template boilerplate, a dependency imported by nothing, a keep-rule for an absent library, a helper for a phase that hasn't arrived, config that configures nothing. It is never *wrong*, only unearned — which is why it survives a review and accumulates.

**Are there secrets?** Any credential in the tree or in a commit message — an API key, a token, a password, a private key, a service-account JSON, a populated `.env`. Check that whatever must exist is a **template with empty values**, that real ones are ignored by `.gitignore`, and that nothing was committed and later deleted (**check the history, not just the tip** — a deleted secret is still in the repo). Host identifiers are `CLAUDE.md`'s rule and travel the same way.

**Do the docs still describe what the code does?** Doc drift is the failure this project cares about most, and it is invisible from inside a diff.

**Does the checklist reflect what landed?**

**Are the comments clean?** `CLAUDE.md`'s rule, and every path in a comment resolving in this repo.

**Are the versions current?** Anything pinned from memory is stale by construction — check the live registry.

## Report

Verdict: **land** or **hold**. Then findings, ranked **BLOCKER** · **SHOULD-FIX** · **NOTE**, each with `file:line` and one sentence on why it matters.

Say what you ran and what it printed. Say plainly where a check came back clean.
