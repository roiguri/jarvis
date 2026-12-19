package com.jarvis.app.ui.theme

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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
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
    val imageViewerPhotoChromeFill: Color,
    val imageViewerCloseStroke: Color,
    val imageGridOverflowScrim: Color,
    val travelDuringSurface: Color,
    val travelBeforeSurface: Color,
    val onAccentSurface: Color,
    val commandAccent: Color,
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
    val avatarAmber: Color,
    val avatarAmberBright: Color,
    val avatarAmberGlow: Color,
    val avatarEarGlow: Color,
    val avatarChestPulse: Color,
    val avatarChestCore: Color,
    val avatarVisorSheen: Color,
    val avatarJointOuter: Color,
    val avatarJointInner: Color,
    val avatarJointHighlight: Color,
    val avatarGroundShadow: Color,
)

internal val LightJarvisColors = JarvisColors(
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
    imageViewerPhotoChromeFill = ImageViewerPhotoChromeFill,
    imageViewerCloseStroke = ImageViewerCloseStroke,
    imageGridOverflowScrim = ImageGridOverflowScrim,
    travelDuringSurface = TravelDuringSurface,
    travelBeforeSurface = TravelBeforeSurface,
    onAccentSurface = OnAccentSurface,
    commandAccent = CommandAccent,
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
    avatarAmber = AvatarAmber,
    avatarAmberBright = AvatarAmberBright,
    avatarAmberGlow = AvatarAmberGlow,
    avatarEarGlow = AvatarEarGlow,
    avatarChestPulse = AvatarChestPulse,
    avatarChestCore = AvatarChestCore,
    avatarVisorSheen = AvatarVisorSheen,
    avatarJointOuter = AvatarJointOuter,
    avatarJointInner = AvatarJointInner,
    avatarJointHighlight = AvatarJointHighlight,
    avatarGroundShadow = AvatarGroundShadowLight,
)

internal val DarkJarvisColors = JarvisColors(
    userBubble = DarkRaised,
    textSecondary = DarkInk3,
    textTertiary = DarkMuted,
    textQuaternary = DarkFaint,
    iconPrimary = DarkInk2,
    success = DarkSuccess,
    successSurface = darkTint(DarkSuccess, 0.14f),
    successBorder = DarkSuccess.copy(alpha = 0.25f),
    onSuccessSurface = lerp(DarkSuccess, DarkInk, 0.45f),
    warning = DarkWarning,
    warningSurface = darkTint(DarkWarning, 0.14f),
    warningBorder = darkTint(DarkWarning, 0.45f),
    onWarningSurface = lerp(DarkWarning, DarkInk, 0.35f),
    thinkingPlain = Color(0xFF86B2F0),
    thinkingWorking = Color(0xFFE2B14E),
    thinkingStuck = DarkDestructive,
    destructiveSurface = darkTint(DarkDestructive, 0.14f),
    onDestructiveSurface = lerp(DarkDestructive, DarkInk, 0.35f),
    borderHairline = darkInkAlpha(0.08f),
    dateDividerSurface = DarkPaper.copy(alpha = 0.97f),
    borderDivider = darkInkAlpha(0.09f),
    borderCard = darkInkAlpha(0.10f),
    borderInput = darkInkAlpha(0.11f),
    borderField = darkInkAlpha(0.12f),
    borderGhost = darkInkAlpha(0.14f),
    chipBackground = darkInkAlpha(0.08f),
    menuFooter = DarkRow,
    emptyStateSurface = DarkCard,
    selectionTint = DarkAccent.copy(alpha = 0.15f),
    fileTintPdfSurface = darkTint(DarkDestructive, 0.16f),
    fileTintPdfOn = lerp(DarkDestructive, DarkInk, 0.2f),
    fileTintVideoSurface = darkTint(DarkAccent, 0.16f),
    fileTintVideoOn = DarkAccent,
    imageViewerScrim = Color(0xFF0B0E12),
    imageViewerEdgeScrim = Color(0xB80B0E12),
    imageViewerPhotoChromeFill = ImageViewerPhotoChromeFill,
    imageViewerCloseStroke = DarkInk,
    imageGridOverflowScrim = DarkPaper.copy(alpha = 0.55f),
    travelDuringSurface = DarkSuccess.copy(alpha = 0.16f),
    travelBeforeSurface = DarkAccent.copy(alpha = 0.16f),
    onAccentSurface = lerp(DarkAccent, DarkInk, 0.4f),
    commandAccent = DarkCommandAccent,
    travelAfterSurface = DarkInk3.copy(alpha = 0.08f),
    travelAfterBorder = DarkInk3.copy(alpha = 0.12f),
    travelUndatedBorder = DarkInk3.copy(alpha = 0.30f),
    travelChipBorder = darkInkAlpha(0.10f),
    travelTodayRing = darkInkAlpha(0.46f),
    travelChipSelectedDateText = DarkPaper.copy(alpha = 0.62f),
    controlInertSurface = DarkRaised,
    travelEmptyDayBorder = darkInkAlpha(0.20f),
    travelEmptyDayIcon = DarkFaint,
    travelCategoryFoodFg = DarkCategoryFood,
    travelCategoryFoodSurface = DarkCategoryFood.copy(alpha = 0.16f),
    travelCategorySightsFg = DarkCategorySights,
    travelCategorySightsSurface = DarkCategorySights.copy(alpha = 0.16f),
    travelCategoryOutdoorsSurface = DarkSuccess.copy(alpha = 0.16f),
    travelCategoryTransitSurface = DarkAccent.copy(alpha = 0.16f),
    travelNoteSurface = darkTint(DarkWarning, 0.10f),
    travelNoteBorder = DarkWarning.copy(alpha = 0.34f),
    travelNoteInk = lerp(DarkWarning, DarkInk, 0.55f),
    travelTagSurface = darkTint(DarkWarning, 0.10f),
    travelTagBorder = DarkWarning.copy(alpha = 0.42f),
    travelTagInk = lerp(DarkWarning, DarkInk, 0.3f),
    fitnessGridLevel1 = Color(0xFF24382E),
    fitnessGridLevel2 = Color(0xFF245A44),
    fitnessGridLevel3 = Color(0xFF2F8F68),
    fitnessGridLevel4 = DarkSuccess,
    fitnessStreak = Color(0xFFFF8A4C),
    avatarAmber = AvatarAmber,
    avatarAmberBright = AvatarAmberBright,
    avatarAmberGlow = AvatarAmberGlow,
    avatarEarGlow = AvatarEarGlow,
    avatarChestPulse = AvatarChestPulse,
    avatarChestCore = AvatarChestCore,
    avatarVisorSheen = AvatarVisorSheen,
    avatarJointOuter = AvatarJointOuter,
    avatarJointInner = AvatarJointInner,
    avatarJointHighlight = AvatarJointHighlight,
    avatarGroundShadow = AvatarGroundShadowDark,
)

val LocalJarvisColors = staticCompositionLocalOf { LightJarvisColors }

internal val LightColors = lightColorScheme(
    primary = Accent,
    onPrimary = OnAccent,
    background = Background,
    onBackground = Ink,
    surface = Surface,
    onSurface = Ink,
    inverseSurface = InverseSurface,
    inverseOnSurface = InverseOnSurface,
    inversePrimary = InversePrimary,
    error = Destructive,
    onError = OnDestructive,
)

internal val DarkColors = darkColorScheme(
    primary = DarkAccent,
    onPrimary = DarkOnAccent,
    primaryContainer = DarkOnAccent2,
    onPrimaryContainer = DarkInk,
    secondary = DarkAccent,
    onSecondary = DarkOnAccent,
    background = DarkPaper,
    onBackground = DarkInk,
    surface = DarkCard,
    onSurface = DarkInk,
    surfaceVariant = DarkRaised,
    onSurfaceVariant = DarkInk3,
    surfaceTint = DarkAccent,
    surfaceDim = DarkPaper,
    surfaceBright = DarkRaised,
    surfaceContainerLowest = DarkPaper,
    surfaceContainerLow = DarkRow,
    surfaceContainer = DarkCard,
    surfaceContainerHigh = DarkRaised,
    surfaceContainerHighest = DarkRaised,
    inverseSurface = DarkInk,
    inverseOnSurface = DarkPaper,
    inversePrimary = DarkOnAccent2,
    outline = DarkMuted,
    outlineVariant = darkInkAlpha(0.12f).compositeOver(DarkCard),
    error = DarkDestructive,
    onError = DarkOnDestructive,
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
        dynamicColor -> {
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
                inversePrimary = wallpaper.inversePrimary,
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
        LocalJarvisColors provides if (darkTheme) DarkJarvisColors else LightJarvisColors,
        LocalUriHandler provides linkOpener,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = JarvisTypography,
            content = content,
        )
    }
}
