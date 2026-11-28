package com.jarvis.app

import org.junit.Assert.assertTrue
import org.junit.Test

class ContractVersionBuildConfigTest {
    @Test
    fun `contract version is baked in as a 16-char hex hash`() {
        // Gradle reads docs/contracts/client_contract_version.txt into this field at build time.
        // If that wiring ever breaks the field lands empty, and the runtime
        // staleness check would then silently never match — so pin that it holds
        // exactly what scripts/export_contract.py writes: 16 lowercase-hex chars.
        assertTrue(
            "CONTRACT_VERSION was '${BuildConfig.CONTRACT_VERSION}'",
            BuildConfig.CONTRACT_VERSION.matches(Regex("[0-9a-f]{16}")),
        )
    }
}
