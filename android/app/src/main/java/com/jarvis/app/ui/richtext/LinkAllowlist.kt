package com.jarvis.app.ui.richtext

/**
 * The one trust boundary in the renderer: which link targets are allowed to become a live,
 * tappable link. Deny-by-default — only `http` and `https` pass. Every other scheme, and
 * every scheme-less (relative or bare) destination, is rejected and rendered as inert text
 * (see [appendLink]), so a scheme nobody enumerated here — `javascript:`, `data:`, `file:`,
 * an app's own deep-link scheme — fails closed rather than firing. A denylist would invert
 * that and leak the one scheme we forgot; an allowlist cannot.
 *
 * `jarvisapp://` is deliberately absent: it joins this list the day deep links land
 * (architecture §10/§5), not before.
 *
 * A pure predicate, no Android or Compose types, so its whole truth table is unit-tested
 * off-device ([LinkAllowlistTest]).
 */
private val ALLOWED_LINK_SCHEMES = setOf("http", "https")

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
