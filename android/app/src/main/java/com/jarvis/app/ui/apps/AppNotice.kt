package com.jarvis.app.ui.apps

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.jarvis.app.ui.components.ScreenNotice
import com.jarvis.app.ui.components.WaitingGlyph

/** What an app has to say when it has no data to show. Each app maps its own UI state onto this. */
sealed interface AppNotice {
    data object Loading : AppNotice

    data object TimedOut : AppNotice

    data class Failed(val message: String) : AppNotice
}

/**
 * Waiting, silence, or failure, in the words every app uses for them. A loaded state draws
 * nothing through here: the caller maps it to no [AppNotice] and shows its own content.
 *
 * [app] completes "Couldn't open ..."; [stillThere] is the app's own reassurance that what
 * the user owns survived the silence. Silence is never rendered as emptiness — the agent not
 * answering is not an empty trip, folder, or log, and reading it as one invents a fact.
 *
 * Placement is the caller's [modifier], as it is for [WaitingGlyph] and [ScreenNotice].
 */
@Composable
fun AppStateNotice(
    notice: AppNotice,
    app: String,
    stillThere: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (notice) {
        AppNotice.Loading -> WaitingGlyph(modifier = modifier)

        AppNotice.TimedOut -> ScreenNotice(
            title = "Jarvis didn't answer",
            body = "It may be busy or offline. $stillThere",
            onRetry = onRetry,
            modifier = modifier,
        )

        is AppNotice.Failed -> ScreenNotice(
            title = "Couldn't open $app",
            body = notice.message,
            onRetry = onRetry,
            modifier = modifier,
        )
    }
}
