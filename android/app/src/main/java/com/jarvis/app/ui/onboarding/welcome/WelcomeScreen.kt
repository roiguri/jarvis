package com.jarvis.app.ui.onboarding.welcome

import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.ui.components.JarvisPrimaryButton
import com.jarvis.app.ui.components.entranceFadeUp
import com.jarvis.app.ui.components.ScreenContainer
import com.jarvis.app.ui.splash.SPLASH_MARK_CANVAS
import com.jarvis.app.ui.theme.JarvisTheme

/**
 * The Android 12+ system splash draws the splash icon (an adaptive icon over the window
 * background) at the centre of the screen. Its artwork is cut out onto the window paper in
 * both themes (cream in light, dark paper in dark), so what the user sees is the bare Jarvis
 * mark floating at the centre of the screen.
 *
 * Two facts make Welcome reproduce that exactly, so the hand-off from splash to
 * first frame has nothing to jump:
 *
 *  - [SPLASH_MARK_CANVAS] is the size the system renders the icon at (Android's
 *    documented splash size for an adaptive icon with a background layer). Measured
 *    on device it produces a ~310px-wide mark at 420dpi, which matches.
 *  - The icon canvas is centred on the FULL screen (not the inset content area),
 *    so the mark here must be too.
 */

/**
 * How far the mark's visible bottom sits below the icon canvas's centre. The art
 * carries a wide safe-zone margin: the ink occupies the middle ~50% of the canvas
 * and ends at 77.8% of its height, i.e. 0.2778 of the canvas below centre. Used to
 * place the title just under the mark without cropping the art (cropping it would
 * change its aspect ratio and break the match with the splash).
 */
private val MARK_BOTTOM_BELOW_CENTRE = SPLASH_MARK_CANVAS * 0.2778f

/**
 * The front door.
 *
 * Portrait pins the mark to the exact screen centre so it continues the splash;
 * the title and subtitle hang below it and the button sits at the bottom.
 * Landscape splits mark and text left/right, so a short height never squeezes the
 * button off-screen.
 */
@Composable
fun WelcomeScreen(
    onGetStarted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    if (landscape) {
        LandscapeWelcome(onGetStarted, modifier)
    } else {
        PortraitWelcome(onGetStarted, modifier)
    }
}

@Composable
private fun PortraitWelcome(onGetStarted: () -> Unit, modifier: Modifier) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Dead centre of the whole screen, insets included: the splash icon's spot.
        // Deliberately NOT animated — it has to stay exactly where the splash left
        // it, or the hand-off breaks. The text settles in around it instead.
        AppMark(SPLASH_MARK_CANVAS, Modifier.align(Alignment.Center))

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = maxHeight / 2 + MARK_BOTTOM_BELOW_CENTRE + 12.dp)
                .padding(horizontal = 32.dp)
                .entranceFadeUp(delayMillis = 220),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Title()
            Spacer(Modifier.height(8.dp))
            Subtitle()
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 32.dp, vertical = 24.dp)
                .entranceFadeUp(delayMillis = 520),
        ) {
            JarvisPrimaryButton(text = stringResource(R.string.welcome_cta), onClick = onGetStarted)
        }
    }
}

@Composable
private fun LandscapeWelcome(onGetStarted: () -> Unit, modifier: Modifier) {
    ScreenContainer(modifier = modifier, horizontalPadding = 32) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(40.dp),
        ) {
            Box(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) { AppMark(320.dp) }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .entranceFadeUp(delayMillis = 220),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.Start,
            ) {
                Title()
                Spacer(Modifier.height(8.dp))
                Subtitle()
                Spacer(Modifier.height(28.dp))
                JarvisPrimaryButton(text = stringResource(R.string.welcome_cta), onClick = onGetStarted)
            }
        }
    }
}

@Composable
private fun Title() {
    Text(
        text = stringResource(R.string.welcome_title),
        color = MaterialTheme.colorScheme.onBackground,
        fontSize = 38.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.8).sp,
    )
}

@Composable
private fun Subtitle() {
    Text(
        text = stringResource(R.string.welcome_subtitle),
        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
        fontSize = 18.sp,
    )
}

/**
 * The real Jarvis mark, clipped to the same 72/108 circular mask the Android 12+ system splash
 * applies to its adaptive icon. Keeping the full [canvas] outer box preserves the exact position
 * and scale for a zero-jump hand-off from the system splash.
 */
@Composable
private fun AppMark(canvas: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.size(canvas),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(canvas * SPLASH_ADAPTIVE_MASK_FRACTION)
                .clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.jarvis_mark_large),
                contentDescription = stringResource(R.string.cd_app_icon),
                modifier = Modifier.requiredSize(canvas),
            )
        }
    }
}

private const val SPLASH_ADAPTIVE_MASK_FRACTION = 72f / 108f

@Preview(showBackground = true)
@Composable
private fun WelcomePreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        WelcomeScreen(onGetStarted = {})
    }
}

@Preview(showBackground = true, widthDp = 720, heightDp = 360)
@Composable
private fun WelcomeLandscapePreview() {
    JarvisTheme(darkTheme = false, dynamicColor = false) {
        WelcomeScreen(onGetStarted = {})
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF12161C)
@Composable
private fun WelcomeDarkPreview() {
    JarvisTheme(darkTheme = true, dynamicColor = false) {
        WelcomeScreen(onGetStarted = {})
    }
}
