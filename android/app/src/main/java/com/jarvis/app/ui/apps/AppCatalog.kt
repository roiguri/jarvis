package com.jarvis.app.ui.apps

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import com.jarvis.app.R
import com.jarvis.app.data.apps.AppDto
import com.jarvis.app.ui.apps.memory.MemoryScreen

/**
 * What this build knows how to do with one namespace: how it looks, and what opens.
 *
 * The icon and the screen are held together on purpose. Split across a drawable
 * registered in one place, a screen in a `when` somewhere else and a label in a third,
 * nothing checks that the three agree, and the failure is an app that draws with the
 * wrong icon or an icon that opens nothing. One entry makes a half-registered app
 * impossible to express.
 */
data class AppCatalogEntry(
    @DrawableRes val icon: Int,
    /**
     * Shown only when the agent is not offering the app, which is the one case where no
     * declared name exists to use instead.
     */
    val fallbackLabel: String,
    val screen: @Composable () -> Unit,
)

/**
 * Every app this build can open, by namespace.
 *
 * **Adding an app is a folder and one line here**, and nothing else — no navigation
 * entry, no `when` branch, no string resource. The navigation graph carries a single
 * route parameterised by namespace and resolves the screen through this map, so an app
 * that appears here is reachable, and one that does not is not drawn at all.
 *
 * An entry means *this build can open it*, which is why it is not seeded with every icon
 * in the tree. Six of those icons have no agent behind them yet; each joins this map on
 * the day its data side exists, and until then the grid simply does not show it.
 */
object AppCatalog {

    val entries: Map<String, AppCatalogEntry> = mapOf(
        "memory" to AppCatalogEntry(
            icon = R.drawable.ic_app_memories,
            fallbackLabel = "Memory",
            screen = { MemoryScreen() },
        ),
    )
}

/** One tile on the apps grid: an app this build knows, and whether it can be opened now. */
data class AppTileModel(
    val ns: String,
    val label: String,
    @DrawableRes val icon: Int,
    val available: Boolean,
)

/**
 * Pairs what the agent declared against what this build can open.
 *
 * Three cases, and only two of them draw:
 * - declared **and** in the catalog → an open tile, labelled with the agent's own name.
 * - in the catalog, **not** declared → drawn unavailable. This means the agent is not
 *   offering an app that exists, so it is a fault worth showing rather than hiding.
 * - declared, **not** in the catalog → not drawn, because there is no icon and no screen
 *   to give it. A build older than the app the agent is offering simply does not show it.
 *
 * Catalog order decides tile order, so the grid does not reshuffle when an agent goes
 * away and comes back.
 */
fun appTiles(
    declared: List<AppDto>,
    catalog: Map<String, AppCatalogEntry> = AppCatalog.entries,
): List<AppTileModel> {
    val declaredByNs = declared.associateBy { it.ns }
    return catalog.map { (ns, entry) ->
        val manifest = declaredByNs[ns]
        AppTileModel(
            ns = ns,
            label = manifest?.name?.takeIf { it.isNotBlank() } ?: entry.fallbackLabel,
            icon = entry.icon,
            available = manifest != null,
        )
    }
}
