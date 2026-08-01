package com.jarvis.app.messaging

import android.os.Build

/**
 * Whether reaching Chat should put the `POST_NOTIFICATIONS` dialog in front of the user.
 * Pulled out of the Compose call site — same reasoning as [com.jarvis.app.ui.chat.attachments.onCameraPermissionResult] —
 * so the gate (the permission does not exist below API 33; already granted; already asked
 * this install) is one function a test can call directly.
 */
internal fun shouldAskNotificationPermission(sdkInt: Int, granted: Boolean, alreadyAsked: Boolean): Boolean =
    sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && !alreadyAsked
