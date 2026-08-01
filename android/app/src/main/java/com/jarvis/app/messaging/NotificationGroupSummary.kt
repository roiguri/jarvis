package com.jarvis.app.messaging

/** The group summary's own title + expanded lines — pure, so [Notifier] only has to hand it
 * [bodies] and post what comes back. */
internal data class GroupSummaryContent(val title: String, val lines: List<String>)

/**
 * One `InboxStyle` summary for however many Jarvis notifications are currently in the shade —
 * so a chatty heartbeat collapses to one card instead of stacking one per message. [bodies] is
 * every currently-posted child's own body text, newest first (the order [Notifier] reads
 * [android.app.NotificationManager.getActiveNotifications] in); the title counts all of them,
 * the summary shows only the two most recent — an inbox preview, not a transcript.
 */
internal fun groupSummary(bodies: List<String>): GroupSummaryContent =
    GroupSummaryContent(title = "${bodies.size} new messages", lines = bodies.take(2))
