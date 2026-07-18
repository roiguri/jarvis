package com.jarvis.app.data.cache

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * The read cursor: how far down the thread the user has actually read.
 *
 * One row, always id 0 — a single scalar, [lastReadId]. It is a table rather than a DataStore
 * so the unread COUNT can be one SQL query over [CachedMessage] that Room re-runs whenever
 * EITHER table changes; that is what makes the jump-FAB's count live. The cursor is written
 * monotonically (a stale mark never rewinds it) and dropped on a wipe — see [MessageDao] and
 * [RoomMessageCache].
 */
@Entity(tableName = "read_state")
data class ReadState(
    @PrimaryKey val id: Int = 0,
    val lastReadId: Int,
)
