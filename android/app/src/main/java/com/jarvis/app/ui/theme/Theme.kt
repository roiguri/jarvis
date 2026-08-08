package com.jarvis.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import com.jarvis.app.ui.richtext.guardedUriHandler

/**
 * Colors Material3 has no slot for. Accessed via [LocalJarvisColors].
 * Success and warning are ours; everything else maps onto MaterialTheme.
 */
data class JarvisColors(
    val userBubble: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val textQuaternary: Color,
    val iconPrimary: Color,
    val success: Color,
    val successSurface: Color,
    val successBorder: Color,
    val onSuccessSurface: Color,
    val warning: Color,
    val warningSurface: Color,
    val warningBorder: Color,
    val onWarningSurface: Color,
    val thinkingPlain: Color,
    val thinkingWorking: Color,
    val thinkingStuck: Color,
    val destructiveSurface: Color,
    val onDestructiveSurface: Color,
    val borderHairline: Color,
    val dateDividerSurface: Color,
    val borderDivider: Color,
    val borderCard: Color,
    val borderInput: Color,
    val borderField: Color,
    val borderGhost: Color,
    val chipBackground: Color,
    val menuFooter: Color,
    val emptyStateSurface: Color,
    val selectionTint: Color,
    val fileTintPdfSurface: Color,
    val fileTintPdfOn: Color,
    val fileTintVideoSurface: Color,
    val fileTintVideoOn: Color,
    val imageViewerScrim: Color,
    val imageViewerEdgeScrim: Color,
    val imageViewerScrimChromeFill: Color,
    val imageViewerPhotoChromeFill: Color,
    val imageViewerCloseStroke: Color,
    val imageGridOverflowScrim: Color,
    val travelDuringSurface: Color,
    val travelBeforeSurface: Color,
    val onAccentSurface: Color,
    val travelAfterSurface: Color,
    val travelAfterBorder: Color,
    val travelUndatedBorder: Color,
    val travelChipBorder: Color,
    val travelTodayRing: Color,
    val travelChipSelectedDateText: Color,
    val controlInertSurface: Color,
    val travelEmptyDayBorder: Color,
    val travelEmptyDayIcon: Color,
    val travelCategoryFoodFg: Color,
    val travelCategoryFoodSurface: Color,
    val travelCategorySightsFg: Color,
    val travelCategorySightsSurface: Color,
    val travelCategoryOutdoorsSurface: Color,
    val travelCategoryTransitSurface: Color,
    val travelNoteSurface: Color,
    val travelNoteBorder: Color,
    val travelNoteInk: Color,
    val travelTagSurface: Color,
    val travelTagBorder: Color,
    val travelTagInk: Color,
    val fitnessGridLevel1: Color,
    val fitnessGridLevel2: Color,
    val fitnessGridLevel3: Color,
    val fitnessGridLevel4: Color,
    val fitnessStreak: Color,
)

private val warmColors = JarvisColors(
    userBubble = UserBubble,
    textSecondary = TextSecondary,
    textTertiary = TextTertiary,
    textQuaternary = TextQuaternary,
    iconPrimary = IconPrimary,
    success = Success,
    successSurface = SuccessSurface,
    successBorder = SuccessBorder,
    onSuccessSurface = OnSuccessSurface,
    warning = Warning,
    warningSurface = WarningSurface,
    warningBorder = WarningBorder,
    onWarningSurface = OnWarningSurface,
    thinkingPlain = ThinkingPlain,
    thinkingWorking = ThinkingWorking,
    thinkingStuck = ThinkingStuck,
    destructiveSurface = DestructiveSurface,
    onDestructiveSurface = OnDestructiveSurface,
    borderHairline = BorderHairline,
    dateDividerSurface = DateDividerSurface,
    borderDivider = BorderDivider,
    borderCard = BorderCard,
    borderInput = BorderInput,
    borderField = BorderField,
    borderGhost = BorderGhost,
    chipBackground = ChipBackground,
    menuFooter = MenuFooter,
    emptyStateSurface = EmptyStateSurface,
    selectionTint = SelectionTint,
    fileTintPdfSurface = FileTintPdfSurface,
    fileTintPdfOn = FileTintPdfOn,
    fileTintVideoSurface = FileTintVideoSurface,
    fileTintVideoOn = FileTintVideoOn,
    imageViewerScrim = ImageViewerScrim,
    imageViewerEdgeScrim = ImageViewerEdgeScrim,
    imageViewerScrimChromeFill = ImageViewerScrimChromeFill,
    imageViewerPhotoChromeFill = ImageViewerPhotoChromeFill,
    imageViewerCloseStroke = ImageViewerCloseStroke,
    imageGridOverflowScrim = ImageGridOverflowScrim,
    travelDuringSurface = TravelDuringSurface,
    travelBeforeSurface = TravelBeforeSurface,
    onAccentSurface = OnAccentSurface,
    travelAfterSurface = TravelAfterSurface,
    travelAfterBorder = TravelAfterBorder,
    travelUndatedBorder = TravelUndatedBorder,
    travelChipBorder = TravelChipBorder,
    travelTodayRing = TravelTodayRing,
    travelChipSelectedDateText = TravelChipSelectedDateText,
    controlInertSurface = ControlInertSurface,
    travelEmptyDayBorder = TravelEmptyDayBorder,
    travelEmptyDayIcon = TravelEmptyDayIcon,
    travelCategoryFoodFg = TravelCategoryFoodFg,
    travelCategoryFoodSurface = TravelCategoryFoodSurface,
    travelCategorySightsFg = TravelCategorySightsFg,
    travelCategorySightsSurface = TravelCategorySightsSurface,
    travelCategoryOutdoorsSurface = TravelCategoryOutdoorsSurface,
    travelCategoryTransitSurface = TravelCategoryTransitSurface,
    travelNoteSurface = TravelNoteSurface,
    travelNoteBorder = TravelNoteBorder,
    travelNoteInk = TravelNoteInk,
    travelTagSurface = TravelTagSurface,
    travelTagBorder = TravelTagBorder,
    travelTagInk = TravelTagInk,
    fitnessGridLevel1 = FitnessGridLevel1,
    fitnessGridLevel2 = FitnessGridLevel2,
    fitnessGridLevel3 = FitnessGridLevel3,
    fitnessGridLevel4 = FitnessGridLevel4,
    fitnessStreak = FitnessStreak,
)

val LocalJarvisColors = staticCompositionLocalOf { warmColors }

private val LightColors = lightColorScheme(
    primary = Accent,
    onPrimary = OnAccent,
    background = Background,
    onBackground = Ink,
    surface = Surface,
    onSurface = Ink,
    error = Destructive,
    onError = OnDestructive,
)

// A placeholder, not a palette: Material's defaults over our accent, deliberately
// not hand-tuned. Nothing here was designed, so nothing here is worth nudging.
// TODO: the dark palette — docs/JARVIS_APP_IMPL.md, M9.
private val DarkColors = darkColorScheme(
    primary = Accent,
    onPrimary = OnAccent,
    error = Destructive,
    onError = OnDestructive,
)

@Composable
fun JarvisTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    /** Material You: the wallpaper accent replaces sage when the user has it. */
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val wallpaper =
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            // Take ONLY the accent from the wallpaper. Material You's own
            // neutrals are tinted toward the wallpaper hue — on a blue
            // wallpaper the background comes out cold blue-white, which throws
            // away the warm cream this app is built on (no pure white or black
            // anywhere — Color.kt). The surfaces stay ours.
            val base = if (darkTheme) DarkColors else LightColors
            base.copy(
                primary = wallpaper.primary,
                onPrimary = wallpaper.onPrimary,
                primaryContainer = wallpaper.primaryContainer,
                onPrimaryContainer = wallpaper.onPrimaryContainer,
                secondary = wallpaper.secondary,
                onSecondary = wallpaper.onSecondary,
            )
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    // Wrapping the ambient handler here, at the one composable every screen is inside, is what
    // makes a missing handler survivable for every link in the app at once (see its KDoc).
    val platformUriHandler = LocalUriHandler.current
    val linkOpener = remember(platformUriHandler) { guardedUriHandler(platformUriHandler) }

    CompositionLocalProvider(
        LocalJarvisColors provides warmColors,
        LocalUriHandler provides linkOpener,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = JarvisTypography,
            content = content,
        )
    }
}
