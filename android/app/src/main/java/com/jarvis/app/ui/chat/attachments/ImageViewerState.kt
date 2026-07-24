package com.jarvis.app.ui.chat.attachments

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/**
 * The single image the fullscreen viewer is showing, or null when it is closed — hoisted above
 * the message list (`ChatScreen`), not kept per-cell, so a tap on any cell in the thread opens
 * the SAME viewer instance rather than each cell owning a fullscreen state of its own.
 * [imageUrl] rides along rather than being re-looked-up by [attachmentId] on open, since the
 * cell that produced it already had it (`attachmentUrl(baseUrl, id)` — the same URL Coil loaded
 * inline).
 */
internal data class ViewerTarget(val attachmentId: String, val imageUrl: String)

/**
 * [ViewerTarget]'s `rememberSaveable` saver — a plain two-string list when open. A closed
 * ([target] null) viewer saves nothing at all: `listSaver` returns `null` for an empty list
 * rather than persisting one, so the closed state is never written to the Bundle — but that is
 * still correct, because a slot with nothing saved restores by falling back to the caller's own
 * `mutableStateOf<ViewerTarget?>(null)` default, the same closed state. What actually survives a
 * rotation is the OPEN case, where there is something to round-trip.
 */
internal val ViewerTargetSaver: Saver<ViewerTarget?, Any> = listSaver(
    save = { target -> if (target == null) emptyList() else listOf(target.attachmentId, target.imageUrl) },
    restore = { saved -> if (saved.isEmpty()) null else ViewerTarget(saved[0], saved[1]) },
)
