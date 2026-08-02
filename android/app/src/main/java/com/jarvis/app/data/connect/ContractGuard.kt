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
 */
class ContractGuard(
    private val healthApi: HealthApi,
    private val session: SessionRepository,
    private val builtContractVersion: String = BuildConfig.CONTRACT_VERSION,
) {
    private val _updateRequired = MutableStateFlow(false)
    val updateRequired: StateFlow<Boolean> = _updateRequired.asStateFlow()

    /**
     * Re-read the hub's contract version and update [updateRequired]. Only a successful health
     * answer is a verdict: an unreachable hub or a non-hub reply leaves the flag exactly as it was,
     * so a dropped connection never raises "Update the app" on its own.
     */
    suspend fun check() {
        val active = session.currentSession() ?: return
        val health = (healthApi.check(active.connection.baseUrl) as? ConnectResult.Ok)?.health ?: return
        _updateRequired.value = health.contractVersion != builtContractVersion
    }
}
