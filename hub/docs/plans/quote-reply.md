# Quote-reply — plan

Bin 1 of 2 (bin 2 is the notifications inbox). Reasoning lands in ARCH §9 in `M19.0`; this file is
the slice list only, and is deleted at the bin's close.

**Mock:** Claude Design project *"Jarvis Android app design brief"*, file
`Jarvis Reply - Notifications Inbox.dc.html` (Part 1), brief at
`briefs/Reply and Notifications Inbox - brief.md`. Re-check the etag before building a UI slice.

## Slices

### M19.0 — The decisions into ARCH §9 and the checklist · *independent*
- **Goal:** doc before code — the bin's settled calls recorded with what each refused: Reply in
  the selection menu; quote inset in the link-preview slot, above it; quote at the top of the
  bubble; the link is a frozen snapshot in `meta.reply_to` built by the hub at send time (no
  migration — `meta` is JSON); the hub folds the quote into the agent's text with a
  non-markdown marker, so the agent needs no change; tap lands like a search hit. Refused on the
  way: quote-as-markdown in `text` (no jump, leaks into search/copy/shade), id-only (no card for
  an uncached original), a column + join on read, a separate agent-facing model. Swipe-to-reply is
  this bin's `M19.3`.
- **Files:** `docs/JARVIS_APP_ARCHITECTURE.md` (§9), `docs/JARVIS_APP_CHECKLIST.md`.
- **Done when:** a reader of ARCH alone could build the bin; the checklist carries the bin.

### M19.1 — Reply to a message and see it sent, end to end · *after M19.0*
- **Goal:** the whole send loop on glass.
  - **Hub:** `SendMessageRequest.reply_to` (a message id); an unknown id is refused; the hub
    builds `meta.reply_to = {id, role, excerpt, thumbnail}` from the original at send time and
    returns it on every read path; the queued agent update's `text` carries the fold ahead of
    the user's words while the stored and app-facing `text` stays theirs; a bot send cannot set
    `reply_to`. Rules into `hub-bot-api.md` (the fold; an adapter must not quote again from
    `meta`).
  - **Client data:** DTO, Room (version bump — cache wipe, accepted by ARCH) and the outbox
    carry the id and the snapshot; an offline-queued reply keeps its link across a restart.
  - **Composer:** `Reply` for exactly one synced message (the Pin rule) puts the quote inset in
    the pill above any link preview, ✕ to dismiss; saved and restored with the draft; send or ✕
    clears it on screen and on disk at once.
  - **Bubble:** the quote drawn from the snapshot at the top, above any link card — accent bar,
    header (`You`/`Jarvis`), 1–2 clipped lines, thumbnail only for media.
- **Files:** `backend/jarvis_app_backend/messages/{models,db}.py`, `routes/messages.py`,
  `bot/db.py`, `docs/design/hub-bot-api.md`, `docs/CONTRACT.md` (regenerated),
  `scripts/fake_agent.py` (echo shows the folded text); `data/chat/MessageDto.kt`,
  `MessagesApi.kt`, `data/cache/*`, the outbox; `ui/chat/MessageAction.kt`, `SelectionBar.kt`,
  `ChatInputBar.kt`, `ComposerLinkPreview.kt`, `ChatComponents.kt`, `ChatViewModel.kt`, a new
  quote component; `docs/design/chat.md` (quote inset + draft rule); tests on both sides.
- **Done when:**
  - **Tests:** hub — accept · snapshot contents (text, photo, reply to a reply) · round-trip on
    send, page, SSE and idempotent replay · unknown id refused · a non-reply's agent update
    unchanged · a reply's update folded · stored text unfolded. Client — snapshot DTO → Room,
    id → send body, offline-queued reply keeps it, draft restore carries it.
  - **Glass (local, `fake_agent`):** reply to You / Jarvis / a photo; the echo shows the fold;
    quote + link preview stack in the composer and on the bubble; dismiss; rotation and a
    system kill keep a started reply; a reply whose original is not cached still draws its
    card; both themes, landscape; the ✕'s touch-target pair rule.

### M19.2 — Tapping a quote lands on the original · *after M19.1*
- **Goal:** tap reuses the search-hit landing (walk, re-anchor, selection tint until the first
  press); a target out of reach is said out loud, as search does.
- **Files:** `ui/chat/ChatViewModel.kt`, `ChatScreen.kt`, the quote component, tests.
- **Done when:** on glass: a recent quote, one far back (forces the walk), and the out-of-reach
  message.

### M19.3 — Swipe a bubble to reply · *after M19.1*
- **Goal:** dragging a message sideways past ~72 dp starts the same reply the menu's `Reply` does
  — one entry point, two doors. Toward the middle (own bubbles left, Jarvis's right); only the
  content moves (bubble / Jarvis's body), the time line and headers stay; the reply glyph fades in
  in the gap, a haptic at the threshold, spring back on release; no coloured band. Only where
  `Reply` itself would be offered (a synced message), and not while selection is active. The new
  short-tail reply icon ships in this slice.
- **Files:** `ui/chat/ChatComponents.kt` (the bubble row's gesture), `ChatViewModel.kt` (the
  shared start-reply call), the threshold function and its tests, `docs/design/chat.md` (what
  the gesture must yield to).
- **Done when:** a threshold test (under → nothing, past → reply); on glass: swipe-to-reply on
  You / Jarvis / a photo; **the gestures it must yield to still work** — horizontal scrolling
  in a code block and a GFM table, the media grid, links and block buttons, long-press into
  selection, vertical thread scroll, and the system back gesture from the screen edge.

### M19.4 — Quote thumbnail fix & unified attachment/gallery excerpts (client) · *after M19.3*
- **Goal:** fix the staging-found quote-thumbnail placeholder bug, and make the client's optimistic
  quote excerpt match the hub's unified attachment-label rule (galleries carry their count; files
  never disappear behind text).
  - Pass the hub-authenticated `attachmentImageLoader` into `ChatInputBar` for `QuoteInset`
    (keeping `linkPreviewImageLoader` strictly for `LinkPreviewInset`).
  - Set `error = blurPainter` on `QuoteThumbnail`'s `AsyncImage` so offline/failed fetches keep the
    blur instead of dropping to a bare box.
  - Update `ReplyQuoteOf.kt` so every attachment kind prefixes any words (`Photo · …`,
    `3 photos · …`, `2 photos, 1 video · …`, `Voice note`, `lab.pdf · …`, `3 files · …`).
- **Files:** `ui/chat/ChatInputBar.kt`, `ui/chat/ChatScreen.kt`, `ui/chat/QuoteCard.kt`,
  `ui/chat/ReplyQuoteOf.kt`, `ReplyQuoteOfTest.kt`.
- **Done when:** unit tests cover single/multi photos, videos, mixed media, voice notes, single/multi
  files with and without text; `testDebugUnitTest` + `lintDebug` green; emulator video shows real
  thumbnails in both composer inset and sent bubble, plus gallery & file excerpts.

### M19.5 — `MessageUpdate.reply_to_message` & unified hub excerpts · *after M19.4*
- **Goal:** replace hub-side text folding with structured `reply_to_message` on `MessageUpdate`,
  keep `message.text` untouched, align `messages/quote.py`'s excerpt rule with `M19.4`, and prepare
  the Track B handoff for `jarvis-agent`.
  - Add `reply_to_message: Message | None = None` to `MessageUpdate` (`bot/models.py`), populated
    in `bot/db.py` (one level deep), and delete `fold_reply` from `messages/quote.py` + `bot/db.py`.
  - Update `messages/quote.py` excerpt builder to prefix every attachment kind (single/multi photos,
    videos, mixed media, voice notes, single/multi files with and without text).
  - Update `scripts/fake_agent.py` to read `reply_to_message`, update `backend/tests/test_reply.py`,
    and regenerate `docs/CONTRACT.md` + `docs/contract_version.txt`.
- **Files:** `backend/jarvis_app_backend/bot/{models,db}.py`,
  `backend/jarvis_app_backend/messages/quote.py`, `scripts/fake_agent.py`,
  `backend/tests/test_reply.py`, `docs/CONTRACT.md`, `docs/contract_version.txt`.
- **Done when:** `ruff check/format`, `pytest`, and `export_contract.py --check` green; local loop
  proves `MessageUpdate` carries raw `message.text` + full `reply_to_message` (including all
  attachments) and `fake_agent` echoes it. Track B handoff prompt written for `jarvis-agent`.

**Staging before merge:** `M19.5` changes `MessageUpdate` (bot API contract) and moves reply
formatting into `jarvis-agent`; hub + `jarvis-agent` deploy together to staging.

## Settled with the owner

- **Attachments on replies — File Store handles (`[file:…]`) + on-demand `open_file` (Option A):**
  the hub sends `MessageUpdate.reply_to_message` (full original `Message`, one level deep) and keeps
  `message.text` untouched. `jarvis-agent` resolves each `att_…` in `reply_to_message.attachments`
  against its File Store (`origin_id`, with hub download + SHA-256 dedup fallback for older items)
  and formats a bounded reply context block in `agent.py` (channel-agnostic `InboundMessage.reply_to`,
  owner timezone, `[file:…]` handles separate from new inline attachments).
- **Unified attachment excerpts on the quote card:** every attachment kind prefixes any words
  (`Photo`, `3 photos`, `2 photos, 1 video`, `Voice note`, `lab.pdf`, `3 files`), joined with ` · `
  when text is present.
- **A started reply survives with the draft** — persisted beside the draft text and restored
  with it (M19.1); send and ✕ clear it on screen and on disk at once.
