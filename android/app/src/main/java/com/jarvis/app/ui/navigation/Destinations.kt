package com.jarvis.app.ui.navigation

import com.jarvis.app.data.session.StartupState
import kotlinx.serialization.Serializable

/**
 * Type-safe navigation routes (kotlinx.serialization, already a project
 * dependency). Grown one destination at a time as screens land.
 */
sealed interface Destination

@Serializable
data object Welcome : Destination

/**
 * Welcome goes straight here: there is no method-choice screen, because there is
 * only one method in the app. The QR path still exists — the phone's own camera
 * scans the pairing code and the deep link lands on [ConnectConfirm] — it just
 * isn't a screen we host.
 */
@Serializable
data class ConnectUrl(val prefillUrl: String? = null) : Destination

/** A pairing link or scanned QR wants us to use this server. Confirm before trusting it. */
@Serializable
data class ConnectConfirm(val baseUrl: String) : Destination

@Serializable
data class ConnectVerify(val baseUrl: String) : Destination

@Serializable
data class SignIn(val baseUrl: String) : Destination

/**
 * An app's own screen, opened from the apps drawer.
 *
 * One route carrying a namespace, rather than a route per app: the screen is resolved
 * through the app catalog, so registering an app stays a single entry there instead of
 * also growing this file and the graph.
 */
@Serializable
data class AppScreen(
    val ns: String,
    /** The folder being listed, or the file being read. `""` is the app's own root. */
    val path: String = "",
    /** Whether [path] names a file. Decided by the row that was tapped, never guessed. */
    val file: Boolean = false,
) : Destination

/**
 * The chat thread — the signed-in landing.
 *
 * The apps drawer opens over it from its top bar and is **not** a destination of its own, which
 * is what keeps the thread from ever being popped; `docs/design/navigation.md` carries why.
 */
@Serializable
data object Chat : Destination

/**
 * Search over the whole thread, opened from the chat's top bar.
 *
 * A destination rather than state inside Chat — unlike the apps drawer, which is a panel over
 * the thread and stays out of the graph (`docs/design/navigation.md`). This one replaces the
 * thread rather than covering it, and it has its own back.
 */
@Serializable
data object Search : Destination

/**
 * Settings, opened from the apps drawer's floor.
 *
 * Pushed over [Chat] exactly as an app is, so it is one level from the thread and back lands on
 * the thread; the drawer is closed on the way out rather than left standing behind it.
 */
@Serializable
data object Settings : Destination

/** Full-screen Jarvis Live voice & avatar session. */
@Serializable
data object Live : Destination

/**
 * Where the app opens, decided from persisted state alone before the first frame.
 *
 * A known connection with no token (post sign-out, or a pairing interrupted before
 * sign-in finished) goes straight back to Sign in with the host already filled in:
 * there is nothing to re-verify and no URL to re-type.
 */
fun StartupState.toStartDestination(): Destination = when (this) {
    StartupState.NeedsOnboarding -> Welcome
    is StartupState.NeedsSignIn -> SignIn(baseUrl = connection.baseUrl)
    is StartupState.SignedIn -> Chat
}
