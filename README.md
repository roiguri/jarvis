# Jarvis

A self-hosted, single-user personal AI assistant built as a monorepo across three independently deployable components:

- **[`agent/`](agent/)** — Stateful LangGraph + Gemini assistant runtime with a channel-agnostic gateway (Jarvis App long-poll + Telegram), proactive heartbeat and reminders, file-based memory and SQLite episode store, and scoped domain skills.
- **[`hub/`](hub/)** — FastAPI + SQLite message hub (`jarvis_app_backend`) serving `/v1/*` to Android over HTTPS + SSE and `/bot/v1/*` to the agent over long-poll, with FCM push notifications.
- **[`android/`](android/)** — Native Kotlin / Jetpack Compose Android client (`com.jarvis.app`) with chat, interactive blocks, app surfaces, attachments, and device signals.

```mermaid
flowchart LR
    AND["android/\nKotlin + Compose"] <-- "HTTPS / SSE\n(/v1/*)" --> HUB["hub/\nFastAPI + SQLite\n(Hub LXC)"]
    AG["agent/\nLangGraph + Gemini\n(Agent LXC)"] -- "Long-poll + REST\n(/bot/v1/*)" --> HUB
    AG <-- "Telegram Bot API" --> TG["Telegram"]
```

## Design Notes

- **Sandboxed and tool-bounded.** The agent has no shell or general filesystem access — every action goes through an explicit, registered tool, with confirmation prompts for destructive operations.
- **Proactive by schedule, quiet by default.** A shared scheduler handles reminders, wake triggers, and an hourly heartbeat gate so the model only runs when something is actually due.
- **Channel-decoupled.** Core agent logic never imports Telegram or the Android hub directly; both plug into a neutral gateway boundary, with the Hub/Agent wire contract shared via [`packages/bot-contract/`](packages/bot-contract/).
- **Single-user, self-hosted.** Designed for one owner on modest homelab hardware (two small LXCs + SQLite, no external database or broker).

## Repository Layout

| Path | Purpose |
|---|---|
| [`agent/`](agent/) | Python assistant runtime, gateway, tools, deploy scripts & tests |
| [`hub/`](hub/) | FastAPI hub package (`jarvis_app_backend`), `fake_agent.py`, deploy scripts & tests |
| [`packages/bot-contract/`](packages/bot-contract/) | Shared `/bot/v1/*` Pydantic wire models, route constants & structural version hash |
| [`android/`](android/) | Android Gradle project (`compileSdk 37.0`) and icon scripts |
| [`docs/`](docs/README.md) | Unified documentation tree (contracts, system, agent, hub, android, active plans, archive) |
| [`scripts/ci/`](scripts/ci/) | Monorepo-wide CI & doc/boundary guards (`check_boundaries.py`, `check_docs.py`) |
| [`.githooks/`](.githooks/) | Staged-file-aware `pre-commit` and `commit-msg` hooks |
| [`.claude/skills/`](.claude/skills/) | Operational & engineering skills (symlinked at `.agents/skills`) |

## Local Setup

1. **Enable repo git hooks (one-time per checkout):**
   ```bash
   git config core.hooksPath .githooks
   ```
2. **Agent (`agent/`, Python 3.11 isolated venv):**
   ```bash
   python3.11 -m venv agent/venv
   agent/venv/bin/pip install -e packages/bot-contract -r agent/requirements.txt -r agent/requirements-dev.txt
   (cd agent && venv/bin/pytest -q)
   ```
3. **Hub (`hub/`, isolated venv):**
   ```bash
   python3 -m venv hub/.venv
   hub/.venv/bin/pip install -e packages/bot-contract -e "hub[dev]"
   (cd hub && .venv/bin/pytest tests -q && .venv/bin/python scripts/export_contract.py --check)
   ```
4. **Android (`android/`, Java 17 + Android SDK `platforms;android-37.0`):**
   - Place gitignored `android/app/google-services.json` and `android/local.properties` (`sdk.dir=...`).
   ```bash
   (cd android && ./gradlew testDebugUnitTest lintDebug assembleDebug --no-daemon)
   ```
5. **Monorepo boundary check:**
   ```bash
   python3 scripts/ci/check_boundaries.py
   ```

> **Isolation rule:** `agent/` and `hub/` are deployed to separate LXCs and must never cross-import or share a venv. Never run bare `pytest` from the repository root.

## Documentation

Start at **[`docs/README.md`](docs/README.md)** for the full index and ownership routing table:

- **System Architecture:** [`docs/system/ARCHITECTURE.md`](docs/system/ARCHITECTURE.md) + subsystem invariants in [`docs/system/`](docs/system/) (`hub-bot-api.md`, `apps.md`, `blocks.md`, `attachments.md`, `push.md`)
- **Contracts:** [`docs/contracts/CLIENT_CONTRACT.md`](docs/contracts/CLIENT_CONTRACT.md) (`/v1/*`) & [`docs/contracts/BOT_CONTRACT.md`](docs/contracts/BOT_CONTRACT.md) (`/bot/v1/*`) (generated — never hand-edit)
- **Agent:** [`agent/README.md`](agent/README.md), [`agent/DEVELOPMENT.md`](agent/DEVELOPMENT.md), [`docs/agent/DEPLOY.md`](docs/agent/DEPLOY.md), [`docs/agent/architecture/`](docs/agent/architecture/)
- **Hub:** [`hub/README.md`](hub/README.md), [`docs/hub/deploy.md`](docs/hub/deploy.md), [`docs/hub/hub-foundations.md`](docs/hub/hub-foundations.md)
- **Android:** [`docs/android/`](docs/android/)
- **Active Plans:** [`docs/plans/`](docs/plans/)
- **Local Docs Site:** Run `./scripts/docs.sh` (see [`docs/README.md`](docs/README.md#local-docs-site-preview-mkdocs-material)) for top-tab navigation, full-text search, and Mermaid rendering via [`mkdocs.yml`](mkdocs.yml).

## License

[MIT](LICENSE) © 2026 Roi Guri
