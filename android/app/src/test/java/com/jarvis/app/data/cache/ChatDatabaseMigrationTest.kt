package com.jarvis.app.data.cache

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The gap `MessageCacheTest` cannot see: it only ever opens `Room.inMemoryDatabaseBuilder()`,
 * which never touches disk, so it cannot exercise what happens when [ChatDatabase.open] finds
 * a FILE a previous version actually left behind, at an older schema version. That is the one
 * path where Room's migration machinery gets involved at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatDatabaseMigrationTest {

    @Test
    fun `opening over a file at an older schema version wipes and rebuilds, never crashes`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("chat-cache.db")
        dbFile.parentFile?.mkdirs()

        // Hand-write the schema version 2 actually left on disk — before the `attachments`
        // column existed — rather than asking Room for it, because the point is a file Room
        // itself did not just create in this test.
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { old ->
            old.execSQL(
                "CREATE TABLE messages (" +
                    "localId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "serverId INTEGER, clientMsgId TEXT, role TEXT NOT NULL, " +
                    "text TEXT NOT NULL, createdAt TEXT NOT NULL, sendState TEXT NOT NULL)",
            )
            old.execSQL("CREATE UNIQUE INDEX index_messages_serverId ON messages (serverId)")
            old.execSQL("CREATE UNIQUE INDEX index_messages_clientMsgId ON messages (clientMsgId)")
            old.execSQL(
                "CREATE TABLE read_state (id INTEGER PRIMARY KEY NOT NULL, lastReadId INTEGER NOT NULL)",
            )
            old.execSQL(
                "INSERT INTO messages (serverId, clientMsgId, role, text, createdAt, sendState) " +
                    "VALUES (1, NULL, 'assistant', 'a message a v2 client cached', " +
                    "'2026-01-01T00:00:00Z', 'SENT')",
            )
            old.version = 2
        }

        // The real factory, over the real file: reaching this line without an
        // IllegalStateException IS the fix, and the one thing an in-memory database can
        // never test.
        val db = ChatDatabase.open(context)
        try {
            assertEquals(
                "a wipe drops the v2 row rather than carrying it into the v3 shape",
                0,
                db.messages().count(),
            )

            // Not just empty — genuinely rebuilt to v3 and usable, not a half-open handle.
            db.messages().markRead(3)
            assertEquals(3, db.messages().lastReadId())
        } finally {
            db.close()
        }
    }
}
