package com.jarvis.app.ui.apps

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import com.jarvis.app.R
import com.jarvis.app.data.apps.AppDto
import com.jarvis.app.ui.apps.collections.CollectionsApp
import com.jarvis.app.ui.apps.fitness.FitnessApp
import com.jarvis.app.ui.apps.memory.MemoryApp
import com.jarvis.app.ui.apps.travel.TravelApp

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
    /** The line under the app's name at its root. Presentation, so the client owns it. */
    val tagline: String,
    val screen: @Composable (AppScreenArgs) -> Unit,
)

/**
 * Everything an app's screen is handed, in one object rather than a widening parameter
 * list — so registering an app stays one line here however much the surface grows.
 *
 * [name] comes from the agent's manifest and the rest from this catalog: the agent owns
 * what its app is called, the client owns how it reads.
 */
data class AppScreenArgs(
    val ns: String,
    val name: String,
    @DrawableRes val icon: Int,
    val tagline: String,
    /** The directory being listed, or the file being read. `""` is the app's root. */
    val path: String,
    val isFile: Boolean,
    /**
     * Opens a file as its own screen. There is no folder equivalent: an app that browses a
     * tree walks it inside its own screen, so only a file is a destination.
     */
    val onOpenFile: (String) -> Unit,
    val onBack: () -> Unit,
    /** Chat's live unread count, for [AppHeader]'s badge. Not this app's own data. */
    val unreadCount: Int = 0,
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
 * in the tree. The remaining icons have no agent behind them yet; each joins this map on
 * the day its data side exists, and until then the list simply does not show it.
 */
object AppCatalog {

    val entries: Map<String, AppCatalogEntry> = mapOf(
        "memory" to AppCatalogEntry(
            icon = R.drawable.ic_app_memories,
            tagline = "Everything Jarvis remembers",
            screen = { args -> MemoryApp(args) },
        ),
        "travel" to AppCatalogEntry(
            icon = R.drawable.ic_app_travel,
            tagline = "Everything Jarvis planned for you",
            screen = { args -> TravelApp(args) },
        ),
        "fitness" to AppCatalogEntry(
            icon = R.drawable.ic_app_fitness,
            tagline = "Every session, and how the year is going",
            screen = { args -> FitnessApp(args) },
        ),
        "collections" to AppCatalogEntry(
            icon = R.drawable.ic_app_lists,
            tagline = "Every list Jarvis keeps for you",
            screen = { args -> CollectionsApp(args) },
        ),
    )
}

/** One row in the apps list: an app this build can open, that the agent is offering. */
data class AppRowModel(
    val ns: String,
    val label: String,
    @DrawableRes val icon: Int,
)

/**
 * Pairs what the agent declared against what this build can open. A row needs both.
 *
 * - declared **and** in the catalog → a row, labelled with the agent's own name.
 * - declared, **not** in the catalog → no icon and no screen to give it, so it is not
 *   drawn. A build older than the app the agent offers simply does not show it.
 * - in the catalog, **not** declared → not drawn either. **A disabled rendering was
 *   built for this case and then removed**: with one app catalogued it could never
 *   appear, because an app that is not on offer leaves nothing available and the
 *   section falls back to its empty state before any row is drawn. The catalog now
 *   holds two entries and the case is reachable — restoring it was put to the owner and
 *   declined, so an agent not offering `travel` still reads as "no apps yet" rather than
 *   showing a disabled row for it.
 *
 * Catalog order decides row order, so the list does not reshuffle when an agent goes
 * away and comes back.
 */
fun appRows(
    declared: List<AppDto>,
    catalog: Map<String, AppCatalogEntry> = AppCatalog.entries,
): List<AppRowModel> {
    val declaredByNs = declared.associateBy { it.ns }
    return catalog.mapNotNull { (ns, entry) ->
        val manifest = declaredByNs[ns] ?: return@mapNotNull null
        AppRowModel(
            ns = ns,
            // The agent owns what its app is called. A blank name is the one thing it
            // cannot be trusted for, and the namespace is the only other name there is.
            label = manifest.name.ifBlank { ns },
            icon = entry.icon,
        )
    }
}
