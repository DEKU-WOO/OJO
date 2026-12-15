package com.ojo.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ojo.app.data.cache.CacheConfig
import com.ojo.app.data.preferences.ThemeMode
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.home.OjoHomeScreen
import com.ojo.app.ui.theme.OjoTheme
import com.ojo.app.ui.theme.isOjoDarkTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as OjoApplication
        val themePreferences = app.themePreferences
        val cachePreferences = app.cachePreferences

        setContent {
            val themeMode by themePreferences.themeMode.collectAsStateWithLifecycle(
                initialValue = ThemeMode.SYSTEM,
            )
            val cacheConfig by cachePreferences.cacheConfig.collectAsStateWithLifecycle(
                initialValue = CacheConfig(),
            )
            val darkTheme = isOjoDarkTheme(themeMode)
            val scope = rememberCoroutineScope()

            // Synchronize system status bar & navigation bar icon contrast in the exact same frame
            SideEffect {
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
            }

            OjoTheme(darkTheme = darkTheme) {
                OjoHomeScreen(
                    themeMode = themeMode,
                    cacheConfig = cacheConfig,
                    onSelectThemeMode = { mode ->
                        OjoAppLogger.i("Theme", "切换外观主题 -> ${mode.label}")
                        scope.launch {
                            themePreferences.setThemeMode(mode)
                        }
                    },
                    onSelectAutoCleanDays = { days ->
                        scope.launch { cachePreferences.setAutoCleanDays(days) }
                    },
                    onSelectTimelineMaxCount = { count ->
                        scope.launch { cachePreferences.setTimelineMaxCount(count) }
                    },
                    onSelectMediaDiskCacheLimit = { limit ->
                        scope.launch { cachePreferences.setMediaDiskCacheLimit(limit) }
                    },
                )
            }
        }
    }
}
