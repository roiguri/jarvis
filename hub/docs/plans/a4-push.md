# A4 — Push (hub half) · slice plan

**Branch:** `phase/a4-push` · **Phase spec:** IMPL §A4 · **Why:** ARCH §4 (one-worker / nothing blocking), §5 (contract), §6b (push path).

Hub-side only. The client receiver, the device round-trip, and the cross-surface glass pass are **M-push's** — see *Handed to M-push* at the foot.

## Locked decisions (made with the user before slicing)

- **Sender = hand-rolled FCM HTTP v1** on `httpx` + `google-auth` — *not* `firebase-admin` (it drags in ~35 pkgs / 81 MB of grpc/firestore/storage this architecture never calls). `httpx` is promoted from a dev dep to a **runtime** dep. Token refresh is a synchronous `google-auth` call and **must** be thread-offloaded (`run_in_threadpool` / `asyncio.to_thread`) — ARCH §4. The send itself is async on `httpx`, so it never blocks the loop.
- **Cleanup of a signed-out phone = skip-at-send, not cascade.** IMPL §A4 claimed logout/`revoke-device` clean up "on their own" via `ON DELETE CASCADE`. That is **false against the code**: both are soft-deletes (`UPDATE devices SET revoked_at`), so the row is never deleted and the cascade never fires on those paths. The chosen mechanism: **the send path skips devices whose `revoked_at` is set** — a revoked phone is never tickled. The FK cascade stays, but only for the real hard-delete chain (delete a user/device → its registrations vanish), which is the `foreign_keys=ON` test. This correction is **slice 0**.
- **Push is best-effort** (ARCH §6b: "an accelerator over cursor sync — failure means late, never lost"). A push send is **fire-and-forget** off the bot POST response and **swallows its own errors** — a failed tickle must never fail the agent's message send.
- **`NoopSender` keeps the code unblocked** — every code slice below verifies without Firebase. The real FCM setup + credential is the last step (slice 5, a runbook), and even it is proven **glass-free** (FCM accepts a send / rejects a bogus token), not against a phone.

## Manual conventions

Each slice carries a **Manual** you can run yourself. `$HUB` = the local dev hub (`http://localhost:8000`, one `uvicorn` worker). `$DTOK` = a device bearer token from `create-user` + pairing (see the dev-hub README). `sqlite3` reads go against `backend/storage/jarvis.sqlite`. None of this touches the deployment host.

---

## Slice 0 — Doc fix: the cleanup claim (no code)

**Goal.** Correct IMPL §A4's false "logout/`revoke-device` clean up on their own" claim to the real mechanism (skip-at-send + cascade-for-hard-delete-only), so no code is written against a premise that isn't true.

**Files.** `docs/JARVIS_APP_IMPL.md` (§A4, the line-146 paragraph only). Nothing else — the other cascade references (IMPL 49/51/85, ARCH, `hub-foundations.md`) describe the user→device→registrations *hard-delete* chain, which stays true.

**How.** Load-bearing claim → route through `/jarvis-amend` for the collision check, and a blind reviewer confirms nothing else leans on the old wording. Own commit, ahead of any code.

**Done-when.** `grep -n "clean up on their own" docs/JARVIS_APP_IMPL.md` returns nothing; the paragraph now states the skip-at-send rule and scopes the cascade to hard-deletes.

**Observable.** The doc reads true: §A4 no longer promises a cleanup that the soft-delete revoke can't deliver.

---

## Slice 1 — The table + register endpoint + the cascade

**Goal.** `push_registrations` exists, a device can register its token over `POST /v1/push/register`, and the `foreign_keys=ON` cascade is proven (delete a user/device → its registrations vanish).

**Files.**
- `backend/jarvis_app_backend/schema.sql` — `push_registrations(device_id PK → devices ON DELETE CASCADE, platform, token, created_at, updated_at)`. One row per device; re-register **upserts** (`ON CONFLICT(device_id) DO UPDATE`).
- `backend/jarvis_app_backend/push/__init__.py`, `push/models.py` (`PushRegisterRequest {platform, token_or_topic}` — a contract model), `push/db.py` (`upsert_registration` **only** — the read helper lands in slice 3, where the fire hook first reads registrations; a stub now would be dead code, CLAUDE.md).
- `backend/jarvis_app_backend/routes/push.py` — `POST /v1/push/register`, `Depends(require_device)`, upsert for `ctx.device_id`, `204`.
- `backend/jarvis_app_backend/app.py` — mount the router.
- `scripts/export_contract.py` / `docs/CONTRACT.md` — regenerated (never hand-edited).
- `backend/tests/test_push_register.py`.

**Design notes for the builder.** `platform` is `Literal["android"]` — the only client platform; §7c makes adding one later free, so don't widen it speculatively. The wire field is `token_or_topic` (ARCH §5, line 208); the column is `token`. Device identity comes from the bearer token (`require_device`), never from the body — a device registers *itself*.

**Done-when.** `pytest backend/tests/test_push_register.py backend/tests/test_contract_drift.py`
- register creates exactly one row; re-register with a new token **updates in place** (still one row);
- delete the user (direct `DELETE`, as no endpoint does) → its devices **and** their registrations are gone;
- `foreign_keys=ON` proven: the same test with the pragma off would leave orphans (the assertion that "can actually fail").

**Manual.**
```bash
# register
curl -s -X POST $HUB/v1/push/register -H "Authorization: Bearer $DTOK" \
  -H 'Content-Type: application/json' -d '{"platform":"android","token_or_topic":"tok-abc"}' -i | head -1
# → HTTP/1.1 204 No Content
sqlite3 backend/storage/jarvis.sqlite \
  "SELECT device_id, platform, token FROM push_registrations;"
# → <your device_id>|android|tok-abc
# re-register with a rotated token → still ONE row, token updated
curl -s -X POST $HUB/v1/push/register -H "Authorization: Bearer $DTOK" \
  -H 'Content-Type: application/json' -d '{"platform":"android","token_or_topic":"tok-xyz"}' -o /dev/null
sqlite3 backend/storage/jarvis.sqlite "SELECT count(*), token FROM push_registrations;"
# → 1|tok-xyz
```

---

## Slice 2 — The sender abstraction + config selection (scaffold)

**Goal.** A `PushSender` seam with the two non-network implementations, selected by config at startup and reachable on `app.state`. No message fires a push yet — this is deliberately a scaffold (it shows only a startup line).

**Files.**
- `backend/jarvis_app_backend/push/sender.py` — `PushResult` enum (`OK` / `UNREGISTERED` / `ERROR`), `PushSender` protocol (`async def send(token, data, *, high_priority) -> PushResult`), `NoopSender`, `RecordingSender` (appends `(token, data)` to an in-memory list + logs; returns `OK`).
- `backend/jarvis_app_backend/config.py` — `push_backend: Literal["noop","recording"] = "noop"`. The Literal is **widened** to add `"fcm"` in slice 4, when that sender exists — listing it here would map `build_push_sender` to an unbuilt class and let config validate a backend with nothing behind it (§7c makes the later widening free). (`ntfy` is deferred, `D48`.)
- `backend/jarvis_app_backend/app.py` — build `app.state.push_sender` from config at startup (near `event_hub`).
- `backend/tests/test_push_sender.py`, `backend/tests/test_config.py` (extend).

**Done-when.** `pytest backend/tests/test_push_sender.py backend/tests/test_config.py`
- `push_backend` selects the matching sender; unknown value → config validation error;
- `NoopSender.send` returns `OK` and does nothing; `RecordingSender` records the call.

**Observable.** A scaffold — nothing on the wire. Startup log names the selected backend (`push backend: noop`). Say so; don't invent an interaction.

**Manual.**
```bash
# default config: no push_backend key
$HUB startup log → "push backend: noop"
# set push_backend: recording in config.yaml, restart → "push backend: recording"
```

---

## Slice 3 — Fire on an agent message, skip user + revoked (the visible filter)

**Goal.** An agent message tickles every **active** registration; a user message tickles nothing; a **revoked** device is skipped. `RecordingSender` makes all three visible. This is the phase's core checkpoint.

**Files.**
- `backend/jarvis_app_backend/push/notify.py` — `notify_new_message(app_state, message)`: return early if `message.role == "user"`; else read `get_active_registrations` (JOIN `devices`, `WHERE revoked_at IS NULL`) off the loop (`run_in_threadpool`, its own short-lived connection since the request conn is gone by the time this runs), then `await sender.send(token, {"type":"sync"}, high_priority=True)` for each. All exceptions caught and logged — **never raised**.
- `backend/jarvis_app_backend/push/db.py` — `get_active_registrations` (the revoked-filter JOIN).
- `backend/jarvis_app_backend/routes/bot.py` — after the `role="assistant"` `message_created` publish (line ~222), schedule the notify as a **fire-and-forget** background task with a done-callback that logs any exception. Do **not** await it in the handler.
- `backend/tests/test_push_notify.py`.

**Design notes for the builder.** The `role != "user"` guard lives **in the helper**, not only at the call site — cheap belt-and-suspenders (IMPL §A4's "two cheap guards" ethos), and correct if the helper is ever reused. The fire-and-forget scheduling is the one genuinely subtle thing here (§4: the send is async so it never blocks; the DB read is threadpooled; a slow/failed FCM never touches the response) — it is the reason this is its own slice.

**Done-when.** `pytest backend/tests/test_push_notify.py`
- agent `POST /bot/v1/messages` → `RecordingSender` holds exactly one tickle, data `{"type":"sync"}`, `high_priority=True`;
- user `POST /v1/messages` → **zero** tickles;
- a registration whose device is revoked → **not** tickled;
- no registrations → no error; a sender that raises → the message is still created and the handler still returns `200`.

**Manual** (config `push_backend: recording`):
```bash
# ensure a device is registered (slice 1). Send an AGENT message:
curl -s -X POST $HUB/bot/v1/messages -H "Authorization: Bearer $AGENT_TOKEN" \
  -H 'Content-Type: application/json' -d '{"text":"reminder: standup 9am"}' -o /dev/null
# hub log → "push: tickled 1 device(s)"  (one recorded send, data {"type":"sync"})
# Send a USER message → NO tickle line:
curl -s -X POST $HUB/v1/messages -H "Authorization: Bearer $DTOK" \
  -H 'Content-Type: application/json' \
  -d '{"client_msg_id":"'"$(uuidgen)"'","client_ts":"2026-07-31T09:00:00Z","text":"hi"}' -o /dev/null
# hub log → (nothing)
# Revoke the device, send an agent message again → NO tickle:
python -m jarvis_app_backend.cli revoke-device <device_id>
curl -s -X POST $HUB/bot/v1/messages -H "Authorization: Bearer $AGENT_TOKEN" \
  -H 'Content-Type: application/json' -d '{"text":"still there?"}' -o /dev/null
# hub log → "push: tickled 0 device(s)"
```

---

## Slice 4 — FcmSender (hand-rolled v1) + prune-on-UNREGISTERED

**NtfySender is deferred (`D48`, decided with the user)** — nothing selects it, so it would ship a class nothing instantiates and `ntfy_*` config nothing reads; the `PushSender` seam keeps it a drop-in for the day a provider swap is wanted. So this slice is the FCM path alone.

**Goal.** The real sender exists and is unit-proven against a mocked transport: `FcmSender` builds a data-only, high-priority v1 message and reads the service-account token off the loop; a `UNREGISTERED` response prunes the dead row. No live network in the tests.

**Files.**
- `backend/jarvis_app_backend/push/sender.py` — `FcmSender`.
- `backend/jarvis_app_backend/push/fcm_auth.py` — service-account credential load + access-token cache/refresh; the refresh (`google-auth`, synchronous) wrapped in `run_in_threadpool`.
- `backend/jarvis_app_backend/push/notify.py` — on `PushResult.UNREGISTERED`, delete that registration (`delete_registration`, threadpooled). This is the only pruning path; it also caps table growth for real tokens that die.
- `backend/jarvis_app_backend/push/db.py` — `delete_registration(conn, device_id)`.
- `backend/jarvis_app_backend/config.py` — **widen `push_backend` to `Literal["noop","recording","fcm"]`** (fcm now exists; ntfy stays out, `D48`), and add `fcm_project_id`, `fcm_credentials_path` (secret; gitignored, like `agent_token`). Also widen `PushResult` to add `UNREGISTERED` / `ERROR` (their producer — `FcmSender` — and consumer — the notify layer's prune — both land here).
- `backend/pyproject.toml` — **promote `httpx` to a runtime dependency**; add `google-auth`.
- `backend/tests/test_fcm_sender.py`, `backend/tests/test_push_notify.py` (extend: prune-on-unregistered via a stub sender).

**Design notes for the builder.** The v1 body is `{"message":{"token":..., "data":{"type":"sync"}, "android":{"priority":"HIGH"}}}` with **no `notification` key** — that is what "data-only" *is*; a `notification` key would let the OS auto-display it (ARCH §6b). **`priority` is `"HIGH"` (or `"NORMAL"`), uppercase** — FCM v1's `AndroidMessagePriority` enum is parsed case-sensitively, so a lowercase `"high"` is rejected (or silently downgraded to normal), quietly defeating the one property this phase exists for. A mocked transport cannot catch this — it echoes whatever bytes it is given — so the literal is only proven at slice 5's live send. Map FCM's `error.status`: `"UNREGISTERED"`/404 → `PushResult.UNREGISTERED`, other → `ERROR`, 200 → `OK`. Never call `.refresh()` bare on the loop — even the first, cold-start refresh must be threadpooled.

**Done-when.** `pytest backend/tests/test_fcm_sender.py backend/tests/test_push_notify.py`
- FcmSender POSTs the exact data-only/high-priority body to `.../v1/projects/<id>/messages:send` (asserted via `httpx.MockTransport`);
- a mocked `UNREGISTERED` → `PushResult.UNREGISTERED` **and** the notify layer deletes that row;
- token refresh goes through the threadpool (asserted, not run on the loop).

**Observable.** Unit-level only — no real network yet. The live proof is slice 5. Say so.

---

## Slice 5 — Firebase setup + live FcmSender proof (runbook)

Not code — a runbook, split by privilege. The **operator/user** drives the Google console and the credential (external dependency + a host change + a secret); the **pilot** writes the exact steps and runs the read-only proof. **The user completed the console half ahead of slice 4** (steps 1-2 below) — recorded here so the runbook matches what exists.

**Console facts (done by the user):**
- The app id is **`com.jarvis.app`**, with a `.debug` `applicationIdSuffix` → **`com.jarvis.app.debug`**. **No username** — the earlier `com.‹username›.jarvis` placeholder was simply wrong, not a redaction. **Both** package ids are registered as separate Android apps in one Firebase project, so the single `google-services.json` carries both client entries — the `com.google.gms.google-services` plugin M-push adds hard-fails on a variant id absent from that file.
- Google Analytics **off** (FCM doesn't need it; it would attach a client dep to carry forever). FCM **v1 API** enabled.
- `fcm_project_id` = the project **slug** (not the display name, not the numeric number) — it goes straight into `.../v1/projects/<project_id>/messages:send`. **A real project id is a host-class identifier: config-only, never in git, and scrubbed from any proof output.**

**Steps.**
1. **[user] — done.** Project created; `com.jarvis.app` + `com.jarvis.app.debug` registered; `google-services.json` downloaded once (merged, both entries) — **held for M-push**, not committed.
2. **[user] — done.** A **minimal-privilege** service account (`jarvis-hub-fcm`, role **Firebase Cloud Messaging API Admin** only — not the default `firebase-adminsdk-…`, which is far broader), its JSON key generated. A **secret**: never committed, never pasted into the repo or a commit message. (Slice 4's auth requests scope `.../auth/firebase.messaging`, which that role satisfies.)
3. **[operator]** Place the service-account JSON **outside the repo** — `~/.config/jarvis-hub/fcm-service-account.json`, `chmod 600`, **not** under `backend/storage/` (that dir is "throwaway, rebuilt on start"). Point `config.yaml` (gitignored) at it via `fcm_credentials_path`; set `fcm_project_id` and `push_backend: fcm`.
4. **[pilot]** Live glass-free proof — no phone required:
   - a **bogus** token → FCM returns `UNREGISTERED`, the hub prunes the row (proves auth, token-refresh-off-loop, payload shape, and pruning against real Google infra);
   - a **real** token (from a dev build, if available) → FCM **accepts** (returns a message name). "Accepted by FCM" is all A4 claims; "the phone woke" is M-push.

**Done-when.** The proof output is **pasted** into the phase-close notes (not inferred, **project id scrubbed**). What a dev-box proof (no real device token) can actually show, and did:
- `[auth] … YES` — the credential mints a real OAuth token (service account + `firebase.messaging` scope + the `_HttpxRequest` shim, all live);
- `[send] HTTP 400` whose only `fieldViolation` is `message.token` ("not a valid FCM registration token") — real FCM **accepted** the data-only `priority: HIGH` body and rejected only the fake token, so the uppercase-priority fix is proven live.

**A live `UNREGISTERED → prune` cannot be shown here** and pairs with **M-push**: a garbage token returns `400 INVALID_ARGUMENT` (malformed), not `404 UNREGISTERED` (well-formed-but-dead) — the latter needs a real device token that has been unregistered, which only exists once the client does. The `404 → UNREGISTERED` mapping and the prune are unit-tested; their live form is M-push's.

**Proof output (2026-08-01, project id scrubbed):**
```
[auth] OAuth access token minted: YES (length 1024)
[send] HTTP 400
[send] body: {"error":{"code":400,"status":"INVALID_ARGUMENT",
  "message":"The registration token is not a valid FCM registration token",
  "details":[...{"field":"message.token",
    "description":"The registration token is not a valid FCM registration token"}]}}
```

**Manual.**
```bash
# push_backend: fcm, fcm_project_id + fcm_credentials_path set. Register a BOGUS token:
curl -s -X POST $HUB/v1/push/register -H "Authorization: Bearer $DTOK" \
  -H 'Content-Type: application/json' -d '{"platform":"android","token_or_topic":"not-a-real-token"}' -o /dev/null
curl -s -X POST $HUB/bot/v1/messages -H "Authorization: Bearer $AGENT_TOKEN" \
  -H 'Content-Type: application/json' -d '{"text":"live proof"}' -o /dev/null
# hub log → "push: FCM UNREGISTERED for <device_id>, pruning"
sqlite3 backend/storage/jarvis.sqlite "SELECT count(*) FROM push_registrations;"
# → 0
```

---

## Handed to M-push (named here so it is not lost)

A4 cannot prove these — they need a device on the receiving end:

- **The device round-trip:** a data tickle wakes the app **with its process not running** (swiped away), which triggers a `since_id` sync. (`FirebaseMessagingService`, the FCM client dep, `google-services.json` placement.)
- **The cross-surface glass pass:** after a tickle to a *closed* app, an **attachment** message, a **confirmation** block, and **read/unread** state all reconcile correctly on sync — the many-surfaces verification the user asked for.
- **The live `UNREGISTERED → prune` round-trip.** A4 proved auth + payload against real FCM with a *fake* token (which returns `INVALID_ARGUMENT`); a genuine `404 UNREGISTERED` needs a *real* device token that has since been unregistered — only reachable once the client exists. Confirm on device that an uninstalled/rotated token prunes its row.
- **The client's own "don't notify me about my own text" guard** (IMPL §A4, line 144) — the second of the two cheap guards; the hub already declines to push a `role:"user"` message (slice 3), the client declines to *notify* for its own.
- **The FCM credential on the LXC — placement + the `ProtectHome` landmine.** Decided with the user (option **a**): a **plain file at a hardened path** (e.g. `/opt/‹hub-dir›/secrets/fcm-sa.json`, `chmod 600`, owned by the service user), `config.yaml` → `fcm_credentials_path` — the **same model as `agent_token`** (already a plaintext secret in `config.yaml`), placed by hand, untouched by redeploys. **It must NOT live under `$HOME`:** the unit sets `ProtectHome=yes` (deploy.md invariant 6), so `~/.config/jarvis-hub/...` — fine on the dev box — is **invisible to the hardened service** on the LXC. `ProtectSystem=strict` leaves `/opt` readable (the hub only reads the key), so no `ReadWritePaths` change is needed. When M-push places it, that fact becomes a deploy.md invariant. (`systemd LoadCredentialEncrypted` was considered and deferred — encrypting only the FCM key while `agent_token` sits in cleartext beside it is uneven; if the bar is raised, both secrets move together.)
- **CI breaks the day M-push applies the `google-services` plugin.** `.github/workflows/ci.yml`'s `assembleDebug` will fail with no `google-services.json` present (it's gitignored — a project-identifier rule, not a confidentiality one: the file holds the project id/number and a package-restricted API key). M-push must arrive with a decision, not a red build — a committed placeholder, a GitHub Actions secret, or `FirebaseOptions` in code with the plugin dropped. Also: add a `.gitignore` rule for `android/app/google-services.json` **before** the file lands.

## Live sections (append as the phase runs)

**Decisions taken (candidates for a doc edit at retro):**
- Signed-out-phone cleanup = **skip-at-send** on `revoked_at`, not cascade (revoke is a soft-delete). Sender selection + FCM creds live in `Config` (like `agent_token`), not raw env — the project has no env-selection pattern. `PushSender.send` returns a `PushResult` so the notify layer, not the sender, owns row pruning (keeps the sender pure).

- Slice 1's `get_active_registrations` was **not** stubbed ahead of its reader (an earlier draft of this plan's slice-1 line called for it). A helper nothing calls is dead code; it lands in slice 3 with the fire hook that reads it. Build + blind review both landed slice 1 without it.
- Slice 2's `push_backend` Literal ships as `["noop","recording"]`, not the four-value list an earlier draft of the slice-2 line named — the same "don't carry what nothing backs" call: `fcm`/`ntfy` have no sender until slice 4, so the Literal widens then (§7c). Likewise `PushResult` ships as `OK` only; `UNREGISTERED`/`ERROR` arrive in slice 4 with their producer (`FcmSender`) and consumer (the prune) — flagged by the slice-2 blind review, consistent with the slice-1 precedent above.

**Deferrals raised (→ receiving phase's doc before the slice lands):**
- `NtfySender` → deferred as `D48` (ARCH §10 + checklist), decided with the user. IMPL §A4 amended to drop it from the built set. Nothing selects it; the `PushSender` seam keeps it a drop-in. Removed from slice 4, which is now the FCM path alone.
- **CI break → M-push** (see *Handed to M-push*): the `google-services` plugin needs a `google-services.json` that CI won't have. Reaches M-push's own doc/plan before that slice lands; recorded here so it isn't discovered as a red build.

## Phase close (not slices — the pilot's, at close)

- `docs/design/push.md` — the **push subsystem invariants** (best-effort accelerator; skip-revoked at send; the `PushSender` seam; data-only/high-priority; pruning owned by the notify layer), general over FCM, with ntfy as the sibling backend. Extend an existing design doc if one already owns this; otherwise a new file.
- Run IMPL §A4 *Verify*; `jarvis-gate` over the branch; tick the checklist; merge `--no-ff`.
