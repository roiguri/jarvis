# Jarvis Hub (`hub/`)

A personal-agent hub (FastAPI + SQLite) serving the Android client (`android/`) and the
Jarvis agent (`agent/`). The hub is the "Telegram-Bot-API clone for one bot and one user":
the Android app is the client, and `agent/` connects *out* to the hub over a long-poll.

The docs live in [`../docs/`](../docs/README.md) — start with [`../docs/hub/deploy.md`](../docs/hub/deploy.md)
(how the hub is served) and [`../docs/hub/hub-foundations.md`](../docs/hub/hub-foundations.md)
(core invariants; historical/working design decisions also live in
[`../docs/system/JARVIS_APP_ARCHITECTURE.md`](../docs/system/JARVIS_APP_ARCHITECTURE.md)). This file is the **setup**: what
you need to stand the hub up from a clean checkout, and how a change ships.

> **Host identifiers are placeholders here** (`‹hub›.‹tailnet›.ts.net`, `‹svc-user›`,
> `‹ctid›`, `‹port›`) and never committed anywhere — real values live on the machines, in
> gitignored `config.yaml`, and in `~/.ssh/config`. Rediscover them with `tailscale status`,
> `pct list`, or `~/.ssh/config`.

## Layout

| Path | What |
|---|---|
| `hub/` | The hub — FastAPI + SQLite, Python 3.11. Package `jarvis-app-backend`, CLI `jarvis-app`. |
| `android/` | The client — Kotlin/Compose. Debug + release variants install side by side. |
| `docs/` | Unified architecture, generated contract (`docs/contracts/`), per-subsystem design docs, interim checklist. |
| `hub/.dev-hub/` | A gitignored local throwaway hub for the fast dev loop (its own README). |

## Environments

Three tiers — **local** to iterate, **staging** to prove, **prod** to ship:

| | Local dev hub | Staging | Prod |
|---|---|---|---|
| Where | `localhost` via `adb reverse` | Tailscale Funnel `:8443` | Tailscale Funnel `:443` |
| Runs | your **uncommitted** tree | a **pushed branch** | **`main`** |
| Agent | `hub/scripts/fake_agent.py` | the real staging agent | the real prod agent |
| App build | debug | debug | release |

Both staging and prod are **public** (Funnel), on the **same LXC**, each its own systemd unit,
loopback port, and gitignored `config.yaml`. Staging is **never backed up** — it is the
migration test bed. Why staging is Funnel-public rather than tailnet-only (the agent is
off-tailnet): `docs/hub/deploy.md §7`.

**One agent per hub, ever** — the bot API's shared offset cursor is corrupted by two pollers.
The staging agent talks only to staging, the prod agent only to prod, each on that hub's own
`agent_token`.

## Services this leans on

- **Tailscale Funnel** — publishes each hub at a public `*.ts.net` HTTPS URL (TLS terminated
  at Tailscale's edge; uvicorn binds loopback only). Prod on `:443`, staging on `:8443`.
  Needs MagicDNS + HTTPS certs enabled for the tailnet.
- **The LXC host** (Proxmox) — an unprivileged container running both hubs. `tailscaled` needs
  `/dev/net/tun` (or `--tun=userspace-networking`). Covered by the host's `vzdump` backup,
  archives off-host.
- **Firebase / FCM** — data-only push tickle (`{"type":"sync"}`) behind a `PushSender`
  interface; failure means a *late* notification, never a lost message.
- **GitHub Actions** — CI for both jobs (backend + Android).

## Secrets — what each is and where it lives

Never in git. Named here; the value lives where noted.

| Secret | Lives in | Notes |
|---|---|---|
| Hub `agent_token` | hub `config.yaml` (gitignored) | The single bearer token the agent authenticates with. **Distinct per environment** — never shared between staging and prod. Mint with `jarvis-app generate-agent-token`. |
| `fcm_credentials_path` + `fcm_project_id` | hub `config.yaml` | FCM service-account credential for push (both prod and staging use `push_backend: fcm`). |
| `google-services.json` | `android/app/google-services.json` (gitignored) | Firebase client config. |
| `GOOGLE_SERVICES_JSON` | GitHub Actions secret | The same file, for CI builds. |
| Read-only deploy key | on the LXC, `~/.ssh/…` (gitignored) | Per-repo, pinned via `git config core.sshCommand`, so the box never offers a different repo's key. |
| Agent `.env` | agent box `…/secrets/.env` | `APP_HUB_URL`, `APP_HUB_BOT_TOKEN` (= the hub's `agent_token`), `APP_OWNER_USER_ID`. |

## Hub — from a clean checkout

```bash
cd hub
python3 -m venv .venv && . .venv/bin/activate
pip install -e .                    # editable: the package loads schema.sql relative to __file__
cp config.example.yaml config.yaml  # fill in absolute storage_dir, public_base_url, agent_token
export JARVIS_APP_CONFIG=$PWD/config.yaml
jarvis-app create-user <username>   # prompts for a password; the app logs in with this
uvicorn jarvis_app_backend.app:app --host 127.0.0.1 --port 8000 --no-proxy-headers
```

- **`config.yaml`** (gitignored) is written by hand (see `hub/config.example.yaml`). Keys: `storage_dir` (absolute path where SQLite +
  attachments live), `public_base_url` (this hub's own URL), `agent_token`, `push_backend`
  (`fcm` or `noop`), and `fcm_project_id` + `fcm_credentials_path` when `push_backend: fcm`.
- **`--no-proxy-headers` is non-negotiable** behind Funnel (`docs/hub/deploy.md §2`).
- Tests: `.venv/bin/pytest tests -q`. Contract: `.venv/bin/python scripts/export_contract.py` regenerates
  `docs/contracts/CLIENT_CONTRACT.md` + `docs/contracts/client_contract_version.txt`; `--check` gates drift in CI.
- Schema changes are **migrations** (`hub/jarvis_app_backend/migrations/NNNN_*.sql`),
  applied automatically on boot — never a manual wipe.
- The onboarding deep link: `jarvis-app print-qr` emits `jarvisapp://connect?base_url=…`.
- CLI: `create-user`, `reset-password`, `list-devices`, `revoke-device`, `print-qr`,
  `generate-agent-token`.

## App — from a clean checkout

```bash
cd android
# place google-services.json at android/app/ (or set GOOGLE_SERVICES_JSON in CI)
./gradlew installDebug     # or installRelease (release signs with the debug keystore —
                           # a personal app never on Play Store needs no real keystore)
```

- **Debug and release install side by side** (`com.jarvis.app.debug` vs `com.jarvis.app`), so
  one phone can hold a staging-facing debug build and a prod-facing release build at once.
- The hub URL is **not baked in** — it is supplied at onboarding via the
  `jarvisapp://connect?base_url=…` deep link, so the same build points at any hub.
- The build bakes `BuildConfig.CONTRACT_VERSION` from `docs/contracts/client_contract_version.txt`. If it does
  not match the hub's `/v1/health` `contract_version`, the app shows a non-dismissable
  **"Update the app"** and freezes the chat — the staleness tripwire (`§7c`). Build against the
  same ref the hub runs.

## Shipping a change

A change is one of two classes, decided by **whether it touches the contract** (a model, an
endpoint, or the schema — does `contract_version` shift?):

- **Client-only (no contract change):** the running hub + agent are untouched. Just build and
  install a new APK in-place.
- **Contract change:** hub + agent + app must move **together** (`§7c`). If the schema changed,
  ship a migration. Prove on staging, then promote to prod, then cut the APK.

The loop, and the discipline: **iterate locally → prove on staging → merge to `main` → promote
to prod.** Staging runs the branch; prod runs `main`; you prove before you merge. Three unified
monorepo skills drive it:

- **`deploy-stage`** — deploy a branch to staging Hub/Agent + Debug APK, prove live, merge to `main`.
- **`deploy-promote`** — promote `main` to prod Hub/Agent + Release APK in-place.
- **`deploy-rollback`** — emergency prod rollback for Agent or Hub.

**Backups & recovery:** prod's `vzdump` runs and leaves the host. The restore drill is deferred
(`D51`) — the app is a secondary channel (Telegram is primary) and its transcript is recoverable
via the agent's own history, so the hub is not a sole store. Migrations are **forward-only**: a
bad one is a one-way door whose safety net is the staging rehearsal (see the skills).
