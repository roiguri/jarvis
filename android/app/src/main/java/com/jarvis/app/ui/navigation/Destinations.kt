package com.jarvis.app.ui.navigation

import kotlinx.serialization.Serializable

/**
 * Type-safe navigation routes (kotlinx.serialization, already a project
 * dependency). Grown one destination at a time as screens land; sign-in and the
 * menu arrive in later slices.
 */
sealed interface Destination

@Serializable
data object Welcome : Destination

/**
 * Welcome goes straight here: there is no method-choice screen, because there is
 * only one method in the app. The QR path still exists — the phone's own camera
 * scans the pairing code and the deep link lands on a confirm screen — it just
 * isn't a screen we host, and the deep-link route arrives with the shell hardening.
 */
@Serializable
data class ConnectUrl(val prefillUrl: String? = null) : Destination

@Serializable
data class ConnectVerify(val baseUrl: String) : Destination

@Serializable
data class SignIn(val baseUrl: String) : Destination
