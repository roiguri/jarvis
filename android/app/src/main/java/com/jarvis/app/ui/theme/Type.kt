package com.jarvis.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.jarvis.app.R

/**
 * The type scale.
 *
 * **Sizes are `sp`, always** — never a hardcoded `fontSize` in a composable — so the
 * app respects the system font-size setting. TypographyTest pins it. Nunito Sans is
 * the design's face — bundled as a
 * single variable TTF (res/font/nunito_sans.ttf, OFL) and instantiated at the
 * three weights the scale uses via the `wght` axis. Bundled rather than a
 * downloadable Google Font so it renders identically in previews, CI, and on a
 * device without Play Services.
 */
@OptIn(ExperimentalTextApi::class)
private fun nunito(weight: Int) = Font(
    resId = R.font.nunito_sans,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

private val Display = FontFamily(
    nunito(400),
    nunito(700),
    nunito(800),
)

val JarvisTypography = Typography(
    // Screen title — "Jarvis" wordmark in the top bar.
    titleLarge = TextStyle(
        fontFamily = Display,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 21.sp,
        letterSpacing = (-0.2).sp,
    ),
    // Card title.
    titleMedium = TextStyle(
        fontFamily = Display,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 17.sp,
    ),
    // Widget title.
    titleSmall = TextStyle(
        fontFamily = Display,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 16.sp,
    ),
    // Message body — Jarvis's flat text and the user's pill.
    bodyLarge = TextStyle(
        fontFamily = Display,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
    ),
    // Card subtitles and secondary copy.
    bodyMedium = TextStyle(
        fontFamily = Display,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
    ),
    // Buttons.
    labelLarge = TextStyle(
        fontFamily = Display,
        fontWeight = FontWeight.Bold,
        fontSize = 14.5.sp,
    ),
    // Form field labels.
    labelMedium = TextStyle(
        fontFamily = Display,
        fontWeight = FontWeight.Bold,
        fontSize = 12.5.sp,
    ),
    // Role labels ("You" / "Jarvis"), date dividers, tool chips.
    labelSmall = TextStyle(
        fontFamily = Display,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
    ),
)

/**
 * The markdown heading scale — `RichText`'s `Heading` levels 1-6, index 0 = H1 through
 * index 5 = H6. Deliberately its own six styles, not a reuse of the `title*`/`label*`
 * slots above: those already carry a meaning of their own (screen title, card title,
 * widget title, button, form label, role label), so restyling the chrome must not also
 * restyle every heading in a chat message, and a markdown heading getting bolder must not
 * also resize a button. A real ramp, not a borrowed one: strong at H1 down to
 * barely-bigger-than-body at H6, all on the Display face, all `sp` (this list sits
 * outside the reflected [JarvisTypography] object, so [TypographyTest] does not walk it,
 * but the rule it pins — size in `sp`, never `dp` — still applies by hand here).
 */
val JarvisHeadingStyles: List<TextStyle> = listOf(
    TextStyle(fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp), // H1
    TextStyle(fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp), // H2
    TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 18.sp), // H3
    TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 16.sp), // H4
    TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 15.sp), // H5
    TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 14.sp), // H6
)
