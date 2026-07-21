# Slash menu — invariants

The `/` command menu: the agent-declared command list, the popover, and the composer's
inline ghost-text completion. What must stay true, and what breaks if it changes — not a
walkthrough. The long-press message menu (the other half of IMPL M3.2) is not built yet and
is not covered here.

## The commands are the agent's, never the APK's

The menu renders exactly what `GET /v1/commands` returns — whatever the agent last posted to
`POST /bot/v1/commands` — and **nothing is baked in**. An empty list until an agent declares
is the correct, honest state (§7b), not a failure to paper over: a swapped-in agent that has
declared nothing must show nothing, not Jarvis's commands (ARCH §4). So there is **no
hardcoded fallback** anywhere, and a fetch failure leaves the cache empty and retryable, not
populated with a guess.

## Fetch once, cache for the process, do not chase re-declares

`CommandsCache` fetches the list the first time the menu could open and serves every later
call from memory — no refetch on each open, and nothing listens for a live re-declare. A
menu opened long after a mid-session agent redeploy can therefore lag the agent's real set;
that is **accepted** for a single-user app. Two refinements were weighed and deferred as
post-MVP, not built: refetch-on-open backed by the cache, and an SSE-driven refresh (IMPL
§M3.2). The cache field is `@Volatile` because the fast-path read sits outside the `Mutex`.

## One accept path, and it never auto-sends

Every way of accepting a command — a popover-row **tap** and the single-match ghost **swipe**
— funnels through the *same* callback, which inserts `/<name> ` (trailing space, cursor at the
end) into the composer and closes the menu. It **never sends**. The reason is the contract:
`Command` is `{name, description}` only, so the app cannot know which commands take an argument
— a uniform insert is the only honest behaviour. Do not add a second insert path, and do not
special-case auto-send for a subset. If command arguments ship (checklist Stage 9), whether a
no-argument command should send on selection is the decision that reopens **here**.

## The ghost is display-only, and single-match only

When exactly one command matches the typed `/prefix`, the composer shows the completion suffix
in tertiary gray. It is **rendered, never stored** — the ghost string is never written into the
`TextFieldState`; only the accept path mutates the draft. It appears **only** on exactly one
match: a "top match" among several is undefined, so there is nothing unambiguous to complete
to, and none is shown.

## The popup and the composer must not fight for touches

Two properties of the popover exist to keep the composer's gestures intact, and removing either
breaks the feature:

- **Non-focusable window.** A row tap must not steal the composer's focus, or the keyboard
  drops on every selection. Because a non-focusable window never receives the BACK key, back is
  handled by an explicit `BackHandler`, not the window.
- **No dismiss-on-outside-touch.** If the popup dismissed on any outside touch, a finger-down on
  the composer (which is "outside" the popup window) would fire the dismiss, flip the menu
  closed, and unmount the ghost + swipe detector **before** a horizontal drag could resolve — so
  the swipe could never land. Dismissal is instead: system **back**, and a **tap-dismiss layer
  over the message area only** — a sibling of the composer that never overlaps it. Consequence:
  tapping the top bar no longer dismisses the menu (accepted).

## The entrance animates once; filtering updates in place

The rise-in plays on the closed→open transition only. The "already entered" flag lives in the
**stable composer scope**, not inside the popup's own window-composition — otherwise narrowing
the filter (which churns the popup content) replays the animation and reads as close→reopen. A
real close resets the flag, so the next open animates again.

## The logic is pure; the UI holds none of it

`SlashMenuState` decides open / which matches / dismissed, and `ghostSuffix` decides the
completion — both pure, both unit-tested against `fake_agent`'s declared commands. The composer
and popover only render what these return. Filtering is prefix-match on the command **name**,
case-insensitive; the menu closes on a space, on no match, or on the draft no longer starting
with `/`; any draft edit clears the dismissed flag. Keep this split: UI that re-derives the
open/match rule is a second copy that will drift.
