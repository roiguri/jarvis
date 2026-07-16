# A-deploy — runbook

**Phase:** A-deploy (Track A). **Shape:** infrastructure, not a code slice — so this is a
sequenced runbook, not a build↔review↔gate loop. Deleted at phase close; the commits and
`docs/design/deploy.md` are the record.

Host identifiers are placeholders here (`<hub>.<tailnet>.ts.net`, ports) — real values live on
the box and in gitignored `config.yaml` (CLAUDE.md).

## Ground truth (discovered read-only)

The hub's LXC already exists and is a proven Funnel target:

- Debian 12 **unprivileged** LXC, deploy user `<svc-user>`, code under `/opt`.
- Tailscale node up; `/dev/net/tun` already granted; **Funnel ON**, `/` → `127.0.0.1:<old-port>`.
- Prior app (`jarvis_app`, the Telegram-era backend) deployed there under two root-owned units:
  the backend (`--forwarded-allow-ips 127.0.0.1` — **proxy-trust ON, the bug this phase fixes**)
  and a stub-agent fixture. Nothing depends on either (Jarvis is still Telegram; no phone paired).
- The deploy user's sudo is scoped to `systemctl restart/status` of the two prior units **only** —
  no unit edits, no `daemon-reload`, no Funnel change, no Proxmox. Every privileged step is the
  operator's; the runbook writes the exact content.

## Execution split

| Step | Who |
|---|---|
| Deploy new hub code + venv + `config.yaml` into `/opt`, run it manually on a spare port | **Claude** (SSH, unprivileged) |
| Read the prior root-owned unit files before anything is replaced | **Operator** (`sudo systemctl cat …`) |
| Install/enable the new systemd unit, `daemon-reload` | **Operator** (Claude writes it) |
| Flip Funnel to the new port | **Operator** (or Claude if `<svc-user>` is the Tailscale operator) |
| Off-tailnet verify drills | **Claude** |
| Retire prior units + prior code | **Operator** (Claude proposes; reads before delete) |
| vzdump coverage + restore drill (Proxmox host) | **Operator** (Claude specifies) |

## Steps

### 0 — Prereqs
- [ ] Operator confirms in the Tailscale admin console: MagicDNS on, HTTPS certificates on.
      (Funnel already serves, so effectively confirmed — a look, not a change.)
- [ ] Operator: `sudo systemctl cat jarvis-app-backend jarvis-stub-agent` → paste, so we know
      exactly what we retire (ExecStart, WorkingDirectory, any timers/After=).
- [ ] Operator creates `/opt/<hub-dir>` owned by `<svc-user>` (only `/opt` write needs root).

### 1 — Deploy new hub alongside old (Claude, unprivileged)
- [ ] Sync this repo's `backend/` to `/opt/<hub-dir>` (rsync from the working tree; exclude `.git`,
      `storage/`, `.venv`, `__pycache__`). Fresh venv, `pip install .` — a **separate** venv from the
      prior app so the shared `jarvis_app_backend` package name cannot collide.
- [ ] Write `/opt/<hub-dir>/config.yaml` (gitignored on the box): `storage_dir`, `agent_token`
      (`jarvis-app generate-agent-token`), `public_base_url = https://<hub>.<tailnet>.ts.net`.
- [ ] `jarvis-app create-user <you>` — needed to exercise login in the verifies.
- [ ] Run manually, loopback, spare port, **proxy trust OFF**:
      `uvicorn jarvis_app_backend.app:app --host 127.0.0.1 --port <new-port> --no-proxy-headers`
- [ ] Local smoke: `curl 127.0.0.1:<new-port>/v1/health` → ok.

### 2 — New systemd unit (operator installs; Claude writes)
- [ ] Unit runs uvicorn as `<svc-user>`, `--host 127.0.0.1 --port <new-port> --no-proxy-headers`,
      `Restart=always`, `WorkingDirectory=/opt/<hub-dir>`, env pointing `JARVIS_APP_CONFIG` at the
      config. `--no-proxy-headers` is load-bearing — architecture §6 and `routes/auth.py` `_client_ip`.
- [ ] Operator: install → `daemon-reload` → enable → start. Confirm it serves on `<new-port>`.
- [ ] Restart-durability sanity (A2 invariant): restart the unit, confirm the bot long-poll/updates
      surface recovers.

### 3 — Flip Funnel + off-tailnet verify (Claude drives verify)
- [ ] Repoint Funnel `/` → `127.0.0.1:<new-port>` (`tailscale serve` / `tailscale funnel`).
- [ ] **From off-tailnet** (force public DNS so MagicDNS can't shortcut):
  - [ ] `/v1/health` answers over HTTPS.
  - [ ] **SSE flushes, not buffers** — open `curl -N …/v1/events` (device token), trigger a message
        via the bot API, confirm it arrives within ~a second, not in a clump. *The failure that would
        quietly gut the design.* If it buffers, the fix is app-side (`X-Accel-Buffering: no` /
        `Cache-Control: no-cache` on the SSE response) — that would be a code slice, flagged then.
  - [ ] **Forged-XFF login** against the real server: POST `/v1/auth/login` with a forged
        `X-Forwarded-For` and **no** `tailscale-funnel-request` header → must bucket by peer address,
        not the forged IP (a repeat from the forged IP is still refused). Proves `--no-proxy-headers`
        actually took — `ASGITransport` can't catch this.
  - [ ] **Rightmost-XFF** through Funnel: send `X-Forwarded-For: 9.9.9.9, <anything>` **through** the
        edge → limiter buckets by Funnel's appended real client IP, not `9.9.9.9`. Settles the one
        assumption A1.3c couldn't verify off-tailnet (append vs prepend). If Funnel *prepends*,
        `_client_ip` reads the wrong end and the choice flips — a code fix, flagged then.

### 4 — Retire the prior deploy (operator; Claude proposes, reads first)
- [ ] Stop + disable + remove `jarvis-app-backend` and `jarvis-stub-agent` units; `daemon-reload`.
- [ ] Remove prior code/venv under the old path (after the unit-file read in step 0 confirms nothing
      else references it).

### 5 — Backups + restore drill (operator, Proxmox host; Claude specifies)
- [ ] Confirm the LXC is in the existing vzdump job (add it if not); confirm backups **leave the host**.
- [ ] Take a backup, **restore drill**: restore to a scratch LXC and confirm the hub boots and serves
      from it. The transcript is the hub's sole copy (architecture §4) — the drill is the point.

### 6 — Close
- [ ] Paste every verify output (health, SSE flush, both XFF checks, restore-drill boot).
- [ ] Write `docs/design/deploy.md` — invariants (proxy-trust-off, Funnel-as-TLS, rightmost-XFF,
      backups-leave-host), not commands.
- [ ] Tick A-deploy; delete this file; merge `--no-ff`.
