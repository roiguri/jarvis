# Plan — link preview (P18.5 + P18.8)

Reasoning: ARCH §9, Stage 18 (`P18.5`, `P18.8`). Design: Claude Design *Jarvis Chat - Link Preview - Final* (3a–3m).

## S1 · Links drawn in the composer (`P18.5`) — independent

- **Goal:** a typed URL, `www.` host or email in the draft is accent + underlined, exactly what the renderer would make live; inert (tap places the caret, long-press selects).
- **Files:** `ui/richtext/` (a link finder shared with the renderer's autolink: `org.nibor.autolink`, already on the classpath through `commonmark-ext-autolink`, plus `LinkAllowlist`) · `ui/chat/ChatInputBar.kt` (an `OutputTransformation` that only adds spans) · tests.
- **Done when:** a test asserts the composer accents the same ranges the renderer links (allowlist and code exclusion included); the stored draft is byte-identical to what was typed — by construction, since the transformation only calls `addStyle`, and not unit-testable because Compose exposes no way to run an `OutputTransformation` outside a field; on glass the link is styled and editing it behaves like plain text.

## S2 · The preview fetch and the composer inset (`P18.8`, 3a–3i) — after S1

- **Goal:** given the draft's first link, fetch `{title, site, imageUrl}` under ARCH §9's five rules, cache it on the phone, and draw the 1c inset inside the pill: thumbnail left, title (2 lines) and domain, ✕ at the right; loading shows the domain at once; no image → title and domain; failure → no inset; first link only; ✕ per link; fetch after a ~0.7 s typing pause.
- **Files:** `data/linkpreview/` — a credential-free OkHttp client (no auth interceptor, no cookie jar, https only, a connect-time socket gate that refuses loopback/link-local/private/CGNAT/ULA on every hop, 5 s, 3 redirects, 256 KB read cap) · a head parser (`og:title`/`og:site_name`/`og:image`, fallback `<title>`) · a cache in **its own small Room database**, so adding it never bumps `ChatDatabase`'s version (which wipes the chat cache and pins) · a Coil `ImageLoader` on the same client (2 MB cap, decoded at thumbnail size) · `AppContainer.kt` wiring · `ui/chat/ChatViewModel.kt` (first-link state, debounce, dismissed-link set) · `ui/chat/ChatInputBar.kt` (the inset) · a shared preview-card composable under `ui/chat/` · `mockwebserver` as a test dependency · tests.
- **Done when:** unit tests cover the address filter (each refused range, IPv4 and IPv6, a public address allowed), the parser (og tags, `<title>` fallback, relative `og:image`, entities, a page with nothing), and — over `mockwebserver` — the redirect re-check, the read cap and the timeout; a test proves the preview client carries no `Authorization` header; ViewModel tests cover first-link selection, the debounce, ✕ then a different link, failure clearing the inset; on glass every 3a–3i state matches the design, light and dark, landscape, Hebrew title; touch target on ✕ ≥ 48 dp with the pair rule (CLAUDE.md) held.

## S3 · The card on your own bubble (3j–3m) — after S2

- **Goal:** your sent message whose first link has a cached preview shows the compact card at the top of the bubble; a missing one is fetched (your own messages only); Jarvis's messages never fetch.
- **Files:** `ui/chat/ThreadRows.kt` / `ChatComponents.kt` (the bubble) · the S2 card composable · tests.
- **Done when:** tests prove an agent message never triggers a fetch and an own message with a cached preview draws without one; on glass 3j–3m match, including the card surviving ✕ in the composer and a reinstall refetch.

## S4 · Close — after S3

- **Goal:** invariants written down, branch verified, checklist ticked.
- **Files:** `docs/design/chat.md` (composer: the inset and its states) and a link-preview section on the fetch boundary · `docs/JARVIS_APP_CHECKLIST.md` (`P18.5`, `P18.8`) · this file deleted.
- **Done when:** `jarvis-verify` in branch mode lands; PR green and merged.
