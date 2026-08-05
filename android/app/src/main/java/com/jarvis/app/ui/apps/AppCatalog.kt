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
            screen = { MemoryScreen() },
        ),
    )
}

/** One tile on the apps grid: an app this build can open, that the agent is offering. */
data class AppTileModel(
    val ns: String,
    val label: String,
    @DrawableRes val icon: Int,
)

/**
 * Pairs what the agent declared against what this build can open. A tile needs both.
 *
 * - declared **and** in the catalog → a tile, labelled with the agent's own name.
 * - declared, **not** in the catalog → no icon and no screen to give it, so it is not
 *   drawn. A build older than the app the agent offers simply does not show it.
 * - in the catalog, **not** declared → not drawn either. **A disabled rendering was
 *   built for this case and then removed**: with one app catalogued it could never
 *   appear, because an app that is not on offer leaves nothing available and the
 *   section falls back to its empty state before any tile is drawn. Restoring it is the
 *   business of whoever adds the second app, who will be able to see it.
 *
 * Catalog order decides tile order, so the grid does not reshuffle when an agent goes
 * away and comes back.
 */
fun appTiles(
    declared: List<AppDto>,
    catalog: Map<String, AppCatalogEntry> = AppCatalog.entries,
): List<AppTileModel> {
    val declaredByNs = declared.associateBy { it.ns }
    return catalog.mapNotNull { (ns, entry) ->
        val manifest = declaredByNs[ns] ?: return@mapNotNull null
        AppTileModel(
            ns = ns,
            // The agent owns what its app is called. A blank name is the one thing it
            // cannot be trusted for, and the namespace is the only other name there is.
            label = manifest.name.ifBlank { ns },
            icon = entry.icon,
        )
    }
}
