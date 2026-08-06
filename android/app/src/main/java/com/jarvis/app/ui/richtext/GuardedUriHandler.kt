package com.jarvis.app.ui.richtext

import android.content.ActivityNotFoundException
import androidx.compose.ui.platform.UriHandler

/**
 * The other half of the link allowlist ([isAllowedLinkScheme]): the allowlist decides what may
 * become a tap, this decides what a tap may do to the app.
 *
 * Compose routes every link tap through the ambient `LocalUriHandler`, so wrapping that one
 * value covers every link the app draws — the renderer needs no click wiring and no Android
 * types of its own. The platform implementation calls `startActivity`, which throws
 * [ActivityNotFoundException] when nothing installed claims the target. A browser is
 * effectively guaranteed to exist; a mail client is not, and the allowlist admits `mailto`
 * (architecture §5), so without this an ordinary tap on an ordinary email address could take
 * the app down on a device that happens to have no mail app.
 *
 * Takes [delegate] rather than reading the composition local itself so the behaviour is a plain
 * function of its input — testable off-device, like the predicate it pairs with.
 */
internal fun guardedUriHandler(delegate: UriHandler): UriHandler = object : UriHandler {
    override fun openUri(uri: String) {
        try {
            delegate.openUri(uri)
        } catch (_: ActivityNotFoundException) {
            // Deliberately silent, and this is the whole of the decision: nothing on the device
            // can open this target and there is no second thing to try, so the only question is
            // what to say afterwards. Every answer costs more than it returns — a message
            // arrives after the user has already tapped and tells them nothing they can act on.
            // The honest fix is to never draw the link at all, which needs a handler query at
            // startup; architecture §5 records why that is not built yet.
        }
    }
}
