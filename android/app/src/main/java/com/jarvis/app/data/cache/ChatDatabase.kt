package com.jarvis.app.data.cache

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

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
@Database(entities = [CachedMessage::class, ReadState::class], version = 2, exportSchema = false)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun messages(): MessageDao

    companion object {
        fun open(context: Context): ChatDatabase =
            Room.databaseBuilder(context, ChatDatabase::class.java, "chat-cache.db")
                .fallbackToDestructiveMigration(dropAllTables = true)
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                .build()
    }
}
