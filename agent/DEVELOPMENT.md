# Jarvis Agent — Operational & Development Runbook

Operational and local-development runbook for `agent/`: configuration notes, systemd tuning, firewall posture, local testing/evals, and security invariants.

- **Architecture deep-dives** (gateway, memory, runtime, heartbeat, triggers, observability) → [`docs/agent/architecture/`](../docs/agent/architecture/)
- **Deployment, rollback & backup scripts** → [`docs/agent/DEPLOY.md`](../docs/agent/DEPLOY.md)
- **Repo layout, placement principle & "Where to add X"** → [`CLAUDE.md`](CLAUDE.md)

---

## Configuration

All secrets live in `/app/secrets/.env` (outside the repo root, never committed). **Never read `/app/secrets/.env`.**

The canonical list of every environment variable — checked against live instances by `scripts/check_env.sh` — lives in **[`.env.example`](.env.example)**.

### Integration Setup Notes

- **Sonarr / Radarr / Prowlarr / Jellyseerr:** API keys are under **Settings → General → API Key** in each web UI.
- **Trakt (`media/trakt` sub-skill):** App Client ID in `.env` (PKCE — no client secret), plus one-time OAuth (`python -m tools.media.trakt._auth`) storing rotating tokens under `jarvis_data/trakt_tokens.json` — see [`tools/media/trakt/SETUP.md`](tools/media/trakt/SETUP.md).
- **Tavily (`web` skill):** Free "Researcher" plan at https://app.tavily.com (1,000 credits/month shared across endpoints: 1 credit per `web_search`, 1 credit per 5 URLs for `fetch_url`). On quota exhaustion, `web_search` falls back to model knowledge and `fetch_url` reports that it could not read the page rather than guessing.
- **GitHub (`github` skill):** Classic Personal Access Token (**Settings → Developer settings → Tokens (classic)**) with `repo` scope. Without `GITHUB_TOKEN`, tools return a graceful "not configured" message; reads are autonomous and writes require owner confirmation.
- **Google Health (Pixel Watch):** Full OAuth setup (GCP project, External consent published to *In production*, Desktop client, refresh-token minting, sanity check) lives in [`tools/google_health/SETUP.md`](tools/google_health/SETUP.md). Missing vars degrade gracefully; revoked tokens return an actionable re-auth message.
- **Google Places (`travel` skill):** See the billing/quota notes in [`.env.example`](.env.example).

### Runtime Settings in Code

Non-secret runtime settings live in source rather than `.env`:

- [`config.py`](config.py) — `JARVIS_ROOT` path derivation (`MEMORY_DIR`, `DATA_DIR`, `FILES_DIR`, `ENV_FILE`), model selection (`MODEL`, `BACKGROUND_MODEL`), and opt-in runtime toggles (`JARVIS_{WEBHOOK,LIVE_WS,HEARTBEAT,REMINDERS}_ENABLED`, `JARVIS_HTTP_PORT` with `JARVIS_WEBHOOK_PORT` fallback).
- Subsystem constants (`MAX_MESSAGES`, `LLM_TEMPERATURE`, `TICK_INTERVAL_HOURS`, `SILENCE_SERIES` / `SILENCE_MOVIE`, retention windows) live in their owning modules (`agent.py`, `heartbeat_state.py`, `gateway/webhook/notifier.py`, `tools/core/history.py`) and are documented in [`docs/agent/architecture/`](../docs/agent/architecture/).

---

## Systemd Service

Runs as unprivileged `jarvis_user` under systemd on LXC 106. The units are version-controlled at `deploy/jarvis.service` (prod) and `deploy/jarvis-staging.service` (staging) — the installed copies under `/etc/systemd/system/` must match them. Re-sync after an edit:

```bash
cp /app/jarvis_code/agent/deploy/jarvis.service /etc/systemd/system/jarvis.service
systemctl daemon-reload
```

Tuning rationale (changes from a stock unit):

- `RestartSec=30` — 30 s cooldown between restarts (was 5 s).
- `StartLimitIntervalSec=300` + `StartLimitBurst=5` — stop crash-looping after 5 failures in 5 minutes (prevents CPU exhaustion during an outage).
- `TimeoutStopSec=30` — prevents `systemctl stop` from hanging on a stuck process.
- `Environment="JARVIS_ROOT=/app"` — required instance root; `config.py` refuses to start if unset or missing so an unconfigured process can never collide with another instance's state.
- `JARVIS_{HEARTBEAT,REMINDERS,WEBHOOK}_ENABLED` — opt-in proactive toggles kept in the unit (default `False` in code), never in `.env`, so copying `.env` to staging cannot accidentally turn on proactive pushes.

For restart, log inspection, deploy, and rollback commands, use `scripts/jrestart*.sh` and [`docs/agent/DEPLOY.md`](../docs/agent/DEPLOY.md).

---

## Firewall Posture

The container runs behind a strict **default-deny** firewall in both directions (enforced at the host). Only required flows are opened:

- **Outbound:** media-service API ports (Sonarr/Radarr/Prowlarr/Jellyseerr), Jellyfin poster endpoint, Hub tailnet HTTPS endpoint (`jarvis-app`), DNS, and HTTPS (Gemini, Telegram, Tavily, GitHub, Google APIs, Arbox, Cookbook).
- **Inbound:** webhook port (`8000`) from media hosts only, plus SSH from the LAN.

Concrete host addresses and rule syntax live in private infrastructure config, never in this repo.

---

## Local Development, Tests & Evals

Development happens **locally** on a feature branch off `main` using Python 3.11 (matching the server and CI). Enable repo hooks once per checkout via `git config core.hooksPath .githooks`.

### Setup & Unit Tests

```bash
git fetch origin && git checkout -b feat/my-change origin/main

cd agent
python3.11 -m venv venv
venv/bin/pip install -e ../packages/bot-contract -r requirements.txt -r requirements-dev.txt

venv/bin/python -m pytest
venv/bin/python -m pytest --update-golden      # after an intended prompt / SKILL.md / docstring change
venv/bin/ruff check .
for f in scripts/ci/check_*.py; do venv/bin/python "$f"; done
```

- `tests/conftest.py` sets a scratch `JARVIS_ROOT` before any project import, so tests never touch real state.
- `tests/golden/` snapshots the assembled system prompt and tool schemas; review golden diffs like code.
- Adding Python dependencies: pin in `requirements.txt` under Python 3.11 (keep test/dev packages in `requirements-dev.txt`). Both `deploy-staging.sh` and `deploy.sh` reinstall automatically when `requirements.txt` or `packages/bot-contract/` changes.

### Behavioral Evals (Real Model, Run by Hand)

Before merging changes that alter what the model sees or how a turn behaves (prompts, tool docstrings, `SKILL.md`, model upgrades, heartbeat logic), run the real-model eval suite against the committed baseline (`evals/baseline.json`). Never runs in CI (~$0.03 per attempt); every attempt runs in a scratch root with external tools stubbed. Reads `GOOGLE_API_KEY` from the environment (or staging's `secrets/.env` on the server — never prod's):

```bash
venv/bin/python -m evals.run                      # all cases, 3 attempts each
venv/bin/python -m evals.run --case 'step*' -k 1  # subset
venv/bin/python -m evals.run --update-baseline    # after an intended behavior change
```

Detailed per-run traces land in `evals/results/` (gitignored). Cases in `evals/cases/` must contain synthetic data only (treat the repo as public).

### Staging, PR & Prod Rollout

1. **Stage & prove live** on LXC 106 via `agent/deploy/deploy-staging.sh <branch>` + `agent/scripts/jrestart-staging.sh`; confirm the `Running code:` block and test live against the staging bot (`jarvis-app` and/or Telegram).
2. **Ship via PR** to `main` (CI runs pytest, ruff, and the CI guards).
3. **Promote to prod** via `agent/deploy/deploy.sh` + `agent/scripts/jrestart.sh` (or roll back with `agent/deploy/rollback.sh <tag>`).

Full commands and state-backup procedures: [`docs/agent/DEPLOY.md`](../docs/agent/DEPLOY.md).

---

## Security Notes & Extension Points

- **Secret isolation:** Secrets load from `$JARVIS_ROOT/secrets/.env`, outside the repo root — never relocate them into the repo and never read the file from coding sessions.
- **Memory sandbox:** `_get_safe_path()` (`tools/core/memory.py`) enforces `startswith(MEMORY_DIR + os.sep)` (blocking sibling-prefix traversal such as `/app/jarvis_memory_evil/`) and deny-lists `threads.sqlite*`.
- **Single-user authorization:** Unauthorized Telegram senders are silently ignored (logged, no reply); `jarvis-app` authenticates via the Hub's single-owner bot token. `ALLOWED_USER_ID` is read once in `main.py` and checked in `TelegramChannel.authorize()` (`gateway/channels/telegram/channel.py`) — widening to multiple users only requires swapping to a set check there.
- **Least privilege:** The systemd service runs as unprivileged `jarvis_user`, not root.
