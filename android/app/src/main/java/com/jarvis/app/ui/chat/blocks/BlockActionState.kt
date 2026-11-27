package com.jarvis.app.ui.chat.blocks

/**
 * What a tap has done to a block *this device does not yet see resolved* — never persisted (a
 * restart's only truthful render is the hub's own `state`; a resolution missed while this device
 * was not listening is corrected by a later reconciliation on reconnect, not by anything held
 * here). Held only for the life of the tap: once the block's own `state` turns non-null,
 * [blockRenderState] prefers it unconditionally, and this stops being consulted.
 *
 * Nothing here is specific to one block kind — the states are properties of the *tap*, which
 * `POST /v1/actions` handles identically for every kind (architecture §5).
 */
sealed interface BlockTapState {
    /** **The tap happened** — the block's controls commit at once, before the request is even
     * dispatched, so nothing is ever drawn as live-and-tappable while a tap for it is outstanding.
     * It claims nothing about the hub having the action yet; that is deliberately not a distinction
     * this state makes, because the reader cannot act on it. The grace window a below-LLM resolve
     * routinely beats has not yet elapsed, so this is not yet drawn as [Awaiting]. Promotes to
     * [Awaiting] only if the grace passes with nothing back
     * ([com.jarvis.app.ui.chat.ChatViewModel]'s own delayed-promotion job). */
    data class Committed(val tappedActionId: String) : BlockTapState

    /** The grace window passed with nothing back — the request may still be in flight, or the hub
     * may have it and the agent not yet have decided. One wait covers both, since whichever is true
     * the reader does the same thing, and whichever fails says so itself. */
    data class Awaiting(val tappedActionId: String) : BlockTapState

    /** [Awaiting] sat unanswered past the timeout. Distinct from [Failed], and on an
     * *uncertainty* rather than a certainty: this device cannot tell whether the action reached
     * `bot_updates` and sits there durably or never arrived at all — a request outstanding this
     * long has had every opportunity to be received. A re-tap would therefore risk a *second*
     * action once the agent returns, which is why the render must say Jarvis has not answered and
     * never invite another tap. [Failed] is the opposite case, where the request demonstrably came
     * back and nothing was accepted. */
    data object TimedOut : BlockTapState

    /** The `POST` itself left the device and came back wrong — a non-2xx, a timeout on the
     * request, an unreachable host, or a malformed response. Nothing was ever accepted, so
     * unlike [TimedOut] a retry here is exactly correct (architecture §4) — a fresh tap on the
     * block's own live controls, which is why this carries no `action_id` of its own: nothing
     * replays a stored choice (the control that once did was removed — a strip that could replay
     * a stale action beside live controls that might pick a different one was a §7b trap, found
     * on-glass). */
    data object Failed : BlockTapState

    /** The offline pre-flight refused before the `POST` ever left the device — architecture §4's
     * asymmetry with a queued message send. Distinct from [Failed]: nothing was even attempted,
     * so the design gives this its own copy rather than reusing "couldn't send". Carries no
     * `action_id` for the same reason [Failed] does not. */
    data object OfflineRefused : BlockTapState

    /** The tap named a block already resolved elsewhere — the `422 already_resolved` refusal
     * named the real [state] in its own `detail` (architecture §5, Conventions). Locks to it
     * without a refetch, the same outcome the hub's own `message_updated` would eventually drive
     * this render to once the cache catches up. */
    data class ResolvedElsewhere(val state: String) : BlockTapState
}

/**
 * What an interactive block draws, decided from its own `state` plus any not-yet-settled
 * [BlockTapState] this device is holding locally for it.
 *
 * Every member but [Resolved] is the same for any kind, because it describes where the *tap* got
 * to rather than what the block decided. [Resolved] carries the server's raw `state` string and
 * leaves reading it to the card: `state` is declared wide on the envelope and narrowed per kind
 * (architecture §5), so a vocabulary — `confirmed|cancelled|expired` for one kind, something else
 * for the next — belongs to the kind that owns it and never to this type.
 */
sealed interface BlockRenderState {
    /** Nothing has been decided yet — the block's controls draw live. */
    data object Live : BlockRenderState

    /** The tap just committed — the controls draw one last time, inert, [tappedActionId]
     * emphasized, at the same height as [Live]'s row. Never a tappable target: this exists so a
     * fast, below-LLM resolve goes straight to [Resolved] without ever passing through
     * [Awaiting]'s dots. */
    data class Committed(val tappedActionId: String) : BlockRenderState

    /** A tap is in flight, awaiting the agent's answer; [tappedActionId] is which control. */
    data class Awaiting(val tappedActionId: String) : BlockRenderState

    /** [Awaiting] timed out with no answer. Draws no tappable control — see
     * [BlockTapState.TimedOut] for why a retry here would be wrong. */
    data object TimedOut : BlockRenderState

    /** The tap left the device and came back wrong. Draws the live controls again — a fresh tap
     * is the retry (architecture §4). */
    data object Failed : BlockRenderState

    /** The tap never left the device — the offline pre-flight refused it. Same shape as [Failed]:
     * the live controls stay the only way to try again. */
    data object OfflineRefused : BlockRenderState

    /** The block is settled, or the chance to settle it is gone. [serverState] is the hub's own
     * raw value, unread here — each card maps it to its own vocabulary. */
    data class Resolved(val serverState: String) : BlockRenderState
}

/**
 * The pure state→render decision a block's layout branches on. The block's own `state` is
 * server truth and wins unconditionally the moment it is non-null — a resolution is terminal
 * (architecture §5), so [localTap] is never consulted once it exists. While `state` is still
 * null, [localTap] is what tells `live` apart from a tap this device is mid-flight on, timed out
 * on, or failed/refused to send.
 *
 * [localTap] defaults to `null` so every call site that never taps (today, every one but
 * [com.jarvis.app.ui.chat.ChatViewModel]'s own) reads exactly as it did before this parameter
 * existed.
 */
fun blockRenderState(state: String?, localTap: BlockTapState? = null): BlockRenderState {
    if (state != null) return BlockRenderState.Resolved(state)
    return when (localTap) {
        null -> BlockRenderState.Live
        is BlockTapState.Committed -> BlockRenderState.Committed(localTap.tappedActionId)
        is BlockTapState.Awaiting -> BlockRenderState.Awaiting(localTap.tappedActionId)
        BlockTapState.TimedOut -> BlockRenderState.TimedOut
        BlockTapState.Failed -> BlockRenderState.Failed
        BlockTapState.OfflineRefused -> BlockRenderState.OfflineRefused
        is BlockTapState.ResolvedElsewhere -> BlockRenderState.Resolved(localTap.state)
    }
}
