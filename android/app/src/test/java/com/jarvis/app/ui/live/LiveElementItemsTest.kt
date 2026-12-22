package com.jarvis.app.ui.live

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.live.LiveCallCards
import com.jarvis.app.data.model.Block
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.ConfirmationPayload
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.FormPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class LiveElementItemsTest {
    private val callStart = Instant.parse("2026-01-10T12:00:00Z")
    private val cards = LiveCallCards(startedAt = callStart, afterServerId = 10)

    private fun form(state: String? = null) =
        FormBlock(FormPayload(callbackId = "push-day-a3f1", title = "Push day", rows = emptyList()), "Push day", state)

    private fun confirm() = ConfirmationBlock(ConfirmationPayload(callbackId = "c1", body = "Turn it off?"), "Turn it off?")

    private fun message(serverId: Int, block: Block?, sentAt: Instant = callStart.plusSeconds(30), source: String? = null) =
        CachedMessage(
            localId = serverId.toLong(),
            serverId = serverId,
            clientMsgId = null,
            role = "assistant",
            text = "hello",
            createdAt = sentAt.toString(),
            sendState = "sent",
            blocks = listOfNotNull(block),
            source = source,
        )

    private fun shown(cards: LiveCallCards, vararg messages: CachedMessage) =
        liveElementItems(messages.toList(), cards, emptyMap()).map { it.serverId }

    @Test
    fun unansweredCardsFromBeforeTheCallStayOut() {
        assertEquals(listOf(12), shown(cards, message(12, form()), message(10, form()), message(9, confirm())))
    }

    @Test
    fun anOldFormThatSyncsAfterTheCallStartsStaysOut() {
        val old = message(11, form(), sentAt = callStart.minusSeconds(3_600))
        assertEquals(emptyList<Int>(), shown(cards, old))
    }

    @Test
    fun aHubClockSlightlyBehindThePhoneDoesNotHideANewCard() {
        assertEquals(listOf(11), shown(cards, message(11, confirm(), sentAt = callStart.minusSeconds(20))))
    }

    @Test
    fun nothingShowsUntilTheNewestHeldMessageIsKnown() {
        assertEquals(emptyList<Int>(), shown(cards.copy(afterServerId = null), message(11, form())))
    }

    @Test
    fun aClosedCardStaysClosed() {
        val closed = cards.copy(closedIds = setOf(11))
        assertEquals(listOf(12), shown(closed, message(12, confirm()), message(11, form())))
    }

    @Test
    fun anAnsweredCardStaysAsDoneAndNeedsNoAnswer() {
        val items = liveElementItems(
            listOf(message(13, null, source = "reminder"), message(12, form("logged")), message(11, form())),
            cards,
            emptyMap(),
        )
        assertEquals(listOf(13, 12, 11), items.map { it.serverId })
        assertTrue(items[1].isResolved)
        assertFalse(items[0].needsAnswer)
        assertFalse(items[1].needsAnswer)
        assertTrue(items[2].needsAnswer)
    }
}
