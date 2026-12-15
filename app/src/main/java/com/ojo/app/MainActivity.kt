package com.ojo.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ojo.app.data.preferences.ThemeMode
import com.ojo.app.ui.home.OjoHomeScreen
import com.ojo.app.ui.theme.OjoTheme
import com.ojo.app.ui.theme.isOjoDarkTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val themePreferences = (application as OjoApplication).themePreferences

        setContent {
            val themeMode by themePreferences.themeMode.collectAsStateWithLifecycle(
                initialValue = ThemeMode.SYSTEM,
            )
            val darkTheme = isOjoDarkTheme(themeMode)
            val scope = rememberCoroutineScope()

            // Synchronize system status bar & navigation bar icon contrast with active purple theme
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                )
                onDispose {}
            }

            OjoTheme(darkTheme = darkTheme) {
                OjoHomeScreen(
                    themeMode = themeMode,
                    onSelectThemeMode = { mode ->
                        scope.launch {
                            themePreferences.setThemeMode(mode)
                        }
                    },
                )
            }
        }
    }
}
