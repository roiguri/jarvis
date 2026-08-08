package com.jarvis.app.data.composer

import android.content.Intent

/**
 * Reads what another app shared into a [ComposerRequest].
 *
 * Takes the action, type and extra as plain values rather than an `Intent`, so the decision of
 * what counts as a share stays pure JVM and unit-testable — the same shape
 * [com.jarvis.app.data.connect.ConnectPayload] takes for a pairing link. `Intent.ACTION_SEND` is
 * a compile-time constant, so naming it here costs no platform call.
 */
object ShareIntake {

    /**
     * The shared text, or null when this is not a text share. Blank text is not a share either:
     * an app that sends an empty extra has given us nothing to compose, and an empty request
     * would still steal focus and raise the keyboard over a draft nothing was added to.
     */
    fun textRequest(action: String?, type: String?, text: CharSequence?): ComposerRequest? {
        if (action != Intent.ACTION_SEND) return null
        if (type?.startsWith("text/") != true) return null
        val shared = text?.toString()?.trim().orEmpty()
        if (shared.isEmpty()) return null
        return ComposerRequest(text = shared)
    }
}
