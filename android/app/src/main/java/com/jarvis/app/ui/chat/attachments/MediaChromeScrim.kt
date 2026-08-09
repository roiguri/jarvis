package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.theme.LocalJarvisColors

/** How far an edge scrim reaches before it has faded to nothing. Deep enough to cover the chrome
 * it grounds — a row of buttons, or a thumbnail strip and the caption under it — plus the system
 * inset above or below it, since the band itself takes none. */
private val CHROME_SCRIM_HEIGHT = 148.dp

/** The horizontal gap a control keeps from the screen's own edge, on top of whatever inset the
 * system asks for. */
private val CHROME_EDGE_GAP = 8.dp

/**
 * The gradient band laid under a media surface's top or bottom chrome — opaque-ish at the screen
 * edge, fading to nothing by [CHROME_SCRIM_HEIGHT] in, so buttons, a page counter and a thumbnail
 * strip all have a ground of their own over an arbitrary photo.
 *
 * A gradient rather than a flat bar, and that is the whole design of it: the prior art is the
 * composer's staged-file count indicator, built and tuned across five rounds and then removed on
 * the finding that anything overlaid *inside* a scrolling row fights its contents, every fix for
 * one costing the other. This puts the ground *behind* the whole band instead, so nothing is
 * overlaid on the strip itself — and a flat bar would trade the legibility problem for a hard
 * horizontal edge drawn across the picture.
 *
 * Takes no `safeDrawing` inset, deliberately: a band stopping at the status bar would draw exactly
 * the edge the gradient exists to avoid. It is the chrome ON the band that insets itself.
 *
 * Not tappable, and it must stay that way: it spans the full width under real controls, so a click
 * on it would swallow the photo's own tap.
 */
@Composable
internal fun ChromeEdgeScrim(top: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val stops = if (top) {
        listOf(colors.imageViewerEdgeScrim, Color.Transparent)
    } else {
        listOf(Color.Transparent, colors.imageViewerEdgeScrim)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(CHROME_SCRIM_HEIGHT)
            .background(Brush.verticalGradient(stops)),
    )
}

/**
 * The inset a vertically-centred edge control takes — the prev/next arrows on both media surfaces.
 *
 * **Horizontal insets only, never the whole `safeDrawing`.** These controls are centred on the
 * screen's vertical axis, so taking the top and bottom insets would shift them off that centre by
 * however much the two differ. Horizontal is also the only side that matters for them: in portrait
 * the side edges carry nothing, and in landscape they carry the display cutout — which is where an
 * arrow that took no inset at all went to hide.
 */
@Composable
internal fun Modifier.arrowEdgeInset(): Modifier = this
    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    .padding(horizontal = CHROME_EDGE_GAP)
