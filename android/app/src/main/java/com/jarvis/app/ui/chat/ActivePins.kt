package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.Pin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/** A pin with the cached message it names. */
data class PinnedMessage(val pin: Pin, val message: CachedMessage)

/**
 * [pins] joined to [messages] by hub id, newest MESSAGE first — the thread's own order (a synced
 * row's `serverId`, `docs/design/chat.md`), never the order they were pinned in, so the bar reads
 * the way the thread does and pinning an old message files it behind newer ones. A pin whose
 * message is not in [messages] is dropped — there is nothing to show for it. Lapsed pins are kept; [activePinsAt]
 * judges expiry, because only it holds the clock.
 */
internal fun joinPins(pins: List<Pin>, messages: List<CachedMessage>): List<PinnedMessage> {
    val byServerId = messages.associateBy { it.serverId }
    return pins.sortedByDescending { it.serverId }
        .mapNotNull { pin -> byServerId[pin.serverId]?.let { PinnedMessage(pin, it) } }
}

/**
 * [joined] filtered to the pins live on [nowMs]'s clock, re-emitted at the instant the next one
 * lapses rather than on a poll: after each emission this sleeps until the earliest future expiry
 * and judges again, and a fresh [joined] list restarts the wait against its own pins. Nothing is
 * scheduled while every pin is open-ended or lapsed.
 *
 * The sleep is on the coroutine clock, which on Android stops in deep sleep and never sees a
 * system clock change; each [rejudge] emission restarts the wait and reads [nowMs] afresh, which
 * is how the caller covers both.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun activePinsAt(
    joined: Flow<List<PinnedMessage>>,
    rejudge: Flow<Int>,
    nowMs: () -> Long,
): Flow<List<PinnedMessage>> =
    joined.combine(rejudge) { all, _ -> all }.flatMapLatest { all ->
        flow {
            while (true) {
                val now = nowMs()
                emit(all.filter { it.pin.isActive(now) })
                val nextExpiry = all.mapNotNull { it.pin.expiresAt }.filter { it > now }.minOrNull() ?: break
                delay(nextExpiry - now)
            }
        }
    }

/** The bar's depth chip text — `position/total` — or null when there is only one pin to show. */
internal fun pinDepthLabel(position: Int, total: Int): String? =
    if (total > 1) "$position/$total" else null

/** What the bar reads out: its place among the pins when there is more than one. */
internal fun pinBarDescription(position: Int, total: Int, text: String): String =
    if (total > 1) "Pinned message $position of $total: $text" else "Pinned message: $text"

/**
 * The pin the bar is showing, where it sits among the live pins (1-based, newest first), and the
 * hub id of the pin a step from here lands on: the next-older, wrapping from the oldest to the
 * newest. [next] is computed from the same list as the rest, so a step never reads a second,
 * differently-aged snapshot.
 */
data class ShownPin(val pinned: PinnedMessage, val position: Int, val total: Int, val next: Int)

/**
 * Which of [pins] (newest message first) the bar shows for [cursor], the hub id of the pin the
 * reader stepped to. A null [cursor] means the newest. A cursor whose pin is gone resolves to the
 * next-older pin that still exists, wrapping to the newest, so a pin lapsing or being unpinned
 * under the bar moves it to a sane neighbour without any bookkeeping of where it sat. Keyed by
 * hub id, never list index, because the list changes under it.
 */
internal fun shownPinOf(cursor: Int?, pins: List<PinnedMessage>): ShownPin? {
    if (pins.isEmpty()) return null
    val index = if (cursor == null) {
        0
    } else {
        val exact = pins.indexOfFirst { it.pin.serverId == cursor }
        if (exact >= 0) exact else pins.indexOfFirst { it.pin.serverId < cursor }.takeIf { it >= 0 } ?: 0
    }
    return ShownPin(
        pins[index], position = index + 1, total = pins.size,
        next = pins[(index + 1) % pins.size].pin.serverId,
    )
}
