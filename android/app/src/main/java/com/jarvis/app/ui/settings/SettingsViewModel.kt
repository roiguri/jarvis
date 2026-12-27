package com.jarvis.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.live.LiveAvatarFraming
import com.jarvis.app.data.live.LiveMode
import com.jarvis.app.data.live.LivePreferences
import com.jarvis.app.data.live.LivePreferencesStore
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.signals.NextAlarmPreferenceStore
import com.jarvis.app.data.signals.NextAlarmPrefs
import com.jarvis.app.data.signals.NextAlarmSyncResult
import com.jarvis.app.data.signals.NextAlarmSyncer
import com.jarvis.app.data.theme.ThemeChoice
import com.jarvis.app.data.theme.ThemePreferenceStore
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val displayName: String = "",
    val signingOut: Boolean = false,
    val signedOut: Boolean = false,
)

data class NextAlarmUiState(
    val enabled: Boolean = false,
    val statusLine: String = "Off · share your next alarm for smarter morning briefs",
    val syncing: Boolean = false,
)

/**
 * The Settings screen's state: the stored theme choice and the one way to change it, and
 * sign-out.
 *
 * The choice is read straight from the store rather than held here, so what the tiles show is
 * what is persisted — a write that failed leaves the old tile selected instead of a lie.
 *
 * `SessionRepository.signOut()` carries its own security reasoning (revoke the device on the
 * server, but never let an unreachable server trap a user signed in) — not re-litigated here.
 * [signOut] also clears the notification shade (`push.md`'s own client section): a signed-out
 * phone showing Jarvis message content is wrong on its own merits, and it is what keeps a
 * notification tap from ever reaching an unauthenticated Chat.
 */
class SettingsViewModel(
    private val themeStore: ThemePreferenceStore,
    private val sessionRepository: SessionRepository,
    // A function, not `Notifier` itself: `Notifier` needs a real `Context`, which a view-model
    // test has no reason to carry.
    private val cancelAllNotifications: () -> Unit,
    private val nextAlarmStore: NextAlarmPreferenceStore,
    private val nextAlarmSyncer: NextAlarmSyncer,
    private val livePreferencesStore: LivePreferencesStore,
    private val zoneId: () -> ZoneId = ZoneId::systemDefault,
    private val onSignOutLive: () -> Unit = {},
) : ViewModel() {

    /** `null` only until the store has answered, so no tile is drawn selected on a guess. */
    val theme: StateFlow<ThemeChoice?> =
        themeStore.choice.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val livePrefs: StateFlow<LivePreferences> =
        livePreferencesStore.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, LivePreferences())

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private val _alarmSyncing = MutableStateFlow(false)
    private val _alarmSyncFailed = MutableStateFlow(false)
    private val _alarmRefreshTick = MutableStateFlow(0)

    val nextAlarm: StateFlow<NextAlarmUiState> = combine(
        nextAlarmStore.prefs,
        _alarmSyncing,
        _alarmSyncFailed,
        _alarmRefreshTick,
    ) { prefs, syncing, failed, _ ->
        buildNextAlarmUi(prefs, syncing, failed)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, NextAlarmUiState())

    fun refreshNextAlarm() {
        _alarmRefreshTick.update { it + 1 }
    }

    init {
        viewModelScope.launch {
            val name = sessionRepository.currentSession()?.connection?.displayName.orEmpty()
            _state.update { it.copy(displayName = name) }
        }
    }

    fun selectTheme(choice: ThemeChoice) {
        viewModelScope.launch { themeStore.set(choice) }
    }

    fun selectLiveVoice(voice: String) {
        viewModelScope.launch { livePreferencesStore.setVoice(voice) }
    }

    fun selectLiveFraming(framing: LiveAvatarFraming) {
        viewModelScope.launch { livePreferencesStore.setFraming(framing) }
    }

    fun toggleLiveCaptions(enabled: Boolean) {
        viewModelScope.launch { livePreferencesStore.setCaptionsEnabled(enabled) }
    }

    fun selectLiveMode(mode: LiveMode) {
        viewModelScope.launch { livePreferencesStore.setMode(mode) }
    }

    fun toggleNextAlarm(enabled: Boolean) {
        if (_alarmSyncing.value) return
        _alarmSyncing.value = true
        _alarmSyncFailed.value = false
        viewModelScope.launch {
            val result = nextAlarmSyncer.setEnabled(enabled)
            _alarmSyncFailed.value = (result == NextAlarmSyncResult.Failed)
            _alarmSyncing.value = false
        }
    }

    private fun buildNextAlarmUi(
        prefs: NextAlarmPrefs,
        syncing: Boolean,
        failed: Boolean,
    ): NextAlarmUiState {
        if (!prefs.enabled) {
            return NextAlarmUiState(
                enabled = false,
                statusLine = "Off · share your next alarm for smarter morning briefs",
                syncing = syncing,
            )
        }
        if (syncing) {
            return NextAlarmUiState(enabled = true, statusLine = "Syncing…", syncing = true)
        }
        val currentAlarm = nextAlarmSyncer.readCurrentAlarm()
        val label = currentAlarm?.let { formatLocalAlarm(it, zoneId()) } ?: "No alarm set"
        val currentIso = currentAlarm?.toString()
        val isSynced = !failed &&
            prefs.hasSyncedOnce &&
            prefs.lastSyncedAlarmIso == currentIso &&
            prefs.lastSyncedTimezone == zoneId().id
        val suffix = if (isSynced) "synced" else "sync pending"
        return NextAlarmUiState(
            enabled = true,
            statusLine = "$label · $suffix",
            syncing = false,
        )
    }

    private fun formatLocalAlarm(instant: Instant, zone: ZoneId): String {
        val hhmm = ALARM_TIME_FORMATTER.format(instant.atZone(zone))
        return "Next alarm: $hhmm"
    }

    /**
     * `sessionRepository.signOut()` never leaves the local session half-cleared — it revokes the
     * device on the server best-effort, but the token, the connection and the message cache are
     * always cleared regardless of whether that reached the server (its own doc: "never let an
     * unreachable server trap a user signed in"). [cancelAllNotifications] rides after it for the
     * same reason: a signed-out phone still showing Jarvis message content in the shade is wrong
     * regardless of what the server saw, so it belongs beside every other thing this call already
     * clears unconditionally, not gated on the server call's own outcome.
     */
    fun signOut() {
        if (_state.value.signingOut || _state.value.signedOut) return
        _state.update { it.copy(signingOut = true) }
        viewModelScope.launch {
            onSignOutLive()
            sessionRepository.signOut()
            nextAlarmSyncer.onSignOut()
            cancelAllNotifications()
            _state.update { it.copy(signingOut = false, signedOut = true) }
        }
    }

    companion object {
        private val ALARM_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

        fun factory(
            themeStore: ThemePreferenceStore,
            sessionRepository: SessionRepository,
            cancelAllNotifications: () -> Unit,
            nextAlarmStore: NextAlarmPreferenceStore,
            nextAlarmSyncer: NextAlarmSyncer,
            livePreferencesStore: LivePreferencesStore,
            onSignOutLive: () -> Unit = {},
        ) = viewModelFactory {
            initializer {
                SettingsViewModel(
                    themeStore = themeStore,
                    sessionRepository = sessionRepository,
                    cancelAllNotifications = cancelAllNotifications,
                    nextAlarmStore = nextAlarmStore,
                    nextAlarmSyncer = nextAlarmSyncer,
                    livePreferencesStore = livePreferencesStore,
                    onSignOutLive = onSignOutLive,
                )
            }
        }
    }
}
