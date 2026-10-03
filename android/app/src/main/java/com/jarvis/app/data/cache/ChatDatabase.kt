package com.jarvis.app.data.cache

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * The local chat cache.
 *
 * ## It never migrates, and that decides its shape
 *
 * Room is the source of truth for read state and drafts — but for the transcript it is
 * a *cache*: the hub holds the history and the client re-syncs by cursor. So a schema
 * change throws the file away and re-fetches, which is exactly what
 * `fallbackToDestructiveMigration` does, on the way up and (for a rollback) down. A
 * wipe costs `last_read_id` and the seconds-wide window of a queued send not yet
 * flushed — named and accepted, not engineered around. There are no migrations here,
 * in development or after.
 *
 * ## Room needs an annotation processor, and here that is KSP, not kapt
 *
 * AGP 9 supplies Kotlin itself and rejects kapt outright ("not compatible with
 * built-in Kotlin support"), and its documented escape hatch also disables the block
 * DSL that the `compileSdk { release(37) }` config depends on — so KSP is the only
 * processor left. KSP's versioning is plain semver, decoupled from Kotlin's: there is
 * no "2.4.x", the release carrying Kotlin 2.4.0 support is 2.3.10, and searching for a
 * "2.4" prefix finds nothing and wrongly suggests Room is unusable here. It is not.
 */
// Bumped though no column changed: `blocks` rides as a JSON blob (`BlockListConverter`), and its
// own shape changed — Room's version tracks a column's TYPE, never what a blob holds, so nothing
// about that shift shows up here on its own. The bump is what forces a row cached in the old
// shape out, rather than surviving to decode with fields missing.
// Pins live in this file too, so every bump drops them along with the transcript — accepted, the
// same as the read cursor.
@Database(entities = [CachedMessage::class, ReadState::class, Pin::class], version = 8, exportSchema = false)
@TypeConverters(AttachmentListConverter::class, PendingAttachmentListConverter::class, BlockListConverter::class)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun messages(): MessageDao

    companion object {
        fun open(context: Context): ChatDatabase =
            Room.databaseBuilder(context, ChatDatabase::class.java, "chat-cache.db")
                // This one call covers both directions: it also sets the downgrade flag
                // Room's Builder exposes as a separate fallbackToDestructiveMigrationOnDowngrade
                // method. Calling that method too, after this one, resets requireMigration
                // to true and brings upgrade migrations back — so it must never be added back.
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
