package com.jarvis.app

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreshLaunchTest {

    @Test
    fun `a first launch reads its intent`() {
        assertTrue(isFreshLaunch(restored = false, intentFlags = Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @Test
    fun `an activity rebuilt after its process died does not read it again`() {
        assertFalse(isFreshLaunch(restored = true, intentFlags = Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @Test
    fun `a relaunch from recents does not read it again`() {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY
        assertFalse(isFreshLaunch(restored = false, intentFlags = flags))
    }
}
