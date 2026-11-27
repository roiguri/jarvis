package com.jarvis.app.data.connect

import com.jarvis.app.BuildConfig
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Watches whether the hub is serving a different wire contract than this build was compiled
 * against. [BuildConfig.CONTRACT_VERSION] is the hash of the contract this APK was built from
 * (baked in by Gradle); the hub reports its own on `/v1/health`. A hash has no order, so the only
 * question is equal vs. not — there is no "newer", and therefore no compatibility ramp to write
 * (architecture §7c). The chat screen reads [updateRequired] to block sending and tapping into a
 * contract it may no longer parse.
 *
 * The same call also answers a second, unrelated question — not "can this build parse the hub"
 * but "is this even the hub I was talking to" — by comparing [HealthResponse.historyEpoch]
 * against the epoch [HistoryEpochStore] has for the last sync. [check] only *reports* that as a
 * [RebuildVerdict]; it never resets anything itself, because the cache it would have to reset
 * lives outside this class (see that type's own doc for why the order after that matters).
 */
class ContractGuard(
    private val healthApi: HealthApi,
    private val session: SessionRepository,
    private val historyEpochStore: HistoryEpochStore,
    private val builtContractVersion: String = BuildConfig.CONTRACT_VERSION,
) {
    private val _updateRequired = MutableStateFlow(false)
    val updateRequired: StateFlow<Boolean> = _updateRequired.asStateFlow()

    /**
     * Re-read the hub's contract version and history epoch, and update [updateRequired]. Only a
     * successful health answer is a verdict: an unreachable hub or a non-hub reply leaves
     * [updateRequired] exactly as it was and reports [RebuildVerdict.NoRebuild] — a dropped
     * connection never raises "Update the app" or a resync on its own.
     */
    suspend fun check(): RebuildVerdict {
        val active = session.currentSession() ?: return RebuildVerdict.NoRebuild
        val health = (healthApi.check(active.connection.baseUrl) as? ConnectResult.Ok)?.health
            ?: return RebuildVerdict.NoRebuild
        _updateRequired.value = health.contractVersion != builtContractVersion

        val syncedEpoch = historyEpochStore.epoch()
        return when {
            // Nothing synced yet: whatever cache exists was never synced against a DIFFERENT
            // hub, so there is nothing to reset — this hub is simply adopted as the one we know.
            syncedEpoch == null -> {
                historyEpochStore.store(health.historyEpoch)
                RebuildVerdict.NoRebuild
            }
            syncedEpoch == health.historyEpoch -> RebuildVerdict.NoRebuild
            else -> RebuildVerdict.Rebuilt(health.historyEpoch)
        }
    }

    /** Persists a [RebuildVerdict.Rebuilt.newEpoch] — see that class's own doc for why this must
     * only be called once the cache reset it demands has already completed. */
    suspend fun confirmRebuild(newEpoch: String) {
        historyEpochStore.store(newEpoch)
    }
}

/** What one [ContractGuard.check] found about the hub's identity, as opposed to its contract. */
sealed interface RebuildVerdict {
    /** Same hub as last synced — or nothing yet to compare against. Nothing to do. */
    data object NoRebuild : RebuildVerdict

    /**
     * The hub's history epoch no longer matches the one this device last synced against: the
     * hub was rebuilt underneath the cache (ids reused from 1), so any cached row could be a
     * ghost of a message that never happened on this hub. [newEpoch] is deliberately NOT
     * persisted by [ContractGuard.check] itself — the caller must reset its cache first and only
     * then call [ContractGuard.confirmRebuild], so a crash between the two is read back on the
     * next launch as "still on the old epoch" (and re-detected) rather than as "already
     * resynced" against a cache that was, in fact, never cleared.
     */
    data class Rebuilt(val newEpoch: String) : RebuildVerdict
}
