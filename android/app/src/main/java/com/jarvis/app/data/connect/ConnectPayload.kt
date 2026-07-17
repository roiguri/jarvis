package com.jarvis.app.data.connect

import java.net.URLDecoder

/**
 * Parses the pairing payload shared by the deep link and the QR code — both are
 * the same URL: jarvisapp://connect?base_url=…
 *
 * Hand-parsed (not android.net.Uri) so it's pure JVM and unit-testable, and so an
 * unencoded `base_url=https://host` value survives intact. Returns null for
 * anything that isn't a connect URI or is missing base_url.
 */
object ConnectPayload {
    data class Parsed(val baseUrl: String)

    private const val PREFIX = "jarvisapp://connect"

    fun parse(raw: String): Parsed? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith(PREFIX, ignoreCase = true)) return null
        val query = trimmed.substringAfter('?', missingDelimiterValue = "")
        val params = query.split('&')
            .mapNotNull { pair ->
                val eq = pair.indexOf('=')
                if (eq <= 0) return@mapNotNull null
                val key = decode(pair.substring(0, eq))
                val value = decode(pair.substring(eq + 1))
                key to value
            }
            .toMap()
        val baseUrl = params["base_url"]?.takeIf { it.isNotBlank() } ?: return null
        return Parsed(baseUrl = baseUrl)
    }

    private fun decode(s: String): String = runCatching {
        URLDecoder.decode(s, "UTF-8")
    }.getOrDefault(s)
}
