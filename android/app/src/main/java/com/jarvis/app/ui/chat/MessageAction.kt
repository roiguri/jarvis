package com.jarvis.app.ui.chat

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import com.jarvis.app.data.attachments.AttachmentSaveOutcome
import com.jarvis.app.data.attachments.AttachmentSaver
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.chat.attachments.AttachmentCellKind
import com.jarvis.app.ui.chat.attachments.CoilCacheReader
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import com.jarvis.app.ui.chat.attachments.attachmentDiskCacheKey
import com.jarvis.app.ui.chat.attachments.attachmentFileProviderUri
import com.jarvis.app.ui.chat.attachments.attachmentUrl
import com.jarvis.app.ui.chat.attachments.cellKindFor
import com.jarvis.app.ui.chat.attachments.materializeAttachmentImage
import com.jarvis.app.ui.richtext.LABEL_AND_URL
import com.jarvis.app.ui.richtext.parseAndCache
import com.jarvis.app.ui.richtext.plainTextOfBlocks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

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
 * own [CachedMessage.text] sanitized (see [sanitizedText]) — a plain-text paste, not the raw
 * markdown source, per the decision that Copy and Share never offer a markdown option. No
 * separator or sender label on a lone message, because a lone message is never a "conversation"
 * to label. Multiple messages sanitize the same way, then join in [THREAD_ORDER], one blank
 * line apart, with no sender label either: a mixed selection reads only as the messages
 * themselves, never as "You:" / "Jarvis:" turns. A message that sanitizes to nothing — a photo
 * with no caption, chief among them — contributes NOTHING to the join, not an empty entry: a
 * blank entry would still cost a `"\n\n"` on either side of it, leaving a stray blank line (or a
 * leading/trailing one) in an export that has nothing there to separate.
 */
internal fun joinForExport(messages: List<CachedMessage>): String {
    if (messages.size == 1) return sanitizedText(messages.single())
    return messages.sortedWith(THREAD_ORDER)
        .map { sanitizedText(it) }
        .filter { it.isNotBlank() }
        .joinToString(separator = "\n\n")
}

/**
 * Every attachment in the selection, in the same [THREAD_ORDER] [joinForExport] reads — so a
 * mixed selection's Share intent lists its streams in the order the thread shows them, matching
 * the text they ride alongside. Only [CachedMessage.attachments] (the hub's own, synced copy);
 * a still-queued message's local [CachedMessage.pendingAttachments] isn't uploaded yet and has
 * nothing at a `content://` URI another app could be handed.
 */
internal fun selectionAttachments(messages: List<CachedMessage>): List<Attachment> =
    messages.sortedWith(THREAD_ORDER).flatMap { it.attachments }

/**
 * Whether EVERY selected message contributes something a text destination could actually
 * receive — what disables Copy (the clipboard is a text destination). Decided with the user:
 * copying a text message selected together with an uncaptioned photo used to copy just the text,
 * silently dropping the message the photo was in — the same silent-loss failure the rest of this
 * slice exists to remove, just never applied to Copy before. So this is an ALL, not an ANY: one
 * message with nothing to contribute (an uncaptioned photo, chief among them) disables Copy for
 * the WHOLE selection, exactly the way one unresolvable attachment refuses the whole Share
 * ([ShareAction]'s own KDoc) rather than silently going ahead with less than was selected. An
 * empty selection has nothing to contribute either, so [messages] must be non-empty too. Each
 * message's own contribution reads through [sanitizedText] — the same reduction [joinForExport]
 * joins, never a separate check — so a caption counts exactly as much as a plain text message
 * does.
 *
 * **Deliberately NOT the same predicate as [selectionIsShareCoherent] (below), and the two must
 * stay separate**: a captioned photo plus a separate text message is DISABLED for Share (the
 * `EXTRA_TEXT` would misattribute the text as the photo's own caption) but ENABLED for Copy (the
 * clipboard asserts no such attribution — both messages simply have text, and this only cares
 * that each one does). Collapsing the two into one shared rule would either wrongly disable that
 * Copy or wrongly enable that Share.
 */
internal fun selectionCarriesText(messages: List<CachedMessage>): Boolean =
    messages.isNotEmpty() && messages.all { sanitizedText(it).isNotBlank() }

/**
 * Whether the selection has anything [SaveAction] could write — decided with the user as the TRUE
 * mirror of [selectionCarriesText]: both are an ALL, not an ANY. Copy's join needs EVERY message to
 * contribute text, or the one that doesn't is silently dropped from the export; Save needs EVERY
 * message to contribute an attachment, or that message is silently dropped instead, since Save has
 * nowhere to put a message's text. An ANY ("something in the selection is savable") reads like the
 * same rule but is weaker: it would let a text-only message ride along in the selection and vanish
 * from what actually lands on disk, without a trace — the same silent loss removed from Copy,
 * reappearing on Save's own axis.
 *
 * A captioned photo still counts as savable, and its caption is still dropped: the question this
 * asks is whether the MESSAGE is represented in what lands on disk, and a captioned photo arrives
 * as the photo, where a text-only message would be wholly absent. A mixed selection (any text-only
 * message riding alongside an attachment one) is disabled for Save — Copy takes the text, Save
 * takes the attachments, and Share is the one action left that carries both.
 *
 * [messages] must be non-empty, the same reasoning [selectionCarriesText] gives — an empty
 * selection has nothing to contribute either way. Every message's own contribution reads through
 * [CachedMessage.attachments] directly, never [selectionAttachments]: that flatten answers "what
 * gets saved", a different question from "is every message represented", and collapsing the two
 * would lose exactly the message-by-message check this rule needs.
 */
internal fun selectionHasAttachments(messages: List<CachedMessage>): Boolean =
    messages.isNotEmpty() && messages.all { it.attachments.isNotEmpty() }

/**
 * Whether the selection's mix of media and text-only messages is coherent enough for Share to
 * send truthfully — decided with the user: an `ACTION_SEND_MULTIPLE` receiver conventionally
 * reads `EXTRA_TEXT` as the caption FOR the media it rode in with, so a SEPARATE text-only
 * message selected alongside a photo would arrive claiming to describe it, which it never did.
 * A "text-only" message is one with no [CachedMessage.attachments] at all, regardless of what
 * its own text says; a media message's OWN caption travels with it and is exactly the one case
 * where text riding alongside media is true, so it never counts against this. Enabled whenever
 * the selection is entirely one kind: all text-only (nothing to misattribute — Share sends plain
 * text, same as always), or all media (any count, each with or without its own caption);
 * disabled only when the selection holds both kinds at once. Independent of, and checked
 * alongside, whether every attachment is actually resolvable ([selectionAttachmentsPresent]) —
 * a selection can be coherent and still unshareable, or resolvable and still incoherent. See
 * [selectionCarriesText]'s own KDoc for why this is a DIFFERENT rule from Copy's, on purpose.
 */
internal fun selectionIsShareCoherent(messages: List<CachedMessage>): Boolean {
    val hasMedia = messages.any { it.attachments.isNotEmpty() }
    val hasTextOnly = messages.any { it.attachments.isEmpty() }
    return !hasMedia || !hasTextOnly
}

/**
 * [message]'s own markdown, reduced to plain text via the same parsed block model
 * `RichText` (`ui/richtext/RichText.kt`) renders from — never a parallel regex stripper, so
 * this can never drift from what the message actually rendered as on screen. [parseAndCache]
 * over a bare `parseMessageBlocks` call: a selected message was necessarily on screen to be
 * long-pressed, so its blocks are very likely already in the shared cache `RichText` populated
 * when it first rendered — this reads that entry instead of re-parsing. [LABEL_AND_URL] is what
 * makes this an *export's* reduction and not the notification body's own `markdownToPlainText`
 * default: a link keeps both its display text and its destination, because a plain-text paste
 * has no underline left to carry the URL.
 */
private fun sanitizedText(message: CachedMessage): String =
    plainTextOfBlocks(parseAndCache(message.localId, message.text), LABEL_AND_URL)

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

/** What [ShareAction] hands the share sheet for one attachment: a `content://` URI another app
 * can actually read, and the MIME type to advertise it under. */
internal data class ShareableAttachment(val uri: Uri, val mimeType: String)

/**
 * Whether every attachment in the selection COULD be shared without a fetch — decided with the
 * user: **Share never fetches, and never copies just to answer this question either** ("I'd
 * rather wait for share than download on every selection") — so this is a read-only lookup, on
 * both caches it checks, never a trigger to write anything. [ensureAttachmentLocal] is the
 * function that actually copies, and [ShareAction] is the only caller of it, once the user has
 * tapped Share — a selection is never materialised just by being looked at, however many times
 * `messages`' identity changes while it's held (Paging reloading on every inbound message, say).
 *
 * Reads the SAME cache [com.jarvis.app.ui.chat.attachments.FileAttachmentCell] and
 * [com.jarvis.app.data.audio.AudioPlaybackController] already read and write
 * ([attachmentCacheFile], keyed the same way) — a file chip only lands there once its own
 * download button has been tapped, and a voice note lands there the first time it plays (or at
 * upload time for one this device sent), so "present" here means exactly what those two surfaces
 * already call "downloaded". **An image not yet in that cache still counts as present when its
 * bytes are sitting in Coil's own image cache** — [CoilCacheReader.contains] checks for an entry
 * under the exact key, built from [baseUrl], every inline surface already requested this same
 * attachment under, without opening it for anything more than that check. [baseUrl] null (no
 * active session) makes every image attachment read as absent, the same as any other attachment
 * this device was never connected to a hub to fetch.
 *
 * Runs entirely off the main thread: [cacheDir] is deferred because reading it can create the
 * directory on first touch (a disk write), and both [File.exists] and
 * [CoilCacheReader.contains]'s own lookup are disk I/O — the same reasoning
 * [com.jarvis.app.data.audio.AudioPlaybackController] and `FileAttachmentCell.resolveDestination`
 * already follow. A text-only selection (no attachments at all) is vacuously present — Share was
 * never gated on bytes before this rule and a caption-only message still isn't.
 */
internal suspend fun selectionAttachmentsPresent(
    cacheDir: () -> File,
    baseUrl: String?,
    coilCache: CoilCacheReader,
    messages: List<CachedMessage>,
): Boolean = withContext(Dispatchers.IO) {
    val root = cacheDir()
    selectionAttachments(messages).all { attachmentResolvable(root, baseUrl, coilCache, it) }
}

/**
 * Whether [attachment] could be shared without a fetch — already on disk, or, for an image with
 * [baseUrl] known, present under its own key in Coil's cache. Never writes anything: pairs with
 * [ensureAttachmentLocal] (same file), which answers the same "is it there" question but actually
 * copies when the answer would otherwise be no — that pairing is what lets
 * [selectionAttachmentsPresent] and [ShareAction] agree on what "present" means without the
 * enablement check ever doing the tap's own work.
 */
private fun attachmentResolvable(root: File, baseUrl: String?, coilCache: CoilCacheReader, attachment: Attachment): Boolean {
    val destination = attachmentCacheFile(root, attachment)
    if (destination.exists()) return true
    if (baseUrl == null || cellKindFor(attachment) != AttachmentCellKind.IMAGE) return false
    return coilCache.contains(attachmentDiskCacheKey(attachmentUrl(baseUrl, attachment.id)))
}

/**
 * [attachment]'s own cache path, made to exist there when it can be: already on disk, or — for
 * an image, when [baseUrl] is known — copied out of Coil's cache by [materializeAttachmentImage].
 * Called ONLY from [ShareAction.perform], once the user has actually chosen to share —
 * [attachmentResolvable] answers the same question for [selectionAttachmentsPresent]'s own
 * enablement check without ever writing anything, which is the entire reason the two are separate
 * functions rather than one that always copies. A non-image attachment, or an image with
 * [baseUrl] null, is left exactly as [attachmentCacheFile] finds it — nothing here has ever
 * fetched a non-image kind's bytes, and never starts now.
 */
private fun ensureAttachmentLocal(root: File, baseUrl: String?, coilCache: CoilCacheReader, attachment: Attachment): File {
    val destination = attachmentCacheFile(root, attachment)
    if (!destination.exists() && baseUrl != null && cellKindFor(attachment) == AttachmentCellKind.IMAGE) {
        materializeAttachmentImage(destination, coilCache, attachmentUrl(baseUrl, attachment.id))
    }
    return destination
}

/**
 * Turns one already-local attachment into something [ShareAction] can hand another app —
 * [attachment]'s bytes at their cache path, resolved to a `FileProvider` URI. Never fetches:
 * [selectionAttachmentsPresent] is what [ShareAction] trusts to have confirmed [destination]
 * exists before this ever runs; this only turns "on disk" into "handable to another app". Assumed
 * to already be off the main thread — [attachmentFileProviderUri]'s canonicalisation is a disk
 * read, the same reasoning [selectionAttachmentsPresent] itself follows.
 */
internal fun resolveLocalAttachment(context: Context, destination: File, attachment: Attachment): ShareableAttachment? {
    if (!destination.exists()) return null
    return ShareableAttachment(uri = attachmentFileProviderUri(context, destination), mimeType = attachment.mimeType)
}

/** The [ClipData] label Share's own clip carries — cosmetic (a share target may briefly show
 * it), never read by this app; [MESSAGE_CLIP_LABEL] is Copy's own, unrelated one. */
private const val SHARE_CLIP_LABEL = "shared attachment"

/**
 * The intent [ShareAction] hands the system chooser, built from what a selection actually
 * resolved to — no [Context] involved, so this is the piece of Share's kind-awareness a plain
 * JVM test can pin directly, the same way `viewFileIntent`
 * (`ui/chat/attachments/AttachmentFileCache.kt`) is tested apart from whatever calls
 * `startActivity`:
 * - **No attachments** — `ACTION_SEND`, `text/plain`, unchanged from before Share went
 *   kind-aware.
 * - **One attachment, no text** — plain `ACTION_SEND` with that one stream (decided with the
 *   user: some share targets handle the single form better than `_MULTIPLE`).
 * - **Everything else with at least one attachment** (several attachments, or one attachment
 *   riding a caption, or a mixed text+photo selection) — `ACTION_SEND_MULTIPLE` carrying every
 *   stream plus [text] as `EXTRA_TEXT` when it isn't blank.
 *
 * **Every branch that carries a stream also sets [Intent.setClipData]**, one [ClipData.Item] per
 * attachment — device-found: [Intent.FLAG_GRANT_READ_URI_PERMISSION] grants read access against
 * the intent's `data`/`ClipData`, never against its extras, so a `content://` URI sitting only in
 * `EXTRA_STREAM` (which is exactly what this used to do) reaches the receiver with no permission
 * to open it — the receiver then falls back to whatever it CAN read (`EXTRA_TEXT`, or nothing),
 * which is why a 3-attachment share used to silently deliver text only. `EXTRA_STREAM` is kept
 * alongside ClipData regardless — receivers read the extra; ClipData is what carries the grant.
 * The single-attachment branch never relied on this bug (the framework can migrate a lone
 * `EXTRA_STREAM` into `ClipData` on its own), but sets it explicitly too rather than leaning on
 * that migration — one rule for every branch that carries a stream is easier to keep true than
 * one branch that happens to work by a framework behaviour this code does not control.
 */
internal fun shareIntent(attachments: List<ShareableAttachment>, text: String): Intent {
    if (attachments.isEmpty()) {
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
    }
    if (attachments.size == 1 && text.isBlank()) {
        val attachment = attachments.single()
        return Intent(Intent.ACTION_SEND).apply {
            type = attachment.mimeType
            putExtra(Intent.EXTRA_STREAM, attachment.uri)
            clipData = ClipData(SHARE_CLIP_LABEL, arrayOf(attachment.mimeType), ClipData.Item(attachment.uri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val mimeType = commonMimeType(attachments.map { it.mimeType })
    return Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = mimeType
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(attachments.map { it.uri }))
        clipData = ClipData(SHARE_CLIP_LABEL, arrayOf(mimeType), ClipData.Item(attachments.first().uri)).apply {
            attachments.drop(1).forEach { addItem(ClipData.Item(it.uri)) }
        }
        if (text.isNotBlank()) putExtra(Intent.EXTRA_TEXT, text)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

/**
 * The `Intent.type` a multi-item share advertises: the exact MIME when every item shares one,
 * that type's top-level wildcard when only the top-level matches (`image/jpeg` + `image/png` →
 * `image/*`), and `*/*` when even that doesn't hold — the same generalization the framework's
 * own share sheet expects from `ACTION_SEND_MULTIPLE`.
 */
private fun commonMimeType(mimeTypes: List<String>): String {
    val distinct = mimeTypes.distinct()
    if (distinct.size == 1) return distinct.single()
    val topLevels = distinct.map { it.substringBefore('/') }.distinct()
    return if (topLevels.size == 1) "${topLevels.single()}/*" else "*/*"
}

/**
 * Hands the selection to the system share sheet. Text-only selections build [shareIntent]
 * straight from [joinForExport]; a selection carrying attachments resolves every one of them —
 * via [ensureAttachmentLocal] (which copies an image out of Coil's cache here, at the tap, if it
 * isn't already in `attachment_files/` — the ONLY place that copy happens; [selectionAttachmentsPresent]'s
 * own [attachmentResolvable] answered the SAME question earlier without writing anything) then
 * [resolveLocalAttachment] (`content://` URI + real MIME, never the markdown-reduction
 * [joinForExport] alone gave them) — before [shareIntent] ever runs — **reading, and copying
 * between two already-local caches, only ever at this point, never a network fetch** (decided
 * with the user). [SelectionBar]'s own `shareEnabled` is what keeps this from ever running against
 * an attachment that isn't resolvable at all ([selectionAttachmentsPresent]); the null-check here
 * is defence against that guarantee racing (an entry evicted from Coil's cache between the check
 * and the tap, say) rather than the normal path — either way, even one missing attachment aborts
 * the WHOLE share and calls [onUnavailable] instead of a chooser launched over fewer streams than
 * were selected, which would be the same silent, partial export this class exists to stop.
 *
 * `createChooser` rather than a bare `startActivity`: without it, the OS remembers whatever app
 * answered *this* intent shape last time as the default, silently skipping the picker on every
 * later share.
 */
internal class ShareAction(
    private val context: Context,
    private val cacheDir: () -> File,
    private val baseUrl: () -> String?,
    private val coilCache: CoilCacheReader,
    private val onUnavailable: () -> Unit,
) : MessageAction {
    override suspend fun perform(messages: List<CachedMessage>) {
        val text = joinForExport(messages)
        val attachments = selectionAttachments(messages)

        if (attachments.isEmpty()) {
            launch(shareIntent(emptyList(), text))
            return
        }

        val resolved = withContext(Dispatchers.IO) {
            val root = cacheDir()
            val url = baseUrl()
            attachments.map { resolveLocalAttachment(context, ensureAttachmentLocal(root, url, coilCache, it), it) }
        }
        if (resolved.any { it == null }) {
            onUnavailable()
            return
        }
        launch(shareIntent(resolved.filterNotNull(), text))
    }

    private fun launch(intent: Intent) {
        context.startActivity(Intent.createChooser(intent, null))
    }
}

/**
 * Writes every attachment in the selection to the device — the bulk gesture, matching what Copy
 * and Share already do with a selection, and the ONLY route to save a voice note or a file, neither
 * of which has a viewer to open. Attachments save one at a time, in [selectionAttachments]'s own
 * thread order, never in parallel: each write already runs off the main thread inside
 * [AttachmentSaver.saveAttachment], and running several at once would mean several MediaStore
 * inserts contending for the same disk for no benefit a user could see.
 *
 * **Never fetches — the same rule Share applies, reversed from an earlier cut that let it.**
 * Filling the attachment cache from the network is the download affordance's job alone; Save and
 * Share both only ever READ it. [download] is hardcoded to a stand-in that always reports failure
 * rather than accepted as a constructor parameter — there is no real fetcher to inject, because
 * this class is never meant to reach one: the caller's own enablement (`ChatScreen.kt`) already
 * requires every attachment to be present before Save can be tapped at all, the identical check
 * Share's own enablement already makes. That stand-in still matters, though — it is not dead
 * code: an IMAGE attachment can be "present" via Coil's own cache alone (never yet copied into
 * the attachment cache), and Coil's cache, unlike the attachment cache, DOES evict. If that entry
 * is gone by the time this actually runs, [AttachmentSaver.saveAttachment]'s own Coil-materialize
 * step (same-device, no network — not the fetch this class refuses) fails too, and the stand-in
 * is what turns that into an honest [AttachmentSaveOutcome.FetchFailed] rather than a call this
 * class was never supposed to make.
 *
 * **No progress is reported while a batch runs — reversed on glass, after shipping one.** A count
 * of how many had finished was built into the selection bar's own numeric slot; a save of cached
 * bytes finishes faster than the count can be read, so it flickered, and it displaced the
 * selection size that slot exists to show. What the caller still needs to answer the tap: the Save
 * button dims for the span of [perform] (a plain "is one running" flag the caller owns around this
 * call, not anything reported from inside it), and [onResult] fires once, honestly, when the whole
 * batch settles.
 *
 * Every attachment resolves to its own [AttachmentSaveOutcome] — never a flat success — and
 * [onResult] is handed the whole list once the last one settles, so the caller can report a
 * partial failure honestly (three saved, two refused) rather than one indeterminate "done".
 * [baseUrl] is read fresh for every attachment rather than once for the whole batch — the same
 * reasoning [ShareAction] gives for reading it fresh rather than off a composition-scoped snapshot,
 * so a session dropping partway through a long save cannot hand a stale URL to the Coil-materialize
 * step above.
 *
 * Cancellation is never this class's own concern: [perform] is a plain suspend function, so leaving
 * the screen (or any other cancellation of the coroutine that launched it) cancels whichever
 * attachment is mid-copy or mid-insert through ordinary structured concurrency, the same guarantee
 * a single cancelled operation already gives elsewhere in this app.
 */
internal class SaveAction(
    private val attachmentSaver: AttachmentSaver,
    private val baseUrl: () -> String?,
    private val coilCache: CoilCacheReader,
    private val onResult: (List<AttachmentSaveOutcome>) -> Unit,
) : MessageAction {
    override suspend fun perform(messages: List<CachedMessage>) {
        val outcomes = selectionAttachments(messages).map { attachment ->
            val url = baseUrl()?.let { attachmentUrl(it, attachment.id) }
            attachmentSaver.saveAttachment(
                attachment = attachment,
                url = url,
                coilCache = coilCache,
                // Save never fetches — see this class's own doc for why this always-false
                // stand-in is the correct behaviour here, not a placeholder for a real one.
                download = { _, _, _ -> false },
                onProgress = {},
            )
        }
        onResult(outcomes)
    }
}

/**
 * Whether a completed batch was a FULL success — the one thing `ChatScreen`'s own post-save
 * disable gates on: only a fully successful batch may disable Save again, because a partial
 * failure with no way back in is exactly the dead-affordance trap §7b exists to close, the same
 * rule the viewer's own per-image "just saved" memory already applies at its own scale. Empty
 * [outcomes] (nothing was actually attempted) is never a success — `List.all` is vacuously `true`
 * over nothing, which would otherwise read "saved" over a batch that never ran at all.
 */
internal fun allAttachmentsSaved(outcomes: List<AttachmentSaveOutcome>): Boolean =
    outcomes.isNotEmpty() && outcomes.all { it == AttachmentSaveOutcome.Saved }

/**
 * The one line [SaveAction]'s own result becomes on screen — the honest reduction §7b demands: a
 * flat "Saved" would hide that two of five never landed, and a flat "Couldn't save" would hide that
 * three of them did. [outcomes] is read only for counts, never for WHICH attachment failed — this
 * app's only surface for a bulk result is a single Toast line, and naming several attachments
 * individually there would neither fit nor be more actionable than the count already is. The one
 * distinction worth drawing is whether every failure is a fetch problem or includes a write
 * failure too (nothing a retry alone explains) — "couldn't be saved" is exactly as far as this
 * reduction goes for the latter. "Fetch problem" is narrow for this action specifically ([SaveAction]
 * never reaches the network itself — see its own doc): it means an image that was present only in
 * Coil's own cache when Save was tapped, whose entry Coil evicted before the copy could run —
 * offline is not a live cause here the way it still is for the viewer's own single-image save.
 */
internal fun saveSummaryMessage(outcomes: List<AttachmentSaveOutcome>): String {
    val total = outcomes.size
    val saved = outcomes.count { it == AttachmentSaveOutcome.Saved }
    if (saved == total) return "Saved ${itemCountLabel(total)}"
    val failed = total - saved
    val onlyFetchFailures = outcomes.all { it == AttachmentSaveOutcome.Saved || it == AttachmentSaveOutcome.FetchFailed }
    val reason = if (onlyFetchFailures) "couldn't download" else "couldn't be saved"
    return if (saved == 0) {
        "Couldn't save ${itemCountLabel(total)} — $reason"
    } else {
        "Saved $saved of $total — ${itemCountLabel(failed)} $reason"
    }
}

private fun itemCountLabel(count: Int): String = if (count == 1) "1 item" else "$count items"
