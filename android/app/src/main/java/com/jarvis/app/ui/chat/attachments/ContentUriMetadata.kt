package com.jarvis.app.ui.chat.attachments

import android.content.ContentResolver
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns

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
