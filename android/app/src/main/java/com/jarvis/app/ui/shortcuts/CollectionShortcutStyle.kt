package com.jarvis.app.ui.shortcuts

import androidx.annotation.DrawableRes
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
        ShortcutGlyph("food", "Food", R.drawable.ic_shortcut_food),
        ShortcutGlyph("gift", "Gifts", R.drawable.ic_shortcut_gift),
        ShortcutGlyph("music", "Music", R.drawable.ic_shortcut_music),
        ShortcutGlyph("movie", "Watchlist", R.drawable.ic_shortcut_movie),
        ShortcutGlyph("work", "Work", R.drawable.ic_shortcut_work),
        ShortcutGlyph("tools", "Repairs", R.drawable.ic_shortcut_tools),
        ShortcutGlyph("car", "Car", R.drawable.ic_shortcut_car),
        ShortcutGlyph("pet", "Pets", R.drawable.ic_shortcut_pet),
        ShortcutGlyph("plant", "Plants", R.drawable.ic_shortcut_plant),
        ShortcutGlyph("wallet", "Finance", R.drawable.ic_shortcut_wallet),
        ShortcutGlyph("calendar", "Events", R.drawable.ic_shortcut_calendar),
        ShortcutGlyph("health", "Health", R.drawable.ic_shortcut_health),
        ShortcutGlyph("camera", "Photos", R.drawable.ic_shortcut_camera),
        ShortcutGlyph("game", "Games", R.drawable.ic_shortcut_game),
    )
}

/**
 * Common Android launcher adaptive-icon mask shapes for live preview in [CollectionShortcutSheet].
 * Pinned shortcuts always ship a full-bleed adaptive bitmap so the user's launcher applies its own
 * active mask automatically; this switcher lets users preview how their icon reads across shapes.
 */
internal enum class PreviewIconShape(val label: String, val shape: Shape) {
    Circle("Circle", CircleShape),
    Squircle("Squircle", SquircleMaskShape),
    Rounded("Rounded", RoundedCornerShape(percent = 26)),
    Teardrop("Teardrop", TeardropMaskShape),
}

/** Smooth superellipse matching Android's canonical AOSP squircle adaptive-icon mask. */
private val SquircleMaskShape: Shape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    moveTo(0.5f * w, 0f)
    cubicTo(0.1f * w, 0f, 0f, 0.1f * h, 0f, 0.5f * h)
    cubicTo(0f, 0.9f * h, 0.1f * w, h, 0.5f * w, h)
    cubicTo(0.9f * w, h, w, 0.9f * h, w, 0.5f * h)
    cubicTo(w, 0.1f * h, 0.9f * w, 0f, 0.5f * w, 0f)
    close()
}

/** Classic Android teardrop adaptive-icon mask: three circular quadrants + crisp bottom-right tip. */
private val TeardropMaskShape: Shape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    val corner = minOf(w, h) * 0.08f
    moveTo(0.5f * w, 0f)
    arcTo(
        rect = Rect(0f, 0f, w, h),
        startAngleDegrees = -90f,
        sweepAngleDegrees = 90f,
        forceMoveTo = false,
    )
    lineTo(w, h - corner)
    quadraticTo(w, h, w - corner, h)
    lineTo(0.5f * w, h)
    arcTo(
        rect = Rect(0f, 0f, w, h),
        startAngleDegrees = 90f,
        sweepAngleDegrees = 180f,
        forceMoveTo = false,
    )
    close()
}
