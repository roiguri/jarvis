package com.jarvis.app.data.live

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.ui.chat.parseInstant
import java.time.Instant

/**
 * Which cards belong to the current call, and what the user has already done with them.
 *
 * Held by [LiveSessionController] rather than the Live screen, because the call outlives the
 * screen: leaving and returning must not bring back a closed card or point at one twice.
 */
data class LiveCallCards(
    val startedAt: Instant = Instant.MAX,
    /** The newest message held when the call started. Null until it has been read. */
    val afterServerId: Int? = null,
    val closedIds: Set<Int> = emptySet(),
    val pointedIds: Set<Int> = emptySet(),
) {
    /**
     * A form never expires, so being unanswered says nothing about which call it came from. The id
     * alone is not enough either: a call can start while older messages are still syncing, and those
     * land above [afterServerId]. [CLOCK_SLACK_S] is there because the hub stamps the time, not us.
     */
    fun belongsToCall(message: CachedMessage): Boolean {
        val serverId = message.serverId ?: return false
        val after = afterServerId ?: return false
        if (serverId <= after) return false
        val sentAt = parseInstant(message.createdAt) ?: return true
        return sentAt >= startedAt.minusSeconds(CLOCK_SLACK_S)
    }

    private companion object {
        const val CLOCK_SLACK_S = 120L
    }
}
