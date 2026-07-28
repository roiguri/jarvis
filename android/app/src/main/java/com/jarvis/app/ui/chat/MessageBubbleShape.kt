package com.jarvis.app.ui.chat

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * The corner treatment every message bubble shares — the user's own text pill and every
 * attachment cell alike (image, audio): 18dp on every corner except one smaller ~6dp "tail"
 * corner nearest the sender — bottom-start for a received (left-aligned) bubble, bottom-end for
 * a sent (right-aligned) one.
 *
 * Lives at this, the message layer, rather than inside `ui.chat.attachments`: an attachment cell
 * asking the surrounding message layer for its shape is the right direction of dependency, and
 * [ChatComponents.MessageRow]'s own text bubble is what this treatment describes first — the
 * attachment cells match it, not the other way around. Centralised for the same reason
 * [com.jarvis.app.ui.chat.attachments.attachmentSurfaceFor] is: with five surfaces each resolving
 * their own corner independently, an outbound bubble on one surface has nothing keeping it in
 * step with an outbound bubble on another.
 *
 * Start/end, never left/right: those corners already flip with layout direction, which is what
 * puts the tail on the correct side in a right-to-left layout too. Jarvis's own prose has no
 * container to shape at all ([ChatComponents.MessageRow]'s non-user branch) — a bubble is what
 * earns a tail, not a message.
 */
internal fun messageBubbleShape(isOutbound: Boolean): RoundedCornerShape = RoundedCornerShape(
    topStart = 18.dp,
    topEnd = 18.dp,
    bottomStart = if (isOutbound) 18.dp else 6.dp,
    bottomEnd = if (isOutbound) 6.dp else 18.dp,
)
