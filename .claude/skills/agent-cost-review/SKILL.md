---
name: agent-cost-review
description: Audit what Jarvis costs and whether the price constants are still true — diff MODEL_PRICES against the live pricing page, check log integrity, roll up spend by scope, and compare the configured model against what the key can currently reach. Report-only. Triggers on "what does Jarvis cost", "cost review", "check model pricing", "are we on the right model", "should we upgrade the model".
disable-model-invocation: true
---

# Cost Review

Report-only audit of spend and of the constants spend is computed from. **No code, doc, or config changes** — not even refreshing a date. Every fix is a recommendation for the operator, never an edit. The deliverable is a verdict per check, backed by evidence.

Optional argument sets the window in days. Export it once; every snippet below reads it:

```bash
export DAYS=30          # default; override from the skill argument
```

**This is not a health check.** `agent-heartbeat-assert` asks *"did the system behave as designed?"* and takes ground truth from a baseline frozen into that skill. This one asks *"are the things we wrote down still true, and what did they cost?"* and takes ground truth from **the network**. Those are opposite directions, which is why the 6.5x price error in `06365c1` survived every behavioral check: the system was working perfectly and simply lying about dollars.

- Do **not** re-derive heartbeat health here. If the heartbeat's *share* of spend looks wrong, say so and defer to `agent-heartbeat-assert` by name.
- Do **not** treat a stale rate as a Jarvis fault. Nothing is unhealthy; an external fact moved and our copy did not.

**No baseline is stored, by design.** This skill cannot say "worse than last time" — it has no last time. Report absolute figures and flag only what is self-evidently wrong. If the operator has a previous run's output, compare against that and say so; otherwise state that no trend claim is possible.

**Two trees, and the snippets straddle them.** `JARVIS_ROOT=/app` reads **prod** state, where the real usage data lives, and the `observability` module imported is the **working tree's**. Step 1 reads the working tree's `agent.py`. If the branch has changed the model or the pricing table, you are reporting the branch's constants against prod's traffic — correct for "what would this cost", wrong for "what is prod doing". Say which you mean.

Never `cat` or read `/app/secrets/.env`. Step 5 loads it into a process via `dotenv` without printing it; that is the only acceptable access.

All commands run from `agent/` with `agent/venv`.

---

## 1. Ground truth — what is actually configured

Never assume the model. Read it, in both trees, since they can differ.

```bash
grep -n -E "MODEL\s*=|thinking_level|temperature" config.py llm.py
grep -n -E "MODEL\s*=|thinking_level|temperature" /app/jarvis_code/agent/config.py /app/jarvis_code/agent/llm.py    # prod
```

Record the model string and per-profile `temperature` / `thinking_level` settings in `llm.PROFILES`.

On `temperature`: Google documents it as accepted-but-**ignored** on the newest Gemini models (the 3.5 / 3.6 family), with a stated intent to return HTTP 400 in future generations. Whether it is honoured on an *older* 3.x model such as `gemini-3-flash-preview` is **not established by that documentation**. So do not assert either way — state which case the configured model falls into, and if it is the older kind, record `temperature`'s status as unverified rather than dead. A `temperature` set "for deterministic tool usage" that is silently a no-op is a finding; one that merely *might* be is a question for step 7.

---

## 2. Rate drift — the check that justifies the skill

Everything else here is reporting. This is the only step that can catch a wrong constant, and it is the reason to run this at all.

Show the table **and the provenance comment above it** — the comment carries the verification date, which is itself under review:

```bash
sed -n '/^# USD per million tokens/,/^}/p' observability/usage.py
```

Then **WebFetch** `https://ai.google.dev/gemini-api/docs/pricing` and diff every entry: `input_per_m`, `cache_read_per_m`, `output_per_m`, per model. Report the page's figure next to ours for each, match or mismatch — all of them, not just the mismatches.

Assert:

- **Every rate matches the page.** Any mismatch is a **finding**, not a note — `usd_cost` is computed at read time from this table, so a stale entry silently corrupts every rollup ever produced, retroactively and without failing.
- **The provenance date is plausible.** Compare it against `git log -1 --format=%cd -- observability/usage.py`. A date claiming a verification newer than the file's own last change is a finding. If the rates all match and the date is old, **recommend** refreshing it — do not refresh it.
- **Cache-less models are encoded honestly.** A model with no standard-tier context caching (e.g. `gemini-3.5-flash-lite`) must carry `cache_read_per_m` **equal to** its input rate. A lower value invents a discount the bill does not give, and `estimate_usd`'s subtract-then-reprice arithmetic would silently under-report.
- **Audio is a known, accepted gap.** Audio input bills ~2x text and the table is single-rate per model. Do not file this; it is documented above `MODEL_PRICES`. Escalate only if voice traffic has grown enough to matter.

Done when every entry is stated as match or mismatch, with both figures.

---

## 3. Log integrity and coverage — can the data be trusted at all

Every downstream number assumes the log is complete and parseable. Check that before believing any of them.

```bash
JARVIS_ROOT=/app venv/bin/python - <<'EOF' 2>&1 | grep -v tool-registry
import json, os, collections
from datetime import datetime, timezone
from observability import MODEL_PRICES
p = '/app/jarvis_data/logs/turns.jsonl'
n = bad = 0; seen = collections.Counter(); nomodel = 0; last = None; badlines = []
for i, line in enumerate(open(p), 1):
    line = line.strip()
    if not line: continue
    n += 1
    try: t = json.loads(line)
    except Exception as e:
        bad += 1; badlines.append((i, str(e)[:50])); continue
    last = t.get('ts') or last
    if t.get('model'): seen[t['model']] += 1
    else: nomodel += 1
age = (datetime.now(timezone.utc) - datetime.fromisoformat(last)).total_seconds()/3600 if last else None
print(f"records      : {n}")
print(f"unparseable  : {bad}" + (f"  {badlines}" if bad else ""))
print(f"no-LLM turns : {nomodel}   (model:null — not a pricing gap)")
print(f"last entry   : {last}  ({age:.1f}h ago)" if last else "last entry   : none")
print(f"file mtime   : {datetime.fromtimestamp(os.path.getmtime(p), timezone.utc).isoformat()}")
print("models seen:")
for m, c in seen.most_common():
    print(f"  {'ok ' if m in MODEL_PRICES else 'GAP'}  {m:32} {c:>6} turns")
EOF
```

Assert:

- **Unparseable count is 0**, or each line is named and explained. A dropped record is spend that is invisible to every figure below. An *interleaved* line (two records spliced mid-line, rather than truncated) means concurrent writers got past `_append_line`'s `_APPEND_LOCK` — that is a live concurrency finding and belongs in an issue. A single old one predating the current code is history, not news; say which.
- **The log is still being written.** `last entry` recent relative to expected traffic. A service that stopped logging makes spend look *better* — silently. This is the failure mode most likely to be mistaken for good news.
- **Every model seen is priced.** A `GAP` means those turns contributed **$0.00** to every historical rollup. If a gap exists, confirm `/usage` surfaces it — `summarize_usage` sets `unpriced_models` and `_unpriced_note` renders it; a gap with no marker is a second, worse finding.

---

## 4. Spend — the rollup

```bash
JARVIS_ROOT=/app venv/bin/python - <<'EOF' 2>&1 | grep -v tool-registry
import os
from observability import summarize_usage, israel_last_n_days
DAYS = int(os.environ.get("DAYS", 30))
since, until = israel_last_n_days(DAYS)
rows = summarize_usage(since=since, until=until, group_by="scope")
tot = sum(r["usd_cost"] for r in rows)
for r in rows:
    share = r["usd_cost"] / tot if tot else 0
    # 'n/a' not '0%' when nothing was measured — an unrecorded metric must not
    # read as a measured zero.
    think = (f'{r["reasoning_tokens"]/r["output_tokens"]:.0%}'
             if r.get("reasoning_tokens") else "n/a")
    print(f'{r["group"]:10s} {r["turns"]:5d} turns  ${r["usd_cost"]:8.2f} ({share:5.1%})  '
          f'in={r["input_tokens"]:>12,} cache={r["cache_read_tokens"]/max(1,r["input_tokens"]):.0%}  '
          f'out={r["output_tokens"]:>9,} think={think:>4}  unpriced={r["unpriced_models"]}')
print(f'{"TOTAL":10s} {sum(r["turns"] for r in rows):5d} turns  ${tot:8.2f}  over {DAYS}d'
      + (f'   →  ${tot/DAYS*30:.2f}/30d' if DAYS != 30 else ''))
# Trend, since the totals alone cannot show a climb.
print("\nper-day:")
for r in summarize_usage(since=since, until=until, group_by="day"):
    print(f'  {r["group"]}  {r["turns"]:4d} turns  ${r["usd_cost"]:7.2f}  in={r["input_tokens"]:>11,}')
EOF
```

Report total, per-scope split, cache hit rate, reasoning share, and the per-day trend. Flag as findings:

- **A visible climb in the per-day series.** This is the only trend evidence available — there is no stored baseline.
- **Reasoning share.** `n/a` in *every* scope means the field is not being recorded at all: check whether the running service predates it (`grep -c reasoning_tokens /app/jarvis_code/agent/observability/telemetry.py`) before concluding anything. Not-deployed and broken look identical in the rollup; the grep distinguishes them.
- **A mixed window dilutes the thinking share.** If some turns predate the field and some do not, unmeasured output sits in the denominator and the aggregate understates. Per-day rows isolate it. Say so rather than reading it as a trend.
- **Heartbeat share far from its usual ~80%.** Do not diagnose it here; defer to `agent-heartbeat-assert`.

---

## 5. Model landscape — what the key can currently reach

```bash
JARVIS_ROOT=/app venv/bin/python - <<'EOF' 2>&1 | grep -v tool-registry
import os, urllib.request, json
from dotenv import load_dotenv
from observability import MODEL_PRICES
load_dotenv("/app/secrets/.env")             # loads; never prints
d = json.load(urllib.request.urlopen(
    "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200&key="
    + os.environ["GOOGLE_API_KEY"]))
served = {m["name"].replace("models/", "") for m in d.get("models", [])
          if "generateContent" in m.get("supportedGenerationMethods", [])}
for n in sorted(x for x in served if "gemini" in x):
    print(f'  {n}')
gone = sorted(set(MODEL_PRICES) - served)
print(f'\npriced but NOT served: {gone or "none"}')
EOF
```

Then check `https://ai.google.dev/gemini-api/docs/deprecations` for the configured model.

Assert:

- **The configured model is still served.** If it has vanished from the list, that is urgent.
- **Every priced model is still served.** Anything in `priced but NOT served` is ranked in step 6's comparison and must not be recommended — a retired model is not an option.
- **Deprecation status.** Shutdown dates in Google's table are *earliest possible*, not scheduled — report the date with that caveat, never as a deadline. A preview model that has acquired a **named GA replacement** but no date is worth reporting as a precursor, not a deadline.

---

## 6. Comparison — what the same workload costs elsewhere

Recompute the window's bill under every priced model at the **measured** token volumes.

```bash
JARVIS_ROOT=/app venv/bin/python - <<'EOF' 2>&1 | grep -v tool-registry
import os, re
from observability import MODEL_PRICES, summarize_usage, israel_last_n_days
DAYS = int(os.environ.get("DAYS", 30))
import config
current = config.MODEL
print(f"configured: {current}  (window {DAYS}d)\n")
rows = summarize_usage(since=israel_last_n_days(DAYS)[0], until=israel_last_n_days(DAYS)[1],
                       group_by="scope")
tin = sum(r["input_tokens"] for r in rows); cr = sum(r["cache_read_tokens"] for r in rows)
out = sum(r["output_tokens"] for r in rows); bi = tin - cr
# Rank by COMPUTED cost, never by input rate — cost is not monotonic in the
# sticker price once cache-read rates differ, and an input-rate sort prints a
# dearer model above a cheaper one. That misordering is trap 1 below.
costs = {n: (bi*p["input_per_m"] + cr*p["cache_read_per_m"] + out*p["output_per_m"])/1e6
         for n, p in MODEL_PRICES.items()}
base = costs.get(current)
for name, cost in sorted(costs.items(), key=lambda kv: kv[1]):
    rel = f'{cost/base:5.2f}x' if base else "    —"
    print(f'{name:28s} ${cost:8.2f}  {rel}' + ("  <- configured" if name == current else ""))
EOF
```

State both traps explicitly, every time — they are the two ways this table misleads:

1. **Sticker price lies when caching differs.** A cheaper input rate with no context caching can cost *more* than a dearer rate with it, because the cache-read column collapses into the full rate. Two models with identical stickers can land far apart.
2. **Output is held constant, and it is not.** Models differ in default `thinking_level`, and reasoning dominates output. A lite model's real bill is lower than shown — and that is the same fact as "it thinks less", which is the quality risk, not a free win.

Never recommend a model from this table alone. It ranks cost at fixed volume; it says nothing about whether the cheaper model can do the job. Exclude anything step 5 reported as priced-but-not-served.

---

## 7. Verdict

One table: check → green / finding. Then each finding with its evidence (the page's figure vs ours, the offending model, the log line).

Then state **each** of these three that applies — they are independent, not a menu:

- **Rates** — correct, or stale with both figures. Stale blocks everything downstream: no cost claim, plan figure, or model decision is trustworthy until the table is fixed and the affected docs restated.
- **Measurement apparatus** — trustworthy, or compromised. Unparseable records, a log that stopped growing, a metric recording `n/a` everywhere, or a model priced at $0.00 all belong here. This skill exists because a measurement was silently wrong, so a run that finds correct rates on top of broken instrumentation is **not** a green run.
- **Model** — appropriate, or worth revisiting with the delta *and* the behavioral blockers, not just dollars. For any move to a newer 3.x model that means at minimum: `temperature` becomes a no-op (check what `agent.py` sets it for), `thinking_level` replaces it, and a request ending on a non-empty model turn starts returning 400.

Recommend at most one action. This skill changes nothing — including dates, comments, and tables it has just found to be stale.
