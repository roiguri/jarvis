# M7 — the "Jarvis is thinking" indicator (5g)

Branch `phase/thinking`. Scaffolding for this task only; deleted at close.

Design: variant **5g** of the owner's `Jarvis Thinking.dc.html` — the *Settle*
word treatment on the *Orbit Core* glyph — as amended by the owner in the
planning conversation. **M7.1 writes the durable half of the design into
`docs/design/chat.md`; the numbers below are the working copy until it does.**

A second design file, **`Jarvis Thinking in Chat.dc.html`** — *"5g in context,
enter & handoff"* — arrived after M7.1 landed. It stages the same glyph inside
a live thread and answers two questions the first file never asked: how the
indicator *arrives* after a send, and how it *hands over* to the reply. Its
copy of the glyph is geometry-identical to 5g's `orbitCore`, checked keyframe
by keyframe, so it is a faithful staging rather than a fork — which is what
lets Decision 11 promote its numbers to spec.

The owner's amendments, which win over both source files wherever they
disagree: **no gloss** (the spell alone), **no Literal tier**, **one pool of
spells** rather than the sources' per-tier collections, and a **weighted
random** pick rather than their fixed sequences.

Dropping the gloss is what makes the feature honest under §7b: a gloss
describes activity the client cannot verify, where a bare incantation claims
nothing beyond "working" — which the beat proves.

**The second file renders a gloss, and that does not reopen the question.** It
inherited one from 5g along with everything else it staged; the owner reviewed
it there and reaffirmed the cut. Restoring it would need a tool label back on
the wire — the thing Decision 2 dropped — and would re-couple this task to
`B5`'s producer. Recorded here so the next reader of that file does not have to
re-litigate it from the pixels.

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

   The source also carries dark values (`#5FC0DC` / `#E2B85C` / `#D8765A`).
   **They are not M7's**, and no dark token lands here: `Color.kt` says there
   is no dark palette and not to invent one, and the whole of it is `M9`.
   Noted so `M9` inherits them rather than re-deriving three hues by eye.
7. **The glyph is a standalone component in `ui/components/`**, taking hue
   and speed as parameters and knowing nothing about turns, spells or chat —
   other loading states are expected to reuse it.
8. **It honours reduce-motion.** `ui/components/Motion.kt` already commits
   to it: *"every entrance here degrades to 'just appear' rather than being
   merely faster."* This is the most animation-heavy thing in the app and
   the only one that never stops, so it degrades to a **static** glyph — not
   a slower one. Slowing it would keep exactly the perpetual motion the
   setting asks to remove.
9. **One pool of 84 spells, not per-tier collections.** Elapsed time still
   drives hue and speed; it no longer drives word choice. Source:
   `dariusk/corpora` `data/words/spells.json` — **CC0, no attribution
   required** (recorded in the file's KDoc so the provenance isn't lost).
   Only `incantation` is taken; the corpus's `effect` field is the gloss
   by another name and is not carried.

   **Seven of the corpus's 91 are dropped**, and the reason differs by row,
   so the file records it per row rather than as one blanket note:

   - `Pack` and `Point Me` are ordinary English. An incantation that reads as
     a UI label defeats the point of using incantations at all.
   - `Scruge` is not a spell in anything — a corrupt row for `Scourgify`.
   - `Ennervate` and `Prior Incantato` are the same two spells as
     `Rennervate` and `Priori Incantatem`. Kept once each, on the canonical
     spelling: the no-repeat rule compares strings, so a near-duplicate pair
     could land back to back and read as a bug it cannot catch.
   - `Avis` and `Flagrate` were cut by the owner on taste, from the pool
     running on a real device. **No rule produced them and none is invented
     here** — writing a plausible-sounding criterion would be worse than the
     bare fact, because it would imply other rows should be tested against it.
     They are pinned by a test for the same reason: the other five can be
     re-derived from their reasons, and these two cannot.

   `Conjunctivitis` and `Stupefy` are real English words and **stay** — ruled
   on by the owner, who saw the same list. Noted because they look exactly
   like the two that were cut, and the next reader will otherwise assume
   they were missed.

   **The pick is weighted, not uniform.** Seventeen well-known spells draw at
   **2×** the rest: `Lumos`, `Nox`, `Accio`, `Alohomora`, `Expelliarmus`,
   `Expecto Patronum`, `Wingardium Leviosa`, `Riddikulus`, `Obliviate`,
   `Protego`, `Reparo`, `Sectumsempra`, `Petrificus Totalus`, `Incendio`,
   and the three Unforgivables. At 2× a familiar spell lands about a third of
   the time — enough that the feature reads as deliberate rather than as a
   dictionary being sampled, without the long tail becoming filler nobody
   sees. The weight is a set membership test, not a per-spell number, so the
   list stays a list.
10. **The list is a Kotlin constant, not an asset.** 84 short strings need
    no parsing and no file read — and an asset read would be I/O on the
    composition path, which StrictMode exists to catch.
11. **`Jarvis Thinking in Chat.dc.html`'s numbers are the glyph's spec**, not
    a reference to approximate. Its `orbitCore` matches 5g's keyframe for
    keyframe, so there is exactly one set of numbers to carry, and M7.2 below
    carries them rather than leaving five layers to be judged by eye.

    It also fixes what *speed* means, which Decision 7 named but never
    defined: **every duration multiplies by it, the pulse stagger included**
    (`0.18s × speed`). A tier does not just spin faster — the whole glyph is
    one clock, and a stagger left unscaled would drift against the ring it
    belongs to.
12. **The entrance is one move over the glyph and the word together, so it
    belongs to M7.3, not M7.2.** Each variant carries its own delay before
    the word starts landing — 90ms behind *Ignite*, 60ms behind *Rise*,
    380ms behind *Kindle* — so the entrance is a relationship between the two
    halves, and M7.2 has only one half to show. All three ship behind a
    parameter and the owner picks on glass: like the Unforgivables, this is
    a judgement the list cannot settle and the phone can.

    The 340ms of silence the source puts before the core is **already built**
    — `THINKING_SHOW_GRACE_MS` is 400ms, landed in M7.1 for its own reason
    (an instant turn's reply cancels the row before it ever draws). The two
    agree on intent; no change, and no second timer.

**Closed.** The Unforgivables (`Avada Kedavra`, `Crucio`, `Imperio`) and their
neighbours (`Sectumsempra`, `Morsmorde`, `Obliviate`) **stay**, ruled on by
the owner. Two of them are in the 2× set. Recorded rather than deleted so the
question is not raised a third time.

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
heart. One hue (Plain, `#3F8FA8`); tiers arrive in M7.4.

**Built standalone**, in the shared package next to `Buttons`/`StatusChip`:
hue and speed are parameters, and it knows nothing of turns, spells or chat.
The chat indicator is its first caller, not its owner.

**The five layers**, from Decision 11's source. Every duration below is the
`speed = 1.0` value and multiplies by `speed`. Sizes are dp in a 22×22 box,
all layers centred and circular:

| Layer | Geometry | Motion |
|---|---|---|
| Halo | fills the box | scale `0.45→1.6`, opacity `0.5→0`, 2.4s ease-out, loops |
| Rim | inset 1.5, 1dp stroke at 18% hue | none — the one still layer |
| Orbit ring | inset 0; 4 dots ⌀4 at radius 8.5, seated 0°/90°/180°/270° | ring rotates +360° in 2.6s linear; each dot pulses scale `0.42→1` / opacity `0.28→1` (peak at 42%) over 1.5s ease-in-out, staggered `0.18s × k` |
| Counter ring | inset 4; 2 dots ⌀3 at radius 5, seated 0°/180°, flat 55% opacity | rotates −360° in 1.9s linear; the dots do not pulse |
| Heart | ⌀7, 6dp glow at 60% hue | scale `0.58→1`, opacity `0.7→1`, 1.7s ease-in-out, loops |

The two rings turning opposite ways at 2.6s and 1.9s is the whole effect —
they beat against each other rather than reading as one spinner.

**Files**
- `android/.../ui/components/OrbitCore.kt` *(new)* — the reusable glyph
- `android/.../ui/chat/ThinkingIndicator.kt` *(new)* — the chat-side host
- `android/.../ui/theme/Color.kt`, `Theme.kt` — `ThinkingPlain` **and only that one**.
  `Working` and `Stuck` land in M7.4 with the `tierFor` that reads them: a token
  nothing reads is a field nothing reads, and on `JarvisColors` it is literally
  one. Naming all three here was this plan's own slip, caught in M7.2's review

**Done-when**
- On glass, the five layers read as the spec's table above
- The two rings visibly beat against each other rather than turning as one
- **Reduce-motion on → the glyph is static, not slower** (`Motion.kt`'s
  commitment); the indicator still appears and still leaves
- Landscape unbroken; StrictMode clean; no dropped frames across a 12s turn
- The animation stops when the row leaves — no timer outliving the indicator
- It can be dropped into a second surface with only hue and speed supplied —
  demonstrated, not asserted

### M7.3 — The spellbook, settling, and the entrance · *after M7.2*

**Goal** — the word. A weighted-random spell from the pool of 84, rotating
every 1900ms, each character landing on its own 26ms-staggered
fade-rise-deblur. No gloss.
**And the entrance** — how glyph and word take the floor together once
`THINKING_SHOW_GRACE_MS` has passed (Decision 12).

All three entrance variants are built behind a parameter, and the owner rules
on glass:

- **Ignite** — the core pops in on an overshoot and throws one expanding ring
  behind it; the word starts landing 90ms later. The loudest.
- **Rise** — glyph and word lift in together as one row, no core animation of
  its own; word at 60ms. The quietest.
- **Kindle** — a held dot waits, then blooms open into the full core over
  740ms; word at 380ms. Reads as *starting to think* rather than *started*.

**The cadence is the second thing to rule on.** The plan says 1900ms; the new
source defaults to 1150ms and its slider stops at 1800, so the two never
overlap. 1900 was chosen to clear the longest spell's ~1.05s landing with
room; 1150 leaves ~100ms of stillness before the next word starts. Ship 1900,
and judge it on glass in the same pass as the entrance — the failure mode is
a word that never finishes settling before it is replaced, which only the
phone shows.

**Files**
- `android/.../ui/chat/ThinkingSpellbook.kt` *(new)* — one spellbook: a word
  list bound to the draw that picks from it, so a second one later is another
  instance rather than a fork. **It carries no name** — this plan asked for one
  ("so a second one later is data plus a settings toggle") and that is the
  anticipatory structure §7c forbids, the same slip M7.2's tier tokens made.
  A label lands the day something displays it
- `android/.../ui/chat/ThinkingIndicator.kt` — the word, and the entrance

**Done-when**
- Words rotate and land character-by-character
- **All three entrances are selectable and the owner has picked one on glass**;
  the losers are deleted in the same slice, not left as dead options (§7c)
- **Reduce-motion on → the row just appears**, entrance and all — `Motion.kt`'s
  commitment, and the same rule M7.2 applies to the glyph itself
- The owner has ruled on 1900ms vs a shorter cycle
- Multi-word spells keep their spaces intact while each character lands
- The same spell never lands twice running
- **The row does not jump as the word changes.** The pool runs 3 characters
  (`Nox`) to 21 (`Peskipiksi Pesternomi`); the glyph must hold its position
  rather than being shoved by the word beside it
- The longest spell fully lands inside one cycle — 21 chars × 26ms stagger
  plus the 0.5s landing is ~1.05s against a 1.9s cycle, so it fits, but it
  is the case to watch
- Red-then-green: the pure pick seam — the weighting (a 2× spell is drawn
  about twice as often as a 1× one, asserted over a seeded run rather than
  a live one), the five dropped rows being absent, and the no-repeat rule

### M7.4 — The tiers escalate · *after M7.3*

**Goal** — elapsed time since the turn started drives hue and speed:
Plain 0–4s teal 1.0× · Working 4–12s amber 0.72× · Stuck 12s+ rust 0.5×.
Words are drawn from the one pool throughout and are not tiered.

**Files**
- `android/.../ui/theme/Color.kt`, `Theme.kt` — `ThinkingWorking` and
  `ThinkingStuck`, arriving with the `tierFor` that is the first thing to read
  them (see M7.2's file list for why they are not already there)
- `android/.../ui/chat/ThinkingSpellbook.kt`, `ThinkingIndicator.kt`
- `android/.../ui/chat/ChatViewModel.kt` — the elapsed clock, surviving rotation

**Done-when**
- A forced long turn walks teal→amber→rust, visibly accelerating
- The tier survives a rotation mid-turn (the M4.4c.1 lesson: state that must
  outlive the composable lives in the ViewModel)
- Red-then-green: `tierFor(elapsed)` at and around both boundaries

### M7.5 — The changeover · **CLOSED, nothing built**

**Ruled by the owner: no change to how a message appears.** The indicator
fades out and the reply lands exactly as every other message does, which is
what it already did — so this slice ships an empty diff and that is the
outcome it was written to allow.

The reasoning below is kept as written, because the *cost* it describes is
what makes the ruling worth having: closing this question is what keeps
`ChatScreen` free of per-row arrival state. Anyone reopening it is taking on
that cost, not a small animation.

The source calls this the *handoff*; this plan does not, because `B7` already
spends that word on the agent-repo prompt and one file cannot carry both.

**This slice may end in nothing being built, and that is a valid outcome.**
It is a decision point placed where the evidence exists: the indicator is
finished and on glass, so the question *"does the swap to the reply need
choreographing at all?"* can finally be looked at rather than argued. The
owner asked for it to be considered, not scheduled.

**The question** — today the indicator fades out and the reply lands like any
other message. The source proposes the two as one move, in three flavours:

- **Dissolve** — the spell blurs upward and away; the reply lands line by
  line on the same settle the spell used. Touches the reply the least.
- **Handoff** — the core shrinks into the "Jarvis" name-label, the spell
  wipes right, and the reply streams in word by word.
- **Bloom** — the row collapses fast and the reply expands into the space it
  vacated.

**What makes it expensive, and why it is not folded into M7.4.** Two of the
three animate *the reply itself*, and the reply arrives through Paging from
the cache. Nothing in `ChatScreen` currently knows that a row is new rather
than merely composed — scrolling back to an old message would replay its
arrival, and the read cursor and scroll anchoring both key off these rows
(the M7.1 lesson). "Only animate a row whose first composition is also its
first appearance" is the actual work here, and it is a chat-wide change
wearing an indicator's clothes.

`Dissolve` is the cheap one: the exit is the indicator's own, and the reply
side is a per-line entrance rather than per-word. If anything ships, it is
the likeliest.

**Runs in parallel with `B7`** — it touches no contract and no agent, so the
`B7` prompt goes out on `M7.4` as planned and the agent repo works its queue
while this is judged. Nothing here blocks the ship.

**Done-when** — *met.* The owner saw the reply land as it does today, on
glass, and closed the question. The checklist carries the ruling so it is not
silently re-raised once this file is deleted at the bin's close.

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
task wrapping `_on_message`, modelled on the Telegram router's `keep_typing`).

**The Telegram helper is a shape to copy, not an error policy.** This plan
previously said it *"swallows its own"* failures. **It does not** — `keep_typing`
has no `try`/`except` at all. A failed `send_chat_action` kills the beat task
outright, and the turn survives only because nothing ever awaits that task:
the protection is task **isolation**, not swallowing. Copied faithfully that
gives a beat which dies silently on one transient failure and never returns,
which on the phone is indistinguishable from the agent having died — the exact
thing this feature exists to report. So the app's beat catches **per iteration**
and keeps going, and the first beat fires **before** the first sleep rather than
one cadence into the turn.

**Done-when**
- `jarvis-deploy-stage`: the branch is on the staging hub against the real
  staging agent
- A real turn drives the indicator start to finish
- A long real turn reaches the Working tier on its own, unforced
- Killing the agent mid-turn clears the indicator within `ttl_ms`
- **One failed beat neither breaks the turn nor ends the beat** — the next
  cadence still goes out. Isolation alone is not enough here
- The contract round-trip holds against the real agent — the thing
  `fake_agent` cannot prove

### Ship — prod · *after B7, and after M7.5 is ruled on either way*

**Goal** — the feature on the owner's phone.

**Done-when**
- `M7.5` is closed or built — an open question does not ship
- `jarvis-verify` in branch mode, then merge to `main`
- `jarvis-deploy-promote`: agent handoff, hub deploy, release APK
- Installed **in place** on the phone — never uninstall first
- A real turn on prod raises and clears the indicator

## Gates

`jarvis-verify` per slice, then branch mode before merge. The contract change
in `M7.1` brings the contract gate and the agent handoff with it, inside the
deploy skills.
