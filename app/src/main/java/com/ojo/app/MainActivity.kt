package com.ojo.app

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ojo.app.data.ai.AiPreferencesState
import com.ojo.app.data.cache.CacheConfig
import com.ojo.app.data.media.MediaQualityConfig
import com.ojo.app.data.media.OjoNetworkType
import com.ojo.app.data.media.OjoPlayerPool
import com.ojo.app.data.preferences.ThemeMode
import com.ojo.app.data.session.AuthState
import com.ojo.app.data.update.UpdateConfig
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.CaptchaDialog
import com.ojo.app.ui.home.OjoHomeScreen
import com.ojo.app.ui.login.LoginScreen
import com.ojo.app.ui.theme.DarkBackground
import com.ojo.app.ui.theme.LightBackground
import com.ojo.app.ui.theme.OjoTheme
import com.ojo.app.ui.theme.isOjoDarkTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val app = application as OjoApplication
        val themePreferences = app.themePreferences
        val cachePreferences = app.cachePreferences
        val feedPreferences = app.feedPreferences
        val updatePreferences = app.updatePreferences
        val aiPreferences = app.aiPreferences
        val aiHealthChecker = app.aiHealthChecker
        val aiChatEngine = app.aiChatEngine
        val mediaQualityManager = app.mediaQualityManager
        val appUpdateManager = app.appUpdateManager
        val sessionStorage = app.sessionStorage
        val captchaManager = app.captchaManager
        val weiboHttpClient = app.weiboHttpClient
        val feedRepository = app.feedRepository
        val postDetailRepository = app.postDetailRepository
        val userProfileRepository = app.userProfileRepository
        val discoverRepository = app.discoverRepository
        val messageRepository = app.messageRepository
        val messagePollingManager = app.messagePollingManager
        val backupRepository = app.backupRepository
        val postChangeBus = app.postChangeBus

        setContent {
            val themeMode by themePreferences.themeMode.collectAsStateWithLifecycle(
                initialValue = ThemeMode.SYSTEM,
            )
            val useDynamicColor by themePreferences.useDynamicColor.collectAsStateWithLifecycle(
                initialValue = false,
            )
            val hapticsEnabled by themePreferences.hapticsEnabled.collectAsStateWithLifecycle(
                initialValue = true,
            )
            val cacheConfig by cachePreferences.cacheConfig.collectAsStateWithLifecycle(
                initialValue = CacheConfig(),
            )
            val updateConfig by updatePreferences.updateConfig.collectAsStateWithLifecycle(
                initialValue = UpdateConfig(),
            )
            val aiPreferencesState by aiPreferences.state.collectAsStateWithLifecycle(
                initialValue = AiPreferencesState(),
            )
            val mediaQualityConfig by mediaQualityManager.config.collectAsStateWithLifecycle(
                initialValue = MediaQualityConfig(),
            )
            val currentNetworkType by mediaQualityManager.networkType.collectAsStateWithLifecycle(
                initialValue = OjoNetworkType.WIFI,
            )
            val authState by sessionStorage.authState.collectAsStateWithLifecycle()
            val currentSession by sessionStorage.currentSession.collectAsStateWithLifecycle()
            val pendingCaptcha by captchaManager.pendingChallenge.collectAsStateWithLifecycle()

            val darkTheme = isOjoDarkTheme(themeMode)
            val scope = rememberCoroutineScope()
            var isFullscreenMediaActive by remember { mutableStateOf(false) }
            var isFullscreenBarsHidden by remember { mutableStateOf(false) }

            // Single authoritative source of truth for Activity system bars & icon contrast
            SideEffect {
                val windowBgColor = if (darkTheme) DarkBackground.toArgb() else LightBackground.toArgb()
                window.setBackgroundDrawable(ColorDrawable(windowBgColor))
                if (!isFullscreenMediaActive) {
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
                applyAuthoritativeSystemBars(
                    window = window,
                    darkTheme = darkTheme,
                    isFullscreenActive = isFullscreenMediaActive,
                    isFullscreenBarsHidden = isFullscreenBarsHidden,
                )
            }

            OjoTheme(
                darkTheme = darkTheme,
                useDynamicColor = useDynamicColor,
                hapticsEnabled = hapticsEnabled,
            ) {
                val activeBgArgb = MaterialTheme.colorScheme.background.toArgb()
                SideEffect {
                    window.setBackgroundDrawable(ColorDrawable(activeBgArgb))
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    when (val state = authState) {
                        is AuthState.Authenticated -> {
                            OjoHomeScreen(
                                session = state.session,
                                feedRepository = feedRepository,
                                postDetailRepository = postDetailRepository,
                                userProfileRepository = userProfileRepository,
                                discoverRepository = discoverRepository,
                                messageRepository = messageRepository,
                                messagePollingManager = messagePollingManager,
                                backupRepository = backupRepository,
                                okHttpClient = weiboHttpClient.okHttpClient,
                                postChangeBus = postChangeBus,
                                feedPreferences = feedPreferences,
                                themeMode = themeMode,
                                useDynamicColor = useDynamicColor,
                                hapticsEnabled = hapticsEnabled,
                                mediaQualityConfig = mediaQualityConfig,
                                currentNetworkType = currentNetworkType,
                                cacheConfig = cacheConfig,
                                updateConfig = updateConfig,
                                aiPreferencesState = aiPreferencesState,
                                aiPreferences = aiPreferences,
                                aiHealthChecker = aiHealthChecker,
                                aiChatEngine = aiChatEngine,
                                updateManager = appUpdateManager,
                                onSelectThemeMode = { mode ->
                                    OjoAppLogger.i("Theme", "切换外观主题 -> ${mode.label}")
                                    scope.launch {
                                        themePreferences.setThemeMode(mode)
                                    }
                                },
                                onSetUseDynamicColor = { enabled ->
                                    OjoAppLogger.i("Theme", "动态取色 -> $enabled")
                                    scope.launch {
                                        themePreferences.setUseDynamicColor(enabled)
                                    }
                                },
                                onSetHapticsEnabled = { enabled ->
                                    OjoAppLogger.i("Settings", "触觉反馈 -> $enabled")
                                    scope.launch {
                                        themePreferences.setHapticsEnabled(enabled)
                                    }
                                },
                                onSelectFeedImageQuality = { policy ->
                                    scope.launch { mediaQualityManager.setFeedImageQuality(policy) }
                                },
                                onSelectVideoQuality = { policy ->
                                    scope.launch { mediaQualityManager.setVideoQuality(policy) }
                                },
                                onSelectVideoAutoPlay = { policy ->
                                    scope.launch { mediaQualityManager.setVideoAutoPlay(policy) }
                                },
                                onSelectDefaultPlaybackSpeed = { speed ->
                                    scope.launch { mediaQualityManager.setDefaultPlaybackSpeed(speed) }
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
                                onSetAutoCheckUpdate = { enabled ->
                                    scope.launch { updatePreferences.setAutoCheckUpdate(enabled) }
                                },
                                onSetUseMirror = { enabled ->
                                    scope.launch { updatePreferences.setUseMirror(enabled) }
                                },
                                onSetSelectedMirror = { mirror ->
                                    scope.launch { updatePreferences.setSelectedMirror(mirror) }
                                },
                                onSetCustomMirrorPrefix = { prefix ->
                                    scope.launch { updatePreferences.setCustomMirrorPrefix(prefix) }
                                },
                                onSetAiEnabled = { enabled ->
                                    scope.launch { aiPreferences.setAiEnabled(enabled) }
                                },
                                onSetAiEngineMode = { mode ->
                                    scope.launch { aiPreferences.setAiEngineMode(mode) }
                                },
                                onSetAiIncludeTopComments = { enabled ->
                                    scope.launch { aiPreferences.setIncludeTopComments(enabled) }
                                },
                                onFullscreenSystemBarStateChange = { active, barsHidden ->
                                    val effectiveHidden = if (active) barsHidden else false
                                    isFullscreenMediaActive = active
                                    isFullscreenBarsHidden = effectiveHidden
                                    applyAuthoritativeSystemBars(
                                        window = window,
                                        darkTheme = darkTheme,
                                        isFullscreenActive = active,
                                        isFullscreenBarsHidden = effectiveHidden,
                                    )
                                },
                                onSignOutSafely = {
                                    messagePollingManager.resetForSignOut()
                                    scope.launch {
                                        runCatching { messageRepository.clearAllReadStates() }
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

    override fun onStop() {
        super.onStop()
        OjoPlayerPool.pause()
    }

    override fun onDestroy() {
        if (isFinishing) {
            OjoPlayerPool.release()
            (application as? OjoApplication)?.messagePollingManager?.release()
        }
        super.onDestroy()
    }
}

private fun applyAuthoritativeSystemBars(
    window: Window,
    darkTheme: Boolean,
    isFullscreenActive: Boolean,
    isFullscreenBarsHidden: Boolean,
) {
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    if (isFullscreenActive) {
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        if (isFullscreenBarsHidden) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    } else {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        controller.show(WindowInsetsCompat.Type.systemBars())
        controller.isAppearanceLightStatusBars = !darkTheme
        controller.isAppearanceLightNavigationBars = !darkTheme
    }
}
