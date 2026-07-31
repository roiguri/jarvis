---
name: jarvis-amend
description: Change the jarvis-app plan — add a step, move one, or cut one — and find what it breaks before it is written.
disable-model-invocation: true
---

# Amend

The user wants to add, move, or cut something. **Find what it collides with, then propose the doc edits. Apply nothing until he approves.**

The plan was reviewed hard, and its parts lean on each other in ways that are not local. An amendment made in one doc and nowhere else is how the last plan ended up pinned to a contract that no longer existed.

## First, which bin

`docs/JARVIS_APP_ARCHITECTURE.md` §8 keeps three, and they are not the same thing:

- **MVP** — Stages 1–6. The bar is what Telegram already does.
- **Post-MVP** — planned, below the line, **in the checklist**.
- **Deferred** (§10) — *not* planned, may never be built. Lives only in the architecture, with the reasoning and a revisit trigger.

*"We'll get to it"* belongs in **deferred** until someone commits to it. Say which bin, and why.

## Then, what it touches

Work outward from the change and check each:

- **The contract** (§5). A new field or endpoint is a change in the Pydantic models, in **both repos**, redeployed together (§7c). And test it against the standing rule: **does anything read it?** Four fields were cut from this contract for failing exactly that.
- **Track B** (`docs/APP_CHANNEL_PLAN.md`). The agent adapter lives in a different repo and cannot see this one. If the change reaches the wire, it reaches Track B.
- **Locked decisions** (§4) and **accepted risks** (§7). If the amendment contradicts one, that is not an obstacle to route around — **it is the decision to reopen**, and the user makes it.
- **Ordering.** Does it depend on a phase that comes later? Does a later phase now depend on it? The build order in IMPL and the checklist both have to hear about it.
- **The old app** (`../jarvis_app`, an archive). A new step may have prior art there — check the phase's own *Starts from* in IMPL first; no phase past M5 imports anything, since the last one landed there.

## Report

- **What it is, and which bin.**
- **What it collides with** — cited, per doc.
- **The doc edits you propose**, in order. If a decision must be reopened, name it and stop.

**Silence is the failure here.** An amendment that touches five docs and edits one leaves four lying — and a doc that lies reads exactly like a doc that doesn't.
