package com.jarvis.app.ui.chat.attachments

import android.content.ContentResolver
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.time.Instant

/**
 * The column lookup [queryDisplayName] runs, pulled out on its own so it is testable against a
 * plain [android.database.MatrixCursor] rather than standing up a whole `ContentProvider` just to
 * resolve one query.
 */
internal fun readDisplayName(cursor: Cursor): String? {
    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
    return if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
}

/**
 * The picked image's real filename, when the provider behind [uri] names one — not every
 * provider populates `DISPLAY_NAME` (the same "an uploader may omit it" the hub's own `filename`
 * already tolerates), so this degrades to null rather than a guess.
 */
internal fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? =
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use(::readDisplayName)

/** The column lookup [queryFileSize] runs, pulled out for the same [MatrixCursor][android.database.MatrixCursor]
 * testability [readDisplayName] gets. A missing column or a null value both read as unknown,
 * never a guessed size. */
internal fun readFileSize(cursor: Cursor): Long? {
    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
    return if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getLong(index) else null
}

/**
 * The picked attachment's byte count, when the provider behind [uri] reports one — not every
 * provider populates `SIZE` any more reliably than `DISPLAY_NAME` does. Null degrades to
 * skipping the send FAB's own size pre-check for that pick (`oversizedPick`); the hub's own
 * cap still catches it.
 */
internal fun queryFileSize(resolver: ContentResolver, uri: Uri): Long? =
    resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use(::readFileSize)

/**
 * The column lookup [queryLastModified] runs, pulled out for the same testability [readFileSize]
 * gets. A missing column reads as unknown, and so does a reported `0` — `DocumentsContract`
 * defines that value as "unknown" for this column, not the epoch, so treating it as a real
 * timestamp would render every such document as decades old.
 */
internal fun readLastModified(cursor: Cursor): Instant? {
    val index = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
    if (index < 0 || !cursor.moveToFirst() || cursor.isNull(index)) return null
    return cursor.getLong(index).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
}

/**
 * A picked document's own last-modified time, when its provider reports one via
 * `DocumentsContract.Document.COLUMN_LAST_MODIFIED` — not every SAF provider populates it any
 * more reliably than `DISPLAY_NAME`/`SIZE` do. Null degrades to the document chip omitting its
 * date rather than guessing at one: the moment a file was picked is never the same fact as the
 * moment it was last modified, so there is no honest substitute to fall back to here.
 */
internal fun queryLastModified(resolver: ContentResolver, uri: Uri): Instant? =
    resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)
        ?.use(::readLastModified)

/**
 * Keeps a picked URI's read grant alive past the picking activity's own task — the Photo Picker
 * otherwise only grants this app read access for as long as that task is alive, and a queued send
 * can outlive it (a retry after the app has been killed and relaunched). Best-effort: not every
 * provider supports a persistable grant, and a pick that cannot be persisted is no worse off than
 * before this call existed.
 */
internal fun persistReadPermission(resolver: ContentResolver, uri: Uri) {
    runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
}
