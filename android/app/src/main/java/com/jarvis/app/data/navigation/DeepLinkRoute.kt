package com.jarvis.app.data.navigation

import java.net.URLDecoder

/**
 * In-app `jarvis://` deep links used by pinned home-screen shortcuts and external launchers.
 *
 * Hand-parsed on pure JVM (like `ConnectPayload`) so parsing is unit-testable without Robolectric
 * and URL-encoded path segments decode identically across JVM and device.
 */
sealed interface DeepLinkRoute {
    /** Opens the full-screen Jarvis Live voice & avatar session (`jarvis://live`). */
    data object Live : DeepLinkRoute

    /** Opens Chat and starts a hands-free voice message take (`jarvis://voice`). */
    data object Voice : DeepLinkRoute

    /** Opens a catalogued mini-app at its root (`jarvis://app/<ns>`). */
    data class MiniApp(val ns: String) : DeepLinkRoute

    /** Opens a specific collection inside the Collections mini-app (`jarvis://app/collections/<id>`). */
    data class Collection(val collectionId: Int) : DeepLinkRoute

    fun toUriString(): String = when (this) {
        Live -> "$SCHEME://live"
        Voice -> "$SCHEME://voice"
        is MiniApp -> "$SCHEME://app/$ns"
        is Collection -> "$SCHEME://app/$COLLECTIONS_NS/$collectionId"
    }

    companion object {
        const val SCHEME = "jarvis"
        private const val COLLECTIONS_NS = "collections"
        private val NS_PATTERN = Regex("^[a-z0-9_-]+$")

        fun parse(raw: String?): DeepLinkRoute? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val schemeSeparator = trimmed.indexOf("://")
            if (schemeSeparator <= 0) return null
            val scheme = trimmed.substring(0, schemeSeparator)
            if (!scheme.equals(SCHEME, ignoreCase = true)) return null

            val afterScheme = trimmed.substring(schemeSeparator + 3)
                .substringBefore('?')
                .substringBefore('#')
                .trimEnd('/')
            if (afterScheme.isEmpty()) return null

            val segments = afterScheme.split('/').map(::decodeSegment)
            val host = segments.first().lowercase()
            return when (host) {
                "live" -> if (segments.size == 1) Live else null
                "voice" -> if (segments.size == 1) Voice else null
                "app" -> parseAppRoute(segments.drop(1))
                else -> null
            }
        }

        private fun parseAppRoute(pathSegments: List<String>): DeepLinkRoute? {
            if (pathSegments.isEmpty()) return null
            val ns = pathSegments[0].trim().lowercase()
            if (!NS_PATTERN.matches(ns)) return null

            return when (pathSegments.size) {
                1 -> MiniApp(ns)
                2 -> {
                    if (ns != COLLECTIONS_NS) return null
                    val id = pathSegments[1].trim().toIntOrNull()?.takeIf { it >= 0 } ?: return null
                    Collection(id)
                }
                else -> null
            }
        }

        private fun decodeSegment(segment: String): String = runCatching {
            // Preserve literal '+' in path segments; URLDecoder treats '+' as space (form-encoding).
            URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(segment)
    }
}
