package com.jarvis.app.ui.widgets

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.glance.GlanceTheme
import androidx.glance.color.ColorProvider
import androidx.glance.material3.ColorProviders
import androidx.glance.unit.ColorProvider
import com.jarvis.app.ui.theme.Accent
import com.jarvis.app.ui.theme.Background
import com.jarvis.app.ui.theme.BorderCard
import com.jarvis.app.ui.theme.DarkAccent
import com.jarvis.app.ui.theme.DarkCard
import com.jarvis.app.ui.theme.DarkDestructive
import com.jarvis.app.ui.theme.DarkInk
import com.jarvis.app.ui.theme.DarkInk2
import com.jarvis.app.ui.theme.DarkOnAccent
import com.jarvis.app.ui.theme.DarkOnDestructive
import com.jarvis.app.ui.theme.DarkPaper
import com.jarvis.app.ui.theme.Destructive
import com.jarvis.app.ui.theme.DestructiveSurface
import com.jarvis.app.ui.theme.IconPrimary
import com.jarvis.app.ui.theme.Ink
import com.jarvis.app.ui.theme.OnAccent
import com.jarvis.app.ui.theme.OnDestructive
import com.jarvis.app.ui.theme.SelectionTint
import com.jarvis.app.ui.theme.Surface
import com.jarvis.app.ui.theme.darkInkAlpha
import com.jarvis.app.ui.theme.darkTint

/**
 * Shared Glance theme tokens derived strictly from [com.jarvis.app.ui.theme] (`Color.kt`).
 *
 * Keeps home-screen widgets locked to Jarvis's Warm Light and Slate Dark editorial palettes
 * without introducing fresh hexes outside `Color.kt`.
 */
object JarvisWidgetColors {
    val cardBackground: ColorProvider = ColorProvider(
        day = Surface,
        night = DarkCard,
    )

    val cardBorder: ColorProvider = ColorProvider(
        day = BorderCard,
        night = darkInkAlpha(0.12f),
    )

    val ink: ColorProvider = ColorProvider(
        day = Ink,
        night = DarkInk,
    )

    val launcherLabel: ColorProvider = ColorProvider(
        day = OnAccent,
        night = DarkInk,
    )

    val liveAccent: ColorProvider = ColorProvider(
        day = Accent,
        night = DarkAccent,
    )

    val onLiveAccent: ColorProvider = ColorProvider(
        day = OnAccent,
        night = DarkOnAccent,
    )

    val liveBadgeFill: ColorProvider = ColorProvider(
        day = SelectionTint,
        night = darkTint(DarkAccent, 0.18f),
    )

    val voiceAccent: ColorProvider = ColorProvider(
        day = Destructive,
        night = DarkDestructive,
    )

    val onVoiceAccent: ColorProvider = ColorProvider(
        day = OnDestructive,
        night = DarkOnDestructive,
    )

    val voiceBadgeFill: ColorProvider = ColorProvider(
        day = DestructiveSurface,
        night = darkTint(DarkDestructive, 0.18f),
    )
}

object JarvisWidgetTheme {
    private val LightScheme = lightColorScheme(
        primary = Accent,
        onPrimary = OnAccent,
        primaryContainer = SelectionTint,
        background = Background,
        onBackground = Ink,
        surface = Surface,
        onSurface = Ink,
        onSurfaceVariant = IconPrimary,
        outlineVariant = BorderCard,
        tertiary = Destructive,
        tertiaryContainer = DestructiveSurface,
    )

    private val DarkScheme = darkColorScheme(
        primary = DarkAccent,
        onPrimary = DarkOnAccent,
        primaryContainer = darkTint(DarkAccent, 0.18f),
        background = DarkPaper,
        onBackground = DarkInk,
        surface = DarkCard,
        onSurface = DarkInk,
        onSurfaceVariant = DarkInk2,
        outlineVariant = darkInkAlpha(0.12f),
        tertiary = DarkDestructive,
        tertiaryContainer = darkTint(DarkDestructive, 0.18f),
    )

    val colors: androidx.glance.color.ColorProviders = ColorProviders(
        light = LightScheme,
        dark = DarkScheme,
    )
}

@Composable
fun JarvisWidgetTheme(content: @Composable () -> Unit) {
    GlanceTheme(colors = JarvisWidgetTheme.colors, content = content)
}
