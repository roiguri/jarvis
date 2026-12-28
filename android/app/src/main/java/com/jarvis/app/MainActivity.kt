package com.jarvis.app

import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.jarvis.app.data.composer.ShareIntake
import com.jarvis.app.data.connect.ConnectPayload
import com.jarvis.app.data.live.EXTRA_OPEN_LIVE
import com.jarvis.app.data.navigation.DeepLinkRoute
import com.jarvis.app.data.navigation.NavigationIntent
import com.jarvis.app.data.theme.ThemeChoice
import com.jarvis.app.messaging.EXTRA_NOTIFICATION_TAP
import com.jarvis.app.ui.components.debugRibbon
import com.jarvis.app.ui.navigation.Chat
import com.jarvis.app.ui.navigation.Destination
import com.jarvis.app.ui.navigation.EXTRA_DEBUG_ROUTE
import com.jarvis.app.ui.navigation.JarvisNavHost
import com.jarvis.app.ui.navigation.Welcome
import com.jarvis.app.ui.navigation.toStartDestination
import com.jarvis.app.ui.theme.JarvisTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The splash's fade-out on a cold start into Chat. Long enough to read as a settle, not a blink. */
private const val SPLASH_FADE_MS = 600L

/**
 * The ceiling on holding the splash for the chat's first load. A normal thread lands well inside
 * it; the cap only covers a stalled load or an empty thread, so the splash can never hang there.
 */
private const val SPLASH_MAX_HOLD_MS = 1_000L

/**
 * Hosts the onboarding NavHost.
 *
 * Startup routing happens BEFORE the first frame. The splash is held until the
 * persisted session has been read (a Keystore decrypt plus a DataStore read, a few
 * milliseconds), so the app opens directly on the right screen: a signed-in user
 * never sees Welcome flash past. That is the whole reason the splash is gated on a
 * condition rather than on first draw.
 *
 * A cold start into Chat extends that hold over the thread's first load and then
 * dismisses the splash with a fade, so the splash icon dissolves onto the chat top
 * bar's own icon rather than blinking out over a half-drawn thread. This leans on the
 * system splash on purpose: it already owns a centered icon on our background and can
 * cover the expensive first frame, so there is no second copy to hand-animate.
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
 * Consuming reaches only this process's copy: a rebuild after process death or a relaunch
 * from recents is handed the original back, so onCreate skips reading it there ([isFreshLaunch]).
 *
 * A tapped notification arrives the same two ways, carrying [EXTRA_NOTIFICATION_TAP] rather
 * than a link — singleTask is the whole reason this app is even the one to receive it back,
 * rather than a second MainActivity stacking on top the way an ordinary launch would. Consumed
 * off the Intent for the same replay reason as the link.
 *
 * Another app's share arrives the same two ways and is consumed for the same reason,
 * but it does not route anywhere: it is handed to the composer-request holder, which
 * outlives whichever destination happens to be on screen — including no signed-in
 * destination at all.
 *
 * The theme is the stored [ThemeChoice]; `dynamicColor = false` keeps the wallpaper from
 * repainting the app's own accent. Every choice is also handed to the system through
 * `UiModeManager.setApplicationNightMode`, which persists it per app and applies it to the
 * process configuration before any of our code runs — that is what makes the system splash and
 * the `values-night` resources (window background, mark, splash icon) follow the in-app choice on
 * the next cold start rather than the phone's setting. The call changes the configuration's night
 * bit, so the activity is recreated (no `configChanges` opt-out); that recreate re-runs
 * [enableEdgeToEdge], which reads the same configuration and so re-picks the system bar icon tone
 * to match, and it is why [enableEdgeToEdge] must stay called from `onCreate` rather than once at
 * install. Nothing else is lost across it: the intents are consumed before the recreate and their
 * payloads live on the container, and the recreate carries a saved-state bundle so it is not a
 * cold start.
 *
 * The stored choice is read before the first frame, in the same coroutine as startup routing and
 * behind the same splash hold, so a choice that differs from the phone's setting never draws one
 * theme first. DataStore reads on its own dispatcher, so the main thread is not blocked.
 */
class MainActivity : ComponentActivity() {

    override fun onStart() {
        super.onStart()
        val container = (application as JarvisApplication).container
        lifecycleScope.launch(Dispatchers.IO) {
            container.nextAlarmSyncer.syncIfEnabled()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)

        var startDestination by mutableStateOf<Destination?>(null)
        var themeChoice by mutableStateOf<ThemeChoice?>(null)

        // A rotation must not replay the hand-off; only a genuine cold start does.
        // Captured before the first frame — the recreate carries a bundle.
        val coldStart = savedInstanceState == null

        // A cold start into Chat holds the splash over the thread's first load, so it fades
        // out onto a populated chat rather than a blank one. `chatReady` is flipped from
        // ChatScreen once its first page is loaded; `splashCapReached` is the backstop for a
        // load that stalls or a genuinely empty thread, so the splash can never hang.
        var chatReady by mutableStateOf(false)
        var splashCapReached by mutableStateOf(false)

        // Hold the splash until we know where we're going and — for a cold start into Chat —
        // until the thread is ready. This gates ONLY the splash's own dismissal; the chat
        // composes and lays out underneath the whole time, so the load is not on the splash.
        splash.setKeepOnScreenCondition {
            val dest = startDestination
            dest == null || themeChoice == null || (coldStart && dest == Chat && !chatReady && !splashCapReached)
        }

        // On a cold start into Chat, dismiss with a fade, so the centered splash icon dissolves
        // onto the bar's own icon underneath. Everywhere else — and under reduced motion —
        // remove with no animation, the same instant hand-off Welcome has always used.
        splash.setOnExitAnimationListener { provider ->
            if (coldStart && startDestination == Chat && !animationsDisabled()) {
                provider.view.animate()
                    .alpha(0f)
                    .setDuration(SPLASH_FADE_MS)
                    .withEndAction { provider.remove() }
                    .start()
            } else {
                provider.remove()
            }
        }

        val container = (application as JarvisApplication).container
        lifecycleScope.launch {
            var applied: ThemeChoice? = null
            container.themePreferenceStore.choice.collect { choice ->
                // On the first value the choice is applied only when the running configuration
                // contradicts it: the system already holds what was last applied, and re-applying
                // it would only recreate the activity for nothing. Every later value is a change
                // the owner just made. The applied call fixes the very mismatch it tests for, so
                // the recreate it causes finds agreement and cannot call again.
                val first = applied == null
                applied = choice
                if (!first || choice.disagreesWithConfiguration(
                        appUiMode = resources.configuration.uiMode,
                        systemUiMode = Resources.getSystem().configuration.uiMode,
                    )
                ) {
                    getSystemService(UiModeManager::class.java)
                        .setApplicationNightMode(choice.toNightMode())
                }
                themeChoice = choice
            }
        }
        lifecycleScope.launch {
            // A corrupted or unreadable session store must not crash the very first
            // frame: degrade to onboarding, the same way SecureTokenStore resolves a
            // decrypt failure to "sign in again" rather than throwing.
            startDestination = runCatching {
                container.sessionRepository.resolveStartup().toStartDestination()
            }.getOrDefault(Welcome)
        }
        // The cap ticks from launch; whichever comes first — the chat reporting ready or this
        // — releases the hold, so a stalled or empty load can never strand the splash. The
        // invalidate forces a draw pass so the keep-condition is re-checked even if the content
        // has gone idle (an empty thread stops invalidating on its own once it has settled).
        lifecycleScope.launch {
            delay(SPLASH_MAX_HOLD_MS)
            splashCapReached = true
            window.decorView.invalidate()
        }

        // The system hands a rebuilt activity the intent that first started the task, extras and
        // all — removing them below only reaches this process's copy. Reading it again would
        // put a share that was already sent back in the composer.
        if (isFreshLaunch(restored = savedInstanceState != null, intentFlags = intent.flags)) {
            readPairingLink(intent)
            readDeepLink(intent)
            readShare(intent)
            readNotificationTap(intent)
            readLiveTap(intent)
            readDebugRoute(intent)
        }

        enableEdgeToEdge()
        setContent {
            // What a share could not bring with it, said here rather than on the chat: a refusal
            // routinely lands while onboarding is on screen (a file shared into an app with no
            // account), and the chat is not there to speak it.
            LaunchedEffect(Unit) {
                container.composerRequests.notices.collect { queued ->
                    if (queued.isEmpty()) return@collect
                    container.composerRequests.consumeNotices().forEach { message ->
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                    }
                }
            }

            val choice = themeChoice ?: return@setContent
            JarvisTheme(
                darkTheme = when (choice) {
                    ThemeChoice.Light -> false
                    ThemeChoice.Dark -> true
                    ThemeChoice.System -> isSystemInDarkTheme()
                },
                dynamicColor = false,
            ) {
                Surface(
                    // A draw-only modifier, not a layer in the tree: release lays out exactly as
                    // without it, and in debug the ribbon paints after the surface and every screen.
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (BuildConfig.DEBUG) Modifier.debugRibbon() else Modifier),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    // Null only while the splash is still up, so nothing is drawn early.
                    startDestination?.let { start ->
                        JarvisNavHost(
                            healthApi = container.healthApi,
                            composerRequests = container.composerRequests,
                            startDestination = start,
                            navigationIntents = container.navigationIntents,
                            // Only a cold start into Chat waits on this; flipping it releases
                            // the splash hold above. The invalidate forces a draw pass so the
                            // keep-condition is re-checked at once. Every other entry ignores it.
                            onChatContentReady = {
                                chatReady = true
                                window.decorView.invalidate()
                            },
                        )
                    }
                }
            }
        }
    }

    /** True when the user has turned system animations off (developer options / accessibility). */
    private fun animationsDisabled(): Boolean =
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    /** Delivered here (not to a new activity) because the activity is singleTask. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readPairingLink(intent)
        readDeepLink(intent)
        readShare(intent)
        readNotificationTap(intent)
        readLiveTap(intent)
        readDebugRoute(intent)
    }

    /**
     * Hands a pairing link to the navigation seam, and consumes it so a recreate in this process
     * cannot fire it twice.
     */
    private fun readPairingLink(intent: Intent?) {
        val parsed = intent?.data?.toString()?.let(ConnectPayload::parse) ?: return
        intent.data = null
        val container = (application as JarvisApplication).container
        container.navigationIntents.submit(NavigationIntent.Pairing(parsed.baseUrl))
    }

    /**
     * Hands an in-app `jarvis://` deep link (pinned shortcut or launcher intent) to the navigation
     * seam and consumes it off the Intent so a config-change recreate cannot replay it.
     */
    private fun readDeepLink(intent: Intent?) {
        val route = intent?.data?.toString()?.let(DeepLinkRoute::parse) ?: return
        intent.data = null
        val navIntent = when (route) {
            DeepLinkRoute.Live -> NavigationIntent.OpenLive
            DeepLinkRoute.Voice -> NavigationIntent.StartVoiceMessage
            is DeepLinkRoute.MiniApp -> NavigationIntent.OpenApp(ns = route.ns)
            is DeepLinkRoute.Collection -> NavigationIntent.OpenApp(
                ns = "collections",
                path = route.collectionId.toString(),
            )
        }
        val container = (application as JarvisApplication).container
        container.navigationIntents.submit(navIntent)
    }

    /**
     * Hands a tapped notification to the navigation seam, and consumes it so a recreate in this
     * process cannot fire it twice. Carries no message id: the tap means "show me the thread",
     * not "show me message N" (`ARCH` D8).
     */
    private fun readNotificationTap(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_NOTIFICATION_TAP, false) != true) return
        intent.removeExtra(EXTRA_NOTIFICATION_TAP)
        val container = (application as JarvisApplication).container
        container.navigationIntents.submit(NavigationIntent.NotificationTap)
    }

    /** Hands a tapped Live call notification to the navigation seam, consumed for the same
     * replay reason as [readNotificationTap]. */
    private fun readLiveTap(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_LIVE, false) != true) return
        intent.removeExtra(EXTRA_OPEN_LIVE)
        val container = (application as JarvisApplication).container
        container.navigationIntents.submit(NavigationIntent.OpenLive)
    }

    /** Debug-only route jump from `scripts/app_verify.py nav`; no-op in release builds. */
    private fun readDebugRoute(intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        val route = intent?.getStringExtra(EXTRA_DEBUG_ROUTE)?.takeIf { it.isNotBlank() } ?: return
        intent.removeExtra(EXTRA_DEBUG_ROUTE)
        val container = (application as JarvisApplication).container
        container.navigationIntents.submit(NavigationIntent.DebugDestination(route))
    }

    /**
     * Hands another app's share to the composer, and consumes it so a recreate in this process
     * cannot fire it twice.
     *
     * Text is submitted here and now — it is a string, and holding one costs nothing. Files go to
     * the ingest instead, which copies their bytes off the main thread before anything is staged;
     * the prose riding along travels with them, so a caption typed in the sending app arrives
     * beside its files rather than ahead of them.
     */
    private fun readShare(intent: Intent?) {
        if (intent == null) return
        val container = (application as JarvisApplication).container
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)

        ShareIntake.textRequest(intent.action, intent.type, text)?.let { request ->
            intent.removeExtra(Intent.EXTRA_TEXT)
            container.composerRequests.submit(request)
            return
        }

        if (!ShareIntake.isStreamShare(intent.action, intent.type)) return
        val streams = sharedStreams(intent)
        if (streams.isEmpty()) return
        intent.removeExtra(Intent.EXTRA_STREAM)
        intent.removeExtra(Intent.EXTRA_TEXT)
        container.shareIngest.ingest(streams, text?.toString())
    }

    /** The shared URIs, however the sender packed them — one under ACTION_SEND, a list under
     * ACTION_SEND_MULTIPLE. `IntentCompat` is what keeps the typed read available below API 33. */
    private fun sharedStreams(intent: Intent): List<Uri> =
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
}

/**
 * Whether the launch intent is new to this app, rather than the task's original one handed back.
 * A [restored] activity was rebuilt after its process died; one launched from history was
 * reopened from recents. Both carry the intent that started the task, already acted on once.
 */
internal fun isFreshLaunch(restored: Boolean, intentFlags: Int): Boolean =
    !restored && (intentFlags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0

private fun ThemeChoice.toNightMode(): Int = when (this) {
    ThemeChoice.Light -> UiModeManager.MODE_NIGHT_NO
    ThemeChoice.Dark -> UiModeManager.MODE_NIGHT_YES
    ThemeChoice.System -> UiModeManager.MODE_NIGHT_AUTO
}

/**
 * Whether the process's night bit contradicts [this] choice.
 *
 * System is compared against the device's own configuration, which ignores a per-app override:
 * an app still forced light or dark by a call that never got to follow a stored System (the
 * process died between the write and the apply, or the data was restored) differs from it.
 */
private fun ThemeChoice.disagreesWithConfiguration(appUiMode: Int, systemUiMode: Int): Boolean {
    fun night(uiMode: Int) = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    return when (this) {
        ThemeChoice.Light -> night(appUiMode)
        ThemeChoice.Dark -> !night(appUiMode)
        ThemeChoice.System -> night(appUiMode) != night(systemUiMode)
    }
}
