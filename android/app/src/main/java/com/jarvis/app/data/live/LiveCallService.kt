package com.jarvis.app.data.live

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import com.jarvis.app.JarvisApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * Keeps the process, and the mic, alive for an active Live call while the app is behind other
 * apps or the screen is off, and keeps its call notification current.
 *
 * Holds no call logic: [LiveSessionController] owns the session and starts and stops this
 * service with it. Both foreground types must be started while the app is on screen, which is
 * always true here — a call only starts from the Live screen.
 */
class LiveCallService : Service() {

    // Not `Main.immediate`: an update must never run inside the controller's own state write,
    // which is where hang-up stops this service — the post would land after foreground ended.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var updates: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controller = (application as JarvisApplication).container.liveSessionController
        LiveCallNotifications.ensureChannel(this)
        val first = LiveCallNotifications.ongoing(this, LiveCallNotifications.Model.from(controller.uiState.value))
        try {
            startForeground(
                LIVE_CALL_NOTIFICATION_ID,
                first,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (t: Exception) {
            // The call carries on in the foreground; only backgrounding it is lost.
            Log.w(TAG, "Could not start the Live call foreground service", t)
            stopSelf()
            return START_NOT_STICKY
        }
        // If hang-up already ran between startForegroundService() and onStartCommand(),
        // drop out immediately so we never pin a phantom "Listening" notification.
        if (!controller.uiState.value.isActive) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (updates == null) {
            val manager = getSystemService(NotificationManager::class.java)
            updates = scope.launch {
                controller.uiState
                    .takeWhile { it.isActive }
                    .map { LiveCallNotifications.Model.from(it) }
                    .distinctUntilChanged()
                    .collect { model ->
                        // A CallStyle post is refused once the service has left the foreground,
                        // which a hang-up racing this update can still reach; the card is going
                        // away anyway, so a refused post is not an error.
                        try {
                            manager.notify(LIVE_CALL_NOTIFICATION_ID, LiveCallNotifications.ongoing(this@LiveCallService, model))
                        } catch (e: IllegalArgumentException) {
                            Log.d(TAG, "Live call notification update refused after foreground ended", e)
                        }
                    }
            }
        }
        // A process death ends the call anyway; there is nothing for a restart to resume.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LiveCallService"

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, LiveCallService::class.java)) }
                .onFailure { Log.w(TAG, "Could not start LiveCallService", it) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LiveCallService::class.java))
        }
    }
}
