# Jarvis Documentation Index & Ownership Map

All documentation lives under `docs/` so every component shares one discoverable tree without duplicate copies.

> **Anti-drift rule:** Before writing a fact down, find the doc that owns it in the table below and check whether it already says it. Never duplicate an invariant across two docs or into a checklist.

## Doc Ownership Routing Table

| Topic / Question | Owning Doc | Notes |
|---|---|---|
| Client wire contract (`/v1/*`) | [`docs/contracts/CLIENT_CONTRACT.md`](contracts/CLIENT_CONTRACT.md) + [`client_contract_version.txt`](contracts/client_contract_version.txt) | **Generated** by `hub/scripts/export_contract.py` — never hand-edit |
| Bot wire contract (`/bot/v1/*`) | [`packages/bot-contract/`](../packages/bot-contract/) + [`docs/contracts/BOT_CONTRACT.md`](contracts/BOT_CONTRACT.md) | **Generated** by `packages/bot-contract/scripts/export_bot_contract.py` — never hand-edit |
| System architecture & topology | [`docs/system/ARCHITECTURE.md`](system/ARCHITECTURE.md) | Monorepo components, two-LXC topology, split contracts, standing principles |
| Cross-component subsystem invariants | [`docs/system/`](system/) | `apps.md`, `blocks.md`, `hub-bot-api.md`, `attachments.md`, `push.md` |
| Agent runtime, gateway, memory, heartbeat, triggers, observability | [`docs/agent/architecture/`](agent/architecture/) | `GATEWAY.md`, `RUNTIME.md`, `MEMORY.md`, `HEARTBEAT.md`, `TRIGGERS.md`, `OBSERVABILITY.md` |
| Agent deployment, rollback & backups | [`docs/agent/DEPLOY.md`](agent/DEPLOY.md) + [`agent/DEVELOPMENT.md`](../agent/DEVELOPMENT.md) | LXC 106 systemd units, staging/prod scripts, `agent-deploy-*` tags |
| External integrations (Arbox, Google Health) | [`docs/agent/integrations/arbox_api.md`](agent/integrations/arbox_api.md), [`agent/tools/google_health/SETUP.md`](../agent/tools/google_health/SETUP.md) | Integration-specific notes |
| Hub invariants & deployment | [`docs/hub/hub-foundations.md`](hub/hub-foundations.md), [`docs/hub/deploy.md`](hub/deploy.md) | Tailscale Funnel, `--no-proxy-headers`, editable install, staging/prod |
| Hub / Android task backlog *(interim)* | [`docs/hub/JARVIS_APP_CHECKLIST.md`](hub/JARVIS_APP_CHECKLIST.md) | Interim backlog (being migrated to GitHub Issues) |
| Android UI & client invariants | [`docs/android/`](android/) | `chat.md`, `navigation.md`, `onboarding.md`, `richtext.md`, `selection-menu.md` |
| Active multi-step execution plans | [`docs/plans/`](plans/) | Temporary scaffolding while in flight; archive/delete when shipped |
| Historical reference (read-only) | [`docs/archive/`](archive/) | `archive/agent/` and `archive/app/` — superseded history, not live truth |

## Directory Structure

```text
docs/
├── README.md           # This index & ownership routing table
├── contracts/          # Auto-generated wire contract & version hash
├── system/             # Cross-component architecture & shared invariants
├── agent/              # Agent architecture, deploy runbook, integrations, assets
├── hub/                # Hub foundations, deploy invariants, interim app checklist
├── android/            # Android-only UI & client subsystem invariants
├── plans/              # Active in-flight plans only
└── archive/            # Read-only historical plans (agent/ and app/)
```

## Local Docs Site Preview (MkDocs Material)

Browse all live docs locally with sidebar navigation, instant search, and rendered Mermaid diagrams using [`mkdocs.yml`](../mkdocs.yml):

```bash
python3 -m venv .venv-docs
.venv-docs/bin/pip install -r docs/requirements.txt
NO_MKDOCS_2_WARNING=1 .venv-docs/bin/mkdocs serve    # http://127.0.0.1:8000
```

Verify the strict build (`NO_MKDOCS_2_WARNING=1 .venv-docs/bin/mkdocs build --strict`) before merging changes to `docs/` or `mkdocs.yml`.
