package com.jarvis.app.data.live

import android.os.ParcelUuid
import androidx.core.telecom.CallEndpointCompat
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveAudioOptionsTest {

    private fun endpoint(name: String, type: Int) =
        CallEndpointCompat(name, type, ParcelUuid(UUID.randomUUID()))

    @Test
    fun headsetFirstAndCurrentSelected() {
        val earpiece = endpoint("Earpiece", CallEndpointCompat.TYPE_EARPIECE)
        val speaker = endpoint("Speaker", CallEndpointCompat.TYPE_SPEAKER)
        val buds = endpoint("Pixel Buds", CallEndpointCompat.TYPE_BLUETOOTH)

        val options = LiveSessionController.audioOptionsOf(speaker, listOf(earpiece, speaker, buds))

        assertEquals(listOf("Pixel Buds", "Speaker", "Phone"), options.map { it.label })
        assertEquals(listOf(false, true, false), options.map { it.selected })
        assertEquals(LiveAudioRoute.BLUETOOTH, options.first().route)
    }

    @Test
    fun noHeadsetShowsDisabledBluetoothRowAndWiredReadsAsEarpiece() {
        val wired = endpoint("Wired", CallEndpointCompat.TYPE_WIRED_HEADSET)
        val speaker = endpoint("Speaker", CallEndpointCompat.TYPE_SPEAKER)

        val options = LiveSessionController.audioOptionsOf(wired, listOf(wired, speaker))

        assertEquals(listOf("Bluetooth", "Speaker", "Wired headset"), options.map { it.label })
        assertEquals(listOf(false, true, true), options.map { it.enabled })
        assertEquals(LiveAudioRoute.EARPIECE, options.last().route)
    }
}
