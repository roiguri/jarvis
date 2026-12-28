package com.jarvis.app.ui.navigation

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.jarvis.app.BuildConfig
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.composer.ComposerRequests
import com.jarvis.app.data.connect.HealthApi
import com.jarvis.app.data.live.LivePreferences
import com.jarvis.app.data.navigation.NavigationIntent
import com.jarvis.app.data.navigation.NavigationIntents
import com.jarvis.app.ui.apps.AppCatalog
import com.jarvis.app.ui.apps.AppScreenArgs
import com.jarvis.app.ui.chat.BubblePreviews
import com.jarvis.app.ui.chat.ChatScreen
import com.jarvis.app.ui.chat.ChatViewModel
import com.jarvis.app.ui.chat.LocalBubblePreviews
import com.jarvis.app.ui.chat.attachments.LocalVideoMedia
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.live.LiveCallChipModel
import com.jarvis.app.ui.live.LiveCallChipState
import com.jarvis.app.ui.live.LiveScreen
import com.jarvis.app.ui.live.LocalLiveCall
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.jarvis.app.ui.menu.AppsDrawer
import com.jarvis.app.ui.menu.MenuViewModel
import com.jarvis.app.ui.search.SearchScreen
import com.jarvis.app.ui.search.SearchViewModel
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
import com.jarvis.app.ui.settings.SettingsScreen
import com.jarvis.app.ui.settings.SettingsViewModel
import kotlinx.coroutines.launch

/**
 * The navigation graph: Welcome, the connect sub-flow, sign-in, the chat thread (the signed-in
 * landing), and an app's own screen.
 *
 * **The apps drawer is not in it, and that is the point** — it is state on the chat screen, so
 * opening it navigates nowhere and chat is never popped. `docs/design/navigation.md` owns the
 * stack's rules, including why the drawer is scoped to `Chat` rather than wrapped around this
 * whole graph.
 */
@Composable
fun JarvisNavHost(
    healthApi: HealthApi,
    composerRequests: ComposerRequests,
    startDestination: Destination = Welcome,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    navigationIntents: NavigationIntents,
    onChatContentReady: () -> Unit = {},
) {
    // The navigation seam: two routing sources, kept in their own shapes because they are not
    // the same kind of thing. See NavigationIntent's own doc and navigation.md for the fuller
    // reasoning; the short version rides with each effect below.
    val navigationIntent by navigationIntents.pending.collectAsStateWithLifecycle()
    val currentEntry by navController.currentBackStackEntryAsState()
    val pendingRequest by composerRequests.pending.collectAsStateWithLifecycle()

    // A pairing link never navigates straight into verify: it routes to a
    // confirmation, because the link chose the host we are about to ask for a
    // password on. Works from a cold start and from onNewIntent alike.
    //
    // This is an EVENT — fire once, consume, done — so it is keyed on the intent alone,
    // never on the current destination: unlike a share, there is nothing left to re-check
    // once it has been acted on.
    LaunchedEffect(navigationIntent) {
        val intent = navigationIntent as? NavigationIntent.Pairing ?: return@LaunchedEffect
        navController.navigate(ConnectConfirm(intent.baseUrl)) {
            // A new pairing link supersedes any confirmation already showing — same
            // host or a different one — and never stacks two. Without this,
            // launchSingleTop dedups by route alone and a second link to a
            // different host is silently ignored while the first confirm is up.
            popUpTo<ConnectConfirm> { inclusive = true }
            launchSingleTop = true
        }
        navigationIntents.consume()
    }

    // Debug-only route jump (`scripts/app_verify.py nav <route>`). Strictly gated on
    // BuildConfig.DEBUG and requires the signed-in Chat root on the back stack so it never
    // bypasses onboarding or authentication.
    LaunchedEffect(navigationIntent) {
        val intent = navigationIntent as? NavigationIntent.DebugDestination ?: return@LaunchedEffect
        navigationIntents.consume()
        if (!BuildConfig.DEBUG) return@LaunchedEffect
        val destination = DebugRoute.parse(intent.route) ?: return@LaunchedEffect
        val hasChatRoot = runCatching { navController.getBackStackEntry<Chat>() }.isSuccess
        if (!hasChatRoot) return@LaunchedEffect
        if (destination == Chat) {
            navController.popBackStack<Chat>(inclusive = false)
        } else {
            navController.navigate(destination) {
                popUpTo<Chat> { inclusive = false }
                launchSingleTop = true
            }
        }
    }

    // A tapped notification routes to Chat from wherever the tap actually resumed — an app, a
    // media preview, the drawer — because MainActivity is singleTask and would otherwise simply
    // restore whatever was already on top. An EVENT, same as the pairing link above: keyed on the
    // intent alone, never on the current destination.
    //
    // Deliberately does NOT consume it. Chat's own foreground-return effect is the one place that
    // claims a tap (`ChatScreen`'s own doc on `navigationIntents` has the reasoning) — it needs
    // the claim to happen synchronously, ahead of its own landing decision, and racing that
    // against a second claim here would let whichever wins first leave the other reading an
    // already-empty slot. Navigating off the live value without claiming it is safe here only
    // because doing so twice costs nothing: `launchSingleTop` makes a repeat navigate to an
    // already-current Chat a no-op, which is exactly the shape of the "already on Chat, scrolled
    // up, backgrounded, tapped" case this exists for — the activity just resumes, no navigation
    // fires at all, and Chat's own effect is what has to do the forcing.
    LaunchedEffect(navigationIntent) {
        if (navigationIntent !is NavigationIntent.NotificationTap) return@LaunchedEffect
        navController.navigate(Chat) {
            // Return to the Chat already on the stack rather than stacking a second one, the same
            // shape the composer's own share-routing already uses below.
            popUpTo<Chat> { inclusive = false }
            launchSingleTop = true
        }
    }

    // A tap on the Live call notification or a `jarvis://live` deep link. Requires the signed-in
    // Chat root, so a tap after sign-out cannot open Live past onboarding; Live sits above Chat,
    // the same as the Return-to-Live bar's own navigate.
    LaunchedEffect(navigationIntent) {
        if (navigationIntent !is NavigationIntent.OpenLive) return@LaunchedEffect
        navigationIntents.consume()
        val hasChatRoot = runCatching { navController.getBackStackEntry<Chat>() }.isSuccess
        if (!hasChatRoot) return@LaunchedEffect
        navController.navigate(Live) {
            popUpTo<Chat> { inclusive = false }
            launchSingleTop = true
        }
    }

    // A `jarvis://app/<ns>` or `jarvis://app/collections/<id>` deep link. Requires the signed-in
    // Chat root (never bypasses onboarding) and a catalogued namespace.
    LaunchedEffect(navigationIntent) {
        val intent = navigationIntent as? NavigationIntent.OpenApp ?: return@LaunchedEffect
        navigationIntents.consume()
        val hasChatRoot = runCatching { navController.getBackStackEntry<Chat>() }.isSuccess
        if (!hasChatRoot) return@LaunchedEffect
        if (intent.ns !in AppCatalog.entries) return@LaunchedEffect
        navController.navigate(AppScreen(ns = intent.ns, path = intent.path)) {
            popUpTo<Chat> { inclusive = false }
            launchSingleTop = true
        }
    }

    // A `jarvis://voice` deep link routes to Chat without claiming the intent when signed in:
    // ChatScreen's own collector claims it via `consumeStartVoiceMessage()` once composed so
    // routing and recording startup never race. When unauthenticated, discard it here so it cannot
    // sit waiting and auto-record after a later sign-in.
    LaunchedEffect(navigationIntent) {
        if (navigationIntent !is NavigationIntent.StartVoiceMessage) return@LaunchedEffect
        val hasChatRoot = runCatching { navController.getBackStackEntry<Chat>() }.isSuccess
        if (!hasChatRoot) {
            navigationIntents.consumeStartVoiceMessage()
            return@LaunchedEffect
        }
        navController.navigate(Chat) {
            popUpTo<Chat> { inclusive = false }
            launchSingleTop = true
        }
    }

    // A share is delivered to whatever the app was last showing — the activity is singleTask, so
    // nothing about the intent moves the user off an app screen. Only the chat can compose it, so
    // a request waiting while an app is on top routes there.
    //
    // This is a LEVEL, not an event — "is there content, and is an app screen on top of it" has
    // to be re-checked every time either half changes, because the answer can flip back to true
    // after being false (cancelling an unrelated pairing confirmation and returning to the same
    // app screen, with the share still unclaimed, is exactly that flip). So this reads
    // `composerRequests.pending` directly rather than through `NavigationIntents` — consuming it
    // as a one-shot event would throw away that it is still waiting. See navigation.md.
    //
    // **An app screen is now the only signed-in destination this can apply to.** The menu used to
    // be a second one; it is a drawer over the chat now, so a share arriving while it is open
    // finds the chat already current and needs the drawer dismissed rather than a navigation.
    // That cannot be driven from this value: with the chat composed, its own collector claims the
    // request and empties this flow before a recomposition ever carries the non-null through. The
    // drawer closes off `ChatScreen`'s `onComposerRequestApplied` instead, which fires from the
    // collector that did the claiming.
    //
    // The signed-in surface is named rather than the onboarding ones, and the direction is the
    // point: an unlisted destination added later simply does not route, where an unlisted
    // ONBOARDING destination would send a share into a chat with no session behind it.
    LaunchedEffect(pendingRequest, currentEntry) {
        val entry = currentEntry ?: return@LaunchedEffect
        if (pendingRequest == null) return@LaunchedEffect
        if (!entry.routesWaitingShareToChat()) return@LaunchedEffect
        navController.navigate(Chat) {
            // Return to the chat already on the stack rather than stacking a second one over it,
            // which would leave two Chat entries and two of everything they own.
            popUpTo<Chat> { inclusive = false }
            launchSingleTop = true
        }
    }

    // Chat and an app push; everything else keeps the framework's fade. `ScreenTransitions` carries
    // why the fade was wrong for that one pair and right for the rest.
    val reducedMotion = rememberReducedMotion()
    val appContainer = (LocalContext.current.applicationContext as? JarvisApplication)?.container
    val liveChipFlow = remember(appContainer) {
        appContainer?.liveSessionController?.uiState
            ?.map { LiveCallChipModel.from(it) }
            ?.distinctUntilChanged()
    }
    val liveChipModel = liveChipFlow?.collectAsStateWithLifecycle(initialValue = null)?.value
    val openLive: () -> Unit = remember(navController) {
        { navController.navigate(Live) { launchSingleTop = true } }
    }
    val liveCall = remember(liveChipModel, openLive) {
        liveChipModel?.let { LiveCallChipState(ui = it, onOpenLive = openLive) }
    }

    // The active call reaches the headers as a chip (`LiveCallChip`) rather than a strip above
    // every screen: the strip pushed each page down for the length of the call, and the system's
    // own call chip and notification already cover the screens without a header chip.
    CompositionLocalProvider(LocalLiveCall provides liveCall) {
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = modifier.fillMaxSize(),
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
        composable<Chat>(
            // Only against an app. Signing out also leaves the chat, and animating that as though
            // it were going one level deeper would say the wrong thing about where you just went.
            // Two different boundaries, two different motions. An app is somewhere else, so
            // the thread pushes out under it; search is an overlay, so the thread does not
            // move at all — None, not null, because null falls back to the NavHost default
            // and fades the thread out under the arriving surface.
            exitTransition = {
                when {
                    targetState.isAppScreen() || targetState.isSettings() -> pushExit(reducedMotion)
                    targetState.isSearch() -> ExitTransition.None
                    targetState.isLive() -> fadeOut(tween(if (reducedMotion) 0 else 180))
                    else -> null
                }
            },
            popEnterTransition = {
                when {
                    initialState.isAppScreen() || initialState.isSettings() -> popPushEnter(reducedMotion)
                    initialState.isSearch() -> EnterTransition.None
                    initialState.isLive() -> fadeIn(tween(if (reducedMotion) 0 else 200))
                    else -> null
                }
            },
        ) {
            val container = (LocalContext.current.applicationContext as JarvisApplication).container
            val context = LocalContext.current
            val coroutineScope = rememberCoroutineScope()
            val drawerState = rememberDrawerState(DrawerValue.Closed)
            val menuVm: MenuViewModel = viewModel(
                factory = MenuViewModel.factory(
                    container.sessionRepository,
                    container.appsCache,
                    container.appOrderStore,
                    container.appQueryClient,
                ),
            )
            val menuState by menuVm.state.collectAsStateWithLifecycle()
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
                    container.notifiedCursorStore,
                    container.composerDraft,
                    container.photoEditRenderer,
                    container.videoMedia,
                    container.messageSubmitter,
                    container.linkPreviews,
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
                val granted =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                val alreadyAsked = container.notificationPermissionStore.wasAsked()
                if (!granted && !alreadyAsked) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            // The list is re-read on every open, and this is the seam that makes that true —
            // the view-model is built once for this whole visit to Chat and would otherwise
            // never refresh again. See MenuViewModel.opened().
            //
            // Keyed on `targetValue`, so it fires as the drawer STARTS opening rather than once
            // it has landed: the refresh gets the whole slide-in to complete, and whatever it
            // changes changes while the panel is still moving instead of twitching after it
            // settles.
            LaunchedEffect(drawerState.targetValue) {
                if (drawerState.targetValue == DrawerValue.Open) menuVm.opened()
            }

            // Back closing the drawer needs nothing here: ModalNavigationDrawer installs its own
            // DrawerPredictiveBackHandler while it is open. A second handler would only race it.
            ModalNavigationDrawer(
                drawerState = drawerState,
                // **One flag, two behaviours, and only one of them is unwanted.** `gesturesEnabled`
                // governs the swipe AND whether tapping the scrim dismisses — so switching it off
                // outright takes tap-to-close with it. Enabled only once the drawer is opening:
                // closed, nothing can swipe it open, so an edge swipe stays the system's back
                // gesture, which owns both edges and would otherwise be competing with us. Open,
                // the scrim dismisses and the sheet can be swiped away, neither of which conflicts
                // with anything — the drawer is covering the screen by then.
                //
                // `targetValue`, not `isOpen`: `isOpen` only turns true once the open animation
                // has settled, leaving a tap during the slide-in doing nothing.
                gesturesEnabled = drawerState.targetValue == DrawerValue.Open,
                drawerContent = {
                    AppsDrawer(
                        state = menuState,
                        onClose = { coroutineScope.launch { drawerState.close() } },
                        onOpenApp = { ns ->
                            // Closed on the way out, not on the way back: the drawer is
                            // state on this screen, so leaving it open would have it still
                            // standing there behind the app the moment back returns.
                            coroutineScope.launch { drawerState.close() }
                            navController.navigate(AppScreen(ns))
                        },
                        onMoveApp = menuVm::moveApp,
                        onOpenSettings = {
                            // Closed on the way out, for the same reason as an app's row.
                            coroutineScope.launch { drawerState.close() }
                            navController.navigate(Settings)
                        },
                    )
                },
            ) {
                CompositionLocalProvider(
                    LocalVideoMedia provides container.videoMedia,
                    LocalBubblePreviews provides remember { BubblePreviews(container.linkPreviews, container.linkPreviewImageLoader) },
                ) {
                    ChatScreen(
                        viewModel = vm,
                        onOpenDrawer = { coroutineScope.launch { drawerState.open() } },
                        onOpenSearch = { navController.navigate(Search) },
                        imageLoader = container.attachmentImageLoader,
                        linkPreviewImageLoader = container.linkPreviewImageLoader,
                        fileDownloader = container.attachmentFileDownloader,
                        audioPlayback = container.audioPlaybackController,
                        attachmentSaver = container.attachmentSaver,
                        composerRequests = composerRequests,
                        navigationIntents = navigationIntents,
                        onContentReady = onChatContentReady,
                        onChatForegrounded = { container.notifier.cancelAll() },
                        // A share landing while the drawer is open used to route out of the menu,
                        // because the menu was a screen. It is a panel over this one now, so there is
                        // nothing to navigate away from — and the composer the share just went into is
                        // behind it until this closes it.
                        onComposerRequestApplied = { coroutineScope.launch { drawerState.close() } },
                        onOpenLive = openLive,
                        liveActive = liveChipModel?.isActive == true,
                    )
                }
            }
        }
        composable<Search>(
            // An overlay that SLIDES: the surface arrives with the apps' own push — opaque
            // the whole way, covering what it passes, so the two top bars never overlap at
            // half opacity the way a fade put them — while the thread beneath declares None
            // and does not move. A card over a frozen page, not travel and not a dissolve.
            enterTransition = { if (initialState.isChat()) pushEnter(reducedMotion) else null },
            popExitTransition = { if (targetState.isChat()) popPushExit(reducedMotion) else null },
        ) {
            val container = (LocalContext.current.applicationContext as JarvisApplication).container
            val vm: SearchViewModel = viewModel(
                factory = SearchViewModel.factory(
                    container.sessionRepository,
                    container.searchApi,
                ),
            )
            val unreadCount by container.messageCache.unreadCountFlow()
                .collectAsStateWithLifecycle(initialValue = 0)
            SearchScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onOpenMessage = { id ->
                    // Submitted before the pop, so the intent is already waiting when Chat's
                    // collector wakes — the other order races the recomposition.
                    container.navigationIntents.submit(NavigationIntent.ShowMessage(id))
                    navController.popBackStack()
                },
                unreadCount = unreadCount,
            )
        }
        composable<Settings>(
            // The apps' push, against the chat only: Settings is somewhere else, one level over
            // the thread.
            enterTransition = { if (initialState.isChat()) pushEnter(reducedMotion) else null },
            popExitTransition = { if (targetState.isChat()) popPushExit(reducedMotion) else null },
        ) {
            val container = (LocalContext.current.applicationContext as JarvisApplication).container
            val vm: SettingsViewModel = viewModel(
                factory = SettingsViewModel.factory(
                    container.themePreferenceStore,
                    container.sessionRepository,
                    cancelAllNotifications = container.notifier::cancelAll,
                    nextAlarmStore = container.nextAlarmPreferenceStore,
                    nextAlarmSyncer = container.nextAlarmSyncer,
                    livePreferencesStore = container.livePreferencesStore,
                    onSignOutLive = container.liveSessionController::endSession,
                ),
            )
            val settingsState by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(settingsState.signedOut) {
                if (settingsState.signedOut) {
                    // Clear the whole signed-in stack, Settings and Chat both. Popping less would
                    // strand Chat, still holding the just-revoked session, one back-press from
                    // re-appearing.
                    navController.navigate(Welcome) {
                        popUpTo(Chat) { inclusive = true }
                    }
                }
            }
            val unreadCount by container.messageCache.unreadCountFlow()
                .collectAsStateWithLifecycle(initialValue = 0)
            SettingsScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                unreadCount = unreadCount,
            )
        }
        composable<Live>(
            enterTransition = {
                val ms = if (reducedMotion) 0 else 180
                fadeIn(tween(ms))
            },
            exitTransition = {
                val ms = if (reducedMotion) 0 else 150
                fadeOut(tween(ms)) + scaleOut(tween(ms), targetScale = 0.96f)
            },
            popEnterTransition = {
                val ms = if (reducedMotion) 0 else 180
                fadeIn(tween(ms))
            },
            popExitTransition = {
                val ms = if (reducedMotion) 0 else 150
                fadeOut(tween(ms)) + scaleOut(tween(ms), targetScale = 0.96f)
            },
        ) {
            val container = (LocalContext.current.applicationContext as JarvisApplication).container
            val baseUrl by produceState<String?>(initialValue = null, container.sessionRepository) {
                value = container.sessionRepository.currentSession()?.connection?.baseUrl
            }
            val livePrefs by container.livePreferencesStore.prefs.collectAsStateWithLifecycle(
                initialValue = LivePreferences(),
            )
            LiveScreen(
                controller = container.liveSessionController,
                messageCache = container.messageCache,
                actionCoordinator = container.blockActionCoordinator,
                imageLoader = container.attachmentImageLoader,
                attachmentBaseUrl = baseUrl,
                onMinimize = { navController.popBackStack<Live>(inclusive = true) },
                onOpenInChat = { navController.popBackStack<Chat>(inclusive = false) },
                // Pops Live itself, not "whatever is on top": a call can end from the
                // notification or the idle timeout while this screen also hangs up, and a
                // second close must not pop the chat underneath.
                onClose = { navController.popBackStack<Live>(inclusive = true) },
                livePrefs = livePrefs,
            )
        }
        composable<AppScreen>(
            // Against the chat only. Nothing is declared for the app-to-app case — a file opening
            // over a listing keeps the default, because it is this app going deeper rather than a
            // new place, and a push would make a file read as far away as a whole app.
            enterTransition = { if (initialState.isChat()) pushEnter(reducedMotion) else null },
            popExitTransition = { if (targetState.isChat()) popPushExit(reducedMotion) else null },
        ) { backStackEntry ->
            val route = backStackEntry.toRoute<AppScreen>()
            val entry = AppCatalog.entries[route.ns]
            // The drawer only ever navigates with a namespace it drew, so a miss here means
            // a restored back stack naming an app this build no longer registers.
            if (entry == null) {
                LaunchedEffect(route.ns) { navController.popBackStack() }
            } else {
                val container = (LocalContext.current.applicationContext as JarvisApplication).container
                // Read once here rather than by each app screen, so an app never gains its own
                // reach into chat's cache (apps.md) — every screen only ever sees the plain Int
                // AppHeader draws. Off-chat this is only as live as sync: SSE is chat-scoped, so
                // Room moves only when a push tickle's syncOnce merges.
                val unreadCount by container.messageCache.unreadCountFlow()
                    .collectAsStateWithLifecycle(initialValue = 0)
                entry.screen(
                    AppScreenArgs(
                        ns = route.ns,
                        // The agent's own name for the app, which the drawer is already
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
                        unreadCount = unreadCount,
                    ),
                )
            }
        }
    }
    }
}

/**
 * Whether a share waiting on this destination is routed to the chat. True exactly for the
 * signed-in destinations that cover the chat, because only the chat can compose a share and it is
 * not composed while one of these is on top.
 *
 * **The list is named, so a new destination of that kind must be added here** — one left off
 * holds a share unseen, which is how search did. The direction is deliberate: listing the
 * signed-in surfaces rather than excluding the onboarding ones means a forgotten onboarding
 * destination fails safe, instead of routing a share into a chat with no session behind it.
 */
internal fun NavBackStackEntry.routesWaitingShareToChat(): Boolean = isAppScreen() || isSearch() || isSettings() || isLive()
