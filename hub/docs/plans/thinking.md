# M7 — the "Jarvis is thinking" indicator (5g)

Branch `phase/thinking`. Scaffolding for this task only; deleted at close.

Design: variant **5g** of the owner's `Jarvis Thinking.dc.html` — the *Settle*
word treatment on the *Orbit Core* glyph — as amended by the owner in the
planning conversation. **M7.1 writes the durable half of the design into
`docs/design/chat.md`; the numbers below are the working copy until it does.**

The owner's amendments, which win over the source file wherever they disagree:
**no gloss** (the spell alone), **no Literal tier**, **one flat pool of spells**
rather than the source's per-tier collections, and a **random** pick rather
than its fixed sequences.

Dropping the gloss is what makes the feature honest under §7b: a gloss
describes activity the client cannot verify, where a bare incantation claims
nothing beyond "working" — which the beat proves.

## Decisions

1. **A heartbeat, not an edge.** The agent re-asserts "working" on a cadence
   for the life of the turn, mirroring `keep_typing()` in the agent repo's
   Telegram router. It self-retires when the agent dies, so nothing has to
   guess a timeout, and a reconnect recovers within one beat — which is what
   makes it safe under chat.md's *never mid-stream resume*.
2. **One new SSE catalog type, `agent_thinking`.** A contract change,
   approved by the owner. No tool label: dropping the gloss removed the only
   thing that needed one.
3. **The beat carries `ttl_ms`; the client honours it.** The alternative is
   a constant duplicated in two repos with no shared code and no CI that
   could catch it drifting. The client reads it from day one, so it is not
   a field nothing reads.
4. **The indicator is not a `ThreadRow`.** `ThreadRows.kt` exists to keep
   furniture out of the cache and the cursor; transient chrome has even less
   business there.

   *Its second half — "renders as a plain `item {}` ahead of the rows" —* was
   **built and abandoned.** An extra item renumbers every index this screen
   derives scroll anchoring, the unread landing, the jump targets, the sticky
   pill, the Paging hint and the **read cursor** from. It shipped as nine
   conversion sites, one of which silently advanced the read cursor onto the
   wrong message, and it put a resizing phantom at the `reverseLayout` anchor.
   The indicator now draws **inside the newest message row**, gated on that row
   being the user's own. `docs/design/chat.md` owns the reasoning.
5. **The beat surfaces off `EventStream`, not `ChatEventHandler`** — the
   `reconnected` pattern. The handler is cache-only and decodes every frame
   as a `MessageDto`, which a beat is not.
6. **Three tier hues join the palette.** `Working` (`#C79A3E`) is one digit
   off the existing `Warning` (`#C79A45`) and `Stuck` (`#B0563F`) is exactly
   `Destructive` — near-misses, not reuse. Tier colour is not a warning and
   not a destructive signal (ARCH `D46`), so it gets its own tokens.
7. **The glyph is a standalone component in `ui/components/`**, taking hue
   and speed as parameters and knowing nothing about turns, spells or chat —
   other loading states are expected to reuse it.
8. **It honours reduce-motion.** `ui/components/Motion.kt` already commits
   to it: *"every entrance here degrades to 'just appear' rather than being
   merely faster."* This is the most animation-heavy thing in the app and
   the only one that never stops, so it degrades to a **static** glyph — not
   a slower one. Slowing it would keep exactly the perpetual motion the
   setting asks to remove.
9. **One flat pool of 91 spells, not per-tier collections.** Elapsed time
   still drives hue and speed; it no longer drives word choice. Source:
   `dariusk/corpora` `data/words/spells.json` — **CC0, no attribution
   required** (recorded in the file's KDoc so the provenance isn't lost).
   Only `incantation` is taken; the corpus's `effect` field is the gloss
   by another name and is not carried.
10. **The list is a Kotlin constant, not an asset.** 91 short strings need
    no parsing and no file read — and an asset read would be I/O on the
    composition path, which StrictMode exists to catch.

**Open, deliberately deferred to M7.3:** whether the pool keeps the
Unforgivables (`Avada Kedavra`, `Crucio`, `Imperio`) and their neighbours
(`Sectumsempra`, `Morsmorde`, `Obliviate`). Raised with the owner and left
to be judged on glass, where it can actually be seen, rather than in a list.
Ship all 91 until told otherwise; a denylist is a one-line change.

## Slices

`M7.1`–`M7.4` are built and proven against `fake_agent` in the local dev
loop. `B7` is the first time a real agent is involved, and it is the reason
this task cannot skip staging.

### M7.1 — The beat arrives, and something shows · *independent*

**Goal** — the transport end to end, with the plainest possible indicator on
glass. No spellbook, no glyph: an unstyled row that appears while a turn runs
and leaves when it ends.

**Files**
- `backend/jarvis_app_backend/bot/models.py` — `agent_thinking` on `BotEvent.type`
- `docs/CONTRACT.md` — regenerated (`scripts/export_contract.py`), never hand-edited
- `docs/JARVIS_APP_ARCHITECTURE.md` — §5 catalog gains the type; §9 Stage 7's
  "how it's driven is deliberately not decided here" is now decided, and says so
- `docs/design/hub-bot-api.md` — the relay's catalog line
- `docs/design/chat.md` — the indicator's invariants: beat-driven, TTL-retired,
  foreground-only, never persisted
- `scripts/fake_agent.py` — beat on a cadence for the life of a simulated turn
- `android/.../data/events/EventStream.kt` — a beat `SharedFlow`
- `android/.../ui/chat/ChatViewModel.kt` — TTL-expiring thinking state
- `android/.../ui/chat/ChatScreen.kt` — drawn inside the newest message row
  (see Decision 4: a list item of its own was built, then abandoned)

**Done-when**
- Local dev loop: a send raises the row; the reply clears it
- `kill` the fake agent mid-turn → the row clears within `ttl_ms`, not on a hang
- Background and return mid-turn → the row is back within one beat
- A sub-second turn does not flash the row
- Red-then-green: a contract test for the new type; a ViewModel test driving
  TTL expiry on virtual time, not wall-clock (the `voiceIoDispatcher` lesson)

### M7.2 — The Orbit Core glyph · *after M7.1*

**Goal** — the placeholder becomes the real 22×22 glyph: halo, rim, four
orbiting dots with staggered pulse, two counter-orbiting dots, breathing
heart. One hue (Plain); tiers arrive in M7.4.

**Built standalone**, in the shared package next to `Buttons`/`StatusChip`:
hue and speed are parameters, and it knows nothing of turns, spells or chat.
The chat indicator is its first caller, not its owner.

**Files**
- `android/.../ui/components/OrbitCore.kt` *(new)* — the reusable glyph
- `android/.../ui/chat/ThinkingIndicator.kt` *(new)* — the chat-side host
- `android/.../ui/theme/Color.kt`, `Theme.kt` — the three tier tokens

**Done-when**
- On glass, the five layers read as the spec's geometry and timings
- **Reduce-motion on → the glyph is static, not slower** (`Motion.kt`'s
  commitment); the indicator still appears and still leaves
- Landscape unbroken; StrictMode clean; no dropped frames across a 12s turn
- The animation stops when the row leaves — no timer outliving the indicator
- It can be dropped into a second surface with only hue and speed supplied —
  demonstrated, not asserted

### M7.3 — The spellbook, settling · *after M7.2*

**Goal** — the word. A random spell from the pool, rotating every 1900ms,
each character landing on its own 26ms-staggered fade-rise-deblur. No gloss.

**Files**
- `android/.../ui/chat/ThinkingSpellbook.kt` *(new)* — one *named* spellbook:
  a name plus its word list, so a second one later is data plus a settings
  toggle. Settings itself is **not** built — nothing would read it yet
- `android/.../ui/chat/ThinkingIndicator.kt`

**Done-when**
- Words rotate and land character-by-character
- Multi-word spells keep their spaces intact while each character lands
- The same spell never lands twice running
- **The row does not jump as the word changes.** The pool runs 3 characters
  (`Nox`) to 21 (`Peskipiksi Pesternomi`); the glyph must hold its position
  rather than being shoved by the word beside it
- The longest spell fully lands inside one cycle — 21 chars × 26ms stagger
  plus the 0.5s landing is ~1.05s against a 1.9s cycle, so it fits, but it
  is the case to watch
- The owner has seen the pool on glass and ruled on the Unforgivables
- Red-then-green: the pure pick seam — drawing from the pool, and the
  no-repeat rule

### M7.4 — The tiers escalate · *after M7.3*

**Goal** — elapsed time since the turn started drives hue and speed:
Plain 0–4s teal 1.0× · Working 4–12s amber 0.72× · Stuck 12s+ rust 0.5×.
Words are drawn from the one pool throughout and are not tiered.

**Files**
- `android/.../ui/chat/ThinkingSpellbook.kt`, `ThinkingIndicator.kt`
- `android/.../ui/chat/ChatViewModel.kt` — the elapsed clock, surviving rotation

**Done-when**
- A forced long turn walks teal→amber→rust, visibly accelerating
- The tier survives a rotation mid-turn (the M4.4c.1 lesson: state that must
  outlive the composable lives in the ViewModel)
- Red-then-green: `tierFor(elapsed)` at and around both boundaries

### B7 — The real agent beats, on staging · *after M7.4* · **Track B**

The handoff prompt goes out **once the animation slices are done** (`M7.4`),
not when `M7.1` landed the contract — the agent repo is busy with unrelated
work, so an earlier handoff would only sit in its queue. This still keeps the
handoff *before* the slice that needs new agent behaviour rather than bundled
at the end; only its timing moved, and nothing about `M7.2`–`M7.4` depends on
it, since `fake_agent` already produces the beat.

**Goal** — the real agent emits the beat around a real turn, and the whole
feature is proven against it on staging.

**Files** — `jarvis-agent` repo: `gateway/channels/jarvis_app/client.py`
(a `post_event`, which the client has never had) and `router.py` (a keep-alive
task wrapping `_on_message`, copied from the Telegram router's `keep_typing`).

**Done-when**
- `jarvis-deploy-stage`: the branch is on the staging hub against the real
  staging agent
- A real turn drives the indicator start to finish
- A long real turn reaches the Working tier on its own, unforced
- Killing the agent mid-turn clears the indicator within `ttl_ms`
- A failed beat never breaks a turn (the Telegram helper swallows its own)
- The contract round-trip holds against the real agent — the thing
  `fake_agent` cannot prove

### Ship — prod · *after B7*

**Goal** — the feature on the owner's phone.

**Done-when**
- `jarvis-verify` in branch mode, then merge to `main`
- `jarvis-deploy-promote`: agent handoff, hub deploy, release APK
- Installed **in place** on the phone — never uninstall first
- A real turn on prod raises and clears the indicator

## Gates

`jarvis-verify` per slice, then branch mode before merge. The contract change
in `M7.1` brings the contract gate and the agent handoff with it, inside the
deploy skills.
