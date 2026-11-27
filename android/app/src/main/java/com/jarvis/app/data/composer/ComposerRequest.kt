package com.jarvis.app.data.composer

import com.jarvis.app.data.model.PendingAttachment

/**
 * Which composing surface a request's content is staged into.
 *
 * **The producer chooses, and the attachment's kind cannot.** A document picked through Files
 * stages into the composer's chip row while an image shared from another app opens the media
 * preview — the design's two composition paths (`docs/design/chat.md`), which the same mime type
 * can land on either side of depending only on who produced it.
 */
enum class ComposerLanding {
    /** The composer's own text field. */
    Draft,

    /** The fullscreen media preview, where picks carry a caption. */
    Preview,

    /** The chip row docked above the composer. */
    Chips,
}

/**
 * Content handed to the composer by something that is not the composer — another app's share, a
 * picker, and any surface that wants to start a message on the user's behalf.
 *
 * A request says what to compose and nothing about how the composer should behave. It cannot
 * send: only the user sends. It cannot replace what is already staged either — text goes through
 * [appendedDraft] and attachments are appended to whatever is already there.
 */
data class ComposerRequest(
    val text: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
    val landing: ComposerLanding = ComposerLanding.Draft,
)
