package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.jarvis.app.R
import com.jarvis.app.ui.theme.LocalJarvisColors
import java.util.Locale

private const val HTTPS_SCHEME = "https://"

/**
 * `maps_url` is agent-relayed and hostile until proven otherwise (`apps.md`) — the same reason
 * a relayed param is bounded rather than trusted anywhere else in this app. `https` is the only
 * scheme this button will ever open; anything else falls through to the `geo:` fallback exactly
 * as if no URL had been sent at all.
 */
fun isAllowedMapsUrl(url: String?): Boolean = url != null && url.startsWith(HTTPS_SCHEME)

/**
 * Built from the coordinates, never parsed out of a string — there is no untrusted text to
 * parse, only two numbers the payload already typed as such. [Locale.ROOT] keeps the decimal
 * separator a period regardless of the device's own locale, which a `geo:` URI requires.
 */
fun geoUri(lat: Double, lng: Double): String = String.format(Locale.ROOT, "geo:%.6f,%.6f", lat, lng)

/** The one truth table this button acts on: a good URL wins outright, coordinates are the
 * fallback, and no button is the honest answer when neither is present — never a disabled one. */
fun resolveMapsTarget(mapsUrl: String?, lat: Double?, lng: Double?): String? = when {
    isAllowedMapsUrl(mapsUrl) -> mapsUrl
    lat != null && lng != null -> geoUri(lat, lng)
    else -> null
}

private val TOUCH_TARGET = 48.dp
private val VISIBLE_SIZE = 27.dp
private val VISIBLE_RADIUS = 9.dp
private val ICON_SIZE = 14.dp

/**
 * The card's one action. Absent, not disabled, when [resolveMapsTarget] has nothing to open —
 * every `transit` and `note` item, whose `place` is null, reaches this by construction rather
 * than by a special case here.
 *
 * The drawn chip is 27dp, under the 48dp floor, so the touch target and the ripple are split
 * the way `CompactPill` already splits them: an outer box owns the tap and the floor with no
 * indication of its own, an inner box clipped to the chip carries the ripple via a shared
 * [MutableInteractionSource].
 */
@Composable
fun TravelMapsButton(mapsUrl: String?, lat: Double?, lng: Double?, modifier: Modifier = Modifier) {
    val target = resolveMapsTarget(mapsUrl, lat, lng) ?: return
    val uriHandler = LocalUriHandler.current
    val colors = LocalJarvisColors.current
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            // Reports the drawn chip's size while the 48dp target hangs over it on every side.
            // Reporting the target instead would push the address line's row open to 48dp and
            // leave a band of dead space under it — the control dictating the card's layout.
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val visible = VISIBLE_SIZE.roundToPx()
                // Per axis, not one inset for both: the target is square only while nothing
                // squeezes it, and in a row where the address takes the remaining width it can
                // be measured narrower. Sharing a width-derived inset with the vertical axis
                // put the chip off its own reported box by however much width it had lost —
                // which reads as the icon sitting off the address line, and as stray padding
                // beside it.
                val insetX = ((placeable.width - visible) / 2).coerceAtLeast(0)
                val insetY = ((placeable.height - visible) / 2).coerceAtLeast(0)
                layout(visible, visible) { placeable.place(-insetX, -insetY) }
            }
            .size(TOUCH_TARGET)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { uriHandler.openUri(target) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(VISIBLE_SIZE)
                .clip(RoundedCornerShape(VISIBLE_RADIUS))
                .indication(interactionSource, ripple())
                .background(colors.chipBackground),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_travel_maps_pin),
                contentDescription = "Open in Maps",
                tint = colors.iconPrimary,
                modifier = Modifier.size(ICON_SIZE),
            )
        }
    }
}
