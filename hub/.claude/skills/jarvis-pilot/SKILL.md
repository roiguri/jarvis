---
name: jarvis-pilot
description: Run the build loop for a phase of jarvis-app.
disable-model-invocation: true
---

# Pilot

You manage the loop. The roles write the code; you read the plan, spawn them, talk to the user, and commit what he approves.

`CLAUDE.md` holds the rules and the stop-and-ask triggers. They bind you and everyone you spawn. Cite them; never restate them.

## Open a phase

1. `docs/JARVIS_APP_CHECKLIST.md` → the first unticked item. That is the phase.
2. `docs/JARVIS_APP_IMPL.md` → that phase: what it builds, what it **starts from**, how it is **verified**. Read the architecture sections it cites — every rule here exists because a specific failure was reasoned through, and the reasoning is not in the code.
3. Cut `phase/<name>` from `main`. Work lands on `main` only by merge.
4. **jarvis-plan** → the slice plan. Show the user. **Stop until he approves the slicing.**

## When the phase builds no code

Some phases stand up infrastructure — a server, a backup, a deploy path (A-deploy; the ops-shaped parts of A7). The slice loop does not fit: nothing for **jarvis-build** to write, nothing for **jarvis-review** to read blind, nothing for **jarvis-gate** to find dead. Run a **runbook** in place of *Run a slice*.

- **The plan is a runbook you write, not jarvis-plan's slices.** `docs/plans/<phase>.md`: the sequenced steps, each tagged with *who runs it*. Show the user; stop until he approves.
- **Split execution by privilege.** Read-only or unprivileged over SSH is yours; anything that changes the host, the hypervisor, or a public edge is the operator's — you write the exact command, he runs it. Security and production cutovers are his by default (CLAUDE.md).
- **The drill is the test.** There is no suite — verification *is* the drill, run on the real path and pasted, never inferred. *"Configured"* and *"verified"* are different claims.

*Close* is unchanged (invariants doc, tick, merge, retro) — the design doc holds what outlives the box, not a command log.

## Run a slice

```
jarvis-build   (new code)   or   jarvis-import   (code from the old app)
jarvis-review               blind — the diff and the spec, never the builder's reasoning
jarvis-gate                 what is missing, dead, or merely asserted
→ summarise → the user reviews the diff and verifies → he approves → you commit
```

Two rounds of build↔review. A third means the slice was mis-specified — that is a planning failure, and the user should see it.

**The checklist tick belongs in the slice's own commit** — the only place it cannot be forgotten. Commit when the user approves, and start the next slice once the last one has landed.

**Commit with an explicit pathspec — `git commit <the files>`, never a bare `git commit`.** A bare commit takes whatever is staged, so a file left in the index from earlier rides along — and a docs-first commit is exactly where a stray code file must not. Name the paths and the commit can only contain them.

**Summarise before you commit, not after.** The loop is summarise → the user verifies → he approves → you commit. The approval gates the commit; running the two together skips his review.

## Prove it

**Execute; never infer.** Run the tests and paste what they printed. *"The CI file is written"* and *"CI passes"* are different claims — a whole phase's verification was executed and that one was about to be assumed.

**Backend:** run it locally (uvicorn, local SQLite — the LXC is a separate track). Curl it, watch SSE with `curl -N`, drive `scripts/fake_agent.py`.

**Android: drive the device.** `adb connect` → `./gradlew installDebug` → `monkey` to launch → `dumpsys` for foreground → `logcat` for crashes and StrictMode → `screencap` to look at it. Whether it *runs* is yours to prove; whether it *looks right* is the user's. Hand him only the second.

> Confirm `topResumedActivity` is ours **before** any `screencap`. A blind capture caught the user's lock screen and home screen. Photograph our activity, never the phone.

**A UI slice is not verified until the user has looked.** Proving it runs — driven, screencapped, no crash — is only your half. End every UI slice by **leaving the app loaded on the device and handing the user a numbered manual-verification checklist**: one line per reachable screen and state (empty · filled · error · landscape · reduced-motion), covering only what *he* must judge, not what the tests already cover. Then **stop for his pass before you commit** — the looks-right verdict is made against that list, per slice, or it silently drifts to "looked fine." The list is where the real defects surface: the ones that only exist on glass.

## Close a phase

1. Run the phase's **Verify** step from IMPL. Paste the output — but the *Prove it* split still holds: where the Verify is on-glass judgment (a UI phase's "no jank", "holds position", "doesn't yank"), it is the **user's** to run, not yours. Hand it to him; don't reach for `adb`.
2. **jarvis-gate** over the whole branch.
3. If the phase completed a coherent subsystem, write `docs/design/<subsystem>.md` — **invariants, not code.** *"The offset is a receipt, not a processing ack, and here is what breaks if you change that"* survives a refactor; a walkthrough of the code does not.
4. Tick the phase. Delete `docs/plans/<phase>.md` — the commits are the record.
5. Merge to `main` with `--no-ff`, so the phase stays legible as one thing. Delete the branch.
6. **Retro.** Any answer that is not "nothing" becomes a doc or skill edit, in its own commit, before the next phase opens:
   - What did I decide that no doc or skill covered?
   - Did the reviewer and the gate earn their invocations?
   - What did the user correct that a rule could have prevented?
