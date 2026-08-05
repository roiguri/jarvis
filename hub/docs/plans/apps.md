# Apps — A6 registry + query relay, M8 first app

Scaffolding for this bin only; deleted at close. Reasoning lives in ARCH §5/§9 and
`docs/design/apps.md`. Branch `phase/apps`.

**Contract change** → hub and agent redeploy together (§7c), and staging runs before merge:
`fake_agent` cannot prove the real agent answers `app_query`.

**Handoffs are staged, one before each slice that needs new agent behaviour** — `B6.1` before `A6.1`,
`B6.2` before `A6.2`, `B6.3` before `M8.3`. Sending all of them at the end would hand Track B a big-bang
change and surface every integration problem at once. Each goes to the **`jarvis-agent`** repo
(B6) through the deploy skills' handoff prompts; none is built here.

**A handoff never blocks the build.** `fake_agent` unblocks local work; the handoff unblocks that
slice's *staging* proof. So an outstanding handoff delays a proof, never a slice — and a handoff
that has not come back is a reason to keep building, not to wait.

**`docs/design/apps.md` is written at close, not now** — invariants are what the subsystem turned
out to need, and writing them against a half-built subsystem records intentions rather than
constraints. The one rule that has to hold *during* the build lives here meanwhile, because it
governs the shape of the slices themselves.

---

## Where this stands — read this first

**The hub half and the agent half are both done. Only the client is left.**

| | |
|---|---|
| `A6.1` registry | **done**, proven on staging |
| `A6.2` relay | **done**, hub-side proven; the round trip awaits a client |
| `B6.1` · `B6.2` · `B6.3` | **done** — all three delivered and verified by the agent author |
| `M8.0` icons · `M8.1` grid | **done** — `M8.1` is the first client ever to read the registry, so the manifest's content is proven |
| `M8.2` edit mode | **built, awaiting review + on-glass sign-off** |
| `M8.3` memory app | **not started — resume here.** Slice rewritten against the updated design mock; see it for what was deferred |

**Staging already runs this branch** (`phase/apps`, `contract_version b124f103398748df`) and the
debug APK on the phone matches it. No redeploy is needed to continue; one *is* needed the moment
the contract changes again.

**What is proven, so a fresh session does not re-prove it.** The agent declares on connect **and
re-declares on reconnect** — verified by restarting the staging hub and watching the registries
refill ~26 s later, which is the one property the in-memory registry depends on. The agent answers
`app_query` on its own consumer, below the LLM, and its own sandbox refuses traversal.

**What is not proven, and why it needs no device token.** No client has ever issued a query, so the
last hop — client → park → agent → result → client — is untested end to end, and the manifest's
*content* (that `ns` really is `memory`, with `list`/`read` as GET) has never been read back.
Borrowing the phone's token is impossible (Keystore-encrypted, decryptable only inside the app),
and minting a second one was considered and dropped: **`M8.1` proves the manifest content by
rendering it, and `M8.3` proves the round trip on glass.** The verification *is* the client work.

## Settled with the agent author

Taken when B6 landed. **Settled — reopen only with a reason, not from scratch.**

| Decision | Settled as |
|---|---|
| An unexpected agent-side fault | `internal_error`, deliberately **outside** the closed map, so it falls through to **502** — *the upstream failed*. `invalid_request` was rejected: 422 would blame the caller for the agent's own bug. Not added to the map either, since that would be a contract change producing the identical 502 |
| Traversal (`?path=../../…`) | `invalid_request` → **422**. It reveals that a path escaped the sandbox rather than merely being absent, which is acceptable for a single owner-authenticated user and buys real debuggability. **Revisit if a second person exists** — the same trigger `D18` already carries |
| A file over the agent's 1 MB ceiling | `invalid_request` → **422** for now; a true `too_large`/413 is `P25.4`, deferred until it actually fires. Truncation was refused outright, and rightly: a truncated file is indistinguishable from a complete one on a phone, so a reader could stop at a plausible ending and never learn there was more (§7b) |
| Root path echo | `""` — not `"/"` or `"."`. It round-trips with the input side, where absent and `""` both mean root. **Breadcrumbs must expect the empty string** |
| `dir` entries | omit `size`/`modified` — **absent, not null**. A renderer branches on `kind` |
| Timestamps | `2026-08-04T09:00:00Z` — `Z` rather than `+00:00`, whole seconds. Parse tolerantly; nothing validates this |

---

## The directory rule *(binds every slice; graduates to `docs/design/apps.md` at close)*

**The registry is expected to grow, so the cost of adding app number seven is a design constraint,
not an afterthought. Adding an app touches exactly one new folder and one existing line.**

**Hub — nothing at all.** An app is agent-declared, so the hub gains no file, no route and no
schema when one is added. That is the property the relay exists to preserve, and the reason the hub
must never learn what a `memory` is.

```
backend/jarvis_app_backend/
  apps/{models,registry,relay}.py    the manifest contract · what was declared · the query path
  routes/apps.py                     GET /v1/apps, and the query route
  routes/bot.py                      the agent's declare, beside the command declare
```

**Client — one folder and one line.**

```
android/…/ui/apps/
  AppCatalog.kt      ns -> {icon, screen}   ← the one line
  AppsGrid.kt · AppTile.kt · AppsEditMode.kt
  memory/            ← the one folder
```

**`AppCatalog.kt` maps a namespace to *both* the icon and the screen, and splitting it is the
failure it exists to prevent.** The obvious alternative — a drawable registered in one place, a
screen in a `when` somewhere else, a label in a third — has three registration points that must
agree, no compiler check that they do, and a failure mode of an app that draws with the wrong icon
or an icon that opens nothing. One map makes a half-registered app unrepresentable; three
registration points turn adding an app into a checklist, which is how the sixth one ends up
half-wired.

---

## Verifying a grid that has one app in it *(binds `M8.1` and `M8.2`)*

The catalog ships one app, and a one-tile grid cannot show whether the layout wraps or whether drag
reorders. So the multi-app state is **built locally and never committed**, in two halves that do not
mix.

**What is committed is already multi-app.** `M8.2`'s real logic — the reorder function and the
saved-order↔declared-set merge — is pure over namespace strings, so its tests take as many apps as
they like with no icons, no Compose and no agent. **The library behaviour is covered on the branch
permanently**, and that is deliberate: it is the half that would otherwise be verified only by a
diff that gets thrown away.

**Only the on-glass feel needs real tiles** — wiggle, drag, the ghost. That is a scratchpad patch
seeding `AppCatalog` with the rest of the roster and having `fake_agent` declare it, applied for
the walkthrough and reverted before the commit. It lives as a patch file outside the repo, never as
a stash or a branch, because anything that looks like work-in-progress eventually gets committed by
someone tidying up.

**The test suite is what stops that patch shipping**, and this was found by it firing rather than by
design: `AppCatalogTest` pins the shipped catalog to exactly `memory`, so a build carrying the extra
entries cannot go green. Better than the intended grep, because it cannot be forgotten. *(How many
tests it takes down varies with what else is asserting against the real catalog at the time — the
pin is the guard; the count is not worth writing down.)*

**A `src/debug/` source set was considered and refused.** It would compile the extra apps into debug
builds only, which sounds tidier — but it needs an injection seam in the catalog, and a seam whose
only caller is a test is the dead configuration `§7c` refuses. Worse, it would mean the grid proven
on glass is not the grid that ships.

---

## S0 — Doc corrections *(independent; `docs` scope, not a phase slice)*

**Goal.** Fix what is already wrong before writing code against it.

**Files.** `docs/JARVIS_APP_ARCHITECTURE.md` · `docs/JARVIS_APP_CHECKLIST.md` ·
`docs/design/hub-foundations.md`

**Done when.**
- ARCH §6's stale bullet is corrected. It claims *"the agent is a sibling on the same host, so
  its long-poll resolves over MagicDNS and never traverses Funnel"*; four paragraphs later the
  same section says the agent is **off-tailnet and reaches even prod through the public Funnel**
  (A7.R1), and `docs/design/deploy.md:122` agrees. The second is true. This sets the relay's
  latency budget, which is why it is fixed here rather than noted.
- **`D10` is corrected on the same fact** — found while fixing the above, not predicted here. Its
  mechanism (reject any `/bot/` request carrying `tailscale-funnel-request`) assumed the agent
  arrives over MagicDNS; since it arrives through Funnel, that rule would reject the agent on
  every poll. D10 names locking out our own agent as its *one real hazard*; on this topology it is
  the certain outcome, so the entry must warn rather than merely describe.
- **`hub-foundations.md`'s "five tables are deliberately absent" is corrected** — also unpredicted.
  It promised `apps` would arrive with A6; `A6.1` builds no table, so the entry is rewritten to
  record a drafted schema that was refused, which is a sharper example of the rule than a table
  that never existed.
- A new **Stage 25 — Apps** bin exists; `A6`, `B6`, `M8` move into it from Stage 8, which is left
  holding search/starred alone. Codes are append-only, so re-binning strands no reference.
- Three new items recorded in that bin, **not built**: `P25.1` memory in-app search · `P25.2` a
  POST entry point for editing memory from the app · `P25.3` an apps response cache, whose
  trigger is a latency measurement taken on staging at close.
- ARCH §9 carries the new bin's reasoning; the checklist carries codes, boxes and one-line hooks
  only.
- Its own commit, ahead of any code.

---

## B6.1 — Handoff: declare a manifest *(before A6.1)*

**Goal.** The real agent publishes what it exposes.

**Ask.** At startup, beside the existing command declaration, `POST /bot/v1/apps` with
`[{ns, name, entries: [{id, method, params}]}]`. For memory: `ns: "memory"`, two entries, `list`
and `read`, both `method: "GET"`. Re-declare on every connect — the hub holds the registry in
memory and forgets it on restart, by design.

**Done when.** The staging agent declares on connect and `GET /v1/apps` on the staging hub returns
its manifest. Unblocks `A6.1`'s staging proof; `A6.1` itself proceeds on `fake_agent`.

---

## A6.1 — Registry: the agent declares, the client can read *(after S0)*

**Goal.** An agent-declared app list the hub holds and serves. No relay yet.

**Files.** `backend/jarvis_app_backend/apps/{__init__,models,registry}.py` ·
`backend/jarvis_app_backend/routes/apps.py` · `routes/bot.py` (+= `POST /bot/v1/apps`) ·
`app.py` wiring · `scripts/fake_agent.py` · `backend/tests/test_apps.py`

**Done when.**
- `AppManifest{ns, name, entries: [AppEntry{id, method, params}]}` are contract models; `method`
  is `GET|POST` per entry. `docs/CONTRACT.md` regenerates (never hand-edited).
- `AppRegistry` lives **in memory on `app.state`**, mirroring `CommandRegistry`
  (`commands.py:26-39`) — declare replaces the whole list, read and rebind are each one operation
  on the loop. **No table, no migration.** A deliberate departure from the archived A6 spec
  (*"Table: `apps` — created here"*), which predates the commands precedent.
- `POST /bot/v1/apps` declares; `GET /v1/apps` serves; empty until an agent declares, which is
  the honest state (§7b), not a loss.
- A duplicate `ns`, a duplicate entry `id` within a manifest, or an unknown `method` is a 422.
- `fake_agent` declares a `memory` manifest at startup beside its command declaration.
- Tests: declare→read round-trip, replace-on-redeclare, empty-before-declare, the 422s.

---

## B6.2 — Handoff: answer `app_query`, off the chat path *(before A6.2)*

**Goal.** The agent answers relayed questions without ever making chat wait.

**Ask.**
1. **`app_query` gets its own consumer task**, not the single chat consumer. B1's loop drains with
   one consumer so same-user LLM turns never overlap; that reason does not reach `app_query`,
   which touches no LangGraph thread state. Without this, opening an app behind a running turn
   waits out the whole turn — 10–30 s. **This is the item that keeps apps off chat's critical
   path**, the requirement stated up front, and it is the single most important thing in this bin.
2. **Answer below the LLM** — a deterministic read, the same altitude as slash commands. No model
   in the path.
3. Reply with `POST /bot/v1/apps/{query_id}/results`. An entry id is an identifier to route on,
   not a path. A late answer, after the hub's timeout, must be tolerated as a no-op — the hub will
   refuse it.

**Done when.** The staging agent answers a live `app_query` while a chat turn is running, and the
chat turn is not delayed. Unblocks `A6.2`'s staging proof; `A6.2` itself proceeds on `fake_agent`.

---

## A6.2 — The relay *(after A6.1)*

**Goal.** A question travels app → hub → agent → hub → app, or fails honestly.

**Files.** `backend/jarvis_app_backend/apps/relay.py` · `routes/apps.py` (+= the query route) ·
`routes/bot.py` (+= `POST /bot/v1/apps/{query_id}/results`) · `bot/models.py` (+= the
`app_query` update) · `scripts/fake_agent.py` · `backend/tests/test_apps_relay.py`

**Done when.**
- `GET|POST /v1/apps/{ns}/q/{entry_id}` parks on an `asyncio` future keyed by `query_id`,
  enqueues `{update_id, type: "app_query", query_id, ns, entry_id, params}`, and returns what the
  agent posts back. An **entry id is an identifier the agent routes on, never a path the hub
  dials** — the hub knows no agent URL (§6).
- **The results body is `{"data": …}` or `{"error": {"code", "message"}}`, and the wrapper exists
  only on the agent's leg.** There is no status code on a `POST …/results`, so that body is the
  only way to tell success from failure there. On the client's leg HTTP already carries it, so the
  client receives the app's payload **raw** with a 200 — no second envelope, and no field nothing
  reads (§7c).
- **Agent error codes are a closed set the hub maps**: `not_found` → 404, `invalid_request` → 422,
  anything else → 502. Closed rather than passed through, because an open set hands an agent
  control of the hub's own status codes — including ones the client branches on, like 401.
- **Hub-owned failures are distinct from the agent's**, so a hub problem never reads as an app
  problem: no answer inside the timeout → **504** `agent_timeout` · over the parked-query cap →
  **503** `busy` · unknown `ns`/`entry_id` → **404** · wrong verb for the entry → **405** ·
  undeclared param → **422**.
- **A silent agent yields a clean structured error on the uniform envelope, never a hang** (§7b),
  under a hard timeout.
- **Concurrent parked queries are capped**; over the cap is a structured error. One uvicorn worker
  means the parks must be bounded even though each is only an await (§4).
- **Param *values* get a length cap and nothing else.** The identifier charset covers param
  *names*; values arrive in the query string and are never interpreted here. The hub bounds length
  so an unbounded string cannot ride the long-poll into the agent's queue, and interprets nothing
  further — it cannot, without learning what a `path` means, which is exactly what the relay exists
  to avoid. **Sandboxing is therefore wholly the agent's**, and the handoff has to say so: the
  charset protects the route, not the argument.
- **The query rides `bot_updates`, the same durable queue as messages and actions, and this is
  forced rather than chosen.** The agent's whole ack protocol is one integer offset over one id
  space — *"a poll at `offset` acks everything below it"* — so a second, in-memory queue with its
  own counter would either collide with those ids or break that sentence. There is nowhere else an
  `update_id` can come from.

  **Accepted cost, recorded because it is a real one:** the queue is durable and a parked request
  is not. A hub restart, or any query that already timed out, can leave a row the agent still
  fetches and answers into a void. The work is wasted but nothing breaks — the `results` POST
  names a `query_id` no future is waiting on, and refusing exactly that is already required below.
  The alternative (deleting the row on resolve) buys a saved read at the price of a second write
  racing `fetch_and_ack`, which is a worse trade than the wasted work.
- A `results` POST for an unknown or already-answered `query_id` is refused, not silently dropped.
- `fake_agent` answers `app_query` **on its own consumer task**, separate from `_consume_loop` —
  the same split the real agent needs, so local iteration exercises the shape staging will prove.
- Tests: round-trip, timeout, verb refusal, unknown ns/entry, undeclared param, over-long param
  value, the cap, unknown `query_id`, each agent error code's mapping, and a query whose agent
  answers *after* the timeout (must not resolve a dead future).

---

## M8.0 — The icons *(after A6.1; no Kotlin)*

**Goal.** Seven app icons in the tree, and a script that can make the eighth.

**Why it is not part of `M8.1`.** Split out after the renders were inspected. The slice is a
generator plus a drop of binaries, and folding it into `M8.1` would put seven opaque assets in the
same diff as the grid, the catalog and the dimmed state — a diff a reviewer cannot read, where the
only reviewable artifact (the script) is the smallest part of it.

**Files.** `scripts/extract_app_icons.py` · `app/src/main/res/drawable-xxxhdpi/`

**Done when.**
- Seven icons — `fitness · github · lists · media · memories · skills · travel` — land as
  `ic_app_<name>.webp`. A drawable is referenced without its extension, so the format is invisible
  to `M8.1`.
- **Six of the seven have no app behind them, and land anyway.** They are the roster this bin
  expects to grow into: an icon joins `AppCatalog` the day its agent side exists, and until then
  it costs 130 KB and nothing else. **They are not a fixture for the dimmed state** — an earlier
  draft of this slice claimed they were, which was wrong in a way worth recording, because the
  claim survived into `M8.1`'s done-when and had to be pulled back out. An app that was never
  built is not an app that failed to declare, and dimming it would explain a fault that is not
  happening (§7b).
- Extraction: crop `(129,128,896,896)`, synthetic rounded-rect alpha at radius 125 (source-render
  pixels, scaled into the working space), supersampled 4×, down to 512 and then to the shipping
  size. **The box is fixed, not detected** — verified against all seven renders, where the card
  sits in the same place every time.
- **The inset is asymmetric — top 3, right 8, bottom 16, left 3 — and that is the whole point of
  it.** The renders light the card from the upper left, so its drop shadow falls down and slightly
  right; one uniform inset clears the top edge and leaves the bottom shadow inside the mask. Found
  by eye and then measured on the anti-aliased boundary ring, where a uniform 3px inset reads
  `TL 241 · TR 241 · BL 106 · BR 83` — the bottom corners nearly three stops darker than the top —
  against `241 · 243 · 240 · 243` with the asymmetric one. **A larger inset is not better**: at
  bottom 26 the spread widens again as the mask starts eating the card's own cream edge.
- **The crop is squared by centre-cropping the longer axis, not by stretching to fit.** The box is
  767×768 before insets and the asymmetric inset widens that gap, so a plain resize to a square
  would scale the art unevenly.
- Imported **as-extracted** — the cream card is kept and paper tone is **not** normalised across
  the set. Three carry a drawn outline and read warmer; four do not and sit greyer. Judged on the
  extracted set against the app's `#F8F4ED` background and accepted; re-judged on glass in
  `M8.1`'s walkthrough, which is the only place it can be judged properly. The dark line surviving
  at the corners of those three is that drawn outline, not shadow — it stays.
- **WebP q90, not PNG.** These are photographs of pencil drawings — soft paper texture and
  gradients throughout — which is the case PNG is worst at and WebP is best at. 152 KB for the set
  against 1113 KB as PNG, indistinguishable at tile size, and `minSdk 29` is far past WebP-with-
  alpha's API 18.
- **`drawable-xxxhdpi` only, 288px** — 288 is exactly 1:1 for a 72dp tile at that density, so no
  resolution is wasted. A deliberate departure from `ic_notification`'s five buckets, but **not for
  the reason it first appeared**: at PNG sizes five buckets cost 2.23 MB against 1.09 MB, and that
  gap looked decisive. WebP shrinks it to roughly 310 KB against 152 KB, so **the size argument is
  no longer what carries this** and saying otherwise would leave a number in the doc that stopped
  being true. What carries it is maintenance: the directory rule above makes adding an app one
  folder and one line, and a five-file binary drop per app fights that. Lower-density hardware
  downscales the xxxhdpi asset automatically; the cost is decode memory on devices this app does
  not ship to.
- **`scripts/extract_app_icons.py` takes the source directory as an argument and hardcodes no
  path** — the source lives under a Windows user directory, and a username never goes into git
  (CLAUDE.md).
- No test. The script's output is an image; the assertion is the eye, and a checked-in hash would
  test that PIL is deterministic rather than that the icons are right. The script **is** verified
  to be deterministic across runs, because its output is committed and a generator that drifted
  would produce a spurious diff every time it ran.

---

## M8.1 — The icon grid *(after M8.0; parallel with A6.2)*

**Goal.** The Menu panel's body becomes the apps home screen. Static — no drag yet.

**Files.** `android/.../data/apps/AppsApi.kt` (DTOs, api, cache) ·
`android/.../ui/apps/{AppCatalog,AppsGrid}.kt` · `android/.../ui/apps/memory/MemoryScreen.kt` ·
`ui/navigation/{Destinations,JarvisNavHost}.kt` · `ui/menu/MenuPanelScreen.kt` ·
`ui/menu/MenuViewModel.kt` · `ui/menu/AppsEmptyState.kt` (retained for the nothing-declared case) ·
`AppContainer.kt` · `android/.../test/.../{AppCatalogTest,AppsCacheTest,MenuViewModelTest}.kt`

**Done when.**
- `AppsApi` mirrors the existing `CommandsApi`. **`AppsCache` deliberately does not mirror
  `CommandsCache`**: it holds the last good list for instant redraw but re-reads on every menu
  open. Two reasons, and the second is the one that binds. The registry lives in the hub's memory
  and refills only when the agent reconnects, so a fetch inside that window succeeds with an empty
  body — cache it for the process and the screen stays empty until a force-quit. And **a stale
  list cannot be honest**: the unavailable state means *the agent is not offering this*, which a
  list from ten minutes ago cannot speak to. A **failed** refresh keeps the previous list rather
  than blanking the grid; an **empty success** replaces, because that is the hub saying the
  registry really is empty.
- **`AppCatalog.kt` is the single registration point** — `ns → {icon, fallback label, screen}` in
  one map, so an icon and a screen cannot drift apart. Adding an app is a folder and one entry
  here.
- **Navigation carries one route, `AppScreen(ns)`, not one per app**, and resolves the screen
  through the catalog. Without this, registering an app means a catalog line *and* a destination
  *and* a `composable<…>` block — three places that must agree, which is the drift `AppCatalog`
  exists to prevent, reintroduced through the back door.
- **The label comes from the manifest's `name` when the app is on offer, and from the catalog only
  when it is not.** The agent owns what its app is called; the catalog carries a fallback purely
  because an unavailable app has no manifest to ask. This is also what keeps `name` from being a
  contract field nothing reads.
- **The catalog holds `memory` and nothing else.** An entry means *the APK can open this*, so an
  app with no agent side does not get one — its icon waits in the tree. The grid therefore grows
  as Track B builds apps, with no client change, which is the directory rule's whole point.
- **A tile needs both halves: catalogued *and* declared.** Anything else is not drawn, and the
  section's empty state stands in when nothing is.
- **A dimmed rendering for the catalogued-but-undeclared app was built and then deleted.** It was
  the plan's own requirement, and it was unreachable: with one app catalogued, an agent that is
  not offering it leaves nothing available at all, so the empty state fires before any tile is
  drawn. Two rules that are each right, interacting only at size one. Keeping the code would
  have been carrying a branch nothing can execute, which is what CLAUDE.md refuses — so it went,
  along with `available` on the tile model and the catalog's `fallbackLabel`, which existed only
  to name an app that had no manifest to name it. **Restoring it belongs to whoever adds the
  second app**, who will be able to see it.
- **Known cost, accepted: an agent that is away reads as *"no apps yet"*, not as *"your agent is
  away"*.** That is the honest-UX complaint the dimmed state existed to answer, and it survives
  its deletion. It is tolerable only because the same screen is one panel away from the chat,
  where an absent agent is obvious; it stops being tolerable the moment a second app makes the
  distinction visible again.
- An app the agent declares that the **catalog does not know** is not rendered — there is no icon
  and no screen to give it. Accepted, and it is the cost of `AppCatalog` being the single
  registration point: a client too old for an app the agent offers simply does not show it.
- **Tapping a tile opens its screen; there is no unavailable path to handle.**
- **Tapping `memory` opens a placeholder screen that calls nothing** — a title and an empty body,
  filled in by `M8.3`. No back control in its bar: it is a pushed destination and the system back
  gesture already returns to the menu, so a second affordance would duplicate what the platform
  owns.
- Quality bars on glass: theme tokens, `sp` typography, ≥48 dp targets, landscape, StrictMode.
- Tests: the catalog's ns→entry mapping and the declared/catalogued/unknown classification, the
  cache's refresh-and-failure rules, and the menu's load. **The classification tests run against a
  stand-in catalog of three**, per the rule above — it is the only way the multi-app behaviour is
  covered at all, since the shipped catalog has one entry. The Compose half has none: this repo
  has no Compose harness.

---

## M8.2 — Edit mode *(after M8.1)*

**Goal.** Long-press → wiggle → drag to rearrange → Done, and the order sticks.

**Files.** `android/.../ui/apps/AppsEditMode.kt` · `ui/apps/AppsGrid.kt` ·
`android/.../data/apps/AppOrderStore.kt` · `ui/menu/MenuPanelScreen.kt` ·
`android/.../test/.../AppOrderTest.kt`

**Done when.**
- Long-press enters edit mode; icons wiggle; drag reorders; Done exits. **Rearrange only** — no
  hide, no folders. Hiding is `P25.5`: it needs somewhere to un-hide from, which is a surface of
  its own rather than a flag on this drag.
- **Press, hold and drag is one gesture**, not a long-press followed by a second press.
- **Done sits in the panel's top bar, opposite the title, and is quiet rather than accented** —
  it ends a mode, it does not confirm anything. It was first built onto the `APPS` heading row;
  the design mock put it in the bar and reads better. The `APPS` heading instead gains
  *"· drag to move"* while arranging, because the wiggle announces that something changed without
  saying what can now be done about it.
- Order persists **client-local** in DataStore, following `NotifiedCursorStore`/`HistoryEpochStore`.
  Lost on reinstall, accepted — the same trade that deferred `D4`.
- **Written on every drop, never on Done.** Done is then only a way to leave: backing out of the
  menu, or the process dying mid-arrangement, loses nothing. A commit-on-Done would make the one
  control that can be missed the one that matters.
- Edit mode **dims the account footer and makes sign-out unreachable**, so the panel's most
  destructive action cannot be hit mid-drag. Back leaves arranging before it leaves the panel.
- An app the agent newly declares **appends**, after everything the owner placed; slotting it into
  its catalog position would push their tiles sideways, which is what arranging them was meant to
  stop. An app that stops being declared is forgotten and leaves no gap, because the order is
  rebuilt by walking what exists rather than by indexing into remembered places.
- **The plan's edge auto-scrolling does not apply and is not built.** The grid wraps its contents
  inside the section card, in a column that does not scroll, so there is no viewport for a drag to
  reach the edge of. It becomes real only if the grid is ever given a scroller of its own.
- **A declaration changing cannot reorder anything**, and this needs no work: tiles are built by
  walking the catalog, so an agent going away changes what is drawn, never the order of what
  remains.
- **Dragging is owned by the grid, not by the tiles.** A tile that owned its own drag listens for
  moves while the reorder it just caused slides it elsewhere, so each position arrives measured
  from a different origin than the last — which cost an accumulated offset, a correction on every
  swap, and a gesture detector that was torn down mid-drag. One listener on a container that never
  moves has one coordinate space for the whole gesture: the dragged tile is simply hidden, and a
  **ghost drawn at the finger's raw position** is what the eye follows. Taken from the design
  mock, which had already solved it this way.
- Tests: the reorder function and the saved-order↔catalog merge (both pure), and the menu's
  edit-mode and write-on-drop behaviour. **Exercised with more apps than ship**, since a one-tile
  grid can demonstrate none of it. Compose half has none.

---

## B6.3 — Handoff: memory `list` and `read` *(before M8.3)*

**Goal.** Real memory data, shaped for a client rather than for a model.

**Ask.**
- **Structured JSON, not tool prose.** `list_memory() -> str` and `read_memory(filename) -> str`
  return English written for an LLM; parsing that on the phone would ship a client that reads
  English. B6 walks `MEMORY_DIR` itself and returns typed entries.
- **`list` carries directories** — `daily/` and `heartbeat/` are real subdirectories, and a flat
  list hides most of what is there. Entries distinguish file from directory and carry name, size
  and modified time; `list` takes an optional path param to descend.

  **These are what the agent actually emits, confirmed against the shipped implementation** — not
  a proposal. `M8.3` builds against exactly this:

  ```jsonc
  // list?path=          — path optional; absent or "" means the memory root, and the
  //                       response echoes the root as "" (never "/" or ".")
  {"path": "daily",
   "entries": [{"name": "heartbeat", "kind": "dir"},
               {"name": "daily_2026-08-04.md", "kind": "file", "size": 1234,
                "modified": "2026-08-04T09:00:00Z"}]}

  // read?path=USER.md   — path required; a missing file is error code `not_found`
  {"path": "USER.md", "content": "# markdown…", "modified": "2026-08-04T09:00:00Z"}
  ```

  `size` and `modified` are **absent** on a `dir` entry, not null, so a renderer branches on
  `kind`. The agent emits **directories first, then files, each alphabetical** — most of the tree
  sits under two subdirectories, so files-first would push the folders off-screen and make the root
  read as almost empty.

  **`M8.3` sorts again client-side rather than trusting that order.** Ordering is presentation and
  presentation is the client's; an app that emitted a different order should not be able to change
  how the memory screen reads. Cheap, and it removes a cross-repo coupling.

  **These shapes are the agent's contract, not the hub's** — the hub relays them opaquely and
  validates nothing about them, so this repo tracks them and does not enforce them. Nothing will
  422 a drift here; the client will simply fail to render, which is why both sides read the same
  block above.
- **The sandbox holds.** Reuse `_get_safe_path` (`tools/core/memory.py`) so `..` traversal and
  sibling-prefix escapes are refused on this path exactly as on the tool path, and keep
  `threads.sqlite*` deny-listed so it never reaches a list the phone renders.
- **Read-only.** No write entry in v1 — that is `P25.2`, and it brings the `SOUL.md` confirmation
  rules with it.

**Done when.** The staging agent returns a real memory tree and a real file's markdown. Unblocks
`M8.3`'s staging proof; `M8.3` itself proceeds on `fake_agent`.

---

## M8.3 — The memory app *(after A6.2 and M8.2)*

**Goal.** The first real app: browse the agent's memory file store, read a file.

**Rewritten against the design mock**, which grew a memory-specific screen after `M8.2` landed.
The mock is the final design; where this slice departs from it, the departure is stated and
argued. What the agent serves is unchanged — `B6.3`'s `list`/`read` are already shipped and
proven, and nothing here asks Track B for anything new.

**Files.** `android/.../ui/apps/memory/{MemoryScreen,MemoryViewModel,MemoryReaderScreen}.kt` ·
`android/.../data/apps/{AppQueryClient,MemoryDto}.kt` · `ui/apps/AppCatalog.kt` ·
`ui/navigation/{Destinations,JarvisNavHost}.kt` · `scripts/fake_agent.py` ·
`android/.../test/.../MemoryViewModelTest.kt`

**Done when.**
- Two GET entries, `list` and `read`. **Read-only** — no writes in v1.
- **Header: the app's icon and name stay put; the line beneath them is the tagline at the root and
  the current path inside a folder.** One slot, two jobs — the app identity never leaves the screen,
  and the subtitle is where a location belongs. Tagline and footer copy live in `AppCatalog`
  beside the icon and screen: they are presentation, presentation is the client's, and putting them
  there keeps the directory rule intact (adding an app stays one folder and one line).
- **A pinned row above the list**, horizontally scrolling: `MEMORY.md`, `SOUL.md`, `HEARTBEAT.md`,
  `heartbeat_state.json`, `PREFERENCES.md`, each a card with a glyph, a human label
  (*Knowledge Base*, *Soul & Identity*, …) and the filename beneath it. **A file is pinned because
  the client gave it a label** — the same rule the mock uses, and the same principle as the app
  catalog: the agent owns what exists, the client owns how it reads.
- **A pinned card is drawn only if that file is in the real listing.** No card can fail to open, and
  nothing claims a file exists because the APK expected it to. **Accepted cost: a file that
  disappears leaves no trace** — right when it was never expected, wrong if its absence is itself
  the news. Revisit if a pinned file ever goes missing in practice.
- **Pinned files do not also appear in the list below — a deliberate departure from the mock**,
  which draws them twice. One file, one row; a listing that repeats what is pinned directly above it
  makes the pinned row look like decoration rather than a shortcut.
- **The listing carries directories**, and a folder row shows **its name and nothing else**. The
  agent returns no child count, and the only ways to have one are to invent it or to spend a relayed
  query per folder on every open — a parked request and a long-poll round trip, to render a number
  nobody asked for. Silence is the honest row.
- **A row shows the whole filename and no type badge — a departure from the mock**, which draws
  `MEMORY.md` beside an `MD` chip and `daily/` beside a `DIR` chip. The badge restates the last
  three characters of the name it sits next to; a trailing slash already says *folder* and an
  extension already says *markdown*. Monospace does the rest of the work.
- **Navigation is real destinations, one per folder and one for the reader**, so the system back
  gesture unwinds file → folder → root → menu with no back logic of our own, and the place survives
  process death. The route carries the namespace and path, so it stays one route for every app
  rather than one per app.
- **The reader opens Formatted and can be flipped to Raw.** Formatted is the existing `ui/richtext`
  renderer — no second markdown path. Raw is the file's own text, unstyled, because *"what exactly
  does this file say"* is a real question about a memory store and a rendered view cannot answer it.
  The mock's structured `blocks` rendering is **not** built: our renderer already has house style.
  **`RichText` keys its parse cache on a message id**, so a file needs a key that cannot collide
  with one.
- Loading, empty-folder, error and **timeout** states each say something true (§7b). A relay
  timeout must read as *the agent did not answer*, never as *there is nothing here*.
- `fake_agent` serves a memory tree with nested directories and the pinned files, so all of the
  above is provable locally.
- Tests: the ViewModel's navigation and state transitions including timeout→error, the pinned/listed
  split, and the sort. Compose half has none — this repo has no Compose harness.

**Deliberately not built here.**
- **The filter box** the mock draws above the list — that is `P25.1`, and it is the same open
  question that item already carries: whether it shares a surface with `M6`'s message search.
- **The stat card and the Ask button** from the generic app screen. Ask is cheap and has no
  contract, but it is an app→chat handoff and belongs with whatever else crosses that way.
- **The mock's generic app screen** — the stat/section/rows layout with checkboxes and status dots.
  It is the design for apps that do not exist yet, and its checkboxes are writes (`P25.2`).

---

## M8.4 — Memory app polish *(after M8.3)*

**Goal.** The memory app as the mock draws it, and folder browsing that leaves the screen alone.

**Why it is separate.** `M8.3` is proven end to end against the real agent and is worth banking
before this touches it. Two of the items below are `M8.3` defects rather than polish — placeholder
pinned glyphs and a pinned filename that does not exist — and they are carried here because they
are the same work as the icon system this slice builds anyway.

**Files.** `android/.../ui/apps/memory/{MemoryModels,MemoryScreen,MemoryViewModel}.kt` ·
`ui/apps/{AppHeader,AppIcons}.kt` · `ui/menu/MenuPanelScreen.kt` ·
`android/.../test/.../MemoryModelsTest.kt`

**Done when.**
- **Pinned tiles are a glyph and a filename, nothing else.** The human label goes: with the
  filename already shown, *Knowledge Base* above `MEMORY.md` is two names for one file, and it is
  what forces the tile wide. This also removes the label map — a pinned file needs an icon, not a
  second name.
- **The glyphs are real.** `M8.3` shipped a placeholder — the label's first letter in a tinted box —
  which is why nothing looked like an icon. Drawn as vectors, since these are UI glyphs and not the
  photographic app-icon artwork.
- **File rows and folder rows carry distinct icons**, so the two kinds are told apart by shape
  rather than by reading a trailing slash.
- **The preferences file is `USER.md`.** `PREFERENCES.md` does not exist on the real agent, so it
  drew no card while the file that *is* preferences fell into the listing below — the pin-only-what-
  is-listed rule working correctly on a wrong input.
- **A pill is not stretched by its own touch target.** The Raw/Formatted and Done pills put the
  48dp minimum on the *pill*, so the drawn shape inflated to 48dp tall around three characters and
  read as a blob rather than the mock's compact pill. The target belongs on an invisible box around
  it — the pattern the account footer's sign-out link already uses.
- **Entering a folder happens inside the picker.** The header, the pinned row and the app identity
  stay put; only the list changes. **This reverses `M8.3`'s "one destination per folder"**, and the
  reason is the pinned row: it is built from the *root* listing, so keeping it visible while
  browsing a subfolder would otherwise cost a second query per folder or a listing carried between
  destinations. One screen holding both is what the layout actually wants.
  - The cost is that **back is ours to implement** — a `BackHandler` pops one path segment and
    only leaves the app at the root. That is the platform behaviour `M8.3` chose not to
    re-implement, and it is the price of the layout.
  - The path survives process death via `SavedStateHandle`, which is nearly free once the state
    lives in one place.
  - **The reader stays a pushed destination.** A file is a different screen, not a state of the
    picker, so back from a file returns to the folder that opened it.
- **The picker's header is the mock's back-pill and the current folder**, not a full trail. Enough
  at two levels, where the only places to go are *here* and *the top*; the full trail is `P25.7`
  and its trigger is the tree getting deeper.
- Tests: the pinned set against the real filenames, and the path push/pop that replaces navigation.

---

## Close — whole-bin proof on staging *(after M8.3, B6.1–B6.3 all returned)*

**Goal.** The three handoffs meet the three slices, end to end, on the real agent.

**Done when.**
- ~~`jarvis-deploy-stage` run; hub and agent redeployed together (§7c).~~ **Already done** — staging
  runs this branch and the agent is updated. What remains is the client half of the proof: the
  memory app browses a real tree and opens a real file, on glass.
- **Chat is proven unaffected**: open the memory app **while a chat turn is running**, and the
  chat turn is not delayed. If it waits out the turn, `B6.2`'s item 1 did not land. This is the
  bin's headline requirement and it is provable nowhere else.
- **A latency measurement is taken and recorded** — `P25.3`'s trigger, and the reason the cache
  was not built on a guess.
- The agent gone mid-query degrades to the honest timeout, not a hang, against the real stack.
- Contract round-trip proven; the staleness tripwire behaves.
- **`docs/design/apps.md` is written** — the subsystem's invariants, now that the subsystem exists
  to have any. The directory rule above graduates into it verbatim; everything else is written
  from what the build actually settled, not from what it set out to do.
- **It must record who owns what.** The hub owns the *envelope* — manifest, `app_query`, the
  results body, the error mapping — and enforces it in Pydantic, so it lands in the generated
  `CONTRACT.md`. **An app's own request and response payloads are the agent's contract, not
  ours**; the hub relays them opaquely and could only validate them by learning what a `memory`
  is. So this repo **tracks** those shapes and does not define them, and the doc says so plainly —
  otherwise a later reader finds payload shapes written down here and reasonably assumes the hub
  is the thing enforcing them.
- **Two invariants surfaced during the build must land in it, or they will be lost with this file:**
  - **A relayed param value is hostile, and the agent is the only thing standing between it and
    whatever it names.** The hub refuses to interpret values by design, which means it cannot help
    — the whole burden sits on the agent. Worth stating outright for the next app author rather
    than left implicit in the relay's own reasoning. The agent author asked for this after finding
    a symlink escape in their own path resolution while implementing the sandbox.
  - **Envelope validation runs before park lookup on `POST /bot/v1/apps/{query_id}/results`**, so a
    422 means *your body is wrong* and a 404 means *your body was fine, the park is gone*. That
    makes the entire result surface testable with no device token, no real query and no phone — the
    agent author used it to validate their envelope before any client existed. It falls out of
    FastAPI binding the model before the handler runs, so it is easy to destroy accidentally by
    moving the lookup earlier.
- `jarvis-verify` in branch mode, then merge.
