package com.jarvis.app.ui.chat

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import com.jarvis.app.data.cache.CachedMessage

/**
 * Something the selection bar can dispatch to the current selection. `perform` always takes the
 * whole set of selected messages — a single selected message is the size-1 case, not a separate
 * code path, so an action added later (Share, Save, Star) never needs a per-message fork either.
 */
internal interface MessageAction {
    suspend fun perform(messages: List<CachedMessage>)
}

/**
 * The thread's own order, oldest to newest — the same key `MessageDao.all()` orders by
 * (`docs/design/chat.md`): a synced message by its `serverId`, ascending; an unsent one (no
 * `serverId` yet) sorts after every synced one, tiebroken by `localId`. `createdAt` is NOT this
 * key — it is minute-granularity in this app's seed data and in practice, so two messages a
 * human sent seconds apart can tie on it, and a tie falls back to whatever order the caller
 * happened to pass them in (selection order) rather than the thread's.
 */
private val THREAD_ORDER: Comparator<CachedMessage> =
    compareBy<CachedMessage> { it.serverId == null }.thenBy { it.serverId }.thenBy { it.localId }

/**
 * The plain-text export of a selection, in the order the thread reads: a single message is its
 * own [CachedMessage.text] unmodified — pristine markdown you can paste straight back in, with
 * no separator or sender label to strip — because a lone message is never a "conversation" to
 * label. Multiple messages join in [THREAD_ORDER], one blank line apart, with no sender label
 * either: a mixed selection reads only as the messages themselves, never as "You:" / "Jarvis:"
 * turns.
 */
internal fun joinForExport(messages: List<CachedMessage>): String {
    if (messages.size == 1) return messages.single().text
    return messages.sortedWith(THREAD_ORDER).joinToString(separator = "\n\n") { it.text }
}

/**
 * Copies the selection's export to the system clipboard — the same [Clipboard]/[ClipEntry]
 * pattern `CodeCopyButton` (`ui/richtext/RichText.kt`) already uses for a single code block.
 */
internal class CopyAction(private val clipboard: Clipboard) : MessageAction {
    override suspend fun perform(messages: List<CachedMessage>) {
        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(MESSAGE_CLIP_LABEL, joinForExport(messages))))
    }
}

private const val MESSAGE_CLIP_LABEL = "message"

/**
 * Hands the selection's export to the system share sheet — the same [joinForExport] [CopyAction]
 * uses, so single or multi needs no separate join logic here either. `createChooser` rather than
 * a bare `startActivity`: without it, the OS remembers whatever app answered *this* intent shape
 * last time as the default, silently skipping the picker on every later share.
 */
internal class ShareAction(private val context: Context) : MessageAction {
    override suspend fun perform(messages: List<CachedMessage>) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, joinForExport(messages))
        }
        context.startActivity(Intent.createChooser(sendIntent, null))
    }
}
