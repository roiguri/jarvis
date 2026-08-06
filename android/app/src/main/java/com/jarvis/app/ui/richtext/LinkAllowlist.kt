package com.jarvis.app.ui.richtext

/**
 * The one trust boundary in the renderer: which link targets are allowed to become a live,
 * tappable link. Deny-by-default — only `http`, `https` and `mailto` pass. Every other scheme,
 * and every scheme-less (relative or bare) destination, is rejected and rendered as inert text
 * (see [appendLink]), so a scheme nobody enumerated here — `javascript:`, `data:`, `file:`,
 * an app's own deep-link scheme — fails closed rather than firing. A denylist would invert
 * that and leak the one scheme we forgot; an allowlist cannot.
 *
 * The bar a scheme must clear is that *something* receives it — a link that does nothing when
 * tapped is worse than inert text, which at least shows its target. `mailto` clears it and
 * `jarvisapp://` does not: mail handlers are near-universal, while nothing at all receives
 * `jarvisapp` until the in-app router lands (architecture §10/§5). *Near*-universal is not
 * universal, though, so `mailto`'s admission is paired with the `UriHandler` wrapper at the
 * theme root that keeps a missing handler from throwing — the allowlist entry alone would
 * ship a tap that crashes.
 *
 * A pure predicate, no Android or Compose types, so its whole truth table is unit-tested
 * off-device ([LinkAllowlistTest]).
 */
private val ALLOWED_LINK_SCHEMES = setOf("http", "https", "mailto")

/** Leading `scheme:` per RFC 3986 — a letter, then letters/digits/`+`/`-`/`.`, up to the first `:`. */
private val SCHEME_PREFIX = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*):")

/**
 * True only when [destination] carries an allowed scheme. Case-insensitive on the scheme
 * (`HTTPS:` is `https:`). A destination with no `scheme:` prefix at all — a relative path,
 * a bare host — has no scheme to allow, so it is rejected.
 */
internal fun isAllowedLinkScheme(destination: String): Boolean {
    val scheme = SCHEME_PREFIX.find(destination)?.groupValues?.get(1) ?: return false
    return scheme.lowercase() in ALLOWED_LINK_SCHEMES
}

/**
 * [destination] with any leading `scheme:` and its `//` stripped — `mailto:me@x.com` to
 * `me@x.com`, `https://www.x.com` to `www.x.com`. Not a security test and never a substitute
 * for [isAllowedLinkScheme]; it exists so a caller can ask whether a destination and some
 * display text name the *same* target when only one of them carries the scheme.
 *
 * That question only arises because the parser invents schemes the author never typed: a bare
 * email is autolinked to a `mailto:` target and a bare `www.` host to an `http://` one, so the
 * naive `text == destination` test misses a target that is textually identical apart from a
 * prefix the user never wrote and does not expect to see echoed back.
 */
internal fun withoutScheme(destination: String): String =
    destination.removeRange(0, SCHEME_PREFIX.find(destination)?.value?.length ?: 0).removePrefix("//")
