package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.Pin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The pin list the bar, the row mark and the Pin action read, and the depth chip's wording. */
@OptIn(ExperimentalCoroutinesApi::class)
class ActivePinsTest {

    private fun message(serverId: Int) = CachedMessage(
        localId = serverId.toLong(), serverId = serverId, clientMsgId = null, role = "assistant",
        text = "m$serverId", createdAt = "2026-10-02T10:00:00Z", sendState = "SENT",
    )

    private fun pinned(serverId: Int, expiresAt: Long?) =
        PinnedMessage(Pin(serverId, expiresAt), message(serverId))

    @Test
    fun `join orders by thread position newest first, and drops a pin with no cached message`() {
        val pins = listOf(Pin(3, null), Pin(1, null), Pin(2, null), Pin(9, null))
        val joined = joinPins(pins, listOf(message(1), message(2), message(3)))

        assertEquals(listOf(3, 2, 1), joined.map { it.pin.serverId })
    }

    @Test
    fun `a pin drops at its expiry instant and not before`() = runTest {
        val source = MutableStateFlow(listOf(pinned(1, 1_000), pinned(2, null)))
        val seen = mutableListOf<Pair<Long, List<Int>>>()
        activePinsAt(source, MutableStateFlow(0)) { currentTime }
            .onEach { seen += currentTime to it.map { p -> p.pin.serverId } }
            .launchIn(backgroundScope)

        advanceTimeBy(999)
        assertEquals(listOf(0L to listOf(1, 2)), seen)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(0L to listOf(1, 2), 1_000L to listOf(2)), seen)
    }

    @Test
    fun `a wall-clock expiry that passed while the coroutine clock stood still drops on the re-judge`() = runTest {
        var wallNow = 0L
        val rejudge = MutableStateFlow(0)
        val seen = mutableListOf<List<Int>>()
        activePinsAt(MutableStateFlow(listOf(pinned(1, 1_000), pinned(2, null))), rejudge) { wallNow }
            .onEach { seen += it.map { p -> p.pin.serverId } }
            .launchIn(backgroundScope)
        runCurrent()
        assertEquals(listOf(listOf(1, 2)), seen)

        // The phone slept: the wall clock is past the expiry, the coroutine clock has not moved.
        wallNow = 5_000
        rejudge.value++
        runCurrent()

        assertEquals(0L, currentTime)
        assertEquals(listOf(listOf(1, 2), listOf(2)), seen)
    }

    @Test
    fun `an already lapsed pin never appears and nothing is scheduled for open-ended ones`() = runTest {
        val seen = mutableListOf<List<Int>>()
        activePinsAt(MutableStateFlow(listOf(pinned(1, 500), pinned(2, null))), MutableStateFlow(0)) { 600 }
            .onEach { seen += it.map { p -> p.pin.serverId } }
            .launchIn(backgroundScope)

        advanceTimeBy(1_000_000)
        assertEquals(listOf(listOf(2)), seen)
    }

    @Test
    fun `the depth chip appears only past one pin`() {
        assertNull(pinDepthLabel(1, 1))
        assertEquals("1/3", pinDepthLabel(1, 3))
    }

    @Test
    fun `the bar reads out its place only when there is one`() {
        assertEquals("Pinned message: hello", pinBarDescription(1, 1, "hello"))
        assertEquals("Pinned message 1 of 3: hello", pinBarDescription(1, 3, "hello"))
    }

    private fun ids(vararg id: Int) = id.map { pinned(it, null) }

    private fun shown(cursor: Int?, vararg id: Int) = shownPinOf(cursor, ids(*id))?.pinned?.pin?.serverId

    @Test
    fun `a fresh cursor shows the newest, and no pins shows nothing`() {
        assertEquals(9, shown(null, 9, 5, 2))
        assertNull(shownPinOf(null, emptyList()))
        assertNull(shownPinOf(5, emptyList()))
    }

    @Test
    fun `the chip position is the shown pin's place, newest first`() {
        val pins = ids(9, 5, 2)
        assertEquals(2, shownPinOf(5, pins)?.position)
        assertEquals(3, shownPinOf(5, pins)?.total)
        assertEquals("2/3", pinDepthLabel(2, 3))
    }

    @Test
    fun `the next cursor is the next older pin and wraps from the oldest to the newest`() {
        val pins = ids(9, 5, 2)
        assertEquals(5, shownPinOf(null, pins)!!.next)
        assertEquals(2, shownPinOf(5, pins)!!.next)
        assertEquals(9, shownPinOf(2, pins)!!.next)
    }

    @Test
    fun `a single pin steps to itself`() {
        assertEquals(4, shownPinOf(null, ids(4))!!.next)
    }

    @Test
    fun `no pins has nothing to step from`() {
        assertNull(shownPinOf(null, emptyList()))
    }

    @Test
    fun `a vanished shown pin moves to the next older, wraps to the newest, and empties`() {
        assertEquals(2, shown(5, 9, 2))
        assertEquals(9, shown(1, 9, 5))
        assertEquals(9, shown(10, 9, 5))
        assertNull(shown(5))
    }
}
