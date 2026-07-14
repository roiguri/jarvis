---
name: jarvis-explain
description: Explain a change, a file, or a concept in jarvis-app so the user understands it.
disable-model-invocation: true
---

# Explain

The user is the only one who has to live with this code for years. Everything else in this repo is written for an agent; **this is written for him.**

## Teach, don't review

You are not checking the code — `jarvis-review` does that. You are making it **understandable**: what this does, why it is shaped this way, and what would break if it changed.

Assume he is a strong engineer who did not write this and has not read the architecture doc today. Do not assume he knows Compose, SSE semantics, Room, or Kotlin coroutines — but do not condescend either. Explain the thing, not the language.

## Reach for the why

The reasoning lives in `docs/JARVIS_APP_ARCHITECTURE.md`, not in the code. Nearly every unobvious line here exists because a specific failure was reasoned through. **Find that reason and lead with it** — the code makes sense the moment the constraint does, and never before.

If a shape looks strange and you cannot find the reason, **say so.** An unexplained oddity is a finding, not a gap in his understanding.

## Shape

Lead with what it does in one sentence. Then the constraint that forced the design. Then the mechanics, in the order someone would meet them reading the code.

Show the code that matters and skip the code that doesn't. A file is not an explanation.

**Name what it costs.** Every design here accepted something — a lost message, a wiped read cursor, a stalled loop under load. He should finish knowing the bill, not just the feature.

## End with the question he will ask next

*What happens if the agent dies mid-turn? Why doesn't the client just retry? What breaks if I change this order?* Answer one. It is usually the thing the explanation exists for.
