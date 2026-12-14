# Apps — invariants

What A6 + M8 established: a surface where the **agent** owns the data, the **client** owns the
screen, and the **hub** owns only the routing between them. Written as the rules a later change
must not quietly break — a constraint, why it holds, and **what breaks if you change it**. Not a
code walkthrough; the code is in `hub/jarvis_app_backend/apps/`, `routes/apps.py`, the apps
half of `routes/bot.py`, `android/…/ui/apps/`, `android/…/data/apps/`, and `scripts/fake_agent.py`.

Two facts under all of it. **One uvicorn worker, so the event loop *is* the server** (§4) — a
parked query sits on that loop beside every SSE stream. And **the agent connects out** (§6): the
hub holds no agent URL and no way to acquire one, so a relay over the long-poll the agent already
holds is not a design choice so much as the only shape available (ARCH §9, Stage 25).

---

## Who owns what — the line the whole subsystem is built along

**The hub owns the envelope and nothing inside it.** The manifest, the `app_query` update, the
results body and the error mapping are hub-owned, enforced in Pydantic, and therefore land in the
generated `docs/contracts/CLIENT_CONTRACT.md` and `docs/contracts/BOT_CONTRACT.md`. `AppQueryResult.data` is `Any` and deliberately un-modelled.

**An app's own request and response payloads are the *agent's* contract, not this repo's.** The hub
relays them opaquely and could only validate one by learning what a `memory` is — the exact
coupling the relay exists to prevent. So this repo **tracks** those shapes (`data/apps/MemoryDto.kt`
carries memory's) and does not define or enforce them. *Nothing will 422 a drift there.* A change
on the agent's side surfaces as a screen that fails to render, never as a server error — which is
why both repos hold the same written copy of a contract neither of them enforces.

A later reader who finds payload shapes written down here will reasonably assume the hub is what
enforces them. It is not, and that is the sentence this section exists to make unmissable.

**Presentation is the client's.** The agent owns *what exists*; the client owns *how it reads* —
which files are pinned, what order rows sort in, what an app's tagline says. The client re-sorts a
listing rather than trusting the agent's order, so an app emitting a different order cannot change
how a screen reads. Cheap, and it removes a cross-repo coupling.

**`AppHeader` wears one live number that is not app data.** The back affordance's unread badge
reads `MessageCache.unreadCountFlow()` — the same source chat's own jump-FAB badge reads —
collected once where `AppScreenArgs` is built, and handed down to every app screen as a plain
`Int`. No app screen reaches into chat's cache itself; the badge is chrome, not something an app
owns or can see past. Off-chat that count is only as live as sync: SSE is chat-scoped by decision
(`chat.md`), so on an app screen Room only moves when a push tickle's `syncOnce` merges — the badge
can sit stale for as long as you are off a live connection, and no new sync path was added to
narrow that window.

## The registry

**In memory on `app.state`, never a table.** The agent re-declares its full set on every connect,
so nothing needs to survive a restart, and an empty Apps screen until it does is the correct,
honest state (§7b) — the same shape the command menu already had. A declare *replaces*; both the
rebind and the read are single operations on the loop, so a read never sees a half-updated list.

*Break it* — persist a row — and a stale row surviving a restart advertises an app the current
agent no longer serves: a promise nothing can keep, which then has to be reconciled against a
declare that supersedes it seconds later. A drafted `apps` table was refused on exactly this
(`hub-foundations.md`).

**The registry refills only on the agent's reconnect**, and that is what forbids caching the list
without refreshing on open: a fetch inside that window succeeds with an empty body, and a
never-refreshed empty list leaves the screen blank until a force-quit. `AppsCache` therefore
re-reads **every time the apps drawer is opened** while also persisting its last good manifest in
DataStore (`DataStoreAppsManifestStore`, cleared on sign-out and genuine account switches) so a
cold-started drawer populates immediately instead of flashing empty while `GET /v1/apps` is in
flight. A **failed** refresh keeps the previous list and leaves the store untouched; an **empty
success** (`200 []`) replaces and saves empty, because that is the hub saying the registry really
is empty. *A stale list cannot be honest* — "the agent is not offering this" is not something a
list from ten minutes ago can speak to. Once the refresh lands, `MenuViewModel` triggers at most one
background `GET` prefetch for the top-ordered app's root entry when its cache entry is missing or
older than 60 seconds (coalescing automatically if the user opens it mid-flight).

That re-read is no longer something the navigation does for free, and `navigation.md` carries why:
the drawer is state inside the chat screen rather than a destination, so its view-model outlives
every open and nothing re-runs unless it is asked to.

## The relay

**A query parks before its question is enqueued, never after.** The agent may be polling at that
instant, and an answer arriving before there is a future to receive it would be refused as unknown.

**The question is durable and the park is not, and that asymmetry is forced.** The agent's whole
ack protocol is one integer offset over one id space, so an `app_query` has nowhere to come from
but `bot_updates` — a second queue with its own counter would either collide with those ids or
break the sentence *a poll at `offset` acks everything below it*. The consequence is that a hub
restart, or any query that already timed out, leaves a row the agent may still fetch and answer
into nothing. **`resolve` refusing an unknown id is what makes that harmless**: the work is wasted
and nothing is corrupted. *Do not* "fix" it by deleting the row on resolve — that buys a saved read
at the price of a second write racing `fetch_and_ack`.

**Both bounds come from the single loop.** A park costs the loop nothing while it waits, but an
agent that stopped answering would accumulate parks until the process died, so the count is capped
(over it → **503** `busy`). And every park has a hard deadline, because a request that hangs
forever is the failure §7b forbids — the phone would show a spinner that can never resolve. The
timeout sits well under the agent's own long-poll cycle so a client hears something definite while
it is still plausibly waiting.

**Every path that leaves between the park and the wait must release the slot.** `wait` drops its
own waiter in a `finally`; everything else — the client hanging up, a failed enqueue — goes through
`discard`. `discard` is deliberately distinct from `resolve` so freeing a slot can never look like
delivering a result. *Break it* and a wedged path leaks parks against the cap until the hub answers
`busy` to everything.

**Everything the hub can decide alone is decided before anything is enqueued** — that the app
exists, that the entry does, that the verb matches, that the parameter names were declared. A
request that was never going to work fails at once instead of after a round trip.

## Failure has two owners, and the status codes keep them apart

**A hub problem must never read as an app problem.** No answer inside the timeout → **504**
`agent_timeout` · over the cap → **503** `busy` · unknown `ns`/`entry_id` → **404** · wrong verb for
the entry → **405** · undeclared param → **422**.

**The agent's error codes are a closed set the hub maps**: `not_found` → 404, `invalid_request` →
422, anything else → **502**. Closed rather than passed through, because an open set hands an agent
control of the hub's own status codes — including ones the client branches on, like 401. An
unexpected agent-side fault is `internal_error`, deliberately *outside* the map so it falls through
to 502 (*the upstream failed*); `invalid_request` was rejected for it, since 422 would blame the
caller for the agent's own bug.

**The results body carries `{"data": …}` or `{"error": …}`, and that wrapper exists only on the
agent's leg.** A `POST …/results` has no status code of its own to carry the distinction — the HTTP
result there says whether the *hub accepted the answer*, not whether the query succeeded. On the
client's leg a status code already exists, so the app's payload is returned **raw**. A second
envelope there would be a field nothing reads (§7c).

**Absence is presence-of-key, not falsiness.** `data` is `Any`, so an app legitimately answering
`null`, `0`, `[]` or `{}` is indistinguishable from an absent `data` by truthiness; the
exactly-one-of check reads `model_fields_set`.

## Writes ride the same relay

**An app write is a `POST` whose params travel in the query string, exactly as a read's do, with an
empty body.** The hub collects an entry's params from the query string whatever its verb, so a body
would be silently ignored; a structured value, such as a set of changes, is one serialised string
param, built with the JSON encoder and never by joining strings.

**A write is never trusted to have changed local state: the client re-reads.** What the agent owns
— an item's closed flag, its place in the order, the counts on the home list — is not rebuilt from
the reply, since a second copy of those rules would drift. **The pending change is drawn *over* the
loaded data and never into it, and it has exactly two ways to end.** If the write fails, the overlay
is dropped at once and what was underneath was never touched, so nothing needs undoing. If the write
lands, **the overlay stays until a fresh answer for the collection arrives that was read after the write
landed** — the re-read after it, or any later load — and neither a failed re-read nor a read that was already
in flight when the write landed clears it: the loaded answer still describes the old
state, and showing the item back where it was while a toast says it moved would be the screen
contradicting itself. Leaving the collection drops it. **One write per item at a time** while one is
in flight: a second tap is ignored, not queued, because a queued write is a state the reader never
chose. A landed write waiting for its re-read takes the next tap from what is drawn, and if that next write
fails the overlay goes back to the landed write's state rather than to nothing.

**An undo is a write from what its toast captured, never from the loaded list**, so it cannot do
nothing quietly because the list moved on; if the item is gone it says so like any write. Its button is
taken down when the collection is left or its item has a write in flight — checked again whenever a
new toast arrives, not only when those conditions change — so it is only on screen while it can act.

**An add is the same discipline from the screen's own draft:** nothing is inserted locally, the
open collection is re-read live (never from cache), and the draft is cleared only when the agent has said yes, so a refused
add loses nothing the reader typed. Only one add is in flight at a time. **Once an add has landed the
draft clears whatever the re-read does**: a failed re-read is retried once and then reported plainly
("Added to X — couldn't refresh the list"), because the item exists and a retype would duplicate it.
While a collection is open, item writes mark home dirty (`homeDirty`) and defer `refreshHome()`
until `closeCollection()` instead of spending a second relayed query on every tap (writes with no
collection open, such as a post-close Undo, still refresh home immediately).

**A delete carries no Undo, and a landed one is hidden until a fresh answer.** `quick_add` takes a
title and a section and nothing else, so it cannot give an item back with its notes, fields and status; an
Undo that restored something different would be worse than none, and the confirmation before the delete
is where care belongs. Once the agent says it is gone the item is left out by an overlay until a fresh
answer read after the delete arrives (an older read can still list it) — a failed re-read must not show a deleted item — and a delete that failed hides nothing.
One write per item holds across kinds: a delete blocks status writes on that item and the reverse.

**The agent's `not_found` and `invalid_request` are the app's words about the write and are matched on
the error code, not the status.** `not_found` means the thing was deleted elsewhere — re-read, and say
so; `invalid_request` carries a sentence written to be shown, so it is shown verbatim; anything else,
including every hub-owned refusal that shares those statuses, is a generic "couldn't save" with its
reason.

## Client response cache (`P25.3`)

**Zero hub or agent changes.** `AppQueryCache` sits client-side in its own Room DB
(`app-query-cache.db`, destructive migration, isolated from `ChatDatabase`) behind a bounded
synchronized in-memory LRU (`RoomAppQueryCache.DEFAULT_MAX_ENTRIES = 200`), keyed canonically on
`(ns, entryId, sortedParams)` so the hub remains app-agnostic and stores no app data.

- **Reads cache and coalesce; writes never do.** `AppQueryClient` caches raw JSON on `GET`
  `NetworkOutcome.Success` only and coalesces concurrent identical `GET`s on
  `(normalizedBaseUrl, token, cacheKey)` (recovering cleanly if the owning coroutine cancels while
  another awaits). `POST` writes remain uncached and uncoalesced.
- **Frame-0 seeding and honest staleness.** Screens seed synchronously via `peekMemory` (falling back
  to disk `peek`, evicting corrupt JSON) so revisits and cold restarts render without
  `WaitingGlyph`, then revalidate in the background (`AppHeader` overlays a 250 ms-delayed `2.dp`
  line without shifting `TopBar` height, static under reduced motion). Failed refreshes over cached
  content keep the cached screen visible and surface a plain shared `ActionToast` (`"Offline ·
  updated …"` / `"Couldn't refresh · updated …"`) with `Retry`; `not_found` evicts the stale cache
  entry and surfaces the missing state (`Gone` in Collections, missing notice in Memory).
- **Per-app invariants preserved:** Fitness caches page 1 of `history` only (live page 1 replaces
  cached page 1; `before != null` cursor pages bypass the cache and append live). Collections never
  lets a cached `peek` clear landed write overlays (`clearLanded`).
- **Session isolation.** `SessionRepositoryImpl` clears both `AppQueryCache` and `AppsCache` on
  `signOut()` and genuine `(baseUrl, userId)` switches, keeping them across same-identity
  re-sign-in.

## Two invariants that are easy to destroy by accident

**A relayed param value is hostile, and the agent is the only thing standing between it and
whatever it names.** The hub bounds a value's length and interprets nothing else — it cannot,
without learning what a `path` means, which is the coupling the relay exists to avoid. The narrow
identifier charset protects the *route*, not the *argument*. So sandboxing is **wholly the
agent's**, and any handoff for a new app has to say so outright: the agent author found a symlink
escape in their own path resolution while implementing memory's sandbox, and nothing on this side
would have caught it.

**Envelope validation runs before park lookup on `POST /bot/v1/apps/{query_id}/results`.** A 422
means *your body is wrong*; a 404 means *your body was fine, the park is gone*. That split makes
the entire result surface testable with no device token, no real query and no phone — the agent
author used it to validate their envelope before any client existed. It falls out of FastAPI
binding the model before the handler runs, so **moving the lookup earlier destroys it silently**.

**A `results` POST for an unknown or already-answered id is refused, not absorbed.** An agent told
its answer landed when it did not has no way to tell a delivered result from a discarded one.

## The directory rule — adding app number seven

**The registry is expected to grow, so the cost of adding an app is a design constraint, not an
afterthought.**

**Hub — nothing at all.** An app is agent-declared, so the hub gains no file, no route and no
schema when one is added. That is the property the relay exists to preserve, and the reason the hub
must never learn what a `memory` is.

```
hub/jarvis_app_backend/
  apps/{models,registry,relay}.py    the manifest contract · what was declared · the query path
  routes/apps.py                     GET /v1/apps, and the query route
  routes/bot.py                      the agent's declare, and the results POST
```

**Client — one folder, one line, and one DTO file.**

```
android/…/ui/apps/
  AppCatalog.kt                      ns -> {icon, tagline, footer, screen}   ← the one line
  AppsGrid.kt · AppsEditMode.kt · AppOrder.kt · AppHeader.kt · AppIcons.kt   app-agnostic chrome
  AppChipStrip.kt · AppFilterChip.kt · AppNotice.kt · AppPill.kt · AppTime.kt  shared app chrome — see the two-layer test below
  memory/ · travel/ · fitness/ · collections/   ← the one folder, per app
android/…/data/apps/
  AppsApi.kt · AppQueryCache.kt · AppQueryClient.kt · AppOrderStore.kt       app-agnostic
  MemoryDto.kt · TravelDto.kt · FitnessDto.kt · CollectionsDto.kt   ← each app's payload shapes
```

**The DTO file is a departure from "one folder", and it is recorded rather than hidden.** The app's
own screen and models live in `ui/apps/memory/`, but its wire shapes sit in the data layer with
every other DTO, because that is where this client puts them. So adding an app is a folder, a line,
and a DTO file — three places, one of which is mechanical. If a fourth ever appears, the rule is
being lost.

**`AppCatalog.kt` maps a namespace to the icon *and* the screen, and splitting it is the failure it
exists to prevent.** A drawable registered in one place, a screen in a `when` somewhere else and a
label in a third gives three registration points that must agree, no compiler check that they do,
and a failure mode of an app that draws with the wrong icon or an icon that opens nothing. One map
makes a half-registered app unrepresentable.

The graph is what keeps that promise: it carries **one route parameterised by namespace**, so
registering an app never also means a destination and a `composable<…>` block — the same
three-way drift, reintroduced through the back door. That route's own rules are
`navigation.md`'s. `AppScreenArgs` is one object rather than a widening parameter list, for the
reason above.

### Where a shared thing goes — two tests, not one

**Promotion out of an app's folder is decided twice, by different rules, and conflating them is what
went wrong.**

- **`ui/components/` takes a generic primitive on sight** — tabs, buttons, switches, drawers,
  containers. Decided by *kind*, **never by caller count**. `SegmentedSwitch`, `BottomDrawer` and
  the wishlist's `TabRail` all arrived this way, on their first caller: a scrim-sheet-handle-heading
  is whole-app furniture the day it exists, and waiting for a second caller would only mean the
  first one owning something that was never its vocabulary.
- **`ui/apps/` takes app chrome on a second caller's evidence, never on the first's** — `CompactPill`
  and the state notices, both promoted because *two* apps wanted them. App chrome is not generic; it
  is a convention shared between apps, and one app's convention is just that app's. This is the test
  the date strip (then `TravelChipStrip`, now `AppChipStrip`) was kept local by — the date rail, the wishlist filters and the day tags are
  three callers inside **one** app, which is evidence it is well factored, not that it is shared.

**The rule arrived by being got wrong three times**, each recorded as its own exception before anyone
noticed they were the same one. That history is the argument for stating it as two tests rather than
one.

### Moving around inside an app

**An app's internal levels are its own, and a destination is not how you reach them.**
`AppDestination` addresses the app from *outside* a screen — an Intent today, a widget or a
notification later — which is why it is parsed at the activity edge, dispatched by the nav host,
and **consumed once**, so a rotation cannot replay it. A control inside a composed screen has the
same producer and consumer as the state it changes; routing it through that layer would be a letter
posted to oneself, since the router's only lever is `navigate` and the finest thing it can reach is
the screen the control is already on. **A destination therefore seeds screen state and a control
mutates it** — one piece of state, two producers — so an external link that later wants to open a
particular day sets exactly what the in-screen control sets.

**No shared holder owns those levels, because they are not the same thing twice.** Memory's levels
are *query* state: the path lives in its ViewModel and every level change issues a load, which is
what its `savedPath` replay exists to restore. Travel's overview is *view* state over a tile
already in hand and fetches nothing. A holder over both would unify one `BackHandler` line and
leave everything that made them differ exactly where it is. **The trigger to extract one is a
second app wanting the same shape, not a second app having levels** — which is the `ui/apps/` test
above, applied to a convention rather than to a widget.

## What is drawn, and what is not

**A tile needs both halves — catalogued *and* declared.** Declared but uncatalogued is not drawn:
there is no icon and no screen to give it, so a client too old for an app the agent offers simply
does not show it. Catalogued but undeclared is not drawn either, and the section's empty state
stands in when nothing is.

**A disabled rendering for the catalogued-but-undeclared case was built and then deleted**, because
at a catalog of size one it is unreachable: an agent not offering the one app leaves nothing
available, so the empty state fires before any tile is drawn. Two rules that are each right,
interacting only at size one. **Restoring it belongs to whoever adds the second app**, who will be
able to see it — along with `available` on the tile model and the catalog's fallback label, which
went with it.

**Known cost, accepted: an agent that is away reads as *"no apps yet"*, not *"your agent is
away"*.** That is a real honest-UX complaint, and it survives the deletion above. It is tolerable
only because the same screen is one panel away from the chat, where an absent agent is obvious. It
stops being tolerable the moment a second app makes the distinction visible again.

**Both triggers above have fired, and both were put to the owner and declined.** `M14` — the travel
app — is the second app, and it restores none of the three deletions and does not reword the empty
state, so that adding an app stays an app-sized change (ARCH §9, Stage 25). Recorded at the moment
the decision was taken rather than at the moment code lands, because the two paragraphs above
otherwise read as promises waiting to be kept.

**What that leaves standing, stated plainly since it is now reachable:** an app this build
catalogues that the agent does not declare is drawn nowhere and explained nowhere. And with no
liveness signal on the wire — the hub holds the long-poll but never reports it — an agent that is
away is still indistinguishable from an agent with nothing to offer, so both read as *"No apps
yet"*. **A third app is not a new trigger — it is this one, older.**

**The label comes from the manifest when the app is on offer.** The agent owns what its app is
called; a blank name is the one thing it cannot be trusted for, and the namespace is the only other
name there is. This is also what keeps `name` from being a contract field nothing reads.

**Row order is the catalog's, so the list does not reshuffle when an agent goes away and comes
back.** The owner's arrangement persists client-local in DataStore, **written on every swap** —
there is no session to commit at the end of, so leaving the drawer or dying mid-drag loses nothing.
A newly declared app **appends**, after everything the owner placed; slotting it into catalog
position would push their rows down, which is what arranging them was meant to stop. An app that
stops being declared is forgotten and leaves no gap, because the order is rebuilt by walking what
exists rather than by indexing into remembered places.

**Dragging is owned by the list, not by the rows.** A row that owns its own drag listens for moves
while the reorder it just caused slides it elsewhere, so every position arrives measured from a
different origin. One listener on a container that never moves has one coordinate space for the
whole gesture.

**The dragged row is what lifts — there is no ghost.** It carries its own elevation, scale and
translation and stays under the finger. Every part of that lift is applied only while the drag
runs: a layer left holding an elevation over the page's own colour derives its shadow from the
content's alpha instead of its outline, which paints a faint offset copy of the icon and name under
the row after it settles. And because the list scrolls, a finger held near either edge scrolls it
underneath, the row travelling by exactly what the scroll consumed — without that, only the rows
already on screen can ever be reached.

**There is no edit mode.** The hold begins and ends the rearrange, so there is no state to leave —
no Done, no disabled footer, nothing on screen that has to announce a mode. `navigation.md` carries
why that is the better shape than a mode with a `BackHandler` to get out of.

## The memory app, as the first one

**A file is pinned because the *client* gave it an icon** — the agent owns what exists, the client
owns how it reads. **A pinned card is drawn only if that file is in the real listing**, so no card
can fail to open and nothing claims a file exists because the APK expected it to. *Accepted cost: a
file that disappears leaves no trace* — right when it was never expected, wrong if its absence is
itself the news.

**Pinned files do not also appear in the listing below.** One file, one row; a listing that repeats
what is pinned directly above it makes the pinned row read as decoration rather than as a shortcut.

**A folder row shows its name and nothing else.** The agent returns no child count, and the only
ways to have one are to invent it or to spend a relayed query per folder on every open — a parked
request and a long-poll round trip, to render a number nobody asked for. Silence is the honest row.

**Browsing a folder happens inside the picker; a file is a pushed destination.** Once a listing has
arrived, the header, the pinned row and the app identity stay put while only the list changes —
**before that there is no pinned row to keep**, and drawing one above a wait would be the furniture
of a listing that has not come, so the first load and a failure on arrival take the whole area under
the app header instead. The staying-put is forced by the pinned row, which is built from the *root*
listing, so keeping it visible across a per-folder destination would cost either a second query per
folder or a listing carried between destinations. **The price is
that back is ours**: a `BackHandler` pops one path segment and only leaves the app at the root,
re-implementing what the platform would otherwise have done. The path survives process death via
`SavedStateHandle`. A file stays a real destination, so back from a file returns to the folder that
opened it.

**The reader opens Formatted and flips to Raw, through the existing `ui/richtext` renderer** — no
second markdown path. Raw exists because *"what exactly does this file say"* is a real question
about a memory store and a rendered view cannot answer it. `RichText` keys its parse cache on a
message id, so a file needs a key that cannot collide with one.

**Loading, empty-folder, error and timeout each say something true (§7b).** A relay timeout must
read as *the agent did not answer*, never as *there is nothing here* — the two are one branch apart
and only one of them is honest.

## The travel app, as the second one

**`item_type` decides content; `role` decides placement, and only then which time column a placed
item takes.** Two vocabularies doing two jobs, and the thing a later reader will otherwise collapse
back into one `when`. A transit leg and a note differ in what a card *says*; a `start` and a
`continuation` differ in where the same entry *lands*. Nothing needs both at once.

**What has no moment is the day's frame, not a slot in it.** It arrived as a rule about lodging and
turned out to be a rule about time, so it covers a stay and an all-day event alike: neither takes a
place on the timeline, and neither is counted by the day-meta line's stop count. **A day tag is one
step further out** — it is not an event at all but a label on the day the frame's own rows sit in,
which is why it draws above them, as chips rather than as another row. The frame therefore exists
for a day carrying only a tag, and that is the common case rather than an edge one: what kind of day
it is gets said precisely when little is booked on it.

**One card, two tabs — and the seam that keeps it true is that the timeline supplies the time column
and the connector *around* the card, never inside it.** That is what lets the wishlist place the same
card full width with nothing to strip out, and it is why neither the drawer nor the wishlist draws a
smaller variant.

**A null category draws no chip, while the wishlist files the same place under `unsorted`.** This
looks like an inconsistency and is not: a heading is compulsory and a chip is not. The list must put
every place somewhere; the timeline has no such obligation and stays silent rather than guess.

**The trip overview is a second lens on one tile, not a second screen.** It reads the
`TravelViewModel` the itinerary is already using, so opening it costs no relayed query and the two
views cannot disagree about the trip; `AppHeader` and `TripCard` stay put, and only the area beneath
them swaps. A pushed destination would have bought the platform's back button for the price of a
second ViewModel and a second `GET tile` — so back is ours here, exactly as it is for memory's
folder walk.

**The card is the one exception, and only laid on its side.** In landscape the overview drops it:
seven rows of a week need the card's ~99 dp more than the trip needs naming a second time, and the
card is one back press away. It costs the tab switch while the grid is up in that orientation,
which is the same back press — the header, which is what says where you are, never moves in either
orientation.

**One derivation of what bed a date has**, shared with the day frame (`stayRoleOn`). Two views of
one fact with two derivations is how they come to disagree, and the frame's version already knows
the things a single day cannot answer on its own: that the trip's last day is a departure rather
than an unbooked night, and how many nights across the trip no booking covers.

**A cell shows one tag and a count, and the mark pinned to the strip carries no word.** Both are the
same constraint met twice. Two chips and a count share about 138 dp in portrait, which leaves each
name eight characters — two half-words where one whole one fits, and the day sheet is where the full
set is read anyway. A word under the mark stood it taller than the day chips beside it and spent
width the days want back, so it draws the mark alone and speaks its name rather than printing it.
**The count is the part that may never be dropped**: it is the cell's own admission that it is not
showing everything, and a fixed-height cell clips in silence, so any layout that can push the count
past the bottom edge is one that lies about the day.

**The grid is the trip's weeks, Sunday to Saturday, and it pages rather than squeezes.** There is no
month to page through — `tile` returns the trip window and nothing else, so arrows walking real
calendar months would lead to blank screens forever (§7b). They page the trip's own weeks instead,
and are absent on a trip whose weeks already fit. A day inside a drawn week but outside the trip is
dimmed and inert, **including one the payload carries as `outside_window`**: the itinerary filters
those out entirely, and a cell claiming one would be the two lenses contradicting each other.

## The collections app, as the fourth one

**One generic screen, driven by the schema; there are no per-collection screens.** Fields, status and
sections come from the payload, so a collection the owner invents in chat draws without a client
release. **A field type this build does not know, or a value that does not fit its declared type, drops
that one chip** — never the row, never the answer: the values are agent-relayed and nothing validates
them on the way through.

**The payload owns order, `closed` and the counts, and the client never re-sorts or derives.** Home
arrives sorted by name and items in display order; sections are consecutive runs of that order, never
merged or sorted; a tab is the agent's own `closed` flag, never a guess from a status name.

**One rule decides the checkbox, the strikethrough on closed rows and the absent state label: a status
with exactly two states, one open and one closed**, whatever they are called. Every other status keeps
its label on the row and changes only from the sheet's buttons, where each state is named. **A tab is
named for its single open or closed state** (`Unread · 3` / `Read · 5`) and otherwise `Open` / `Closed`,
and exists only where something can close.

**Sections take the single-pick chip row; tags are a multi-select sheet.** A second chip row that
allowed several picks would look identical to one that allows one and say nothing about the difference.
Chosen tags narrow — an item must carry all of them — and a tag that would leave nothing is disabled, a
chosen one never is, so it can always be taken back. Filters survive the Open/Closed switch, and one that
empties the list is named and offered a clear. The reasoning is in §9.

**A link is drawn only when OkHttp parses it as `http` or `https`, and it opens the canonical form that
was validated, not the original string** — the parser is more forgiving than the hand-off to the system,
and what is opened must be what was checked. The chip shows the host with an ellipsis cap and the arrow
kept, or `Link` when there is none: never the raw address.

**The add bar floats over the list, which scrolls behind it, with nothing drawn or reserved around it.**
It and its section picker are measured first and the list is composed with their exact height as its
bottom padding in the same pass, so a picker that appears never leaves the last row a frame short. **A
section picked by hand lives only as long as its draft**; with none, the section the list is filtered to
is the default, and a pick for a section that has left the payload resets to none. The picker shows only
while there is a draft.

**Neither an add nor a delete carries an Undo** — a delete cannot be given back faithfully, and taking back
an add *is* a delete; the reasoning is under *Writes ride the same relay*. **An archived collection is
read-only everywhere**: no add bar, no delete, a disabled checkbox, a read-only chip in place of the
status buttons.

**`file` fields are enriched on read and resolved on demand through `GET collections/file`.** Item
payloads carry `{id, kind, mime_type, filename, size, state}` rather than a bare `file:…` id so rows
and sheets can render metadata or a muted removed/expired indicator without a round trip per row.
When bytes are needed (thumbnails, inline audio/PDF, fullscreen media), `GET collections/file?file_id=…`
reuses any existing `jarvis-app` attachment id in `origin_links` (avoiding duplicate orphan uploads
on the hub) or uploads once with media metadata and links it. The client caches resolutions through
`AppQueryClient`, bounds concurrent background resolves to 2, and reuses chat's `FullscreenMediaViewer`,
`AudioPlayerCell`, and `FileAttachmentCell`. Collections whose schema declares a `file` field gain a
per-collection Display Options pill in the collection's own controls row (never `AppHeader`) toggling
between **Compact list** (aligned 46 dp leading thumbnail) and **Visual cards** (1/2/3+ photo banners),
persisted device-local in `CollectionLayoutStore`.

## Verifying a list longer than the catalog ships

**The multi-app behaviour is covered permanently, because the logic is pure.** The reorder
arithmetic, the row-under-the-finger arithmetic and the saved-order↔declared-set merge are pure
over namespace strings and pixel offsets, so their tests take as many apps as they like with no
icons, no Compose and no agent.

**Only the on-glass feel needs real rows** — the hold that lifts one, the swap under the finger,
and how a list behaves once it is longer than the drawer — and that is a scratchpad patch seeding
the roster, applied for a walkthrough and reverted before any commit. It lives as a patch file
outside the repo, never a stash or a branch, because anything that looks like work-in-progress
eventually gets committed by someone tidying up.

**That patch has to seed both sides.** A row needs the namespace in `AppCatalog` *and* in what the
agent declared, so seeding the catalog alone changes nothing on screen — `scripts/fake_agent.py`'s
`APPS` has to grow to match, which means the walkthrough runs against the local dev loop rather
than a real agent.

**`AppCatalogTest` pins the shipped catalog to exactly the set that ships, and that pin is the
guard** — a build carrying the extra entries cannot go green. So the walkthrough patch is knowingly
test-red, and the test is never "fixed" to accommodate it. This was found by it firing rather than
designed, and it is better than the intended grep because it cannot be forgotten.

**A `src/debug/` source set was considered and refused.** It would compile the extra apps into
debug builds only, which sounds tidier — but it needs an injection seam in the catalog, and a seam
whose only caller is a test is the dead configuration §7c refuses. Worse, the list proven on glass
would not be the list that ships.

**The Compose half of every screen here has no tests**: this repo has no Compose harness.
