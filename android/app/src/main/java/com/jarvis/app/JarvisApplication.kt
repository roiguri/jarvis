package com.jarvis.app

import android.app.Application
import android.os.StrictMode

/**
 * Holds the [AppContainer] and wires StrictMode into debug builds.
 *
 * StrictMode names main-thread disk and network I/O at the moment the offending
 * line is written, rather than months later as jank with nobody left to ask.
 * Log, never crash: a death penalty would make the first offending change
 * unrunnable instead of noisy, and the point is to be told, not to be stopped.
 */
class JarvisApplication : Application() {

    lateinit var container: AppContainer
        private set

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
