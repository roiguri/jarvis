package com.jarvis.app.data.signals

import android.app.AlarmManager
import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Reads the OS's next scheduled alarm clock (`AlarmManager.getNextAlarmClock()`). */
fun interface NextAlarmReader {
    fun nextAlarmEpochMs(): Long?
}

class AndroidNextAlarmReader(private val context: Context) : NextAlarmReader {
    override fun nextAlarmEpochMs(): Long? {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return null
        return manager.nextAlarmClock?.triggerTime
    }
}

/** Schedules or cancels the periodic background alarm sync worker. */
interface NextAlarmWorkScheduler {
    fun schedulePeriodic()
    fun cancel()
}

class WorkManagerNextAlarmScheduler(
    private val workManager: () -> WorkManager,
) : NextAlarmWorkScheduler {
    override fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<NextAlarmSyncWorker>(1, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        workManager().enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    override fun cancel() {
        workManager().cancelUniqueWork(UNIQUE_WORK_NAME)
    }

    companion object {
        const val UNIQUE_WORK_NAME = "next_alarm_signal_sync"
    }
}

enum class NextAlarmSyncResult {
    Synced,
    Unchanged,
    Disabled,
    NoSession,
    Failed,
}

/**
 * Coordinates reading the device's next alarm clock, deduplicating against the
 * last value accepted by the hub, and pushing changes via [SignalsApi].
 *
 * Opt-in is strictly local and off by default. Turning it off cancels the
 * background worker and best-effort clears the server-side signal so the agent
 * immediately falls back to its non-alarm wake-up path.
 */
class NextAlarmSyncer(
    private val reader: NextAlarmReader,
    private val prefs: NextAlarmPreferenceStore,
    private val api: SignalsApi,
    private val sessionRepository: SessionRepository,
    private val scheduler: NextAlarmWorkScheduler,
    private val clock: () -> Instant = Instant::now,
    private val zoneId: () -> ZoneId = ZoneId::systemDefault,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    // Serializes sync, toggle, and sign-out so an in-flight PUT can never
    // complete after a DELETE or clearAll and write stale synced state back.
    private val mutex = Mutex()

    fun readCurrentAlarm(): Instant? = reader.nextAlarmEpochMs()?.let(Instant::ofEpochMilli)

    suspend fun syncIfEnabled(force: Boolean = false): NextAlarmSyncResult = mutex.withLock {
        syncLocked(force)
    }

    private suspend fun syncLocked(force: Boolean): NextAlarmSyncResult {
        val state = prefs.current()
        if (!state.enabled) return NextAlarmSyncResult.Disabled

        val session = sessionRepository.currentSession() ?: return NextAlarmSyncResult.NoSession
        val alarmIso = readCurrentAlarm()?.toString()
        val tz = zoneId().id

        if (!force &&
            state.hasSyncedOnce &&
            state.lastSyncedAlarmIso == alarmIso &&
            state.lastSyncedTimezone == tz
        ) {
            return NextAlarmSyncResult.Unchanged
        }

        val observedAtIso = clock().toString()
        return when (
            api.putNextAlarm(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                nextAlarmAtIso = alarmIso,
                timezone = tz,
                observedAtIso = observedAtIso,
            )
        ) {
            is NetworkOutcome.Success -> {
                prefs.recordSynced(alarmIso, tz)
                NextAlarmSyncResult.Synced
            }
            else -> NextAlarmSyncResult.Failed
        }
    }

    suspend fun setEnabled(enabled: Boolean): NextAlarmSyncResult = mutex.withLock {
        prefs.setEnabled(enabled)
        if (enabled) {
            withContext(ioDispatcher) { scheduler.schedulePeriodic() }
            syncLocked(force = true)
        } else {
            withContext(ioDispatcher) { scheduler.cancel() }
            sessionRepository.currentSession()?.let { session ->
                api.deleteNextAlarm(session.connection.baseUrl, session.token)
            }
            NextAlarmSyncResult.Disabled
        }
    }

    suspend fun onSignOut() = mutex.withLock {
        withContext(ioDispatcher) { scheduler.cancel() }
        prefs.clearAll()
    }
}
