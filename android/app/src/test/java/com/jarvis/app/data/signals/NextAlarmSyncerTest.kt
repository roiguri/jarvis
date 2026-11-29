package com.jarvis.app.data.signals

import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextAlarmSyncerTest {

    private class FakePrefsStore : NextAlarmPreferenceStore {
        private val state = MutableStateFlow(NextAlarmPrefs())
        override val prefs: Flow<NextAlarmPrefs> = state
        override suspend fun current(): NextAlarmPrefs = state.value
        override suspend fun setEnabled(enabled: Boolean) {
            state.value = if (enabled) {
                state.value.copy(enabled = true)
            } else {
                NextAlarmPrefs(enabled = false)
            }
        }

        override suspend fun recordSynced(alarmIso: String?, timezone: String) {
            state.value = state.value.copy(
                hasSyncedOnce = true,
                lastSyncedAlarmIso = alarmIso,
                lastSyncedTimezone = timezone,
            )
        }

        override suspend fun clearAll() {
            state.value = NextAlarmPrefs()
        }
    }

    private class FakeSignalsApi : SignalsApi {
        val puts = mutableListOf<Triple<String?, String, String>>()
        var deletes = 0
        var nextOutcome: NetworkOutcome<Unit> = NetworkOutcome.Success(Unit)

        override suspend fun putNextAlarm(
            baseUrl: String,
            token: String,
            nextAlarmAtIso: String?,
            timezone: String,
            observedAtIso: String,
        ): NetworkOutcome<Unit> {
            puts += Triple(nextAlarmAtIso, timezone, observedAtIso)
            return nextOutcome
        }

        override suspend fun deleteNextAlarm(
            baseUrl: String,
            token: String,
        ): NetworkOutcome<Unit> {
            deletes += 1
            return nextOutcome
        }
    }

    private class FakeScheduler : NextAlarmWorkScheduler {
        var scheduledCount = 0
        var cancelledCount = 0
        override fun schedulePeriodic() {
            scheduledCount += 1
        }

        override fun cancel() {
            cancelledCount += 1
        }
    }

    private class FakeSessionRepo(private val session: ActiveSession?) : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession? = session
        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() = Unit
    }

    private val session = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "owner",
            displayName = "Owner",
            deviceId = "dev_1",
        ),
        token = "tok",
    )

    private val alarmInstant = Instant.parse("2026-11-30T05:00:00Z")
    private val nowInstant = Instant.parse("2026-11-29T21:00:00Z")

    @Test
    fun `disabled by default does not call hub`() = runTest {
        val api = FakeSignalsApi()
        val syncer = NextAlarmSyncer(
            reader = NextAlarmReader { alarmInstant.toEpochMilli() },
            prefs = FakePrefsStore(),
            api = api,
            sessionRepository = FakeSessionRepo(session),
            scheduler = FakeScheduler(),
            clock = { nowInstant },
            zoneId = { ZoneId.of("Asia/Jerusalem") },
        )

        assertEquals(NextAlarmSyncResult.Disabled, syncer.syncIfEnabled())
        assertTrue(api.puts.isEmpty())
    }

    @Test
    fun `enabling schedules worker, syncs once, and deduplicates unchanged reads`() = runTest {
        var currentAlarm: Instant? = alarmInstant
        val prefs = FakePrefsStore()
        val api = FakeSignalsApi()
        val scheduler = FakeScheduler()
        val syncer = NextAlarmSyncer(
            reader = NextAlarmReader { currentAlarm?.toEpochMilli() },
            prefs = prefs,
            api = api,
            sessionRepository = FakeSessionRepo(session),
            scheduler = scheduler,
            clock = { nowInstant },
            zoneId = { ZoneId.of("Asia/Jerusalem") },
        )

        assertEquals(NextAlarmSyncResult.Synced, syncer.setEnabled(true))
        assertEquals(1, scheduler.scheduledCount)
        assertEquals(1, api.puts.size)
        assertEquals(alarmInstant.toString(), api.puts[0].first)
        assertEquals("Asia/Jerusalem", api.puts[0].second)

        // Repeat with unchanged alarm skips network.
        assertEquals(NextAlarmSyncResult.Unchanged, syncer.syncIfEnabled())
        assertEquals(1, api.puts.size)

        // Clearing the alarm pushes null.
        currentAlarm = null
        assertEquals(NextAlarmSyncResult.Synced, syncer.syncIfEnabled())
        assertEquals(2, api.puts.size)
        assertNull(api.puts[1].first)
    }

    @Test
    fun `disabling cancels worker and deletes server signal`() = runTest {
        val prefs = FakePrefsStore()
        val api = FakeSignalsApi()
        val scheduler = FakeScheduler()
        val syncer = NextAlarmSyncer(
            reader = NextAlarmReader { alarmInstant.toEpochMilli() },
            prefs = prefs,
            api = api,
            sessionRepository = FakeSessionRepo(session),
            scheduler = scheduler,
            clock = { nowInstant },
            zoneId = { ZoneId.of("Asia/Jerusalem") },
        )

        syncer.setEnabled(true)
        assertEquals(NextAlarmSyncResult.Disabled, syncer.setEnabled(false))
        assertEquals(1, scheduler.cancelledCount)
        assertEquals(1, api.deletes)
        assertFalse(prefs.current().enabled)
        assertFalse(prefs.current().hasSyncedOnce)
    }

    @Test
    fun `network failure leaves synced state false so UI stays honest`() = runTest {
        val prefs = FakePrefsStore()
        val api = FakeSignalsApi().apply { nextOutcome = NetworkOutcome.Offline }
        val syncer = NextAlarmSyncer(
            reader = NextAlarmReader { alarmInstant.toEpochMilli() },
            prefs = prefs,
            api = api,
            sessionRepository = FakeSessionRepo(session),
            scheduler = FakeScheduler(),
            clock = { nowInstant },
            zoneId = { ZoneId.of("Asia/Jerusalem") },
        )

        assertEquals(NextAlarmSyncResult.Failed, syncer.setEnabled(true))
        assertTrue(prefs.current().enabled)
        assertFalse(prefs.current().hasSyncedOnce)
    }

    @Test
    fun `onSignOut cancels worker and clears prefs`() = runTest {
        val prefs = FakePrefsStore()
        val scheduler = FakeScheduler()
        val syncer = NextAlarmSyncer(
            reader = NextAlarmReader { alarmInstant.toEpochMilli() },
            prefs = prefs,
            api = FakeSignalsApi(),
            sessionRepository = FakeSessionRepo(session),
            scheduler = scheduler,
            clock = { nowInstant },
            zoneId = { ZoneId.of("Asia/Jerusalem") },
        )

        syncer.setEnabled(true)
        syncer.onSignOut()
        assertEquals(1, scheduler.cancelledCount)
        assertFalse(prefs.current().enabled)
        assertFalse(prefs.current().hasSyncedOnce)
    }

    @Test
    fun `timezone-only change triggers sync and missing session returns NoSession`() = runTest {
        var currentZone = ZoneId.of("Asia/Jerusalem")
        val prefs = FakePrefsStore()
        val api = FakeSignalsApi()
        val syncer = NextAlarmSyncer(
            reader = NextAlarmReader { alarmInstant.toEpochMilli() },
            prefs = prefs,
            api = api,
            sessionRepository = FakeSessionRepo(session),
            scheduler = FakeScheduler(),
            clock = { nowInstant },
            zoneId = { currentZone },
        )

        assertEquals(NextAlarmSyncResult.Synced, syncer.setEnabled(true))
        assertEquals(1, api.puts.size)

        // Same alarm instant, different timezone → triggers a new PUT.
        currentZone = ZoneId.of("Asia/Tokyo")
        assertEquals(NextAlarmSyncResult.Synced, syncer.syncIfEnabled())
        assertEquals(2, api.puts.size)
        assertEquals("Asia/Tokyo", api.puts[1].second)

        // No active session returns NoSession without calling Hub.
        val noSessionSyncer = NextAlarmSyncer(
            reader = NextAlarmReader { alarmInstant.toEpochMilli() },
            prefs = prefs,
            api = api,
            sessionRepository = FakeSessionRepo(null),
            scheduler = FakeScheduler(),
            clock = { nowInstant },
            zoneId = { currentZone },
        )
        assertEquals(NextAlarmSyncResult.NoSession, noSessionSyncer.syncIfEnabled())
        assertEquals(2, api.puts.size)
    }
}
