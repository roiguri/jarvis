package com.jarvis.app.ui.shortcuts

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.jarvis.app.R
import com.jarvis.app.ui.theme.Accent
import com.jarvis.app.ui.theme.Background
import com.jarvis.app.ui.theme.CommandAccent
import com.jarvis.app.ui.theme.Destructive
import com.jarvis.app.ui.theme.IconPrimary
import com.jarvis.app.ui.theme.Ink
import com.jarvis.app.ui.theme.OnAccent
import com.jarvis.app.ui.theme.OnDestructive
import com.jarvis.app.ui.theme.Success
import com.jarvis.app.ui.theme.TravelCategoryFoodFg
import com.jarvis.app.ui.theme.TravelCategorySightsFg
import com.jarvis.app.ui.theme.UserBubble

/** One curated background/foreground pair for a pinned Collection shortcut, sourced from `Color.kt`. */
data class ShortcutColorSwatch(
    val id: String,
    val label: String,
    val background: Color,
    val foreground: Color,
)

/** One curated vector glyph for a pinned Collection shortcut. */
data class ShortcutGlyph(
    val id: String,
    val label: String,
    @DrawableRes val iconRes: Int,
)

/**
 * Editorial tones from `Color.kt` chosen so each pinned Collection shortcut reads cleanly on a
 * launcher wallpaper and stands apart from the generic Collections mini-app icon.
 */
object CollectionShortcutPalette {

    val swatches: List<ShortcutColorSwatch> = listOf(
        ShortcutColorSwatch("dusty_blue", "Dusty blue", Accent, OnAccent),
        ShortcutColorSwatch("sage", "Sage", Success, OnAccent),
        ShortcutColorSwatch("terracotta", "Terracotta", Destructive, OnDestructive),
        ShortcutColorSwatch("sienna", "Sienna", TravelCategoryFoodFg, OnAccent),
        ShortcutColorSwatch("plum", "Plum", TravelCategorySightsFg, OnAccent),
        ShortcutColorSwatch("violet", "Violet", CommandAccent, OnAccent),
        ShortcutColorSwatch("charcoal", "Charcoal", Ink, Background),
        ShortcutColorSwatch("warm_sand", "Warm sand", UserBubble, IconPrimary),
    )

    val glyphs: List<ShortcutGlyph> = listOf(
        ShortcutGlyph("checklist", "Checklist", R.drawable.ic_shortcut_checklist),
        ShortcutGlyph("cart", "Shopping", R.drawable.ic_shortcut_cart),
        ShortcutGlyph("flight", "Travel", R.drawable.ic_shortcut_flight),
        ShortcutGlyph("star", "Star", R.drawable.ic_shortcut_star),
        ShortcutGlyph("home", "Home", R.drawable.ic_shortcut_home),
        ShortcutGlyph("heart", "Heart", R.drawable.ic_shortcut_heart),
        ShortcutGlyph("fitness", "Fitness", R.drawable.ic_shortcut_fitness),
        ShortcutGlyph("book", "Book", R.drawable.ic_shortcut_book),
        ShortcutGlyph("sparkles", "Sparkles", R.drawable.ic_shortcut_sparkles),
        ShortcutGlyph("folder", "Folder", R.drawable.ic_shortcut_folder),
    )
}
