package com.jarvis.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.jarvis.app.ui.theme.JarvisTheme

/**
 * The app's single activity.
 *
 * `darkTheme = false` is forced because there is no dark palette — only a
 * placeholder (see Theme.kt). `dynamicColor = false` keeps the wallpaper from
 * repainting the app's own accent.
 *
 * TODO: startup routing, the pairing-link intent, and the splash that waits on
 * them — docs/JARVIS_APP_IMPL.md, M1.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {}
            }
        }
    }
}
