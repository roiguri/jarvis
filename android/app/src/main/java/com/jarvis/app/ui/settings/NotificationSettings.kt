package com.jarvis.app.ui.settings

import android.content.Intent
import android.provider.Settings

/**
 * Android's own notification settings for this app. Channel behaviour (sound, vibration,
 * importance) is owned by the system there, so the app links out instead of drawing a second
 * copy that could disagree with it.
 *
 * Takes the running package name rather than a constant: the debug build carries an
 * application-id suffix, and the system page for the wrong package opens a different app's.
 */
fun appNotificationSettingsIntent(packageName: String): Intent =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
