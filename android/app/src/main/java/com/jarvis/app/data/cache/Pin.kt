package com.jarvis.app.data.cache

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A pinned message, keyed by the message's `serverId` — a pin only ever names a synced message,
 * and the key is the id the hub knows it by, not the row's local one.
 *
 * It is a table of this cache rather than a column on [CachedMessage] so a wipe can drop it on its
 * own: [MessageDao.clearPins] runs inside both wipes beside the read cursor, since a rebuilt hub
 * reuses ids from 1 and a surviving pin would name some other message. [expiresAt] is null for
 * "until unpinned", otherwise epoch milliseconds. No pin time is kept: pins order by the
 * message's place in the thread, so when one was pinned is something nothing reads.
 */
@Entity(tableName = "pins")
data class Pin(
    @PrimaryKey val serverId: Int,
    val expiresAt: Long?,
) {
    /** A pin is live until the instant [expiresAt] passes; a null expiry never lapses. */
    fun isActive(now: Long): Boolean = expiresAt == null || expiresAt > now
}
