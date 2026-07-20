package com.jarvis.app.ui.chat

import com.jarvis.app.data.chat.CommandDto

/**
 * What the slash menu shows for the current draft: whether the popover is open, and the
 * agent-declared commands it lists.
 */
internal data class SlashMenu(val isOpen: Boolean, val matches: List<CommandDto>)

/**
 * The slash menu's open/closed/filtered state, driven by the draft text and by dismissal.
 *
 * Touch has no Esc key, and the desktop key-hint footer goes with it — so "dismissed" is
 * modelled as a single flag the caller sets from whichever gesture fired (tap outside the
 * popover, the system back gesture); both collapse to the same state, and this class does
 * not care which one happened. What it does own is the flag's LIFETIME: a dismissal holds
 * only until the next draft edit — matching or not — because a dismiss that survived a full
 * retype would leave the menu shut for a command the user is visibly typing toward.
 */
internal class SlashMenuState(private val commands: List<CommandDto>) {

    private var draft: String = ""
    private var dismissed: Boolean = false

    var current: SlashMenu = compute()
        private set

    /** Any edit — even one that leaves the match set unchanged — clears a prior dismissal. */
    fun onDraftChanged(newDraft: String) {
        draft = newDraft
        dismissed = false
        current = compute()
    }

    /** Called from either the tap-outside or the back-gesture handler; both mean the same thing. */
    fun onDismissed() {
        dismissed = true
        current = compute()
    }

    private fun compute(): SlashMenu {
        // A space means the command name is finished and an argument has started — there is
        // nothing left here to filter commands by.
        if (!draft.startsWith("/") || draft.contains(' ')) {
            return SlashMenu(isOpen = false, matches = emptyList())
        }
        val query = draft.substring(1)
        val matches = commands.filter { it.name.startsWith(query, ignoreCase = true) }
        return SlashMenu(isOpen = !dismissed && matches.isNotEmpty(), matches = matches)
    }
}
