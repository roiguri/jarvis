package com.jarvis.app.ui.chat

import com.jarvis.app.data.attachments.PhotoEditRenderer
import com.jarvis.app.data.attachments.VideoEditor
import com.jarvis.app.data.composer.ComposerDraft
import com.jarvis.app.data.composer.DraftStore
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.ui.chat.attachments.ImageEdit
import com.jarvis.app.ui.chat.attachments.TrimRange
import com.jarvis.app.data.model.ReplyQuote
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay

/** A [DraftStore] held in memory, recording what reached it. */
internal class InMemoryDraftStore(var value: String = "") : DraftStore {
    val saves = mutableListOf<String>()
    var clears = 0
        private set

    /** Held by a test to keep the restore's read in flight. */
    var readGate: CompletableDeferred<Unit>? = null

    /** A read is never instantaneous: the ViewModel starts it at construction, and without this
     * pause it would finish before a test's first line could seed [value] or set [readGate]. */
    override suspend fun read(): String {
        delay(1)
        readGate?.await()
        return value
    }

    override suspend fun save(text: String) {
        saves += text
        value = text
    }

    var reply: ReplyQuote? = null

    /** Held by a test to keep the reply's read in flight after it has already read the disk —
     * the window where a newer write lands behind a read that has returned its answer. */
    var replyReadGate: CompletableDeferred<Unit>? = null

    override suspend fun readReply(): ReplyQuote? {
        val read = reply
        replyReadGate?.await()
        return read
    }

    override suspend fun saveReply(quote: ReplyQuote) {
        reply = quote
    }

    override suspend fun clearReply() {
        reply = null
    }

    override suspend fun clear() {
        clears++
        value = ""
        reply = null
    }
}

/**
 * The [ComposerDraft] every `ChatViewModel*Test` hands its ViewModel. It saves on [dispatcher] —
 * the suite's own main dispatcher — so the batched write runs in the virtual time the test drives.
 */
internal fun testComposerDraft(
    dispatcher: CoroutineDispatcher,
    store: DraftStore = InMemoryDraftStore(),
): ComposerDraft = ComposerDraft(store, CoroutineScope(SupervisorJob() + dispatcher))

/**
 * A [PhotoEditRenderer] that writes nothing: [render] answers with a pick whose `uri` names the
 * original and the spec, so a test can see which original an edit was rendered from, and
 * [discard] records what it was asked to delete. [failNext] makes the next render throw.
 */
internal class FakePhotoEditRenderer : PhotoEditRenderer {
    val rendered = mutableListOf<Pair<PendingAttachment, ImageEdit>>()
    val discarded = mutableListOf<PendingAttachment>()
    var failNext = false

    /** Held by a test to keep a render in flight. */
    var renderGate: CompletableDeferred<Unit>? = null

    override suspend fun render(original: PendingAttachment, edit: ImageEdit): PendingAttachment {
        renderGate?.await()
        if (failNext) {
            failNext = false
            error("render failed")
        }
        rendered += original to edit
        return original.copy(
            uri = "file:///cache/edited_images/${original.localId}-${edit.quarterTurns}-${rendered.size}.jpg",
            mimeType = "image/jpeg",
        )
    }

    override suspend fun discard(edited: PendingAttachment) {
        discarded += edited
    }
}

/**
 * A [VideoEditor] that cuts nothing: [trim] answers with a pick naming the original and the range,
 * so a test can see what was cut from what. [failNext] makes the next cut throw; [hold], when set,
 * makes a cut report half its progress and then wait on it — a cut still running.
 */
internal class FakeVideoEditor : VideoEditor {
    val trimmed = mutableListOf<Pair<PendingAttachment, TrimRange>>()
    var failNext = false
    var hold: CompletableDeferred<Unit>? = null

    override suspend fun trim(original: PendingAttachment, range: TrimRange, onProgress: (Float) -> Unit): PendingAttachment {
        hold?.let {
            onProgress(0.5f)
            it.await()
        }
        if (failNext) {
            failNext = false
            error("trim failed")
        }
        trimmed += original to range
        return original.copy(
            uri = "file:///cache/trimmed_videos/${original.localId}-${range.startMs}-${range.endMs}.mp4",
            mimeType = "video/mp4",
            sizeBytes = original.sizeBytes?.let { it * range.lengthMs / (original.durationMs ?: 1) },
            durationMs = range.lengthMs.toInt(),
        )
    }
}
