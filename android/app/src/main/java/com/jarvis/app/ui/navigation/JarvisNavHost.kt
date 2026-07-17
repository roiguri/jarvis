package com.jarvis.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.connect.HealthApi
import com.jarvis.app.ui.menu.MenuPanelScreen
import com.jarvis.app.ui.menu.MenuViewModel
import com.jarvis.app.ui.onboarding.connect.ConnectUrlScreen
import com.jarvis.app.ui.onboarding.connect.ConnectVerifyScreen
import com.jarvis.app.ui.onboarding.connect.ConnectVerifyUiState
import com.jarvis.app.ui.onboarding.connect.ConnectViewModel
import com.jarvis.app.ui.onboarding.signin.SignInPhase
import com.jarvis.app.ui.onboarding.signin.SignInScreen
import com.jarvis.app.ui.onboarding.signin.SignInViewModel
import com.jarvis.app.ui.onboarding.welcome.WelcomeScreen

/**
 * The onboarding navigation graph. It grows one destination at a time as screens
 * land; this increment carries Welcome, the connect sub-flow, sign-in, and the menu.
 */
@Composable
fun JarvisNavHost(
    healthApi: HealthApi,
    startDestination: Destination = Welcome,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
) {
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
                onEditAddress = { navController.popBackStack() },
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
                    // Clears the onboarding stack so back from the menu does not
                    // return to sign-in.
                    navController.navigate(Menu) {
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
        composable<Menu> {
            val container = (LocalContext.current.applicationContext as JarvisApplication).container
            val vm: MenuViewModel = viewModel(factory = MenuViewModel.factory(container.sessionRepository))
            val state by vm.state.collectAsStateWithLifecycle()

            LaunchedEffect(state.signedOut) {
                if (state.signedOut) {
                    // Pop the current Menu entry inclusive, so back after sign-out does
                    // not return to it. Popping *to the start destination* (as sign-in
                    // does) is a no-op here — sign-in already cleared it from the stack,
                    // so Menu is the only entry left to pop.
                    navController.navigate(Welcome) {
                        popUpTo(Menu) { inclusive = true }
                    }
                }
            }

            MenuPanelScreen(
                state = state,
                onBack = { navController.popBackStack() },
                onSignOut = vm::signOut,
            )
        }
    }
}
