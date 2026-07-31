# Push — invariants

The hub-side push subsystem: a `PushSender` seam, its FCM backend, and the rule that
wakes a phone when the agent speaks. What each invariant protects, and what breaks if it
changes. Scoped to the subsystem, not to FCM — FCM is the one live backend, an example
inside the general shape, not its subject.

## 1. Push is an accelerator, never the source of truth

A tickle exists to make a **closed** app sync sooner. The transcript is reconstructed by
cursor sync regardless (`since_id`), so a **dropped or failed tickle means a message is
late, never lost** (architecture §6b). Everything else here follows from that one fact:

- A push failure is **swallowed and logged, never raised, never retried**, and above all
  never touches the request that triggered it. `notify_new_message` wraps its whole body in
  a catch that only logs.
- Nothing about push may **stall or fail the agent's `POST /bot/v1/messages`**. If push
  were on the response path, a slow FCM call would hold the agent's turn hostage — the
  opposite of an accelerator.

Change this — make a caller wait on a tickle, or surface its failure — and you have coupled
the durable path to the best-effort one, which is the mistake the whole design avoids.

## 2. The `PushSender` seam is the extensibility; a backend is not

One interface — `async send(token, data, *, high_priority) -> PushResult` — selected by
`config.push_backend`. Three implementations ship: `NoopSender` (the **default**, so a hub
with no push configured has an unaffected send path), `RecordingSender` (records its calls,
so the fire path is visible in the log and in tests), and `FcmSender` (the one live
backend). A second network backend (ntfy, deferred `D48`) is a **drop-in added the day it is
selected**, with a real reader and its own config — not carried speculatively. The seam,
not any one class, is what keeps that cheap.

`PushResult` is `OK` / `UNREGISTERED` / `ERROR`. Only `UNREGISTERED` acts (invariant 5);
`OK` and `ERROR` fall through to nothing — an `ERROR` is transient and must **never** prune a
live registration.

## 3. Fired on an agent message, never the user's own

The tickle fires on `message_created` **only for `role != "user"`**. A user's own send must
never wake their phone about the sentence they just typed. Two guards, deliberately
redundant (architecture §A4's "two cheap guards on a silly failure"): the **only** call site
that schedules a push is the agent-send path (`routes/bot.py`, which hardcodes
`role="assistant"`), **and** `notify_new_message` itself early-returns on `role == "user"`.
The guard is on the exact string `== "user"`, not `!= "assistant"` — the latter would wake
the phone for every future role.

## 4. Fire-and-forget, off the response path

The tickle is scheduled with `asyncio.create_task` **after** the response is built, its task
**retained in a set** (a bare `create_task` can be garbage-collected mid-flight) and dropped
by a done-callback that logs any exception (an un-retrieved task exception is a silent
failure). This is what makes invariant 1's "never stall the caller" true in code.

## 5. Cleanup is skip-at-send, not cascade

`logout` and `revoke-device` are **soft-deletes** (`revoked_at`), so a signed-out device's
row survives and its `push_registrations` row with it — the `ON DELETE CASCADE` never fires
on those paths. So the guarantee that a revoked phone is never woken lives in the **send**:
`get_active_registrations` reads only registrations whose device has `revoked_at IS NULL`.
The guard runs every send; it does not depend on the table staying tidy. The FK cascade
still exists, but it covers **only a hard delete** of a user or device (still the load-bearing
`foreign_keys=ON` test — SQLite ignores the cascade in silence without the pragma). There is
**no unregister endpoint**: a revoked registration goes inert by the filter, and a dead FCM
token is pruned by invariant 6.

A registration is **per-device, upserted** (`device_id` is the PK) — a token rotation
replaces the row rather than growing a second.

## 6. A dead token prunes its own row

When a send returns `PushResult.UNREGISTERED`, the notify layer **deletes** that
registration — the one place a row leaves this table outside a hard-delete cascade. The
sender stays pure (it reports a result; it does not touch the table); the **notify layer
owns pruning**. Only `UNREGISTERED` prunes — an `ERROR` is a transient failure and pruning on
it would evict a live device.

## 7. FCM specifics (the one live backend)

- **Data-only:** the body carries `data` (`{"type":"sync"}`) and **no `notification` key** —
  a `notification` key would let the OS auto-display it instead of handing the payload to the
  app for a silent sync (architecture §6b).
- **`android.priority` is `"HIGH"` — uppercase.** FCM v1's `AndroidMessagePriority` enum is
  parsed **case-sensitively**; a lowercase `"high"` is rejected or silently downgraded to
  normal, defeating the one property push exists for (a reminder at 18:00, not 19:40). A
  mocked transport cannot catch this — it echoes whatever bytes it is given — so this is
  proven only by a live send (the slice-5 proof: real FCM accepted the `HIGH` body and
  complained only about the token).
- **Auth:** a service-account credential mints an OAuth token (scope
  `https://www.googleapis.com/auth/firebase.messaging`), cached and refreshed **off the event
  loop** — `google-auth`'s refresh is a blocking network call, threadpooled like any other
  (§4), including the first cold-start mint (there is no cached token to skip it with).
- **The credential is a secret on the box**, its *path* in gitignored `config.yaml`
  (`fcm_credentials_path`), never in git — the `agent_token` model. On the hardened LXC unit
  it must **not** live under `$HOME` (`ProtectHome=yes` makes it invisible to the service); a
  path under `/opt`/`/etc` that `ProtectSystem=strict` still allows reading.

## 8. Nothing blocks the loop

Every blocking hop is threadpooled: the registration reads/writes and the delete
(`run_in_threadpool`), and the `google-auth` token refresh. The FCM send is async on
`httpx`. This is the general §4 rule; push is the first subsystem that dials *out*, so it is
the first to hold a token and an outbound client — both handled so the one uvicorn worker is
never parked on a network round-trip.

**Known limitation:** the `FcmSender`'s `httpx.AsyncClient` is process-lifetime and not
explicitly closed on shutdown. Benign — it dies with the worker, which `Restart=always`
brings straight back — but a graceful shutdown would close it.
