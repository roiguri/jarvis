package com.jarvis.app.ui.chat.attachments

import java.io.File

/** Where another app's shared bytes land — its own bucket among the staging directories
 * ([stagedAttachmentFile]), so bytes still sitting in the cache say which path put them there. */
private const val SHARED_STREAM_CACHE_DIR = "shared_streams"

/**
 * A fresh destination for one shared stream, **in a folder of its own** so the file inside can keep
 * the sender's filename: [FileProvider][androidx.core.content.FileProvider] reports that name to
 * whatever reads the file later, and two shares of the same filename must not land on one path.
 * That is the same id-folder-plus-real-name shape [attachmentCacheFile] uses, for the same reason.
 *
 * The name goes through [safeCacheFilename] because it is untrusted text from another app heading
 * straight into a filesystem path. See [stagedAttachmentFile] for the main-thread caveat.
 */
internal fun newSharedStreamFile(cacheDir: File, displayName: String?, id: String): File =
    stagedAttachmentFile(cacheDir, SHARED_STREAM_CACHE_DIR, "$id/${safeCacheFilename(displayName, id)}")
