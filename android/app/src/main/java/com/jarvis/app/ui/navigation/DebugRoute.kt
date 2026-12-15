package com.jarvis.app.ui.navigation

/** Debug-only intent extra consumed by [com.jarvis.app.MainActivity] for `scripts/app_verify.py nav`. */
const val EXTRA_DEBUG_ROUTE = "com.jarvis.app.extra.DEBUG_ROUTE"

/**
 * Single source of truth mapping debug CLI route names to type-safe [Destination]s.
 *
 * Verified in CI (`scripts/ci/test_app_verify.py`) against `scripts/app_verify.py` and
 * `docs/android/ENTRY_POINTS.md` so verification routes cannot drift from the navigation graph.
 */
object DebugRoute {
    val ROUTES: Map<String, Destination> = mapOf(
        "chat" to Chat,
        "search" to Search,
        "settings" to Settings,
        "collections" to AppScreen(ns = "collections"),
        "fitness" to AppScreen(ns = "fitness"),
        "memory" to AppScreen(ns = "memory"),
        "travel" to AppScreen(ns = "travel"),
    )

    fun parse(raw: String?): Destination? {
        val key = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return ROUTES[key]
    }
}
