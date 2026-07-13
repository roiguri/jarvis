# jarvis-app v2 — Feature Gaps

**What this doc is:** a queue of individually-decidable items. Each numbered item is one feature present in the previous attempt (`jarvis_app`, sibling repo) and absent from the v2 plan ([JARVIS_APP_ARCHITECTURE.md](JARVIS_APP_ARCHITECTURE.md), [JARVIS_APP_IMPL.md](JARVIS_APP_IMPL.md), [JARVIS_APP_CHECKLIST.md](JARVIS_APP_CHECKLIST.md)).

**What this doc is not:** a demand that any of it be built. v2's leanness is the cure for what killed v1. Most of what follows is correctly cut — the point of writing it down is that a cut you *chose* stays cut, while a cut you merely *forgot* comes back.

**How to use it.** Take one item. Decide it. The outcome goes to the plan docs — architecture holds the decision and its reasoning (whether "build" or "deferred"), impl and checklist hold the work. Then **delete the item from here.** Nothing is restated in this file. When it's empty, it goes away.

Numbers are stable: a decided item leaves a gap rather than renumbering.

**Status:** in progress. Written 2026-07-12; last revised 2026-07-13.

---

## Protocol & contract

Items that touch the wire format. None require a data migration — they are additive. The real cost of deciding one late is that the hub's Pydantic models, `CONTRACT.md`, `fake_agent.py`'s examples, and the Track B adapter must move together **across two repos**, and a pinned contract version means a coordinated bump. So the test is *"do I want this before Track B stabilises?"*, not *"will this be painful to migrate?"*

1. **Block-kind mapping.** Is v2's `document` the old `file`? Is `buttons` the old `choice` — and does it keep `choice`'s select-then-dim-and-lock semantics? Unstated either way. **Costs nothing, but must be answered when A1 writes `CONTRACT.md`,** since that's when the models get written.

2. **Is cancellation even reachable?** v2's bot API is pull-based long-poll, and an agent that's mid-turn running an LLM **is not polling** — so there is no channel to tell it "stop." Reserving an endpoint doesn't fix that; the agent would need to poll during a turn, or a side-channel. Not a field to slot in later — a design question, and worth understanding **before Track B hardens**. v1 shipped no stop button on principle: *"a button that doesn't work is worse than no button."*

3. **`sensitive: true` on messages.** Agent marks a message; push and widget previews then show generic text regardless of the hide-previews setting. One field in `meta`; already existed in the old `TextPayload`. Purely additive, and it doesn't bite until push exists — **decide by A4/M-push.**

4. **Server-side read cursor.** v2 makes read state client-local and defers this. Defensible at single-user/single-device. Its only real pull: it gates the notification **mark-read** action (item 13).

5. **Deep links (`jarvisapp://chat?msg=…`).** Client-only work — URI scheme, intent filter, router; nothing on the wire. Needed for notification-tap-to-message. The old app already has the `jarvisapp://connect` half of it.

*(Removed as a non-issue: a `list` block kind. v1 needed one because it enforced one-widget-per-message; **v2's `blocks` is an array**, so the agent just sends N `card` blocks. What's left is rendering density — compact rows vs elevated cards — which is a client design call at M5, not a contract decision. Likewise `progress`/`chart`/`link_preview`/`gallery`/`video`: v2's "unknown kind → render `text`" fallback already keeps the taxonomy open, so nothing needs reserving.)*

## Chat surface

6. **Long-press message menu.** Copy text · copy as markdown · share · select text · save media · retry send · delete-from-this-device (v1 labelled it honestly as local-only). **There is currently no way to get text out of the app at all.**

7. **Settings screen.** v2 has a `/v1/auth/logout` endpoint and no screen with a sign-out button on it. v1's contents: Account (display name, change password, sign out) · Notifications · Appearance (System/Light/Dark) · Data (cache size, clear cache) · About (version, agent info, debug info, legal).

8. **Network-state banners.** v1 had distinct copy per failure: *"Offline — messages can't be sent right now"* / *"Jarvis is unreachable"*, plus a tap-through detail sheet (phone ✓ / server ✗ / last sync). Pure client work. *(The third state — agent down — is already settled: delivery ticks cover the just-sent case, the ambient case is deferred to a hub-side watchdog, architecture §8.)*

9. **Behaviour while the agent is mid-run.** v1: input stays editable, send disabled, and a message sent during a run shows **"Queued"**, dispatching when the run finishes (strict FIFO, bounded to one). v2 is silent on all of it.

10. **Composer draft auto-save.** 500 ms debounce, survives app kill and reboot. v2 mentions Room drafts for *forms* only.

11. **Dark mode.** Structurally present in the old app but undesigned and forced off. v2 doesn't mention theming at all.

## Notifications

12. **Notification channels.** `messages` (high) · `confirmations` (**max — cannot be silenced**, breaks through DND) · `system` (silent). Independently configurable in Android's own settings.

13. **Notification actions.** Inline reply via `RemoteInput` — type and send without opening the app, and **pure client work over the existing `POST /v1/messages`** · mark-read (needs item 4) · tap-to-open at the specific message (needs item 5) · grouping ("Jarvis · 5 messages").

14. **In-app suppression.** Don't post an OS notification while the user is looking at the chat.

15. **Hide-previews setting.** "New message from Jarvis" instead of content. Pairs with item 3.

16. **Notification permission request.** Android 13+ `POST_NOTIFICATIONS`, asked after sign-in. The old app has the primer strings; nothing requests it.

## Input & media

17. **Attachment picker.** Camera / Android Photo Picker (no storage permission) / SAF Files, **up to 10 per message**. v2's A3/M4 say "attachments + voice" without specifying source or multiplicity.

18. **Voice-note gesture.** Hold-to-record · slide left to cancel · slide up to lock hands-free · 0.5 s min, 5 min max. v2 specifies the *codec* (OGG/Opus + amplitude buckets) but not the *interaction*.

19. **Fullscreen image viewer.** Pinch-zoom, share, save.

20. **File open via SAF.** Tap a `document` block → system handler.

21. **Audio player semantics.** Play/pause, elapsed/total, seek scrubber, optional transcript; only one audio plays at a time. *(Waveform, playback speed, and background audio were v1.5 in v1 too — bundle them into this decision or leave them out.)*

22. **Tap behaviours per block kind.** image → viewer · audio → play · document → SAF · card action → deep link or POST · form → inline edit. Currently unspecified per kind.

23. **`+` sheet and the slash menu as one source of truth.** v2 has `GET /v1/commands` and mentions an add-sheet at M6. v1's rule: both surfaces render the *same agent-declared command list* — one typed, one browsed. Worth confirming rather than assuming.

24. **Jump-to-date.** Long-press a date divider → date picker → fetch and scroll. *(v1.5 in v1 too.)*

## Android OS integrations

All were **v1 scope** in the old plan. All are absent from v2. None are built.

25. **Share target (`ACTION_SEND`).** "Share this photo to Jarvis" from Gallery / Files / Chrome. v1 called it *a key use case, cheap to add*. Text, image, video, audio; preserves the payload across sign-in.

26. **Home-screen widget (Jetpack Glance).** Small 2×1 "Talk to Jarvis" launcher; medium 4×2 with the latest message preview, chat/mic shortcuts, and a deep link into that message. Reads Room only, never the network. v1 called it *"the primary trigger surface absent wake word."*

27. **Quick Settings tile.** One-tap "Jarvis" tile in the shade, reachable from the partial lock screen.

28. **QR scanner.** `print-qr` assumes something scans it. The old app has the deep-link *landing* side of pairing but **no in-app camera scanner** — today that's the phone's own camera app. Is that the intended flow?

## Quality bars

29. **Accessibility.** TalkBack content descriptions · dynamic type · WCAG AA contrast · 48 dp touch targets · no colour-only status signalling. *(Reduce-motion is already built.)*

30. **Form factors.** Chat capped at 600 dp on wide screens · landscape · multi-window · tablet smoke test. The old app has only minimal landscape fixes.

31. **Performance budgets.** Cold launch <800 ms · 60 fps at 1,000 messages · APK <30 MB · battery <2%/hr. v1 enforced these with CI gates + a baseline profile.

32. **Long-offline catch-up.** On reopen after a long absence: bulk-fetch and show *"X new messages — tap to load"* rather than auto-scrolling.

33. **Foreground staleness check.** v2's push is an accelerator over cursor sync — worth stating that the sync also runs on **every foreground**, not only on push, as the safety net for missed tickles.

## One decision, not many

34. **Ratify v1's deferral list wholesale.** These were already deferred or rejected *in v1's own plan*, with reasoning. The decision is whether to adopt that reasoning into v2's architecture §8 as-is, so none of it gets rediscovered:

    search (and its rule: *no search icon in the top bar until search can see full history*) · starred/pinned messages (v1's one genuinely open question) · data export · server-side deletion with tombstones · multi-agent UI · the sub-apps design (namespace negotiation, `/v1/data/<ns>` proxy, pin/hide — worth **porting rather than reinventing** if A6/M8 stay in scope) · biometric app lock · `FLAG_SECURE` · reactions-as-feedback · TTS read-aloud · quiet hours · keyword mute · wake word · real-time voice · edit-after-send · reply-threading · swipe gestures · multi-select.

---

## Cross-cutting principle worth porting

v1's docs repeatedly invoke one rule, and its code follows it:

> **Honest UX** — never ship a feature that has to lie about its own limitations.

It's why "delete from this device" is labelled local-only; why failed sends say *Not delivered* rather than silently queuing; why the empty Apps section renders instead of hiding; why search was cut instead of shipped with a disclaimer; why the composer has no `/` hint and no `+` button (*"an invitation to type `/` that does nothing is worse than no invitation"*); and why Settings doesn't render at all rather than render empty.

Most of this list is safe to drop. That rule is not.
