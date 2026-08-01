package com.jarvis.app.messaging

import com.google.firebase.messaging.FirebaseMessagingService
import com.jarvis.app.JarvisApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Hands a rotated FCM token to [com.jarvis.app.data.push.PushTokenRegistrar]. `onNewToken`
 * runs off the main thread already, but the registration call is itself a suspend function
 * (a Keystore/DataStore read plus a network POST), so it still needs a coroutine rather than
 * a blocking call on whatever thread the system delivers this on.
 *
 * `onMessageReceived` is left un-overridden — the base class no-ops it, so no message
 * payload is read by this service.
 */
class JarvisMessagingService : FirebaseMessagingService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val registrar = (applicationContext as JarvisApplication).container.pushTokenRegistrar
        scope.launch { registrar.registerToken(token) }
    }
}
