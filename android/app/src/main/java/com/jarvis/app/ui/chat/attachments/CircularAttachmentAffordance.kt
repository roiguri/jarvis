package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role

/**
 * The tap target every circular attachment affordance in this app shares — play/pause, the file
 * chip's download button, and its downloading ring all clip this box to a circle *before*
 * `.clickable` attaches, so the default ripple paints inside the circle instead of over the whole
 * unclipped square (the same split `JumpToNewestButton` uses). Clipping bounds drawing only, never
 * hit-testing, so [modifier]'s full square stays tappable regardless of how much smaller the
 * accent disc [content] draws is.
 *
 * Deliberately just the target and the ripple: [content] is centred inside and draws whatever
 * disc, glyph, or ring the caller needs, so a play button's crossfading glyph and a download
 * button's static one both fit through the same wrapper without either dictating the other's
 * insides.
 */
@Composable
internal fun CircularAttachmentAffordance(
    onClick: () -> Unit,
    onClickLabel: String,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}
