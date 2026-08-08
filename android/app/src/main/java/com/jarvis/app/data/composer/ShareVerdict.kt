package com.jarvis.app.data.composer

import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.capPicks
import com.jarvis.app.ui.chat.attachments.StagingOutcome
import com.jarvis.app.ui.chat.attachments.partitionSendable

/** What another app is told when it shares a file into an app with no account behind it. */
internal const val SHARE_NEEDS_SIGN_IN = "Sign in to Jarvis first, then share again"

/**
 * Everything decided about a shared bundle **before any of its bytes are copied**, which is the
 * whole point of the type: a share's read grant dies with the sender's task, so accepting one means
 * writing it into our own storage — and a copy made for a share we then refuse is a file nothing
 * points at, in a cache with no eviction (`docs/design/attachments.md`).
 */
internal sealed interface ShareVerdict {

    /** Nothing may be copied at all, and this is what to say. */
    data class Refused(val message: String) : ShareVerdict

    /** [outcome]`.accepted` is what to copy; the rest of [outcome] is what to say out loud. */
    data class Proceed(val outcome: StagingOutcome) : ShareVerdict
}

/**
 * Judges a shared bundle against everything knowable without reading a byte of it: whether there is
 * an account to send to at all, how many attachments one message may carry, the mime allowlist, and
 * the per-attachment size cap — every one of which a provider answers from metadata alone.
 *
 * **A share with no session is refused outright rather than held.** Text costs nothing to keep in
 * memory until sign-in, but a stream would have to be written to disk first, and an onboarding
 * abandoned after that leaves bytes nobody can reach or reclaim.
 *
 * The cap is applied before the allowlist, so a bundle far past the limit is not described by
 * whichever of its discarded tail happened to be an unsupported type.
 */
internal fun shareVerdict(
    candidates: List<PendingAttachment>,
    signedIn: Boolean,
    allowlist: Set<String>,
    maxBytes: Long,
): ShareVerdict {
    if (!signedIn) return ShareVerdict.Refused(SHARE_NEEDS_SIGN_IN)
    val capped = capPicks(candidates)
    val outcome = partitionSendable(capped, allowlist, maxBytes)
    return ShareVerdict.Proceed(outcome.copy(droppedByCap = candidates.size - capped.size))
}
