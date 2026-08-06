# autolinks

P19.1's link half: bare autolinks become live taps, and `mailto:` joins the link-scheme
allowlist. The other three P19.1 items (thematic breaks, task lists, indented code) are out of
scope and P19.1 stays unticked.

Reasoning lives in ARCH §5 (the allowlist), ARCH §9 Stage 19 (the bin), and
`docs/design/richtext.md` (the renderer's invariants). Not restated here.

## S1 — the docs, before any code · independent

**Goal.** Every doc that states the allowlist is `http`/`https` only, or that bare autolinks are
unregistered, describes the intended end state instead. Ships alone, before the code
(CLAUDE.md: fix the doc first, in its own commit).

**Files.**
- `docs/JARVIS_APP_ARCHITECTURE.md` — §5's link-allowlist paragraph; §9 Stage 19's P19.1
  sentence claiming autolinks merely "flow through the existing scheme allowlist and
  `appendLink`" (incomplete — it did not anticipate email/`mailto:`)
- `docs/design/richtext.md` — the link-allowlist section (it names `mailto:` as the example of a
  *merely unsupported* scheme); "The parser is the only off-the-shelf piece" (it states bare
  autolinks are not registered)

**Done when.** No doc claims the allowlist is `http`/`https` only. `mailto:` is no longer an
example of a rejected scheme anywhere. §5 states why `mailto:` is admitted where `jarvisapp:`
still is not — a mail handler is near-universal but *not* guaranteed, so admission is paired
with a guarded tap rather than assumed — and §10 `D8` still reads true. No `.kt` file in the diff.

## S2 — bare autolinks become live taps · independent

**Goal.** `https://…` and `www.…` typed without `[](…)` render as tappable links. Nothing that
renders today changes, and no rejected autolink prints a doubled parenthetical.

**Files.**
- `android/gradle/libs.versions.toml` — `commonmark-ext-autolink` (pinned to the existing
  `commonmark` version ref) and its new third-party transitive `org.nibor.autolink:autolink`
- `android/app/build.gradle.kts` — the `implementation` line
- `ui/richtext/RichText.kt` — `MARKDOWN_PARSER` gains `AutolinkExtension`; `appendLink` gains
  the `www.`→`https` destination rewrite and a scheme-aware dedup for the rejection branch
- `ui/richtext/PlainText.kt` — `LABEL_AND_URL` shares that same dedup (its `run.text == url`
  test cannot see that `me@example.com` and `mailto:me@example.com` are the same target)
- `ui/richtext/LinkAllowlistTest.kt` (which owns link rendering), `PlainTextTest.kt`, new cases

**Done when.** Tests pin all three columns of the observed behaviour: newly linkified
(`https://…`, `www.…` → `https://www.…`), unchanged (`[text](url)`, `<https://…>`, inline code,
fenced code, `javascript:alert(1)` undetected, trailing periods and wrapping parens excluded,
`Foo_(bar)` parens kept), and rejected-but-tidy (`ftp:`, `file:` render as one muted run, never
`text (scheme:text)`). `markdownToPlainText` output is byte-identical to today for every case
— the notification body must not change. Copy/Share never doubles a bare autolink.

## S3 — `mailto:` is a live tap, and the tap cannot crash · independent

**Goal.** A bare or explicit email link opens the mail composer, and does something honest
instead of throwing when no mail app exists.

A tap with no handler **fails silently** — no Toast, no snackbar. The guard exists only so the
missing handler cannot crash the app; a device with no mail app at all is close to hypothetical
on Android, and the honest-UX alternative (a `PackageManager` query at startup, threaded in so
an unhandleable `mailto:` is never drawn as a link) costs far more than the case is worth. That
is the fix if it ever stops being hypothetical — not an error toast.

**Files.**
- `ui/richtext/LinkAllowlist.kt` — `mailto` joins `ALLOWED_LINK_SCHEMES`; its KDoc's
  deny-by-default reasoning updated to say what makes `mailto` different from `jarvisapp`
- one `UriHandler` wrapper, provided over `LocalUriHandler` near the top of the tree — Compose's
  link handling already routes every tap through it, so one provider guards every link in the
  app and the renderer needs no Android types and no new parameter
- `ui/richtext/LinkAllowlistTest.kt`, new cases

**Done when.** The allowlist truth table covers `mailto` (allowed, case-insensitively) and still
rejects `javascript:`, `data:`, `file:`, `tel:`, `jarvisapp:` and every scheme-less destination.
A tap with no handler is proven not to propagate `ActivityNotFoundException`, and the empty
catch carries a comment saying why it is empty. `http`/`https` taps still route exactly as they
do today. `RichText.kt` and `ChatComponents.kt` are **not** in this slice's diff.

## S4 — on glass · after S2, S3

**Goal.** The two things unit tests cannot prove: the mail composer actually opens, and a link
in a real message looks right in both themes and both directions.

**Files.** None — verification only, via `jarvis-dev-device`.

**Done when.** On the phone: a bare URL, a bare `www.`, and a bare email each render as accented
underlined taps and open the right app; an `ftp://` autolink renders muted and inert; a link
inside an RTL paragraph still lays out LTR; light and dark both read correctly.

**Staging is not required.** No contract change, no migration, no agent behaviour — nothing
`fake_agent` and the local loop cannot prove, plus the on-glass pass above.
