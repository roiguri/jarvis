package com.jarvis.app.ui.settings

import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.live.LiveAvatarFraming
import com.jarvis.app.data.live.LiveMode
import com.jarvis.app.data.live.LivePreferences
import com.jarvis.app.data.live.LivePreferencesStore
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import com.jarvis.app.data.signals.NextAlarmPreferenceStore
import com.jarvis.app.data.signals.NextAlarmPrefs
import com.jarvis.app.data.signals.NextAlarmReader
import com.jarvis.app.data.signals.NextAlarmSyncer
import com.jarvis.app.data.signals.NextAlarmWorkScheduler
import com.jarvis.app.data.signals.SignalsApi
import com.jarvis.app.data.theme.ThemeChoice
import com.jarvis.app.data.theme.ThemePreferenceStore
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeThemeStore(initial: ThemeChoice) : ThemePreferenceStore {
        private val state = MutableStateFlow(initial)
        override val choice: Flow<ThemeChoice> = state
        override suspend fun set(choice: ThemeChoice) {
            state.value = choice
        }
    }

    private class FakeLivePreferencesStore(initial: LivePreferences = LivePreferences()) : LivePreferencesStore {
        private val state = MutableStateFlow(initial)
        override val prefs: Flow<LivePreferences> = state
        override suspend fun setVoice(voice: String) {
            state.value = state.value.copy(voice = voice)
        }
        override suspend fun setFraming(framing: LiveAvatarFraming) {
            state.value = state.value.copy(framing = framing)
        }
        override suspend fun setCaptionsEnabled(enabled: Boolean) {
            state.value = state.value.copy(captionsEnabled = enabled)
        }
        override suspend fun setMode(mode: LiveMode) {
            state.value = state.value.copy(mode = mode)
        }
    }

    /** Records the order of the two clears, and holds `signOut` open until released so the
     * in-flight state can be observed. */
    private class FakeSessionRepository(private val session: ActiveSession?) : SessionRepository {
        val events = mutableListOf<String>()
        var gate = CompletableDeferred<Unit>().apply { complete(Unit) }

        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()

        override suspend fun currentSession(): ActiveSession? = session

        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() {
            gate.await()
            events += "signOut"
        }
    }

    private fun activeSession(displayName: String) = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "alex",
            displayName = displayName,
            deviceId = "d_1",
        ),
        token = "tok",
    )

    private class FakeNextAlarmStore : NextAlarmPreferenceStore {
        private val state = MutableStateFlow(NextAlarmPrefs())
        override val prefs: Flow<NextAlarmPrefs> = state
        override suspend fun current(): NextAlarmPrefs = state.value
        override suspend fun setEnabled(enabled: Boolean) {
            state.value = if (enabled) state.value.copy(enabled = true) else NextAlarmPrefs()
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

    private class FakeSignalsApi(
        var outcome: NetworkOutcome<Unit> = NetworkOutcome.Success(Unit),
    ) : SignalsApi {
        override suspend fun putNextAlarm(
            baseUrl: String,
            token: String,
            nextAlarmAtIso: String?,
            timezone: String,
            observedAtIso: String,
        ): NetworkOutcome<Unit> = outcome

        override suspend fun deleteNextAlarm(baseUrl: String, token: String): NetworkOutcome<Unit> =
            outcome
    }

    private fun fakeSyncer(
        repo: SessionRepository,
        store: NextAlarmPreferenceStore = FakeNextAlarmStore(),
        alarmProvider: () -> Instant? = { Instant.parse("2026-11-30T05:00:00Z") },
        api: SignalsApi = FakeSignalsApi(),
        onCancelWork: () -> Unit = {},
    ) = NextAlarmSyncer(
        reader = NextAlarmReader { alarmProvider()?.toEpochMilli() },
        prefs = store,
        api = api,
        sessionRepository = repo,
        scheduler = object : NextAlarmWorkScheduler {
            override fun schedulePeriodic() = Unit
            override fun cancel() = onCancelWork()
        },
        zoneId = { ZoneId.of("Asia/Jerusalem") },
        ioDispatcher = UnconfinedTestDispatcher(),
    )

    private fun viewModel(
        repo: FakeSessionRepository = FakeSessionRepository(activeSession("Alex")),
        onCancelAll: () -> Unit = {},
        alarmStore: FakeNextAlarmStore = FakeNextAlarmStore(),
        alarm: Instant? = Instant.parse("2026-11-30T05:00:00Z"),
        alarmProvider: () -> Instant? = { alarm },
        signalsApi: SignalsApi = FakeSignalsApi(),
        onCancelWork: () -> Unit = {},
        livePrefsStore: FakeLivePreferencesStore = FakeLivePreferencesStore(),
        onSignOutLive: () -> Unit = {},
    ) = SettingsViewModel(
        themeStore = FakeThemeStore(ThemeChoice.System),
        sessionRepository = repo,
        cancelAllNotifications = onCancelAll,
        nextAlarmStore = alarmStore,
        nextAlarmSyncer = fakeSyncer(repo, alarmStore, alarmProvider, signalsApi, onCancelWork),
        livePreferencesStore = livePrefsStore,
        onSignOutLive = onSignOutLive,
        zoneId = { ZoneId.of("Asia/Jerusalem") },
    )

    @Test
    fun `on init, displayName is loaded from currentSession`() = runTest {
        assertEquals("Alex", viewModel().state.value.displayName)
    }

    @Test
    fun `signOut sets signingOut then signedOut, and signs out exactly once`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        repo.gate = CompletableDeferred()
        val vm = viewModel(repo)

        vm.signOut()
        assertTrue(vm.state.value.signingOut)
        assertFalse(vm.state.value.signedOut)

        repo.gate.complete(Unit)
        assertFalse(vm.state.value.signingOut)
        assertTrue(vm.state.value.signedOut)
        assertEquals(listOf("signOut"), repo.events)
    }

    /** A notification already in the shade when the user signs out is cancelled by nothing else
     * — `Notifier.cancelAll` only ever runs from Chat's own foreground entry, which sign-out does
     * not go through. The order is asserted too: the shade is cleared after the session is. */
    @Test
    fun `signOut clears the notification shade after the session`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val vm = viewModel(repo, onCancelAll = { repo.events += "cancelAll" })

        vm.signOut()

        assertEquals(listOf("signOut", "cancelAll"), repo.events)
    }

    @Test
    fun `a second signOut while signingOut is ignored`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        repo.gate = CompletableDeferred()
        val vm = viewModel(repo)

        vm.signOut()
        vm.signOut() // double tap, guarded by signingOut
        repo.gate.complete(Unit)

        assertEquals(listOf("signOut"), repo.events)
    }

    @Test
    fun `a signOut after one already completed is ignored`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val vm = viewModel(repo)

        vm.signOut() // signedOut is now true
        vm.signOut() // guarded by signedOut, not just signingOut

        assertEquals(listOf("signOut"), repo.events)
    }

    @Test
    fun `shows the stored choice`() = runTest {
        val repo = FakeSessionRepository(null)
        val store = FakeNextAlarmStore()
        val vm = SettingsViewModel(
            FakeThemeStore(ThemeChoice.Dark),
            repo,
            {},
            store,
            fakeSyncer(repo, store),
            FakeLivePreferencesStore(),
        )

        assertEquals(ThemeChoice.Dark, vm.theme.value)
    }

    @Test
    fun `each of the three choices is stored and then shown`() = runTest {
        val store = FakeThemeStore(ThemeChoice.System)
        val repo = FakeSessionRepository(null)
        val alarmStore = FakeNextAlarmStore()
        val vm = SettingsViewModel(
            store,
            repo,
            {},
            alarmStore,
            fakeSyncer(repo, alarmStore),
            FakeLivePreferencesStore(),
        )

        ThemeChoice.entries.reversed().forEach { choice ->
            vm.selectTheme(choice)

            assertEquals(choice, vm.theme.value)
        }
    }

    @Test
    fun `no tile is selected before the store has answered`() = runTest {
        val never = object : ThemePreferenceStore {
            override val choice: Flow<ThemeChoice> = kotlinx.coroutines.flow.emptyFlow()
            override suspend fun set(choice: ThemeChoice) = Unit
        }
        val repo = FakeSessionRepository(null)
        val alarmStore = FakeNextAlarmStore()

        assertNull(
            SettingsViewModel(
                never,
                repo,
                {},
                alarmStore,
                fakeSyncer(repo, alarmStore),
                FakeLivePreferencesStore(),
            ).theme.value,
        )
    }

    @Test
    fun `wake-up alarm toggle shows honest synced, pending, refresh, and off status`() = runTest {
        var liveAlarm: Instant? = Instant.parse("2026-11-30T05:00:00Z")
        val vm = viewModel(alarmProvider = { liveAlarm })
        assertFalse(vm.nextAlarm.value.enabled)
        assertTrue(vm.nextAlarm.value.statusLine.startsWith("Off"))

        vm.toggleNextAlarm(true)
        assertTrue(vm.nextAlarm.value.enabled)
        assertEquals("Next alarm: 07:00 · synced", vm.nextAlarm.value.statusLine)

        // Alarm changed in Clock app before syncing → refreshNextAlarm honestly reports sync pending.
        liveAlarm = Instant.parse("2026-11-30T06:00:00Z")
        vm.refreshNextAlarm()
        assertEquals("Next alarm: 08:00 · sync pending", vm.nextAlarm.value.statusLine)

        // Toggling OFF returns to Off status.
        vm.toggleNextAlarm(false)
        assertFalse(vm.nextAlarm.value.enabled)
        assertTrue(vm.nextAlarm.value.statusLine.startsWith("Off"))

        // No alarm set when enabled.
        val noAlarmVm = viewModel(alarm = null)
        noAlarmVm.toggleNextAlarm(true)
        assertEquals("No alarm set · synced", noAlarmVm.nextAlarm.value.statusLine)

        // Offline sync reports sync pending.
        val offlineVm = viewModel(
            alarm = Instant.parse("2026-11-30T05:00:00Z"),
            signalsApi = FakeSignalsApi(NetworkOutcome.Offline),
        )
        offlineVm.toggleNextAlarm(true)
        assertTrue(offlineVm.nextAlarm.value.enabled)
        assertEquals("Next alarm: 07:00 · sync pending", offlineVm.nextAlarm.value.statusLine)
    }

    @Test
    fun `signOut cancels alarm sync work and clears alarm prefs`() = runTest {
        val repo = FakeSessionRepository(activeSession("Alex"))
        val alarmStore = FakeNextAlarmStore()
        var cancelledWork = 0
        val vm = viewModel(
            repo = repo,
            alarmStore = alarmStore,
            onCancelWork = { cancelledWork += 1 },
        )

        vm.toggleNextAlarm(true)
        assertTrue(alarmStore.current().enabled)

        vm.signOut()
        assertEquals(1, cancelledWork)
        assertFalse(alarmStore.current().enabled)
    }

    @Test
    fun `live preferences voice, framing, and captions update state`() = runTest {
        val vm = viewModel()
        assertEquals("Charon", vm.livePrefs.value.voice)
        assertEquals(LiveAvatarFraming.BUST, vm.livePrefs.value.framing)
        assertTrue(vm.livePrefs.value.captionsEnabled)

        vm.selectLiveVoice("Orus")
        assertEquals("Orus", vm.livePrefs.value.voice)

        vm.selectLiveFraming(LiveAvatarFraming.FULL)
        assertEquals(LiveAvatarFraming.FULL, vm.livePrefs.value.framing)

        vm.toggleLiveCaptions(false)
        assertFalse(vm.livePrefs.value.captionsEnabled)

        vm.selectLiveMode(com.jarvis.app.data.live.LiveMode.PIPELINE)
        assertEquals(com.jarvis.app.data.live.LiveMode.PIPELINE, vm.livePrefs.value.mode)
    }

    @Test
    fun `signOut invokes onSignOutLive to end active call`() = runTest {
        var liveEnded = 0
        val vm = viewModel(onSignOutLive = { liveEnded += 1 })
        vm.signOut()
        assertEquals(1, liveEnded)
    }
}
