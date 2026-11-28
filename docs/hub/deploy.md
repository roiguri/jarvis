# Deploy — invariants

How the hub is served and kept alive. **Invariants, not a runbook** — the *why* behind
each load-bearing choice, so a later change knows what it must not break. Host identifiers
are placeholders (`‹hub›.‹tailnet›.ts.net`, `‹svc-user›`, `‹port›`, `‹ctid›`); the real
values live on the box and in gitignored `config.yaml` (CLAUDE.md).

The hub runs on an existing unprivileged LXC that already carried a prior app — its
Tailscale node, `/dev/net/tun`, and Funnel were reused, not rebuilt. Deploy is a git
checkout under `/opt/‹hub-dir›`, an editable install into a venv beside it, config and
storage in the same tree, and one systemd unit.

## 1. Funnel is the TLS terminator; uvicorn binds loopback

The public `https://‹hub›.‹tailnet›.ts.net` URL **is** Tailscale Funnel. It terminates TLS
at Tailscale's edge and reverse-proxies to `127.0.0.1:‹port›`, where uvicorn listens. No
Caddy, no port-forward, no HTTPS cutover — Funnel from day one. The listening port is
**loopback-only and invisible to clients**; its exact number is a spare picked during a
staged replace and carries no meaning — do not attach any to it.

`tailscale serve` is tailnet-only; **`tailscale funnel`** is what exposes it publicly. They
are different verbs — `serve` silently drops public exposure.

## 2. Proxy-header trust must be OFF — and it lives in the unit, not the app

`ExecStart` runs uvicorn with **`--no-proxy-headers`**. This is non-negotiable, and it
cannot be fixed in app code. Because tailscaled always proxies to uvicorn from loopback,
uvicorn's *peer* is `127.0.0.1` on every request. With proxy-header trust on (uvicorn's
default, or the prior deploy's `--forwarded-allow-ips 127.0.0.1`), uvicorn rewrites
`request.client` from `X-Forwarded-For` **before any app code runs** — so a forged XFF
becomes the "peer address," silently pre-empting `_client_ip`'s Funnel-header gate
(`routes/auth.py`, architecture §6). Once the ASGI scope's client is laundered, the app
cannot undo it. So the disable belongs in the unit that starts the process.

**Proven on the real server, not `ASGITransport`:** a request straight at loopback with a
forged `X-Forwarded-For` and no `tailscale-funnel-request` header buckets the login limiter
by the real peer (`127.0.0.1`), not the forged value — 20 distinct forged IPs shared one
bucket and tripped it. `ASGITransport` has no uvicorn layer, so only a live server can
catch proxy-header trust shipping on.

## 3. XFF is trusted only behind the Funnel header, rightmost entry — and Funnel appends

`_client_ip()` trusts `X-Forwarded-For` **only** when `tailscale-funnel-request: ?1` is
present, and reads the **rightmost** entry. That is correct only if Funnel *appends* its
observed client IP to the right of any client-supplied value. **Confirmed against the real
edge:** a request through Funnel carrying a client-prepended `X-Forwarded-For: 9.9.9.9`
bucketed by Funnel's appended real client IP — a second request with a different
client-supplied value hit the *same* bucket, and the loopback bucket stayed untouched
(proving the header is present and the real IP is used, not a silent loopback fallback).
**If a future Tailscale release prepends instead, `_client_ip` reads the wrong end and the
choice flips — re-verify after upgrades.**

## 4. Backups leave the host — the restore drill is deferred (D51)

A scheduled vzdump covers the LXC and its archives **leave the host** (off-host sync), so a
host failure that took the box cannot take the backups with it. Backups keep running — cheap
insurance.

**The restore drill — proving a backup reconstitutes a working hub — is deferred (D51), and the
premise that once demanded it is corrected.** This section originally called the hub the *sole*
store of the transcript, which would make an untested backup an unacceptable risk. It is not the
sole store: the **app is a secondary channel** (Telegram is primary) and its transcript is
**recoverable** — the agent keeps its own history log — so losing the hub's DB loses no
conversation that has no other home, and the code itself redeploys from git in minutes. A restore
would only ever protect data that already has a second copy. **Revisit trigger:** the app becomes
the primary/sole record, or the hub starts holding sole-copy data with no other home — un-mirrored
**attachment blobs** are the live candidate (the agent's text log would not hold them).

## 5. Deploy is an editable install from a git checkout

The package reads data files (`schema.sql`) **relative to `__file__`**, so it must run from
its source tree — an **editable** install (`pip install -e`), matching CI. A non-editable
install drops the data files and the hub crashes on first DB init. Redeploy is therefore
`git fetch && git checkout && pip install -e && restart`, and the checkout records the
deployed SHA on the box (what A7's one-command redeploy builds on). The box reads the repo
through a **read-only deploy key scoped to this one repo**, pinned via per-repo
`core.sshCommand` so it never offers a different repo's key.

## 6. The unit — hardening and shape

Mirrors the platform's service-hardening baseline, plus a `ReadWritePaths` scoped to the
storage dir (required because `ProtectSystem=strict` makes the rest of the tree read-only),
and **no** dependency on any agent service — the agent long-polls *in*; the hub does not
start it. `Restart=always`, so a killed process returns (verified: killed the worker,
systemd restarted it, health stayed green).

```ini
[Unit]
Description=Jarvis Hub (jarvis-app backend)
After=network-online.target
Wants=network-online.target

[Service]
User=‹svc-user›
Group=‹svc-user›
WorkingDirectory=/opt/‹hub-dir›
Environment=JARVIS_APP_CONFIG=/opt/‹hub-dir›/config.yaml
ExecStart=/opt/‹hub-dir›/.venv/bin/uvicorn jarvis_app_backend.app:app --host 127.0.0.1 --port ‹port› --no-proxy-headers
Restart=always
RestartSec=2
NoNewPrivileges=yes
PrivateTmp=yes
ProtectSystem=strict
ProtectHome=yes
ReadWritePaths=/opt/‹hub-dir›/storage
RestrictSUIDSGID=yes

[Install]
WantedBy=multi-user.target
```

## 7. Two environments on one LXC — prod public on 443, staging public on 8443

Continuous development needs a live hub to rehearse a change before it touches the prod
transcript, so the box runs **two** independent hub deployments — prod and staging — each with
its own systemd unit, loopback port, gitignored `config.yaml` (holding its **own** `agent_token`),
storage dir, git checkout, and venv, under `/opt/‹hub-dir›` and `/opt/‹staging-dir›`. Prod is
served on **443**, staging on **8443** (both Funnel-eligible ports).

**Both are public — staging is Funnel, not `serve`.** The first design made staging *tailnet-only*
via `tailscale serve`, on the premise that its consumers (the staging agent, the debug build) reach
hubs over the tailnet. They do not: **the agent runs off-tailnet and reaches even prod through the
public Funnel**, so a tailnet-only staging hub is unreachable by its own only consumer (a silent TCP
timeout, since `serve` refuses off-tailnet clients). So staging is `tailscale funnel --https=8443` —
public, like prod. The second public surface is acceptable, not gratuitous: staging runs the same
hardened code, so **§2 and §3 apply to it unchanged** (`--no-proxy-headers` + the app's Funnel-gated
`_client_ip` — Funnel proxies staging from loopback too, so uvicorn's peer is `127.0.0.1` there as
well), and staging holds only disposable dev data. **Revisit trigger — if the agent is ever brought
onto the tailnet, staging returns to `serve`** and drops the public surface (the preferable end
state, deferred only because the agent is off-tailnet today).

**Staging is never backed up.** It holds nothing you would miss — it is the migration **test bed**
(a schema change is proven on staging, then prod) and the redeploy target. §4's off-host vzdump
covers prod's storage only.

**One agent per hub, ever.** The bot API has a single shared `offset` cursor: two agents polling
one hub both advance it, each acking updates the other never fetched — lost messages and false ✓✓.
So each hub has exactly one agent, authenticated by *that hub's own* `agent_token`; the staging
agent talks only to staging, the prod agent only to prod, and a token is never shared across the
two. This rule exists because it was violated: the staging agent had been double-polling prod, and
untangling that is what this two-environment split is for.

**Staging runs `push_backend: fcm`, and it did not until 2026-08-12.** A hub's `config.yaml` is
gitignored (it holds the `agent_token` and the FCM credential path), so nothing in the repo records
which backend an environment runs — and staging had silently defaulted to `noop` for its entire
life. Every staging "tickle" logged `tickled N device(s)` and sent nothing, which is exactly what a
working send looks like in the log: the noop sender is counted and logged identically. That cost
most of a day's debugging aimed at the client, the device, and FCM before the config was read.
**A rebuilt staging box comes back as `noop` unless this is set deliberately**, so set it, and
prove it with a real send rather than the log line.

**Both hubs read the same FCM service-account file** (staging's `fcm_credentials_path` points into
prod's directory). At single-user scale this is workable and it is what runs today, but it was
arrived at by inheritance rather than chosen: one credential means a staging mistake and a prod
mistake are the same credential's problem, and rotating for one rotates for both. **Not ruled on** —
recorded here so the next person meets a decision rather than an accident.

**A hub wipe forces an agent restart.** The agent holds its poll `offset` in memory. Wiping a hub's
DB restarts `bot_updates` ids low, so an agent left running keeps requesting `offset > ‹old-max›`
and silently skips every new update — the bot-API twin of the client's rebuilt-hub problem (the
history-epoch re-sync). After any hub reset, restart its agent so the offset re-reads the fresh low
cursor. No env change is needed — URL and token are unchanged; the restart *is* the fix.

## Re-verifying the edge from off-tailnet

Invariants 2 and 3 can only be checked from *outside* the tailnet: on it, MagicDNS
resolves the hub to its `100.x` address and shortcuts past Funnel, so the request never
crosses the edge that stamps `tailscale-funnel-request` and rewrites `X-Forwarded-For`. A
dev box that shares a host's Tailscale (WSL under a Windows host, say) counts as *on* the
tailnet — its `curl` will quietly go direct.

To force the public path without leaving the tailnet: resolve the Funnel host's **public**
ingress IP through a public resolver — MagicDNS will not return it, so ask over DoH:
`curl 'https://1.1.1.1/dns-query?name=‹hub›.‹tailnet›.ts.net&type=A' -H 'accept: application/dns-json'`.
Then pin it: `curl --resolve ‹hub›.‹tailnet›.ts.net:443:‹ingress-ip› https://‹hub›.‹tailnet›.ts.net/…`.
A `remote_ip` of the public ingress (not `100.x`) confirms the request went over Funnel.
This is how invariant 3's "re-verify after a Tailscale upgrade" is actually run — and the
login-limiter checks need distinct usernames per attempt (the per-IP limiter, `20/min`, is
the one that proves XFF bucketing; the per-username one would trip first and mask it).
