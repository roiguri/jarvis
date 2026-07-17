package com.jarvis.app

import android.app.Application
import android.os.StrictMode
import androidx.work.Configuration

/**
 * Holds the [AppContainer] and wires StrictMode into debug builds.
 *
 * StrictMode names main-thread disk and network I/O at the moment the offending
 * line is written, rather than months later as jank with nobody left to ask.
 * Log, never crash: a death penalty would make the first offending change
 * unrunnable instead of noisy, and the point is to be told, not to be stopped.
 *
 * It is also WorkManager's [Configuration.Provider]: the send outbox's worker takes a
 * constructor dependency, so it needs the container's factory. On-demand initialisation
 * picks this up — the manifest removes WorkManager's default initializer so it does not
 * race ahead of the container being built.
 */
class JarvisApplication : Application(), Configuration.Provider {

    lateinit var container: AppContainer
        private set

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(container.workerFactory).build()

    override fun onCreate() {
        super.onCreate()

        container = AppContainer(this)

        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects()
                    .detectLeakedSqlLiteObjects()
                    .penaltyLog()
                    .build()
            )
        }
    }
}
