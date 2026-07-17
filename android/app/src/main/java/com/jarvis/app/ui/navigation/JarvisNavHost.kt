package com.jarvis.app.ui.navigation

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.jarvis.app.data.connect.HealthApi
import com.jarvis.app.ui.onboarding.connect.ConnectUrlScreen
import com.jarvis.app.ui.onboarding.connect.ConnectVerifyScreen
import com.jarvis.app.ui.onboarding.connect.ConnectVerifyUiState
import com.jarvis.app.ui.onboarding.connect.ConnectViewModel
import com.jarvis.app.ui.onboarding.welcome.WelcomeScreen

/**
 * The onboarding navigation graph. It grows one destination at a time as screens
 * land; this increment carries Welcome and the connect sub-flow.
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

            // TEMP(skeleton): a verified host has nowhere to go until the sign-in
            // screen exists, so surface success as a toast to give the drive visible
            // feedback. The real connect -> sign-in edge replaces this.
            val context = LocalContext.current
            LaunchedEffect(state) {
                if (state is ConnectVerifyUiState.Verified) {
                    Toast.makeText(
                        context,
                        "Verified ${route.baseUrl}",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }

            ConnectVerifyScreen(
                state = state,
                displayUrl = route.baseUrl,
                onRetry = vm::retry,
                onEditAddress = { navController.popBackStack() },
            )
        }
    }
}
