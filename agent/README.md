# Jarvis Agent

<p align="center">
  <img src="../docs/agent/assets/jarvis-banner.png" alt="Jarvis" width="420">
</p>

A stateful, **proactive** personal AI assistant — part of the [Jarvis monorepo](../README.md). Jarvis runs as a background service, talks over **`jarvis-app`** (Android + Hub) and **Telegram**, and takes real actions: managing a media stack, setting reminders, searching the web, tracking fitness and Pixel Watch health data, planning trips, maintaining collections and a family cookbook, and curating its own long-term memory. Unlike a request/response chatbot, it also **wakes itself up on a schedule** to check on things and reach out first.

Built as a hand-rolled [LangGraph](https://github.com/langchain-ai/langgraph) agent over Google Gemini, designed around three ideas: **channel independence**, **progressive tool disclosure**, and **a two-scope (interactive + autonomous) runtime sharing one memory**.

> Single-user by design — this is a personal assistant, not a SaaS.

---

## Design Note: Deterministic and Sandboxed

The organizational patterns here — a channel-decoupled gateway, file-driven identity, progressive skill loading, a proactive heartbeat loop, and confirmation-gated actions — draw on concepts from open-source personal agents (such as OpenClaw and Hermes), while deliberately rejecting their open-ended capability surface:

- **Sandboxed.** Every action Jarvis can take is an explicit, registered tool — no shell, no `exec`, no filesystem access beyond a path-validated memory directory. Its blast radius is strictly its tool set.
- **Deterministic.** Behavior is driven by tools rather than open-ended autonomy: a hand-rolled LangGraph `StateGraph`, low sampling temperature, per-scope tool whitelists, and explicit skill activation. Every turn is auditable and bounded.

---

## Highlights

- **Proactive heartbeat & trigger scheduler.** A shared APScheduler runs timed reminders, scheduled wakes, and an hourly pre-LLM due-gate (`heartbeat_state.any_due`). Code decides when the model runs; ticks emit a structured ack and only advance task stamps after delivery settles.
- **Channel-decoupled gateway.** Core agent and tools never import Telegram or `jarvis-app`. A neutral `Channel` boundary (inbound messages, Outbox proactive sends, confirmations, slash commands, app surfaces, interactive form blocks) lets channels plug in cleanly; `jarvis-app` shares its wire contract with the Hub via [`packages/bot-contract`](../packages/bot-contract/).
- **Scoped tool registry + same-turn skill activation.** Tools are grouped into skills (and nested sub-skills) that stay hidden until activated (`activate_skill`), keeping the prompt compact. Skills self-describe via `SKILL.md` and auto-discover at import.
- **File-based, sandboxed memory + episode store.** Identity (`SOUL.md`), operating rules (`prompts/AGENTS.md`), profile (`USER.md`), and topic files are plain Markdown read fresh every turn; every message, tool call, and proactive send is permanently indexed in SQLite (`episodes.sqlite`) and summarized into daily logs by the morning `/dream` job.
- **Bounded state + SQLite observability.** Conversation state is compacted and pruned to O(1) per thread (`PruningSqliteSaver`) with media blobs stripped before persistence; every turn writes structured telemetry (tokens, cache hits, tool calls, latency) to `telemetry.sqlite`.
- **Confirmation pattern for destructive actions.** Irreversible operations route through a channel-agnostic confirmation flow (native approval card in `jarvis-app`, inline keyboard in Telegram) before executing.

---

## Tools & Skills

Core tools are always on; skills stay hidden until activated:

| Tool group | What it does |
|------------|--------------|
| **Core** (always on) | Long-term memory, reminders/triggers, heartbeat task authoring, history search, interactive forms, stored file access, skill activation |
| **Web** (skill) | Web search (`web_search`) and URL reading (`fetch_url`) |
| **Media** (skill) | Search, request, and manage TV/movies across Sonarr, Radarr, Prowlarr, Jellyseerr; aggregated download-ready notifications from webhooks |
| **Fitness** (skill) | Gym class schedules/attendance (Arbox), workout & running logs, personal bests |
| **Health** (skill) | Sleep, workouts, resting HR, HRV, and daily activity from Pixel Watch (Google Health API) |
| **Collections** (skill) | Structured personal lists (books, shopping, watchlists, etc.) with runtime schemas |
| **Travel** (skill) | Trips, saved places (Google Places), per-trip wishlists, and hourly itineraries |
| **Cookbook** (skill) | Search, read, and save family recipes |
| **Files** (skill) | Search, open, send back, and delete stored photos, voice notes, videos, and documents |
| **GitHub** (skill) | Read issues/PRs and confirmation-gated writes |

---

## Architecture

Deep dives live in [`../docs/agent/architecture/`](../docs/agent/architecture/):

- [`GATEWAY.md`](../docs/agent/architecture/GATEWAY.md) — channel boundary, Outbox, confirmations, slash commands, app surfaces, interactive blocks, media/file store, webhook notifier
- [`MEMORY.md`](../docs/agent/architecture/MEMORY.md) — placement principle, prompt assembly, sandbox, compaction, episode store, daily logs
- [`RUNTIME.md`](../docs/agent/architecture/RUNTIME.md) — hand-rolled `StateGraph`, scoped tool registry, same-turn skill activation, checkpoint pruning
- [`HEARTBEAT.md`](../docs/agent/architecture/HEARTBEAT.md) — pre-LLM due-gate, tick pipeline, task grammar, authoring tool
- [`TRIGGERS.md`](../docs/agent/architecture/TRIGGERS.md) — unified scheduler for reminders, scheduled wakes, and code gates
- [`OBSERVABILITY.md`](../docs/agent/architecture/OBSERVABILITY.md) — per-turn SQLite telemetry and `scripts/trace.py`

---

## Tech Stack

**Python 3.11** · **LangGraph** (`StateGraph`) · **LangChain** · **Google Gemini** (`langchain-google-genai`) · **FastAPI** (webhook ingress) · **APScheduler** · **SQLite** · **`jarvis-bot-contract`** (`jarvis-app` channel) · **python-telegram-bot**.

---

## Running Locally

```bash
# 1. Install (from repo root, Python 3.11)
cd agent
python3.11 -m venv venv && source venv/bin/activate
pip install -e ../packages/bot-contract -r requirements.txt

# 2. Configure an instance root (outside the repo)
mkdir -p /tmp/jarvis-local/secrets
cp .env.example /tmp/jarvis-local/secrets/.env   # fill in real values

# 3. Run (proactive toggles stay off by default unless JARVIS_*_ENABLED=true)
JARVIS_ROOT=/tmp/jarvis-local python3 main.py
```

Only `GOOGLE_API_KEY` plus at least one configured channel (`APP_HUB_URL` + `APP_HUB_BOT_TOKEN` or `TELEGRAM_BOT_TOKEN` + `ALLOWED_USER_ID`) are required to boot; every optional integration degrades gracefully when its env vars are absent.

See [`DEVELOPMENT.md`](DEVELOPMENT.md) for tests, evals, systemd tuning, and security notes, [`../docs/agent/DEPLOY.md`](../docs/agent/DEPLOY.md) for staging/prod deploys, and [`CLAUDE.md`](CLAUDE.md) for the "where to add X" map.

---

## License

[MIT](LICENSE) © 2026 Roi Guri
