package com.jarvis.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.jarvis.app.ui.navigation.JarvisNavHost
import com.jarvis.app.ui.navigation.Welcome
import com.jarvis.app.ui.theme.JarvisTheme

/**
 * Hosts the onboarding NavHost.
 *
 * `darkTheme = false` is forced because there is no dark palette yet — only a
 * placeholder (see Theme.kt); `dynamicColor = false` keeps the wallpaper from
 * repainting the app's own accent.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as JarvisApplication).container
        setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    // TEMP(skeleton): the start is hardcoded to Welcome. Real startup
                    // routing (resolveStartup -> the right screen) and splash-gating
                    // land with the shell hardening.
                    JarvisNavHost(
                        healthApi = container.healthApi,
                        startDestination = Welcome,
                    )
                }
            }
        }
    }
}
