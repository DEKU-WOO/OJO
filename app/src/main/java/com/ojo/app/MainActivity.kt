package com.ojo.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ojo.app.data.cache.CacheConfig
import com.ojo.app.data.preferences.ThemeMode
import com.ojo.app.data.session.AuthState
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.CaptchaDialog
import com.ojo.app.ui.home.OjoHomeScreen
import com.ojo.app.ui.login.LoginScreen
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
        val feedPreferences = app.feedPreferences
        val sessionStorage = app.sessionStorage
        val captchaManager = app.captchaManager
        val weiboHttpClient = app.weiboHttpClient
        val feedRepository = app.feedRepository

        setContent {
            val themeMode by themePreferences.themeMode.collectAsStateWithLifecycle(
                initialValue = ThemeMode.SYSTEM,
            )
            val cacheConfig by cachePreferences.cacheConfig.collectAsStateWithLifecycle(
                initialValue = CacheConfig(),
            )
            val authState by sessionStorage.authState.collectAsStateWithLifecycle()
            val currentSession by sessionStorage.currentSession.collectAsStateWithLifecycle()
            val pendingCaptcha by captchaManager.pendingChallenge.collectAsStateWithLifecycle()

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
                Box(modifier = Modifier.fillMaxSize()) {
                    when (val state = authState) {
                        is AuthState.Authenticated -> {
                            OjoHomeScreen(
                                session = state.session,
                                feedRepository = feedRepository,
                                feedPreferences = feedPreferences,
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
                                onSignOutSafely = {
                                    scope.launch {
                                        sessionStorage.clearSessionSafely("侧边栏主动退出登录")
                                    }
                                },
                            )
                        }

                        AuthState.Unauthenticated -> {
                            LoginScreen(
                                weiboHttpClient = weiboHttpClient,
                                sessionStorage = sessionStorage,
                                expiredReason = null,
                            )
                        }

                        is AuthState.Expired -> {
                            LoginScreen(
                                weiboHttpClient = weiboHttpClient,
                                sessionStorage = sessionStorage,
                                expiredReason = state.reason,
                            )
                        }
                    }

                    val activeCaptcha = pendingCaptcha
                    if (activeCaptcha != null) {
                        CaptchaDialog(
                            challenge = activeCaptcha,
                            initialMobileCookies = currentSession?.mobileCookies.orEmpty(),
                            onSolved = { mobile, desktop, xsrf ->
                                scope.launch {
                                    captchaManager.resolve(
                                        updatedMobileCookies = mobile,
                                        updatedDesktopCookies = desktop,
                                        updatedXsrfToken = xsrf,
                                    )
                                }
                            },
                            onDismiss = {
                                scope.launch {
                                    captchaManager.cancel()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
