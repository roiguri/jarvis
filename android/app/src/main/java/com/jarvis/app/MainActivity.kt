package com.jarvis.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.jarvis.app.data.connect.ConnectPayload
import com.jarvis.app.ui.navigation.Destination
import com.jarvis.app.ui.navigation.JarvisNavHost
import com.jarvis.app.ui.navigation.Welcome
import com.jarvis.app.ui.navigation.toStartDestination
import com.jarvis.app.ui.theme.JarvisTheme
import kotlinx.coroutines.launch

/**
 * Hosts the onboarding NavHost.
 *
 * Startup routing happens BEFORE the first frame. The splash is held until the
 * persisted session has been read (a Keystore decrypt plus a DataStore read, a few
 * milliseconds), so the app opens directly on the right screen: a signed-in user
 * never sees Welcome flash past. That is the whole reason the splash is gated on a
 * condition rather than on first draw.
 *
 * Pairing links (`jarvisapp://connect?base_url=...`) arrive either in the launch
 * intent or, for an already-running app, via onNewIntent — which only works because
 * the activity is singleTask. Left as the default `standard` launch mode, a tapped
 * link would stack a SECOND MainActivity, and a second NavHost, on top of the live
 * one. A payload never navigates on its own: it always routes to a confirmation
 * screen first (see ConnectConfirmScreen for why).
 *
 * The link is CONSUMED off the Intent once read. It is an event, not state: the
 * Intent outlives a config-change recreate, so leaving the link on it means onCreate
 * re-reads getIntent() after a rotation and routes the very same link a second time.
 *
 * `darkTheme = false` is forced because there is no dark palette yet — only a
 * placeholder (see Theme.kt); `dynamicColor = false` keeps the wallpaper from
 * repainting the app's own accent.
 */
class MainActivity : ComponentActivity() {

    private var pendingPairing by mutableStateOf<ConnectPayload.Parsed?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)

        var startDestination by mutableStateOf<Destination?>(null)

        // Hold the splash until we know where we're going.
        splash.setKeepOnScreenCondition { startDestination == null }

        // Remove the splash instantly, with no exit animation of its own. Our first
        // frame draws the mark at exactly the position and size the splash showed it,
        // so a default fade/scale-out here would make the icon visibly disappear and
        // reappear. (The mark's flight into the chat top bar this hand-off also enables
        // is M2 — here the mark simply stays put.)
        splash.setOnExitAnimationListener { it.remove() }

        val container = (application as JarvisApplication).container
        lifecycleScope.launch {
            // A corrupted or unreadable session store must not crash the very first
            // frame: degrade to onboarding, the same way SecureTokenStore resolves a
            // decrypt failure to "sign in again" rather than throwing.
            startDestination = runCatching {
                container.sessionRepository.resolveStartup().toStartDestination()
            }.getOrDefault(Welcome)
        }

        readPairingLink(intent)

        enableEdgeToEdge()
        setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    // Null only while the splash is still up, so nothing is drawn early.
                    startDestination?.let { start ->
                        JarvisNavHost(
                            healthApi = container.healthApi,
                            startDestination = start,
                            pendingPairing = pendingPairing,
                            onPairingHandled = { pendingPairing = null },
                        )
                    }
                }
            }
        }
    }

    /** Delivered here (not to a new activity) because the activity is singleTask. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readPairingLink(intent)
    }

    /** Hands a pairing link to the NavHost, and consumes it so it cannot fire twice. */
    private fun readPairingLink(intent: Intent?) {
        val parsed = intent?.data?.toString()?.let(ConnectPayload::parse) ?: return
        intent.data = null
        pendingPairing = parsed
    }
}
