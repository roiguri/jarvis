package com.jarvis.app.data.push

import android.util.Log
import com.google.firebase.messaging.FirebaseMessaging
import com.jarvis.app.data.session.SessionRepository
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

private const val TAG = "PushTokenRegistrar"

/**
 * The one place [PushApi] gets called from. Registration needs the signed-in device's
 * bearer token, so every path here is gated on [SessionRepository.currentSession] rather
 * than queuing anything for later — push is an accelerator, never load-bearing
 * (`docs/design/push.md` invariant 1), so a failure here is logged and swallowed, never
 * surfaced to sign-in or app start.
 */
class PushTokenRegistrar(
    private val sessionRepository: SessionRepository,
    private val pushApi: PushApi,
) {
    /**
     * [com.google.firebase.messaging.FirebaseMessagingService.onNewToken] fires on rotation
     * regardless of sign-in state — skip cleanly with no session; the token is still current
     * next time [registerCurrentToken] runs at sign-in.
     */
    suspend fun registerToken(fcmToken: String) {
        val session = sessionRepository.currentSession() ?: return
        runCatching {
            pushApi.register(session.connection.baseUrl, session.token, fcmToken)
        }.onFailure { Log.w(TAG, "push registration failed", it) }
    }

    /**
     * Proactively resends the device's current token. `onNewToken` alone only fires on
     * rotation, so a token minted before this session existed — or before this app start —
     * would otherwise never reach the hub.
     */
    suspend fun registerCurrentToken() {
        if (sessionRepository.currentSession() == null) return
        val token = runCatching { currentFcmToken() }.getOrElse {
            Log.w(TAG, "fetching FCM token failed", it)
            return
        }
        registerToken(token)
    }

    private suspend fun currentFcmToken(): String = suspendCancellableCoroutine { continuation ->
        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { continuation.resume(it) }
            .addOnFailureListener { continuation.resumeWithException(it) }
    }
}
