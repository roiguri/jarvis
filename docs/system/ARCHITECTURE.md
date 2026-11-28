# Jarvis System Architecture

High-level architecture of the **Jarvis** monorepo: how the four packages fit together, where the trust and contract boundaries sit, how messages move end-to-end, and which standing principles govern changes across components.

> **Anti-drift rule:** This document owns the cross-component map and system-wide decisions. Subsystem invariants live in their owning deep-dives linked at the bottom — never duplicate them here.

---

## 1. System Topology

Jarvis is a single-user, proactive personal AI assistant split across **two isolated Linux containers** on the same Proxmox host, a **shared wire-contract package**, and a **first-party Android client**:

```mermaid
flowchart LR
    subgraph Client["Android Device"]
        AND["android/\nKotlin + Compose\n(com.jarvis.app)"]
    end

    subgraph PublicEdge["Public Edge"]
        FUNNEL["Tailscale Funnel\nHTTPS :443 (prod) / :8443 (staging)"]
        FCM["Firebase Cloud Messaging\n(data-only sync tickle)"]
    end

    subgraph HubLXC["Hub LXC (<hub-ctid>)"]
        HUB["hub/\nFastAPI + SQLite (WAL)\nSingle uvicorn worker"]
    end

    subgraph AgentLXC["Agent LXC (106, off-tailnet)"]
        AG["agent/\nLangGraph + Gemini\nChannel-decoupled gateway"]
        STATE["$JARVIS_ROOT\njarvis_memory/ · jarvis_data/\njarvis_files/ · secrets/.env"]
        AG --- STATE
    end

    TG["Telegram Bot API"]
    MEDIA["Local Media Stack\n(Sonarr / Radarr / Jellyfin)"]

    AND <-- "HTTPS + SSE\n/v1/*" --> FUNNEL
    FUNNEL <-- "Loopback proxy\n(--no-proxy-headers)" --> HUB
    HUB -- "High-priority tickle" --> FCM
    FCM -. "Wake closed app" .-> AND
    AG -- "Outbound long-poll + REST\n/bot/v1/*" --> FUNNEL
    AG <-- "Long-poll + REST" --> TG
    MEDIA -- "Webhooks :8000" --> AG
```

### Why Two Containers

The **Hub** is the only internet-facing process in the system (published via Tailscale Funnel) and holds the login password hash, device bearer tokens, and app transcript. The **Agent** holds LLM, GitHub, Google Health, media, and external service API keys and runs behind a default-deny firewall. Isolating them into separate LXCs ensures a compromise of the public HTTP surface cannot expose the agent's credentials or memory tree.

---

## 2. Monorepo Components & Isolation Boundaries

| Package | Runtime & Deployment | Owns | Isolation Rule |
|---|---|---|---|
| [`agent/`](../../agent/) | Python 3.11 venv on Agent LXC (106) | LangGraph `StateGraph` runtime, Gemini calls, channel-agnostic gateway (`jarvis-app` + Telegram), heartbeat/triggers, memory/episode/file stores, domain tools & skills | Never imports `hub/` (`jarvis_app_backend`); enforced by separate venv, Ruff `TID251`, and `scripts/ci/check_boundaries.py` |
| [`hub/`](../../hub/) | Python 3.11 venv on Hub LXC (`<hub-ctid>`) | FastAPI + SQLite (WAL) message hub (`jarvis_app_backend`), `/v1/*` client API, `/bot/v1/*` bot API, SSE fan-out, attachments, FTS5 search, FCM push, forward-only SQLite migrations | Never imports `agent/`; stays **dumb** (stores transcript, relays actions/app queries, never knows about LLMs or Telegram) |
| [`packages/bot-contract/`](../../packages/bot-contract/) | Pure `pydantic`-only library installed editable into both `agent/` and `hub/` | Canonical `/bot/v1/*` route constants (`BOT_ENDPOINTS`), 22 shared Pydantic wire models, structural `BOT_CONTRACT_VERSION` | Zero dependency on FastAPI, LangGraph, `agent/`, or `hub/` |
| [`android/`](../../android/) | Kotlin + Jetpack Compose (`compileSdk 37.0`, `minSdk 35`) | Chat UI, offline send queue, Room cache, SSE live sync, markdown/bidi renderer, interactive blocks (`confirmation`, `form`), mini-apps (`memory`, `fitness`, `collections`, `travel`), voice/media, FCM notifications | Swappable-agent client: slash commands and mini-app catalogs are agent-declared over the wire, never hardcoded in the APK |

---

## 3. Two Wire Contracts

The Hub sits between two distinct consumers, so its HTTP surface is split into **two independent structural contracts** (both hashes are reported on `GET /v1/health` and ignore docstring-only edits via `strip_schema_docs()`):

1. **Client Contract (`/v1/*` — Hub ↔ Android):**
   - Generated from Hub Pydantic models into [`docs/contracts/CLIENT_CONTRACT.md`](../contracts/CLIENT_CONTRACT.md) and [`docs/contracts/client_contract_version.txt`](../contracts/client_contract_version.txt) by `hub/scripts/export_contract.py` (gated in CI).
   - Android bakes `client_contract_version.txt` into `BuildConfig.CONTRACT_VERSION`. On mismatch with `GET /v1/health.contract_version`, the app freezes chat behind a non-dismissable **"Update the app"** gate (staleness tripwire — never a silent schema skew).
2. **Bot Contract (`/bot/v1/*` — Hub ↔ Agent):**
   - Owned by [`packages/bot-contract/`](../../packages/bot-contract/) (`jarvis-bot-contract`) and exported to [`docs/contracts/BOT_CONTRACT.md`](../contracts/BOT_CONTRACT.md) by `packages/bot-contract/scripts/export_bot_contract.py` (gated in CI).
   - Both Hub and Agent import the same Pydantic models and `BOT_ENDPOINTS` constants directly. Agent checks `health["bot_contract_version"] == BOT_CONTRACT_VERSION` at connect time and warns loudly on skew.

---

## 4. End-to-End Message & Delivery Flow

The Hub acts as a **self-hosted Telegram-Bot-API clone for one bot and one user**. The agent connects *out* via hanging long-poll (`GET /bot/v1/updates?offset=...`), mirroring `python-telegram-bot` so the agent stays inbound-free and structurally uniform across channels:

```mermaid
sequenceDiagram
    participant App as Android Client
    participant Hub as Hub (FastAPI + SQLite)
    participant Ag as Agent (jarvis_app channel)
    participant FCM as FCM Push

    App->>Hub: POST /v1/messages (client_msg_id, client_ts, text)
    Hub->>Hub: Atomic INSERT message + bot_updates row
    Hub-->>App: 201 Message (server id → ✓)
    Hub-->>App: SSE message_created (id)

    Ag->>Hub: GET /bot/v1/updates?offset=N (hanging long-poll)
    Hub-->>Ag: [update_id=N, message]
    Note over Ag: Fetcher advances offset immediately<br/>and queues turn to worker task
    Ag->>Hub: GET /bot/v1/updates?offset=N+1 (acks N)
    Hub->>Hub: DELETE bot_updates < N+1; stamp delivered_at
    Hub-->>App: SSE message_updated (delivered_at → ✓✓)

    Ag->>Hub: POST /bot/v1/events (agent_thinking heartbeat)
    Hub-->>App: SSE agent_thinking (ephemeral)

    Ag->>Hub: POST /bot/v1/messages (text, blocks?, attachments?)
    Hub-->>App: SSE message_created (reply)
    Hub--)FCM: Fire-and-forget data tickle {"type":"sync"}
    FCM--)App: Wake closed app → GET /v1/messages?since_id → local notification
```

Key delivery properties (full details in [`hub-bot-api.md`](hub-bot-api.md), [`push.md`](push.md), and [`chat.md`](../android/chat.md)):

- **Three-state send receipts:** Clock (queued on device) → ✓ (hub accepted, `id` assigned) → ✓✓ (`delivered_at` stamped when the agent's next poll acks the update — meaning *received by agent*, not *answered*).
- **Foreground SSE + background FCM tickle:** SSE is foreground-only and never resumes mid-stream; reconnect always runs `since_id` catch-up plus open-message reconciliation before and after attaching. Push is a data-only accelerator — a dropped tickle means late, never lost.
- **Single uvicorn worker:** In-memory SSE fan-out and the long-poll `asyncio.Condition` require one worker, so nothing blocking or CPU-bound (SQLite I/O, argon2id, OAuth token refresh) may run on the event loop.

---

## 5. Environments, Platform & Security Posture

- **Prod vs. Staging on both LXCs:** Both Agent LXC (`jarvis.service` vs `jarvis-staging.service`) and Hub LXC (Funnel `:443` vs Funnel `:8443`) run isolated prod and staging instances. Staging runs a pushed branch with disposable data (never backed up); prod runs `main` only and is covered by off-host Proxmox `vzdump` backups.
- **One agent per hub, ever:** Each hub has its own `agent_token` because `/bot/v1/updates` has a single shared offset cursor — two pollers on one hub corrupt each other's acks.
- **Off-tailnet agent:** Agent LXC is off-tailnet, so both prod and staging agents reach their hubs through public Tailscale Funnel (`:443` / `:8443`). Both hubs therefore run identical hardening (argon2id, rate limiting, `--no-proxy-headers` with Funnel-gated rightmost `X-Forwarded-For`, hashed device tokens, 32-byte random `AGENT_TOKEN`).
- **Android platform floor (`minSdk 35`, HTTPS-only):** `minSdk` is pinned to 35 (Android 15) — single-user app with no Play Store reach requirement, removing legacy SDK branches without forcing a JDK 21 upgrade for Robolectric's API-36 sandbox (CI builds on JDK 17). Release builds permit no cleartext HTTP (`base_url` is user-supplied at pairing via `jarvisapp://connect?base_url=...` + password login).
- **Single-user now, additive later:** All live flows serve one owner, while Hub's `users` table keeps a second user additive rather than a rewrite.

---

## 6. Standing Principles

1. **Honest UX:** Never ship a UI state or affordance that lies about its own limitations (e.g., failed sends say *Not delivered*, empty states stay honest, unrendered block kinds degrade cleanly via `summary` + neutral chip).
2. **No backward-compatibility shims:** Never carry dual API versions, dead schema columns, or fields nothing reads. Changes deploy cleanly across the monorepo together.
3. **Asymmetric persistence (Hub migrations vs. Client cache):**
   - **Hub SQLite** is carried forward exclusively by **forward-only migrations** (`hub/jarvis_app_backend/migrations/NNNN_*.sql`) rehearsed on staging first.
   - **Android Room** is a pure cache with `fallbackToDestructiveMigration` — never write Room migrations; a schema bump wipes and re-syncs from Hub by cursor (and `history_epoch` detects a rebuilt staging hub).
4. **Hub stays dumb, agent stays smart:** The Hub validates schemas, persists messages/bytes, and relays updates/actions/app queries; all LLM logic, prompt framing, confirmation expiry, `client_ts` staleness judgment, slash commands, and mini-app data live in the Agent.

---

## 7. Deep-Dive Index

- **Cross-component invariants (`docs/system/`):**
  - [`hub-bot-api.md`](hub-bot-api.md) — why long-poll, offset ack protocol, replies, SSE framing, ephemeral events, commands, `AGENT_TOKEN`
  - [`blocks.md`](blocks.md) — `{kind, summary, state, payload}` envelope, strict hub / lenient client, terminal PATCH, `confirmation` & `form`
  - [`apps.md`](apps.md) — agent-declared mini-apps (`memory`, `fitness`, `collections`, `travel`), query/write relay, caching
  - [`attachments.md`](attachments.md) — streamed uploads, media metadata passthrough, voice recorder, photo editor, video
  - [`push.md`](push.md) — `PushSender` seam, FCM high-priority tickles, notification card rebuilding & read cursor separation
- **Agent (`docs/agent/`):** [`GATEWAY.md`](../agent/architecture/GATEWAY.md) · [`MEMORY.md`](../agent/architecture/MEMORY.md) · [`RUNTIME.md`](../agent/architecture/RUNTIME.md) · [`HEARTBEAT.md`](../agent/architecture/HEARTBEAT.md) · [`TRIGGERS.md`](../agent/architecture/TRIGGERS.md) · [`OBSERVABILITY.md`](../agent/architecture/OBSERVABILITY.md) · [`DEPLOY.md`](../agent/DEPLOY.md)
- **Hub (`docs/hub/`):** [`hub-foundations.md`](../hub/hub-foundations.md) · [`deploy.md`](../hub/deploy.md)
- **Android (`docs/android/`):** [`chat.md`](../android/chat.md) · [`navigation.md`](../android/navigation.md) · [`onboarding.md`](../android/onboarding.md) · [`richtext.md`](../android/richtext.md) · [`selection-menu.md`](../android/selection-menu.md)
- **Wire contracts (`docs/contracts/`):** [`CLIENT_CONTRACT.md`](../contracts/CLIENT_CONTRACT.md) · [`BOT_CONTRACT.md`](../contracts/BOT_CONTRACT.md)
