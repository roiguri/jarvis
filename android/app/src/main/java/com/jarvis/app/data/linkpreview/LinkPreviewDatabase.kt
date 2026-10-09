package com.jarvis.app.data.linkpreview

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

/** A page's preview as the phone read it, keyed by the link that was previewed. */
@Entity(tableName = "link_previews")
data class LinkPreview(
    @PrimaryKey val url: String,
    val title: String,
    val site: String,
    val imageUrl: String?,
    val fetchedAtMs: Long,
)

@Dao
interface LinkPreviewDao {
    @Query("SELECT * FROM link_previews WHERE url = :url")
    suspend fun get(url: String): LinkPreview?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(preview: LinkPreview)
}

/**
 * Its own file, apart from the chat cache: a version bump there wipes the transcript and the
 * pins with it, and a preview table has no business forcing that. Losing this one costs a
 * refetch and nothing else, so it is destructive on any version change.
 */
@Database(entities = [LinkPreview::class], version = 1, exportSchema = false)
abstract class LinkPreviewDatabase : RoomDatabase() {
    abstract fun previews(): LinkPreviewDao

    companion object {
        fun open(context: Context): LinkPreviewDatabase =
            Room.databaseBuilder(context, LinkPreviewDatabase::class.java, "link-previews.db")
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
