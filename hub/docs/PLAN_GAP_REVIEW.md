# jarvis-app v2 — Feature Gaps

**What this doc is:** a queue of individually-decidable items. Each numbered item is one feature present in the previous attempt (`jarvis_app`, sibling repo) and absent from the v2 plan ([JARVIS_APP_ARCHITECTURE.md](JARVIS_APP_ARCHITECTURE.md), [JARVIS_APP_IMPL.md](JARVIS_APP_IMPL.md), [JARVIS_APP_CHECKLIST.md](JARVIS_APP_CHECKLIST.md)).

**What this doc is not:** a demand that any of it be built. v2's leanness is the cure for what killed v1. Most of what follows is correctly cut — the point of writing it down is that a cut you *chose* stays cut, while a cut you merely *forgot* comes back.

**How to use it.** Take one item. Decide it. The outcome goes to the plan docs — architecture holds the decision and its reasoning (whether "build" or "deferred"), impl and checklist hold the work. Then **delete the item from here.** Nothing is restated in this file. When it's empty, it goes away.

Numbers are stable: a decided item leaves a gap rather than renumbering.

**Status:** in progress. Written 2026-07-12; last revised 2026-07-13.

---

## Message composition — *raised 2026-07-13, not from v1*

35. **How do `text`, `attachments` and `blocks` compose inside one message?** A message can carry all three at once, and **nothing in the plan says how they lay out.** Does an image sit above its caption or below it? Do blocks follow the prose? What separates a user's voice note from Jarvis's, visually? M2.5 specifies the text renderer, M4 the attachment renderers, M5 the block renderers — and no one owns the **message layout that contains them**. This is the seam where a chat app stops looking like one thing.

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

34. **Ratify v1's deferral list wholesale.** These were already deferred or rejected *in v1's own plan*, with reasoning. The decision is whether to adopt that reasoning into v2’s architecture §10 as-is, so none of it gets rediscovered:

    search (and its rule: *no search icon in the top bar until search can see full history*) · starred/pinned messages (v1's one genuinely open question) · data export · server-side deletion with tombstones · multi-agent UI · the sub-apps design (namespace negotiation, `/v1/data/<ns>` proxy, pin/hide — worth **porting rather than reinventing** if A6/M8 stay in scope) · biometric app lock · `FLAG_SECURE` · reactions-as-feedback · TTS read-aloud · quiet hours · keyword mute · wake word · real-time voice · edit-after-send · reply-threading · swipe gestures · multi-select.

---

## Cross-cutting principle worth porting

v1's docs repeatedly invoke one rule, and its code follows it:

> **Honest UX** — never ship a feature that has to lie about its own limitations.

It's why "delete from this device" is labelled local-only; why failed sends say *Not delivered* rather than silently queuing; why the empty Apps section renders instead of hiding; why search was cut instead of shipped with a disclaimer; why the composer has no `/` hint and no `+` button (*"an invitation to type `/` that does nothing is worse than no invitation"*); and why Settings doesn't render at all rather than render empty.

Most of this list is safe to drop. That rule is not.
