---
name: agent-heartbeat-assert
description: Assert the heartbeat is healthy — tick phase on the hourly lattice, agent behavior in the journal, heartbeat file hygiene, per-task window margin, and per-tick token/tool profile against the gating baseline. Report-only. For spend, price-table drift, or model choice, use agent-cost-review instead.
disable-model-invocation: true
---

# Heartbeat Assert

Report-only sweep of the heartbeat system: no code, prompt, or memory-file changes. The deliverable is a verdict — **green** or a named failure — per check, backed by the evidence lines.

An optional argument sets the window start (e.g. `2026-07-15` or `2026-07-15 06:00`, UTC). Default window: the last 48 hours.

All timestamps in the journal, `state.json`, and `turns.jsonl` are **UTC**; task `due:` windows and tick summaries are **Israel time (UTC+3)**. Convert before judging whether a tick was in-window — a "night" tick at 20:12 UTC is 23:12 in Israel.

Ticks fire on a fixed lattice: **minute 0 of every hour, UTC**, independent of when the service last restarted (`CronTrigger` in `main.py`). Several checks below assert against that lattice rather than re-deriving the phase per run.

## 0. Lattice — the tick phase

```bash
journalctl -u jarvis --since "<WINDOW_START>" --no-pager -q |
  grep -E "Heartbeat: (due tasks|nothing due)" |
  sed -E 's/^[A-Za-z]+ [0-9]+ ([0-9]{2}:[0-9]{2}:[0-9]{2}).*/\1/' | sort | uniq -c
```

Assert:

- **Every tick lands at `HH:00:0x`.** A tick at any other minute means the fixed-phase trigger regressed — an interval trigger reintroduced, a bad merge, a revert. This is the single cheapest regression check in this skill; a phase that tracks the last restart is the bug in issue #37, where a restart could silently cost a daily task its run.
- **No missing hours.** Every hour in the window has exactly one tick. A gap is real downtime or a tick dropped by the 60s misfire bound — not, as it once was, an artifact of the phase moving. (Journal timestamps are host-local; convert if that is not UTC.)
- **Stamps sit on the lattice too** — see §2.

Done when the phase is stated as a single value (`:00`) and every gap is accounted for.

## 1. Behavior — journal

```bash
journalctl -u jarvis --since "<WINDOW_START>" --no-pager -q |
  grep -E "Heartbeat: (due tasks|nothing due|ack |no heartbeat_respond|sending message|nothing to send|agent turn (timed|failed))" |
  sed -E 's/^([A-Za-z]+ [0-9]+ [0-9:]+).*Heartbeat: /\1  /'
journalctl -u jarvis --since "<WINDOW_START>" --no-pager -q | grep -cE "WARNING|ERROR"
```

Assert, reading the tick lines against `/app/jarvis_memory/HEARTBEAT.md`:

- **Gate honesty** — every `due tasks:` list contains only tasks whose `due:` window is open at that tick (Israel time) AND whose cadence has elapsed, where elapsed means **either** `now − last_run ≥ cadence − 60s` **or**, for cadences longer than one hour, the same comparison with both ends floored to the hour. The floored fallback rescues stamps that landed off-lattice, so a 24h task legitimately going due at 23h01m raw is **not** a finding — check the floored figure before calling it one. It does not apply to `every 1h` tasks, which are due from the raw comparison at every tick. Overnight ticks with nothing due show `nothing due — skipping model turn`.
- **Ack discipline** — every model turn has an `ack acted_tasks=` line; `acted_tasks` ⊆ that tick's due list; a task whose body said "not its moment" (wrong day, `target_date` not today) is absent from `acted_tasks` and re-offered next tick.
- **Delivery** — every delivery decision line ends in `(ack)`. `notify=True` ⇔ `sending message to user`. A `(reply-text fallback)` line is a finding even when the message content was right — it means an ack went missing (issue #27 tracks retiring the fallback; its removal is gated on this staying at zero).
- **Zero tolerance lines** — `no heartbeat_respond call`, `ack named non-due task(s)`, `agent turn timed out`, `agent turn failed`, and the WARNING/ERROR count all come back zero, or each instance is explained.

Done when every tick in the window is classified: skip, clean silent turn, clean notifying turn, or a named anomaly.

## 2. Files — hygiene and stamps

```bash
grep -rn "last_run" /app/jarvis_memory/heartbeat/          # expect no output
cat /app/jarvis_data/heartbeat/state.json
cd agent && JARVIS_ROOT=/app venv/bin/python3 -c "
import heartbeat_state
for t in heartbeat_state.parse_tasks():
    print(f'{t.name:28} cadence={t.cadence} window={bool(t.window)}')"
```

`JARVIS_ROOT` is required — every state path derives from it and `config.py` refuses to guess.

Assert:

- **Notes hygiene** — zero `last_run` matches in `heartbeat/*.md`. Run timestamps are code-owned; a reappeared line names its task, and the notes file's content dates when it was written.
- **Stamps** — every task acted on during the window has a `state.json` stamp equal to that tick's *start* time (matches the journal's `due tasks:` line timestamp, not the ack's). Tasks that never fired in-window keep their old stamp.
- **Stamps on the lattice** — every stamp reads `HH:00:0x`. An off-lattice stamp is either a leftover predating the fixed-phase trigger (harmless; the floored comparison absorbs it, and it self-corrects the next time the task fires) or a tick that fired late. Two or more off-lattice stamps written *during* the window is a finding — pair it with §0.
- **Task list parses** — every task prints with a cadence and `window=True`. A task missing either is being treated as always-due (fail-open) and needs a header fix via `manage_heartbeat_task`.
- **Notes content moved** — for one task that acted in the window, read its `heartbeat/*.md` and confirm the narrative state (target dates, schedules) was refreshed.

Done when all five hold or each deviation names its task and tick.

## 2b. Window margin — how much slack each task has

A task that fires on the **last** tick inside its window has no spare tick. Anything that shifts the tick or the window by an hour — a DST transition, a dropped tick, an off-lattice stamp — costs that task its run, silently. This is the shape of issue #37, and this check is the standing early warning for it.

```bash
cd agent && JARVIS_ROOT=/app venv/bin/python3 - <<'EOF'
import heartbeat_state as hs, datetime as dt
state = hs.load_state()["last_run"]
DAY = dt.timedelta(hours=24)
for t in hs.parse_tasks():
    raw = state.get(t.name)
    if not t.window or not t.cadence:
        print(f"{t.name:28} (no window or no cadence — always due)"); continue
    if not raw:
        print(f"{t.name:28} never run — margin unknown until it first fires"); continue
    tick = dt.datetime.fromisoformat(raw).astimezone(dt.timezone.utc).replace(minute=0, second=0, microsecond=0)
    left = 0
    while left < 24 and t.window.is_open(tick + dt.timedelta(hours=left + 1)):
        left += 1
    once = t.cadence >= DAY          # fires at most once per window occurrence
    flag = "  <-- AT RISK: fires on the last tick of its window" if (once and left == 0) else ""
    print(f"{t.name:28} cadence={str(t.cadence):15} fired {tick:%a %H:%M}Z  ticks left: {left}{flag}")
EOF
```

Assert:

- **No task with a cadence of a day or more sits at `ticks left: 0`.** Such a task fires at the last tick its window offers, and its stamp then perpetuates that position — the next occurrence starts one cadence later, so the earlier ticks read short and it lands on the last tick again. It works until something moves by an hour, then it just stops happening. Remedy is to widen the `due:` window via `manage_heartbeat_task`, not to touch the gate.
- **Hourly tasks at `0` are not findings.** A cadence shorter than the window means the task fires repeatedly within it; being at the end is where it naturally finishes.
- **A task exposed by construction** is one whose cadence equals its window's recurrence — `every 24h` with a daily window, `every 7d` with a weekly one. Those tie at the threshold every occurrence and drift onto the last tick. `every 24h` with a *weekly* window is not exposed: ~168h against a 24h threshold clears by 7×, so it fires at the first tick at any phase. Judge by cadence-vs-recurrence, not by the word "weekly" in the task name.

Done when every task is listed with its margin and each `AT RISK` line is either remedied or accepted with a reason.

## 3. Usage — scorecard vs baseline

Heartbeat-scoped regression detection against the frozen gating baseline below — *not* a cost check. Dollars, `MODEL_PRICES` drift, and model choice belong to `agent-cost-review`; if spend looks wrong but the per-tick profile here is green, that is its finding, not this one.

```bash
python3 - <<'EOF'
import json, collections
days = collections.defaultdict(lambda: dict(turns=0, input=0, noact=0))
for line in open('/app/jarvis_data/logs/turns.jsonl'):
    try: t = json.loads(line)
    except Exception: continue
    if t.get('scope') != 'heartbeat': continue
    b = days[t.get('ts','')[:10]]
    b['turns'] += 1; b['input'] += t.get('input_tokens',0) or 0
    b['noact'] += bool(t.get('no_action'))
for d in sorted(days)[-10:]:
    b = days[d]
    print(f"{d}  turns={b['turns']:>3}  input={b['input']:>10,}  avg={b['input']//max(b['turns'],1):>7,}  no_action={b['noact']}")
EOF
```

Baseline (pre-gating, 14 days to 2026-07-09) — the single reference for comparisons:

| metric | baseline | post-gating reference (07-11..13) |
|---|---|---|
| model turns/day | 23.9 (every tick) | ~16 |
| input tokens/day | 1.61M | ~1.3M |
| avg input/turn | 67.3k | 73–80k (higher is expected: fewer, heavier turns) |

Assert:

- **Call count holds** — full days in the window stay well under 24 turns/day (~16 with the current task windows; recompute expectations if HEARTBEAT.md windows changed). The day the fixed-phase trigger first deployed may show a one-turn blip as stamps settle onto the lattice; that is the changeover, not a regression.
- **Input/day** at or below the post-gating reference. Avg input/turn drifting past ~100k is a finding: name the likely driver (heavy chat day injected into ticks, thread history bloat) — that is WS2/WS3 territory (`docs/plans/CONTEXT_HANDLING_PLAN.md`), not a gating regression.
- **no_action coherence** — `no_action` count per day ≈ turns minus the journal's `sending message` count for that day.

Done when the table is printed and each of the three holds or is explained.

## 3b. Tool-call profile — ceremony vs the work

`turns.jsonl` alone cannot see *which* tools a tick spends its round-trips on. Join `tool_calls.jsonl` to catch ceremony — round-trips fetching context the prompt already holds — before it shows up as a token regression in §3.

```bash
python3 - <<'EOF'
import json, collections
scope = {}
for line in open('/app/jarvis_data/logs/turns.jsonl'):
    try: t = json.loads(line)
    except Exception: continue
    scope[t.get('turn_id')] = t.get('scope')
ticks, tools = set(), collections.Counter()
for line in open('/app/jarvis_data/logs/tool_calls.jsonl'):
    try: c = json.loads(line)
    except Exception: continue
    ts = c.get('ts','') or c.get('timestamp','')
    if ts < "<WINDOW_START>": continue          # UTC; ISO-8601 string compare
    if scope.get(c.get('turn_id')) != 'heartbeat': continue
    ticks.add(c.get('turn_id'))
    tools[c.get('tool') or c.get('name')] += 1
n = max(len(ticks), 1)
print(f"heartbeat ticks in window: {len(ticks)}")
for name, tot in tools.most_common():
    print(f"  {name:32} {tot:>4}  ({tot/n:.2f}/tick)")
EOF
```

Baseline per-tick (pre-Phase-1, `TESTING_AND_FEEDBACK_LOOP_PLAN.md` §0.7): `read_memory` 3.1, `write_memory` 2.3, `get_chat_history` 0.95, `fetch_upcoming_arbox_classes` 1.0.

Assert:

- **`get_chat_history` → ~0.** This is the Phase-1a verification and it **gates slice 0 (the merge) of `STAGING_AND_DEPLOY.md`.** The docstring fix (`0191dc4`) deployed 2026-07-21 06:11 UTC; measure only ticks after that stamp. The instruction removal (`a8e1b70`, 07-20) left it at ~0.7/tick because the driver was `get_chat_history`'s own docstring, not the prompt — so a *non-zero* rate here means the docstring fix did not take, not imitation. If it holds at ~0 across a full day of ticks, this check is green.
- **No ceremony creep** — `read_memory`/`write_memory` per tick at or below baseline. A climb is the notes-injection / hourly-daily-log work (Phase 1b/1c) still unshipped, not a regression — name it, don't fail it.
- **One real-work call/tick** — `fetch_upcoming_arbox_classes` ≈ 1.0 on ticks that run it; the rest is bookkeeping (§0.7's finding).

Done when the profile is printed and `get_chat_history/tick` is stated against the ~0 criterion with its measurement window.

## 4. Verdict

One table: check → green/finding, then the findings each with evidence (journal line or file path), then anything to watch before the next assert (first firing of a not-yet-exercised task, an approaching window change, a pending restart). Recommend at most one action; this skill itself changes nothing.
