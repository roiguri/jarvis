package com.jarvis.app.messaging

/**
 * Whether a synced message should actually reach the shade. `false` exactly when the chat is
 * this app's own current foreground screen: the live SSE stream already delivered the message
 * there, so posting on top of it would only buzz the screen the user is already reading.
 */
internal fun shouldPostNotification(chatForeground: Boolean): Boolean = !chatForeground
