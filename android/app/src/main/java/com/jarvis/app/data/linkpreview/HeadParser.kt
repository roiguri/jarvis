package com.jarvis.app.data.linkpreview

import okhttp3.HttpUrl

/** What a page says about itself, as far as a preview needs. */
internal data class PageMeta(val title: String, val site: String, val imageUrl: String?)

private val ATTRIBUTE = Regex("([a-zA-Z:_-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))")
private val NUMERIC_ENTITY = Regex("&#(x[0-9a-fA-F]+|[0-9]+);")
private val WHITESPACE = Regex("\\s+")
private const val MAX_TITLE_CHARS = 300
private const val MAX_SITE_CHARS = 100

/**
 * Reads [html] — the start of a page, not necessarily all of it — for the title, the site name
 * and the image a preview shows, or null when there is no title to show.
 *
 * A small reader over `<meta>` and `<title>` rather than an HTML library: a preview needs four
 * values and must never execute or render anything, and every value comes out as plain text.
 * `og:title` wins over `<title>`; the site is `og:site_name`, else [pageUrl]'s host; the image is
 * `og:image` resolved against [pageUrl], kept only when it is `https`.
 */
internal fun parsePageMeta(html: String, pageUrl: HttpUrl): PageMeta? {
    val meta = mutableMapOf<String, String>()
    for (tag in tags(html, "<meta")) {
        val attrs = ATTRIBUTE.findAll(tag).associate { m ->
            m.groupValues[1].lowercase() to (m.groups[2] ?: m.groups[3] ?: m.groups[4])!!.value
        }
        val key = (attrs["property"] ?: attrs["name"])?.lowercase() ?: continue
        val content = attrs["content"] ?: continue
        meta.putIfAbsent(key, content)
    }
    val title = clean(meta["og:title"] ?: titleText(html), MAX_TITLE_CHARS)
        ?: return null
    val site = clean(meta["og:site_name"], MAX_SITE_CHARS) ?: pageUrl.host.removePrefix("www.")
    val image = meta["og:image"]?.let { decodeEntities(it).trim() }
        ?.let { pageUrl.resolve(it) }
        ?.takeIf { it.isHttps }
        ?.toString()
    return PageMeta(title, site, image)
}

/**
 * Each `<name …>` tag in [html], as its own text. A plain scan rather than a regex: the page is
 * someone else's, and a pattern over it can be made to backtrack — a body of unclosed `<meta`
 * held a regex here for seconds per page. This is one pass, and a tag with no `>` ends it.
 */
private fun tags(html: String, name: String): Sequence<String> = sequence {
    var from = 0
    while (true) {
        val start = html.indexOf(name, from, ignoreCase = true)
        if (start == -1) return@sequence
        val next = html.getOrNull(start + name.length)
        if (next != null && !next.isWhitespace() && next != '>' && next != '/') {
            from = start + name.length
            continue
        }
        val end = html.indexOf('>', start)
        if (end == -1) return@sequence
        yield(html.substring(start, end + 1))
        from = end + 1
    }
}

/** The text of the first `<title>`, or null when there is none or it never closes. */
private fun titleText(html: String): String? {
    val open = tags(html, "<title").firstOrNull() ?: return null
    val start = html.indexOf(open) + open.length
    val end = html.indexOf("</title", start, ignoreCase = true)
    return if (end == -1) null else html.substring(start, end)
}

private fun clean(raw: String?, maxChars: Int): String? =
    raw?.let { decodeEntities(it).replace(WHITESPACE, " ").trim().take(maxChars) }?.takeIf { it.isNotEmpty() }

private fun decodeEntities(text: String): String =
    NUMERIC_ENTITY.replace(text) { m ->
        val code = m.groupValues[1]
        val value = if (code.startsWith("x")) code.drop(1).toIntOrNull(16) else code.toIntOrNull()
        if (value != null && Character.isValidCodePoint(value)) String(Character.toChars(value)) else m.value
    }
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
