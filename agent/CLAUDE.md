# agent/

Stateful, proactive personal AI assistant with Household Mode (`owner` + `household`, hand-rolled LangGraph `StateGraph` over Google Gemini), serving **Telegram** and **`jarvis-app`** over a channel-decoupled gateway.
Monorepo boundaries, commit format, and privacy policy live in root [`CLAUDE.md`](../CLAUDE.md).

This file is for coding-agent sessions only — it lives in `/app/jarvis_code/agent/` and is **not visible to Jarvis** (`_get_safe_path()` sandboxes memory tools to `/app/jarvis_memory/`).

## Key Docs & Commands

- Architecture deep-dives: [`GATEWAY.md`](../docs/agent/architecture/GATEWAY.md) (channels, Outbox, confirmations, slash commands, apps, blocks, files), [`MEMORY.md`](../docs/agent/architecture/MEMORY.md) (placement, prompt assembly, sandbox, compaction, episodes, daily logs), [`RUNTIME.md`](../docs/agent/architecture/RUNTIME.md) (graph loop, scoped tool registry, skills), [`HEARTBEAT.md`](../docs/agent/architecture/HEARTBEAT.md), [`TRIGGERS.md`](../docs/agent/architecture/TRIGGERS.md), [`OBSERVABILITY.md`](../docs/agent/architecture/OBSERVABILITY.md)
- Bot wire contract (shared package): [`packages/bot-contract/`](../packages/bot-contract/) + [`docs/contracts/BOT_CONTRACT.md`](../docs/contracts/BOT_CONTRACT.md)
- Ops, local dev, evals & systemd: [`DEVELOPMENT.md`](DEVELOPMENT.md) · Staging/prod deploy & rollback: [`docs/agent/DEPLOY.md`](../docs/agent/DEPLOY.md)

```bash
cd agent
venv/bin/python -m pytest                         # Full test suite (conftest sets scratch JARVIS_ROOT)
venv/bin/python -m pytest --update-golden         # After an intended prompt / SKILL.md / docstring change
venv/bin/ruff check .                             # Lint (see agent/ruff.toml)
for f in scripts/ci/check_*.py; do venv/bin/python "$f"; done   # Component CI guards
```

## Critical Constraints

- **NEVER read `/app/secrets/.env` (or `agent/.env`).** Read the code or [`.env.example`](.env.example) for variable names instead.
- **No channel leaks outside `gateway/channels/`:** Tools, `agent.py`, commands, and app handlers never import Telegram or `jarvis_app` (`scripts/ci/check_channel_agnostic.py` enforces this).
- **No hardcoded state paths:** Derive all state paths from `config.py` (`JARVIS_ROOT`) — never hardcode `/app/...` (`scripts/ci/check_paths.py` enforces this).
- **Comments explain constraints, never plans:** No phase/milestone names or build-order narration; use `TODO(#N):` only when tied to a tracked issue.

## Placement Principle (Off-Repo Runtime State)

On the host, runtime state lives outside the repo under `$JARVIS_ROOT` (`/app` in prod, `/app/jarvis_staging` in staging) and is split by who mutates it (full access model in [`MEMORY.md`](../docs/agent/architecture/MEMORY.md)):

- **`$JARVIS_ROOT/jarvis_memory/`** — **only genuine memory** (Markdown the agent reads *and* mutates via memory tools: `SOUL.md`, `USER.md`, `HOUSEHOLD.md`, `shared/*.md`, `MEMORY.md`, `HEARTBEAT.md`, `heartbeat/*.md`, `daily/daily_YYYY-MM-DD.md`, topic `*.md`). Sole exception: `threads.sqlite*` (LangGraph owns the path; deny-listed from memory tools).
- **`agent/prompts/`** (in repo) — **code/deploy only** (`AGENTS.md`, `heartbeat.md`), outside the memory sandbox.
- **`$JARVIS_ROOT/jarvis_data/<tool>/`** — **tool-opaque state** (never `read_memory`'d: `fitness/`, `collections/`, `triggers/triggers.json`, `agent/mirror_cursor.json`, `observability/telemetry.sqlite`, `episodes/episodes.sqlite`, `files/files.sqlite`, `dream/state.json`, `web/tmp/`, `logs/notifications.jsonl`).
- **`$JARVIS_ROOT/jarvis_files/`** — **stored file bytes** (`<h[0:2]>/<h[2:4]>/<sha256>`, outside deploy snapshots); index lives in `jarvis_data/files/files.sqlite`, everything else passes file ids.
- **`$JARVIS_ROOT/secrets/`** — `.env` (API keys/tokens, **NEVER READ**) and optional `principals.yaml` (owner/household identity map, `chmod 600`, outside memory sandbox and git).

## Where to Add X

| Task | Where & Key Invariants |
|------|------------------------|
| Add a tool or skill | `tools/core/` (always-on) or `tools/<skill>/` (activatable); decorate `@tool_register(namespace=..., destructive=..., owner_only=...)` above `@tool` (auto-discovered). New skill = dir + `SKILL.md` (`name`/`description` frontmatter + optional rules body). Sub-skill = `tools/<parent>/<child>/` imported by parent `__init__.py` with `namespace="<parent>/<child>"`. See [`RUNTIME.md`](../docs/agent/architecture/RUNTIME.md). |
| Add an external MCP server | Add a declarative entry to `tools/mcp/servers.yaml` (`transport`, `url_env`, `token_env`, `description`, optional `tool_prefix` / `scopes` / `owner_only` / `confirm_tools`) and document env vars in `.env.example`. Loaded lazily & refreshed by `tools/registry.py`. See [`RUNTIME.md`](../docs/agent/architecture/RUNTIME.md). |
| Add a channel | New dir `gateway/channels/<channel>/` implementing `Channel`; register in `gateway/factory.py`. No tool/agent edits. See [`GATEWAY.md`](../docs/agent/architecture/GATEWAY.md). |
| Add a slash command | `async def` handler in `gateway/commands/handlers.py` with `@command(name, description)`. Format replies with `gateway/commands/format.py` (never hand-rolled markdown) and add a case to `scripts/ci/check_command_replies.py`. See [`GATEWAY.md`](../docs/agent/architecture/GATEWAY.md). |
| Add an app surface | New module under `gateway/apps/` registering `AppSpec`, imported in `gateway/apps/specs.py`. Wrap blocking I/O in `asyncio.to_thread`; raise only `AppNotFound`/`AppInvalidRequest` for caller faults. See [`GATEWAY.md`](../docs/agent/architecture/GATEWAY.md). |
| Change behavioral rules | `prompts/AGENTS.md` (always-on), `prompts/heartbeat.md` (heartbeat only), or `tools/<ns>/SKILL.md` (skill rules). Tool usage belongs in tool docstrings. After edits, run `venv/bin/python -m pytest --update-golden` and review the diff. |
| Add a heartbeat gate | `@gate(name)` + `@gate_handler(name)` from `triggers/gates.py` in the owning skill (imported by its `__init__.py`), then reference `\| gate: <name>` in `HEARTBEAT.md`. See [`TRIGGERS.md`](../docs/agent/architecture/TRIGGERS.md). |
| Add a heartbeat task | Ask Jarvis (`manage_heartbeat_task`, validated before write) or edit `/app/jarvis_memory/HEARTBEAT.md` per [`HEARTBEAT.md`](../docs/agent/architecture/HEARTBEAT.md). |
| Inspect per-turn telemetry | `observability/{telemetry,usage}.py` + `scripts/trace.py`. See [`OBSERVABILITY.md`](../docs/agent/architecture/OBSERVABILITY.md). |

## Deployment

Two deploy-only instances on LXC 106, isolated by `JARVIS_ROOT` (`jarvis.service` prod at `/app/jarvis_code/agent`, `jarvis-staging.service` staging at `/app/jarvis_staging/code` with proactive toggles off by default). Development happens locally on branches off `main`; never edit server checkouts in place.

Follow [`docs/agent/DEPLOY.md`](../docs/agent/DEPLOY.md) and the `deploy-stage` / `deploy-promote` / `deploy-rollback` skills. Staging deploys may run during iteration; **production deploys and restarts require explicit owner approval** and post-restart verification via the `Running code:` boot block and `journalctl`.
