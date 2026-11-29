package com.jarvis.app.data.signals

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters

/**
 * Thin WorkManager shell around [NextAlarmSyncer] — all deduplication and
 * network logic lives in the syncer so it stays unit-testable without Android.
 */
class NextAlarmSyncWorker(
    context: Context,
    params: WorkerParameters,
    private val syncer: NextAlarmSyncer,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = when (syncer.syncIfEnabled()) {
        NextAlarmSyncResult.Synced,
        NextAlarmSyncResult.Unchanged,
        NextAlarmSyncResult.Disabled,
        NextAlarmSyncResult.NoSession,
        -> Result.success()
        NextAlarmSyncResult.Failed -> Result.retry()
    }
}

class NextAlarmSyncWorkerFactory(
    private val syncer: () -> NextAlarmSyncer,
) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? = when (workerClassName) {
        NextAlarmSyncWorker::class.java.name -> NextAlarmSyncWorker(appContext, workerParameters, syncer())
        else -> null
    }
}
