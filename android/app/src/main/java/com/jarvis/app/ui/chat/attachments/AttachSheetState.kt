package com.jarvis.app.ui.chat.attachments

/**
 * The attach sheet's own open/closed state — a plain holder, not a `@Composable`, the same
 * split `SlashMenuState` uses: this class owns [isOpen], and a caller mirrors it into its own
 * `mutableStateOf` after each call, which is what makes a change trigger recomposition.
 *
 * The tray is non-modal — it coexists with typing and with the slash menu rather than excluding
 * either — so unlike the two composer drawers' earlier relationship, opening or closing this one
 * has nothing else to coordinate with. [toggle] is a plain flip.
 */
internal class AttachSheetState {

    var isOpen: Boolean = false
        private set

    fun open() {
        isOpen = true
    }

    /** Back, or a tile's own selection — both collapse to this. */
    fun dismiss() {
        isOpen = false
    }

    /** Tapping `+`/`×`: the same glyph opens and closes, so the one control needs one call. */
    fun toggle() {
        isOpen = !isOpen
    }
}
