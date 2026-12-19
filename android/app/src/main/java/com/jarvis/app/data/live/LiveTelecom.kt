package com.jarvis.app.data.live

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.telecom.DisconnectCause
import android.util.Log
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallEndpointCompat
import androidx.core.telecom.CallsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Registers the active Live session with Android Telecom as a self-managed outgoing call.
 *
 * That registration is what lets the system own the call's audio: it picks and switches the
 * output (earpiece, speaker, wired or Bluetooth headset — never `setCommunicationDevice` from
 * this app, which Telecom documents as breaking its routing), holds Live when a phone call is
 * answered and resumes it after, and lets a headset, watch or car hang up. Every callback
 * Telecom sends must return within 5 s, so they only hand off to [Listener].
 */
class LiveTelecom(context: Context, private val scope: CoroutineScope) {

    interface Listener {
        /** The call is registered and active; the foreground service may now start. */
        fun onCallStarted()

        /** Telecom could not register the call; Live keeps running without it. */
        fun onCallUnavailable(error: Throwable)

        /** Held for another call (`true`) or resumed (`false`). */
        fun onHoldChanged(held: Boolean)

        /** Hung up from outside the app: a headset button, a watch, a car. */
        fun onRemoteDisconnect()

        fun onEndpointsChanged(current: CallEndpointCompat?, available: List<CallEndpointCompat>)

        /** The system muted or unmuted the mic (for example from a car or headset). */
        fun onSystemMuteChanged(muted: Boolean)
    }

    private val callsManager = CallsManager(context.applicationContext)
    private var registeredWithTelecom = false
    private var callJob: Job? = null

    @Volatile private var control: CallControlScope? = null
    @Volatile private var available: List<CallEndpointCompat> = emptyList()

    @SuppressLint("MissingPermission") // MANAGE_OWN_CALLS is a normal, install-time permission.
    fun start(listener: Listener) {
        if (callJob?.isActive == true) return
        callJob = scope.launch {
            try {
                if (!registeredWithTelecom) {
                    callsManager.registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE)
                    registeredWithTelecom = true
                }
                var thisControl: CallControlScope? = null
                try {
                    callsManager.addCall(
                        callAttributes = ATTRIBUTES,
                        onAnswer = {},
                        onDisconnect = { scope.launch { listener.onRemoteDisconnect() } },
                        onSetActive = { scope.launch { listener.onHoldChanged(false) } },
                        onSetInactive = { scope.launch { listener.onHoldChanged(true) } },
                    ) {
                        thisControl = this
                        control = this
                        launch {
                            setActive()
                            listener.onCallStarted()
                        }
                        launch {
                            combine(currentCallEndpoint, availableEndpoints) { cur, all -> cur to all }
                                .collect { (cur, all) ->
                                    available = all
                                    listener.onEndpointsChanged(cur, all)
                                }
                        }
                        launch { isMuted.collect { listener.onSystemMuteChanged(it) } }
                    }
                } finally {
                    if (thisControl != null && control === thisControl) {
                        control = null
                        available = emptyList()
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Log.w(TAG, "Telecom call registration failed", t)
                listener.onCallUnavailable(t)
            }
        }
    }

    fun selectEndpoint(endpointId: String) {
        val target = available.firstOrNull { it.identifier.toString() == endpointId } ?: return
        val call = control ?: return
        scope.launch { runCatching { call.requestEndpointChange(target) } }
    }

    fun stop() {
        val call = control
        val job = callJob
        callJob = null
        scope.launch {
            runCatching { call?.disconnect(DisconnectCause(DisconnectCause.LOCAL)) }
            job?.cancel()
        }
    }

    companion object {
        private const val TAG = "LiveTelecom"

        private val ATTRIBUTES = CallAttributesCompat(
            displayName = "Jarvis",
            address = Uri.fromParts("jarvis", "live", null),
            direction = CallAttributesCompat.DIRECTION_OUTGOING,
            callType = CallAttributesCompat.CALL_TYPE_AUDIO_CALL,
            callCapabilities = CallAttributesCompat.SUPPORTS_SET_INACTIVE,
            // A conversation with Jarvis is already in the chat timeline; it is not a phone call
            // to remember in the dialer.
            isLogExcluded = true,
        )
    }
}
