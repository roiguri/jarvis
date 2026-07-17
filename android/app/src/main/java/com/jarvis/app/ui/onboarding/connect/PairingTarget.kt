package com.jarvis.app.ui.onboarding.connect

/**
 * What a pairing payload means, given the session we already have.
 *
 * A QR or link is not always a fresh pairing: it can point at the server you are
 * already signed in to, or at a different one entirely. Those are three different
 * situations and they must not be collapsed into one "connect?" prompt.
 */
sealed interface PairingTarget {
    /** Nothing to lose: not signed in anywhere. */
    data class Fresh(val host: String) : PairingTarget

    /** Already signed in to exactly this server. Re-running the flow would only mint a duplicate device. */
    data class AlreadyConnected(val host: String) : PairingTarget

    /** Signed in elsewhere. Accepting this means leaving [currentHost]. */
    data class Switch(val currentHost: String, val newHost: String) : PairingTarget

    data object Loading : PairingTarget
}
