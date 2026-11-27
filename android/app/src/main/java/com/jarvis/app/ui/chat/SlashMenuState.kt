package com.jarvis.app.ui.chat

import androidx.compose.runtime.staticCompositionLocalOf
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

/**
 * The inline completion suffix for [draft] against [menu], or null when there is nothing
 * unambiguous to show. Requires [menu] to be open with exactly one match — a "top match"
 * among several is undefined, so two-or-more matches show no suffix, same as zero. An exact
 * match (the draft already spells the full command name) also yields null: there is no
 * remaining suffix to complete.
 *
 * [menu] carries the match set, not the query itself, so [draft] is read again here to
 * recover it (`draft` minus its leading `/`) rather than threading a third value through
 * [SlashMenu]. The match is case-insensitive (mirrors [compute]'s own filter), but the
 * returned suffix is always sliced from the command's declared name, not from what was
 * typed — so the casing shown is the agent's, not an echo of the user's keystrokes.
 */
internal fun ghostSuffix(menu: SlashMenu, draft: String): String? {
    if (!menu.isOpen || menu.matches.size != 1) return null
    val query = draft.removePrefix("/")
    val name = menu.matches.single().name
    if (!name.startsWith(query, ignoreCase = true)) return null
    return name.substring(query.length).ifEmpty { null }
}

/**
 * Where the draft's command sits, when it has one Jarvis declared: the `/name` that opens [draft],
 * up to the first whitespace, and only when that name is in [commands] — the same names the menu
 * offers, matched as the menu matches them, ignoring case. Null otherwise, so the accent never
 * marks something Jarvis will not treat as a command: a typo, an undeclared name, or a `/` later
 * in the text (`see /etc/hosts`).
 */
internal fun declaredCommandRange(draft: String, commands: List<CommandDto>): IntRange? {
    if (!draft.startsWith("/")) return null
    val end = draft.indexOfFirst { it.isWhitespace() }.let { if (it == -1) draft.length else it }
    val name = draft.substring(1, end)
    if (name.isEmpty() || commands.none { it.name.equals(name, ignoreCase = true) }) return null
    return 0 until end
}

/**
 * The commands Jarvis declared, for anything below the chat that draws one — a sent bubble's
 * opening command. Empty until the list arrives, and empty means nothing is drawn as a command.
 */
internal val LocalDeclaredCommands = staticCompositionLocalOf<List<CommandDto>> { emptyList() }

/** The declared command [text] opens with, by name, or null — [declaredCommandRange]'s answer
 * as the name a renderer looks for. */
internal fun declaredLeadingCommand(text: String, commands: List<CommandDto>): String? =
    declaredCommandRange(text, commands)?.let { text.substring(1, it.last + 1) }
