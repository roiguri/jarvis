package com.jarvis.app.ui.navigation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.composer.ComposerRequests
import com.jarvis.app.data.connect.ConnectPayload
import com.jarvis.app.data.connect.HealthApi
import com.jarvis.app.messaging.shouldAskNotificationPermission
import com.jarvis.app.ui.apps.AppCatalog
import com.jarvis.app.ui.apps.AppScreenArgs
import com.jarvis.app.ui.chat.ChatScreen
import com.jarvis.app.ui.chat.ChatViewModel
import com.jarvis.app.ui.menu.MenuPanelScreen
import com.jarvis.app.ui.menu.MenuViewModel
import com.jarvis.app.ui.onboarding.connect.ConnectConfirmScreen
import com.jarvis.app.ui.onboarding.connect.ConnectConfirmViewModel
import com.jarvis.app.ui.onboarding.connect.ConnectUrlScreen
import com.jarvis.app.ui.onboarding.connect.ConnectVerifyScreen
import com.jarvis.app.ui.onboarding.connect.ConnectVerifyUiState
import com.jarvis.app.ui.onboarding.connect.ConnectViewModel
import com.jarvis.app.ui.onboarding.signin.SignInPhase
import com.jarvis.app.ui.onboarding.signin.SignInScreen
import com.jarvis.app.ui.onboarding.signin.SignInViewModel
import com.jarvis.app.ui.onboarding.welcome.WelcomeScreen
import kotlinx.coroutines.launch

/**
 * The navigation graph. It grows one destination at a time as screens land; this
 * increment carries Welcome, the connect sub-flow, sign-in, the chat thread (the
 * signed-in landing), and the menu that opens over it.
 */
@Composable
fun JarvisNavHost(
    healthApi: HealthApi,
    composerRequests: ComposerRequests,
    startDestination: Destination = Welcome,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    pendingPairing: ConnectPayload.Parsed? = null,
    onPairingHandled: () -> Unit = {},
    onChatContentReady: () -> Unit = {},
) {
    // A pairing link never navigates straight into verify: it routes to a
    // confirmation, because the link chose the host we are about to ask for a
    // password on. Works from a cold start and from onNewIntent alike.
    //
    // launchSingleTop because a payload is an event, not a stack entry: the same
    // link fired twice must not leave two identical confirmations on the back stack.
    LaunchedEffect(pendingPairing) {
        pendingPairing?.let { payload ->
            navController.navigate(ConnectConfirm(payload.baseUrl)) {
                // A new pairing link supersedes any confirmation already showing —
                // same host or a different one — and never stacks two. Without this,
                // launchSingleTop dedups by route alone and a second link to a
                // different host is silently ignored while the first confirm is up.
                popUpTo<ConnectConfirm> { inclusive = true }
                launchSingleTop = true
            }
            onPairingHandled()
        }
    }

    // A share is delivered to whatever the app was last showing — the activity is singleTask, so
    // nothing about the intent moves the user off the menu or an app screen. Only the chat can
    // compose it, so a request waiting while one of those is on top routes there.
    //
    // The signed-in surfaces are named rather than the onboarding ones, and the direction is the
    // point: an unlisted destination added later simply does not route, where an unlisted
    // ONBOARDING destination would send a share into a chat with no session behind it.
    val currentEntry by navController.currentBackStackEntryAsState()
    val pendingRequest by composerRequests.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingRequest, currentEntry) {
        val destination = currentEntry?.destination ?: return@LaunchedEffect
        if (pendingRequest == null) return@LaunchedEffect
        if (!destination.hasRoute<Menu>() && !destination.hasRoute<AppScreen>()) return@LaunchedEffect
        navController.navigate(Chat) {
            // Return to the chat already on the stack rather than stacking a second one over it,
            // which would leave two Chat entries and two of everything they own.
            popUpTo<Chat> { inclusive = false }
            launchSingleTop = true
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
    ) {
        composable<Welcome> {
            // Straight to URL entry: with in-app scanning deferred, a method-choice
            // screen would be a menu of one.
            WelcomeScreen(onGetStarted = { navController.navigate(ConnectUrl()) })
        }
        composable<ConnectUrl> { backStackEntry ->
            val route = backStackEntry.toRoute<ConnectUrl>()
            ConnectUrlScreen(
                onContinue = { url -> navController.navigate(ConnectVerify(baseUrl = url)) },
                prefillUrl = route.prefillUrl,
            )
        }
        composable<ConnectConfirm> { backStackEntry ->
            val route = backStackEntry.toRoute<ConnectConfirm>()
            val container = (LocalContext.current.applicationContext as JarvisApplication).container
            val vm: ConnectConfirmViewModel = viewModel(
                factory = ConnectConfirmViewModel.factory(container.sessionRepository, route.baseUrl),
            )
            val target by vm.target.collectAsStateWithLifecycle()

            ConnectConfirmScreen(
                target = target,
                onConnect = {
                    navController.navigate(ConnectVerify(route.baseUrl)) {
                        // Don't leave the confirmation behind: backing out of verify
                        // should not land on "connect to this server?" again.
                        popUpTo(ConnectConfirm(route.baseUrl)) { inclusive = true }
                    }
                },
                onCancel = { navController.popBackStack() },
                onContinueToLanding = {
                    // Already signed in to this very server: just go home.
                    navController.navigate(Chat) {
                        popUpTo(navController.graph.startDestinationId) { inclusive = true }
                    }
                },
            )
        }
        composable<ConnectVerify> { backStackEntry ->
            val route = backStackEntry.toRoute<ConnectVerify>()
            val vm: ConnectViewModel = viewModel(
                factory = ConnectViewModel.factory(healthApi, route.baseUrl),
            )
            val state by vm.state.collectAsStateWithLifecycle()

            LaunchedEffect(state) {
                (state as? ConnectVerifyUiState.Verified)?.let {
                    navController.navigate(SignIn(baseUrl = route.baseUrl))
                }
            }

            ConnectVerifyScreen(
                state = state,
                displayUrl = route.baseUrl,
                onRetry = vm::retry,
                onEditAddress = {
                    // Land on URL entry with the current address prefilled — whether
                    // verify was reached by typing it OR via a deep link, which has no
                    // ConnectUrl behind it to pop back to. Pop the connect sub-flow down
                    // to the start destination (Welcome, or SignIn for a known-host user
                    // who deep-linked in), keeping it — so back from the URL screen lands
                    // on wherever the flow began, not on the failed verify.
                    navController.navigate(ConnectUrl(prefillUrl = route.baseUrl)) {
                        popUpTo(navController.graph.startDestinationId)
                    }
                },
            )
        }
        composable<SignIn> { backStackEntry ->
            val route = backStackEntry.toRoute<SignIn>()
            val container = (LocalContext.current.applicationContext as JarvisApplication).container
            val vm: SignInViewModel = viewModel(
                factory = SignInViewModel.factory(
                    sessionRepository = container.sessionRepository,
                    baseUrl = route.baseUrl,
                    deviceName = android.os.Build.MODEL,
                ),
            )
            val state by vm.state.collectAsStateWithLifecycle()
            val autofillManager = LocalAutofillManager.current

            LaunchedEffect(state.phase) {
                if (state.phase is SignInPhase.Success) {
                    // Tell autofill the credentials worked, BEFORE navigating away.
                    // This is what makes a credential manager offer to save them;
                    // the content types alone only enable filling.
                    autofillManager?.commit()
                    // Clears the onboarding stack so back from the chat does not
                    // return to sign-in.
                    navController.navigate(Chat) {
                        popUpTo(navController.graph.startDestinationId) { inclusive = true }
                    }
                }
            }

            SignInScreen(
                state = state,
                host = route.baseUrl.substringAfter("://").ifBlank { route.baseUrl },
                onUsernameChange = vm::onUsernameChange,
                onPasswordChange = vm::onPasswordChange,
                onTogglePassword = vm::togglePasswordVisible,
                onSubmit = vm::submit,
            )
        }
        composable<Chat> {
            val container = (LocalContext.current.applicationContext as JarvisApplication).container
            val context = LocalContext.current
            val coroutineScope = rememberCoroutineScope()
            val vm: ChatViewModel = viewModel(
                factory = ChatViewModel.factory(
                    container.messageCache,
                    container.historyApi,
                    container.sessionRepository,
                    container.outbox,
                    container.eventStream,
                    container.commandsCache,
                    container.actionsApi,
                    container.healthApi,
                    container.historyEpochStore,
                ),
            )

            // Every path into a signed-in session lands here — fresh sign-in, an
            // already-paired device, and a cold start straight into Chat alike — so this
            // is the one place that needs to know a session exists, instead of hooking
            // each of those paths separately.
            LaunchedEffect(Unit) {
                container.pushTokenRegistrar.registerCurrentToken()
            }

            // The same seam, for the same reason: the once-per-install POST_NOTIFICATIONS ask.
            // `markAsked` fires on either outcome — a denial stays quiet rather than being
            // re-offered next time Chat is reached, the dialog itself already told the user no.
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) {
                coroutineScope.launch { container.notificationPermissionStore.markAsked() }
            }
            LaunchedEffect(Unit) {
                val granted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                val alreadyAsked = container.notificationPermissionStore.wasAsked()
                if (shouldAskNotificationPermission(Build.VERSION.SDK_INT, granted, alreadyAsked)) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            ChatScreen(
                viewModel = vm,
                onOpenMenu = { navController.navigate(Menu) },
                imageLoader = container.attachmentImageLoader,
                fileDownloader = container.attachmentFileDownloader,
                audioPlayback = container.audioPlaybackController,
                attachmentSaver = container.attachmentSaver,
                composerRequests = composerRequests,
                onContentReady = onChatContentReady,
                onChatForegrounded = { container.notifier.cancelAll() },
            )
        }
        composable<Menu> {
            val container = (LocalContext.current.applicationContext as JarvisApplication).container
            val vm: MenuViewModel = viewModel(
                factory = MenuViewModel.factory(
                    container.sessionRepository,
                    container.appsCache,
                    container.appOrderStore,
                ),
            )
            val state by vm.state.collectAsStateWithLifecycle()

            LaunchedEffect(state.signedOut) {
                if (state.signedOut) {
                    // Clear the whole signed-in stack — Menu and the Chat it opened over.
                    // Popping only Menu would strand Chat, still holding the just-revoked
                    // session, one back-press from re-appearing.
                    navController.navigate(Welcome) {
                        popUpTo(Chat) { inclusive = true }
                    }
                }
            }

            MenuPanelScreen(
                state = state,
                onBack = { navController.popBackStack() },
                onSignOut = vm::signOut,
                onOpenApp = { ns -> navController.navigate(AppScreen(ns)) },
                onEnterEditApps = vm::enterEditMode,
                onExitEditApps = vm::exitEditMode,
                onMoveApp = vm::moveApp,
            )
        }
        composable<AppScreen> { backStackEntry ->
            val route = backStackEntry.toRoute<AppScreen>()
            val entry = AppCatalog.entries[route.ns]
            // The grid only ever navigates with a namespace it drew, so a miss here means
            // a restored back stack naming an app this build no longer registers.
            if (entry == null) {
                LaunchedEffect(route.ns) { navController.popBackStack() }
            } else {
                val container = (LocalContext.current.applicationContext as JarvisApplication).container
                entry.screen(
                    AppScreenArgs(
                        ns = route.ns,
                        // The agent's own name for the app, which the grid is already
                        // showing; the namespace is the only other name there is.
                        name = container.appsCache.lastKnown()
                            .firstOrNull { it.ns == route.ns }
                            ?.name
                            ?.takeIf { it.isNotBlank() }
                            ?: route.ns,
                        icon = entry.icon,
                        tagline = entry.tagline,
                        path = route.path,
                        isFile = route.file,
                        onOpenFile = { path ->
                            navController.navigate(AppScreen(route.ns, path, file = true))
                        },
                        onBack = { navController.popBackStack() },
                    ),
                )
            }
        }
    }
}
