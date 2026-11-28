# hub/

FastAPI + SQLite message hub (`jarvis_app_backend`), serving Android over `/v1/*` and the agent over `/bot/v1/*`.
Monorepo boundaries, commit format, and privacy policy live in root [`CLAUDE.md`](../CLAUDE.md).
Android-specific rules live in [`android/CLAUDE.md`](../android/CLAUDE.md).

## Key Docs & Commands

- Architecture & invariants: [`docs/system/JARVIS_APP_ARCHITECTURE.md`](../docs/system/JARVIS_APP_ARCHITECTURE.md), [`docs/hub/`](../docs/hub/), [`docs/system/`](../docs/system/)
- Interim app task checklist: [`docs/hub/JARVIS_APP_CHECKLIST.md`](../docs/hub/JARVIS_APP_CHECKLIST.md)
- Client wire contract (**generated — never hand-edit**): [`docs/contracts/CLIENT_CONTRACT.md`](../docs/contracts/CLIENT_CONTRACT.md) + [`client_contract_version.txt`](../docs/contracts/client_contract_version.txt)
- Bot wire contract (**shared package — never hand-edit doc**): [`packages/bot-contract/`](../packages/bot-contract/) + [`docs/contracts/BOT_CONTRACT.md`](../docs/contracts/BOT_CONTRACT.md)

```bash
cd hub
.venv/bin/ruff check . && .venv/bin/ruff format --check .
.venv/bin/pytest tests -q
.venv/bin/python scripts/export_contract.py --check   # drop --check to regenerate
```

## Rules That Do Not Bend

- **No backward compatibility (§7c):** No API or DB versioning, no dead code keeping old options alive. **Schema changes ship a forward-only SQLite migration** (`jarvis_app_backend/migrations/NNNN_*.sql`) — DBs are carried forward, never silently wiped (only disposable local dev DBs may be deleted to rebuild from baseline + migrations).
- **Never carry a field or table nothing reads.** Add a column/table only when something reads and tests it.
- **Nothing blocking or CPU-bound on the event loop (§4).** One uvicorn worker means the loop *is* the server — stalling it stalls every SSE stream and long-poll.
- **Editable install & proxy security (`docs/hub/deploy.md`):** Hub loads `schema.sql` relative to `__file__` (must be `pip install -e ./hub`), and systemd must run uvicorn with `--no-proxy-headers` and an explicit `JARVIS_APP_CONFIG=` pointing to a `config.yaml` with an absolute `storage_dir`.
- **Honest UX (§7b):** Never ship behavior that lies about its own limitations.
- **Comments explain constraints, never plans:** No phase/milestone names or build-order narration; use `TODO(#N):` only when tied to a tracked issue.

## Stop and Ask

Stop before proceeding if: the plan is wrong, a decision isn't answered by the docs, the wire contract must change, anything touches security/auth, a new dependency is needed, or an existing test fails unexpectedly.
