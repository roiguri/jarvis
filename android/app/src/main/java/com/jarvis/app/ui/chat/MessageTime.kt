package com.jarvis.app.ui.chat

import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * `created_at` (ISO-8601, UTC) -> the time under a message, in the reader's own zone.
 *
 * **Pure, and separate from the composable, because this is the part that can be wrong.**
 * A timestamp has three independent ways to lie — the wrong zone, the wrong 12/24-hour
 * convention, and a string shape the parser did not expect — and none of them are visible
 * in a Compose preview. So the parsing and the formatting live here, where a test can hand
 * them real server strings.
 *
 * Returns **null** rather than a placeholder when there is nothing to show. A message that
 * has never reached the server has no canonical time, and inventing one ("just now") would
 * put a fact on screen that no clock agrees with.
 */
internal fun formatMessageTime(
    createdAt: String,
    is24Hour: Boolean,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String? {
    val instant = parseInstant(createdAt) ?: return null
    val pattern = if (is24Hour) "HH:mm" else "h:mm a"
    return DateTimeFormatter.ofPattern(pattern, locale)
        .withZone(zone)
        .format(instant)
}

/**
 * Lenient on the way in, on purpose.
 *
 * **Our own backend today sends the `Z` form** with microseconds
 * (`2026-07-11T22:30:27.522135Z`) — Pydantic normalises to `Z` on serialisation even though
 * the SQLite file behind it stores `+00:00`. So `Instant.parse` alone would work, *today*,
 * against *this* server.
 *
 * The other two shapes are here because M2 is when payloads we did not author start
 * arriving, and `+00:00` is what Python's own `isoformat()` produces — one agent
 * serialising a datetime by hand is all it takes. The cost of being lenient is four lines;
 * the cost of being strict is every timestamp in the thread silently going blank.
 */
internal fun parseInstant(raw: String): Instant? {
    if (raw.isBlank()) return null
    return runCatching { OffsetDateTime.parse(raw).toInstant() }
        .recoverCatching { Instant.parse(raw) }
        // No offset at all. The protocol says UTC, so read it as UTC rather than as the
        // phone's local zone — guessing local here would shift every timestamp by the
        // user's offset and look plausible while doing it.
        .recoverCatching { LocalDateTime.parse(raw).toInstant(ZoneOffset.UTC) }
        .getOrNull()
}
