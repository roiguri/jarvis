---
name: agent-code-review
description: Review the current branch against main. Thin general pass (correctness, tests, obvious risks) plus per-layer architecture conformance checklists (gateway, memory, runtime, heartbeat, observability) derived from docs/agent/architecture/ — the gateway section always runs; the others only when the diff touches their layer. Use before opening or merging a PR. Triggers on "review this branch", "code review", "is this ready to merge", "check gateway architecture".
---

# Code Review

Reviews everything on the current branch that is not yet on `main`, then reports
a checklist. The general pass is deliberately thin; the substantive part is the
per-layer architecture checklists, each enforcing the contract in its
`docs/agent/architecture/` doc. The **Gateway** section always runs (cheap greps,
security-ish boundary); the **Memory**, **Runtime**, **Heartbeat**, and
**Observability** sections run only when the diff touches their layer.

## Step 0 — Establish the diff and pick sections

```bash
BASE=$(git merge-base HEAD origin/main 2>/dev/null || git merge-base HEAD main)
git --no-pager diff --stat "$BASE"...HEAD
git --no-pager diff "$BASE"...HEAD
```

Review only files in that diff. If the diff is empty, say so and stop.

Then decide which conditional sections trigger, from the files in the diff:

| Section | Runs when the diff touches |
|---|---|
| Gateway (Step 2) | **always** |
| Memory (Step 3) | `tools/core/memory.py`, `prompts/`, prompt assembly in `agent.py` (`build_system_prompt` and its `_load_*` helpers), or any new hardcoded path literal under `/app/jarvis_memory` or `/app/jarvis_data` |
| Runtime (Step 4) | `tools/registry.py`, the graph/nodes in `agent.py` (`_llm_node`, `_tool_node`, `JarvisState`, `build_graph`), `tools/core/activate_skill.py`, or any added/changed `@tool_register` |
| Heartbeat (Step 5) | `heartbeat.py`, `heartbeat_state.py`, `tools/core/heartbeat.py`, or `prompts/heartbeat.md` |
| Observability (Step 6) | `observability/`, `scripts/trace.py`, or the telemetry hooks in `agent.py` (`record_*` call sites) |
| Behavioral Evals (Step 6b) | `agent/prompts/`, `SKILL.md`, tool docstrings in `agent/tools/`, or `MODEL` in `agent/config.py` / `agent/agent.py` |
| Docs in sync (Step 7) | **always** |

**Before judging any section's items, read its owning doc** — it is the source
of truth. If a rule below conflicts with the doc, the doc wins; flag the skill
as stale.

| Section | Source of truth |
|---|---|
| Gateway | [docs/agent/architecture/GATEWAY.md](../../../docs/agent/architecture/GATEWAY.md) |
| Memory | [docs/agent/architecture/MEMORY.md](../../../docs/agent/architecture/MEMORY.md) |
| Runtime | [docs/agent/architecture/RUNTIME.md](../../../docs/agent/architecture/RUNTIME.md) |
| Heartbeat | [docs/agent/architecture/HEARTBEAT.md](../../../docs/agent/architecture/HEARTBEAT.md) |
| Observability | [docs/agent/architecture/OBSERVABILITY.md](../../../docs/agent/architecture/OBSERVABILITY.md) |

## Step 1 — General pass (keep this short)

Only flag things that are clearly wrong or risky. Do not nitpick style.

- **Correctness**: logic errors, unhandled `None`/exceptions, async coroutines never awaited, blocking calls on the event loop.
- **Failure visibility**: an error that is logged and swallowed where a caller needs to know it failed (recurring class of bug in this repo — see Gateway item G7).
- **Tests/verification**: does the change include or describe how it was verified? Per CLAUDE.md, runtime changes need a restart + Telegram smoke test (the human runs this; just confirm the change names its verification).
- **Secrets**: no new code reads `/app/secrets/.env`; no secret values added to tracked files.

## Step 2 — Gateway Architecture checklist (always)

Mechanical checks **G1, G2, G4 (channel-agnostic confirmation & sync tools), and G6 (owner-env seam)** are enforced by CI (`cd agent && venv/bin/python scripts/ci/check_channel_agnostic.py && venv/bin/python scripts/ci/check_tool_contracts.py`). Confirm those scripts are green, then reason about the judgment items below. Report every item as ✅ pass, ⚠️ warning, or ❌ blocker.

### G3 — New channels are additive only

If the diff adds a channel, it must be a new dir `gateway/channels/<name>/` implementing
the `Channel` ABC, with **no edits** to `tools/`, `agent.py`, `heartbeat.py`, or
the `Channel`/`Confirmation`/`ConfirmationUI` ABCs in `gateway/base.py` /
`gateway/confirmation/base.py`. If those files changed to accommodate the new
channel, the abstraction leaked — ❌ blocker. ABC changes that are genuinely
channel-neutral (new optional method with a default) are ⚠️ — call it out.

### G5 — Outcome dispatch never imports the agent

Confirmation outcomes (confirm / cancel / fail / **expire** / **undelivered**)
must all route through `InMemoryConfirmationStore._deliver_outcome`, which calls
the host-injected `on_outcome`. The store must not call `ask_jarvis` or import
`agent`. Verify each new outcome path also calls `_deliver_outcome` (the expire
and prompt-failure paths are easy to miss — they were a real gap).

### G7 — Send failures propagate (no false delivery)

`Channel` send primitives must not log-and-swallow a terminal failure: a caller
that records a notification/log after a "successful" send would record a
delivery that never happened. After the HTML→plain fallback (or equivalent) also
fails, the error must `raise`. Inspect any changed `send`/`_send_*` method.

### G8 — Inbound / contract conventions

- `InboundMessage.thread_id` is `OWNER_THREAD_ID` (`"owner"`) for all owner
  traffic — the thread id names no channel; the origin travels as
  `InboundMessage.channel` → `CURRENT_CHANNEL`. A new per-channel thread id, or
  code deriving a channel from a thread prefix, is a ❌ blocker (orphans the
  shared checkpoint / resurrects the pre-spine coupling).
- `InboundMessage.attachments[]` carry the file's **bytes** (`data`) plus hints —
  `kind, mime_type, filename, source, origin_id` — and never a path. Channels never
  store files; core saves them in the file store (`files.attachments.save_attachments`)
  and the turn sees file records. A channel that writes files itself, an attachment
  carrying a path, or any media path / resolver / channel name appearing in `files/`,
  `tools/` or `agent.py`, is a ❌ blocker. A new channel must pass
  `tests/channels/test_attachment_contract.py`.
- The channel router calls one `on_message` handler and posts the returned reply
  itself; the handler does not send directly.
- A channel that cannot represent a media `kind` raises `NotImplementedError`
  rather than silently dropping it.

## Step 3 — Memory & Identity checklist (conditional)

Source of truth: [docs/agent/architecture/MEMORY.md](../../../docs/agent/architecture/MEMORY.md).

### M1 — Placement principle

New persistent state lands by **who mutates it**, never by topic:
agent-mutable markdown the agent reads back → `/app/jarvis_memory/`;
tool-opaque state (DBs, append-only logs, code-managed JSON) →
`/app/jarvis_data/<tool>/`; deploy-only prompt/rule content →
`/app/jarvis_code/agent/prompts/`; channel artifacts → that channel's gateway dir.
Check every new path literal in the diff against this table. Tool-opaque or
code-owned state placed inside `jarvis_memory/` (where `list_memory` surfaces
it and a stray write can corrupt it) is a ❌ blocker. The sole allowed
exception is `threads.sqlite*` (LangGraph owns the path; deny-listed).

### M2 — Sandbox integrity

Any change near `_get_safe_path` / `_canonical_name` / `_PROTECTED_FILES` in
`tools/core/memory.py` must preserve all of:

- `..` traversal and absolute-path escapes rejected;
- the sibling-prefix check (`startswith(MEMORY_DIR + os.sep)`, so
  `/app/jarvis_memory_evil/` is not "inside");
- protection guards compare the **canonical sandbox-relative name**, resolved
  *before* the check — a guard that compares the raw argument is bypassable via
  `./SOUL.md` and is a ❌ blocker;
- the `threads.sqlite*` deny-list.

Weakening any of these is a ❌ blocker.

### M3 — Protected-file matrix

Code must match MEMORY.md's table: delete blocked for `SOUL.md` / `USER.md` /
`MEMORY.md` / `HEARTBEAT.md`; `SOUL.md` write requires owner confirmation;
`HEARTBEAT.md` rejects direct `write_memory` entirely (`manage_heartbeat_task`
is the only write path). A diff that removes or loosens a row without a matching
doc change is a ❌ blocker.

### M4 — Prompt content is file-read and crash-safe

Anything newly injected into the system prompt is read per turn via
`load_or_blank` (or an equivalently `OSError`-safe reader that degrades to
blank) — a missing file must degrade the prompt, never crash a turn. No prompt
prose constants creep into code; identity/rules stay in their files. New
prompt-injected log slices must be bounded (time window + per-entry cap), not
whole-file reads of unbounded logs.

## Step 4 — Runtime & Registry checklist (conditional)

Source of truth: [docs/agent/architecture/RUNTIME.md](../../../docs/agent/architecture/RUNTIME.md).

### R1 — Skills are additive only

A new skill/sub-skill touches only its own `tools/<ns>/` dir (tools +
`SKILL.md`, and for a sub-skill the parent `__init__.py` import). **No edits**
to `agent.py` (graph, nodes, `JarvisState`), `tools/registry.py` internals,
`tools/core/activate_skill.py`, `main.py`, or `heartbeat.py`. If those changed
to accommodate the skill, the registry abstraction leaked — ❌ blocker.

### R2 — Destructive means confirmed

`scripts/ci/check_tool_contracts.py` enforces per-function that every
`@tool_register(..., destructive=True)` tool calls `request_confirmation_sync(...)`.
Review judgment here is whether any **unflagged** tool performs an irreversible
action and should be marked `destructive=True` + confirmed.

### R3 — Scope stays one code path

- No `if scope == ...` forks in the graph/node code — `user` and `heartbeat`
  share one graph; scope selects prompt content and per-tool binding only.
- Tool-surface restriction happens only via the registry's `scopes=` tuple
  (which can only **narrow**, never widen past activation).
- A tool that branches on the running scope internally (e.g.
  `manage_heartbeat_task` rejecting `create` on ticks) must read
  `turn_context.current_scope()` — **never a model-supplied argument**. A
  scope guard keyed off tool args is a ❌ blocker (the model can lie).

### R4 — Sentinel contract

Only `activate_skill`/`deactivate_skill` return state-mutating sentinel dicts
(`_activate`/`_deactivate`); every other tool returns a plain string (or a
value safely coerced to one) or a `files.model_input.ToolFiles` file result,
whose files must already be in the store (RUNTIME.md "File results"). A new tool returning a sentinel-shaped dict, or a
`_tool_node` change that lets other tools mutate state, is ⚠️ at minimum —
call it out and check the doc changed with it.

## Step 5 — Heartbeat checklist (conditional)

Source of truth: [docs/agent/architecture/HEARTBEAT.md](../../../docs/agent/architecture/HEARTBEAT.md).

### H1 — Fail directions preserved (asymmetric by design)

- **Read side fails open**: any error in the gate path (`parse_tasks`,
  `load_state`, `any_due`, the `run_heartbeat` gate call) must degrade to
  *running the model* — with the full task list if the due-set is unknown. A
  new `except` that returns "not due" or skips the tick silently kills the
  heartbeat — ❌ blocker. Malformed task lines degrade to always-due, never to
  a silently dropped task.
- **Gated tasks are the documented exception** (HEARTBEAT.md fail-directions
  table; TRIGGERS.md "Gates"): a task with `| gate:` never runs in the model,
  so a failing check retries next tick (nothing committed or stamped) and the
  owner is told after 3 failures in a row; on the fail-open path
  (`due_names=None`) gated tasks are skipped for that tick. A change that
  makes a gate failure *silent* (no retry, or no notice) is a ❌ blocker.
- **Write side fails loud**: `manage_heartbeat_task` rejects invalid input
  (name/cadence/window/duplicate) with a clear error and leaves the file
  untouched; the full candidate re-parses through the same parser the gate
  uses before anything reaches the confirmation prompt.

### H2 — Three files, three owners

- `HEARTBEAT.md` (definitions): written only via the validated
  `manage_heartbeat_task` → confirmation → atomic-writer path.
- `heartbeat/<task>.md` (notes): agent-owned narrative; **code never parses
  it** — a gate or runner that reads a notes file is a ❌ blocker.
- Machine stamps (`task_stamps` in `$JARVIS_ROOT/jarvis_data/triggers/triggers.json`)
  are fail-closed isolated from `agent/tools/` by `scripts/ci/check_tool_contracts.py`.

### H3 — Stamping semantics

Stamps advance **only** from the tick ack (`acted_tasks`) or, for a gated
task, from its gate completing (`heartbeat._run_gated` after
`triggers.gates.evaluate` returns True); **only** for tasks that were actually
due this tick; and use the **tick-start** time (turn duration must not shift
schedules). A scheduled wake never stamps. A change that stamps un-acted or
non-due tasks makes tasks silently stop firing — ❌ blocker. Missing ack →
warn, no stamp, task re-fires (the safe direction).

### H4 — Ack handling

- `heartbeat_respond` stays registered `scopes=("heartbeat",)` — a user turn
  must never see it.
- The runner reads only the **current turn's** ack (walk past the final
  HumanMessage; a stale ack from an earlier tick must never be picked up), and
  ack reading degrades to `None`, never raises into the tick.

## Step 6 — Observability checklist (conditional)

Source of truth: [docs/agent/architecture/OBSERVABILITY.md](../../../docs/agent/architecture/OBSERVABILITY.md).

### O1 — No PII in telemetry

Tool args are never stored in `telemetry.sqlite` (`tool_calls` table) — only `args_size`.
Tracebacks are store-only (the `ToolMessage` to the LLM stays the short
`Error: {e}` string) and truncated before write. A diff that starts recording
args or echoing tracebacks to the model is a ❌ blocker.

### O2 — Telemetry observes, never alters

Recorder failures must not crash or change a turn (record calls are wrapped /
best-effort), and no agent-loop behavior branches on telemetry state. The
agent never reads `observability/telemetry.sqlite` (app-only; not in
the tool surface). `turn_id` propagates via the `TURN_ID` ContextVar, not
through `JarvisState`.

### O3 — Schema & pricing discipline

New `telemetry.sqlite` columns are additive (`ALTER TABLE ... ADD COLUMN` with
safe defaults so existing DBs migrate forward cleanly); the schema section in
OBSERVABILITY.md changes in the same commit. If the configured model changes,
`MODEL_PRICES` gains the new entry — a missing entry silently zeros the USD
column (⚠️).

## Step 6b — Behavioral Evals (conditional: prompts / SKILL.md / tool docstrings / MODEL)

When the diff modifies system prompts (`agent/prompts/`), skill instructions (`SKILL.md`), tool docstrings in `agent/tools/`, or `MODEL`:

- Confirm the author ran the relevant behavioral eval suites against the real model (e.g., `cd agent && venv/bin/python -m evals.run --case 'user/*'` or the affected folder) and compared pass rates against `agent/evals/baseline.json`.
- If a behavioral change was made without running evals (or with an unexplained drop vs `baseline.json`), flag as ⚠️ warning and recommend running `evals.run` before merge.

## Step 7 — Docs in sync (always)

If the diff changes a contract that an architecture doc describes, that doc —
and `CLAUDE.md` where it summarizes the same thing — must change in the same
branch. Contract change without a doc change is ⚠️. Layer → doc:

- Gateway (ABC signatures, thread_id format, attachment shape, confirmation
  flow) → `GATEWAY.md`
- Placement/sandbox/protected files/prompt assembly → `MEMORY.md`
- Registry/scope/activation/skill block → `RUNTIME.md`
- Gate/grammar/ack/stamping/authoring → `HEARTBEAT.md`
- SQLite telemetry schema, turn_id, pricing → `OBSERVABILITY.md`

Check the reverse too: statements in a touched doc that the diff has just made
false (stale claims are worse than missing ones).

## Step 8 — Report

Output in this shape. Include only the sections that ran; list skipped
sections in one line each.

```
# Code Review — <branch> vs main  (<N> files, <base-sha>...HEAD)

## General
- <only real findings, or "no blocking issues">

## Gateway Architecture
G1 Import boundaries        ✅ / ⚠️ / ❌  — <one line>
G2 No reverse imports       ...
G3 Channels additive        ...
G4 Confirmation model       ...
G5 Outcome dispatch         ...
G6 Owner seam               ...
G7 Failure propagation      ...
G8 Inbound conventions      ...

## Memory & Identity            (or: skipped — no memory-layer files in diff)
M1 Placement principle      ...
M2 Sandbox integrity        ...
M3 Protected-file matrix    ...
M4 Prompt crash-safety      ...

## Runtime & Registry           (or: skipped — no runtime-layer files in diff)
R1 Skills additive          ...
R2 Destructive confirmed    ...
R3 Scope one code path      ...
R4 Sentinel contract        ...

## Heartbeat                    (or: skipped — no heartbeat files in diff)
H1 Fail directions          ...
H2 Three owners             ...
H3 Stamping semantics       ...
H4 Ack handling             ...

## Observability                (or: skipped — no observability files in diff)
O1 No PII in telemetry      ...
O2 Observes, never alters   ...
O3 Schema & pricing         ...

## Docs in sync
✅ / ⚠️ — <one line per contract-vs-doc mismatch, both directions>

## Verdict
<MERGEABLE | CHANGES REQUESTED> — <blocker count> blockers, <warn count> warnings.
<If blockers: the specific file:line and the minimal fix for each.>
```

Be concrete: cite `file:line`. Do not propose code edits unless asked — this
skill reviews, it does not modify. End after the report.
