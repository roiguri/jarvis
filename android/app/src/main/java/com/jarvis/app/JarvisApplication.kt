package com.jarvis.app

import android.app.Application
import android.os.StrictMode

/**
 * Wires StrictMode into debug builds.
 *
 * It names main-thread disk and network I/O at the moment the offending line is
 * written, rather than months later as jank with nobody left to ask.
 *
 * Log, never crash: a death penalty would make the first offending change
 * unrunnable instead of noisy, and the point is to be told, not to be stopped.
 */
class JarvisApplication : Application() {

    override fun onCreate() {
        super.onCreate()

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
