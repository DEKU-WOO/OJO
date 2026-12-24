package com.ojo.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ojo.app.data.ai.AiEngineMode
import com.ojo.app.data.ai.AiHealthChecker
import com.ojo.app.data.ai.AiPreferencesRepository
import com.ojo.app.data.ai.AiPreferencesState
import com.ojo.app.data.backup.BackupRepository
import com.ojo.app.data.cache.AutoCleanDays
import com.ojo.app.data.cache.CacheConfig
import com.ojo.app.data.cache.CacheStatsSnapshot
import com.ojo.app.data.cache.MediaDiskCacheLimit
import com.ojo.app.data.cache.OjoCacheManager
import com.ojo.app.data.cache.TimelineMaxCount
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.media.FeedImageQualityPolicy
import com.ojo.app.data.media.MediaQualityConfig
import com.ojo.app.data.media.MediaQualityManager
import com.ojo.app.data.media.OjoNetworkType
import com.ojo.app.data.media.VideoAutoPlayPolicy
import com.ojo.app.data.media.VideoQualityPolicy
import com.ojo.app.data.preferences.ThemeMode
import com.ojo.app.data.update.AppUpdateManager
import com.ojo.app.data.update.UpdateConfig
import com.ojo.app.data.update.UpdateMirrorOption
import com.ojo.app.diagnostics.CrashReportInfo
import com.ojo.app.diagnostics.LogFilterCategory
import com.ojo.app.diagnostics.LogLevel
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.OjoSnackbarHost
import kotlinx.coroutines.launch

private enum class SettingsPage(
    val title: String,
    val routeName: String,
) {
    MAIN("设置", "settings/main"),
    APPEARANCE("外观与主题", "settings/appearance"),
    MEDIA_QUALITY("媒体与清晰度", "settings/media_quality"),
    AI_ASSISTANT("AI 助手设置", "settings/ai_assistant"),
    FEED_GROUPS("关注分组管理", "settings/feed_groups"),
    BACKUP("备份与恢复", "settings/backup"),
    DEVELOPER("开发者选项", "settings/developer"),
    ABOUT("帮助与关于", "settings/about"),
}

/**
 * Read You spacious two-level Settings architecture preserving OJO's Dreamy Purple palette.
 */
@Composable
fun OjoSettingsScreen(
    feedRepository: FeedRepository,
    backupRepository: BackupRepository,
    themeMode: ThemeMode,
    useDynamicColor: Boolean,
    hapticsEnabled: Boolean,
    mediaQualityConfig: MediaQualityConfig,
    currentNetworkType: OjoNetworkType,
    cacheConfig: CacheConfig,
    updateConfig: UpdateConfig,
    aiPreferencesState: AiPreferencesState,
    aiPreferences: AiPreferencesRepository,
    aiHealthChecker: AiHealthChecker,
    updateManager: AppUpdateManager,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSetUseDynamicColor: (Boolean) -> Unit,
    onSetHapticsEnabled: (Boolean) -> Unit,
    onSelectFeedImageQuality: (FeedImageQualityPolicy) -> Unit,
    onSelectVideoQuality: (VideoQualityPolicy) -> Unit,
    onSelectVideoAutoPlay: (VideoAutoPlayPolicy) -> Unit,
    onSelectDefaultPlaybackSpeed: (Float) -> Unit,
    onSelectAutoCleanDays: (AutoCleanDays) -> Unit,
    onSelectTimelineMaxCount: (TimelineMaxCount) -> Unit,
    onSelectMediaDiskCacheLimit: (MediaDiskCacheLimit) -> Unit,
    onSetAutoCheckUpdate: (Boolean) -> Unit,
    onSetUseMirror: (Boolean) -> Unit,
    onSetSelectedMirror: (UpdateMirrorOption) -> Unit,
    onSetCustomMirrorPrefix: (String) -> Unit,
    onSetAiEnabled: (Boolean) -> Unit,
    onSetAiEngineMode: (AiEngineMode) -> Unit,
    onSetAiIncludeTopComments: (Boolean) -> Unit,
    initialPageRoute: String? = null,
    onBack: () -> Unit,
) {
    val initialPage = remember(initialPageRoute) {
        SettingsPage.entries.firstOrNull { it.routeName == initialPageRoute } ?: SettingsPage.MAIN
    }
    var currentPage by rememberSaveable { mutableStateOf(initialPage) }
    LaunchedEffect(initialPageRoute) {
        if (!initialPageRoute.isNullOrBlank()) {
            SettingsPage.entries.firstOrNull { it.routeName == initialPageRoute }?.let { target ->
                currentPage = target
            }
        }
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(currentPage) {
        OjoAppLogger.setCurrentRoute(currentPage.routeName)
    }

    val handleBack: () -> Unit = {
        if (currentPage == SettingsPage.MAIN) {
            onBack()
        } else {
            currentPage = SettingsPage.MAIN
        }
    }

    val showHint: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    BackHandler(onBack = handleBack)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            OjoSnackbarHost(hostState = snackbarHostState)
        },
    ) { innerPadding ->
        AnimatedContent(
            targetState = currentPage,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            transitionSpec = {
                if (targetState != SettingsPage.MAIN) {
                    (slideInHorizontally { it / 4 } + fadeIn()) togetherWith
                        (slideOutHorizontally { -it / 6 } + fadeOut())
                } else {
                    (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith
                        (slideOutHorizontally { it / 4 } + fadeOut())
                }
            },
            label = "settingsPageTransition",
        ) { page ->
            when (page) {
                SettingsPage.MAIN -> {
                    SettingsMainPage(
                        onBack = onBack,
                        onOpenPage = { target -> currentPage = target },
                    )
                }

                SettingsPage.APPEARANCE -> {
                    SettingsAppearancePage(
                        themeMode = themeMode,
                        useDynamicColor = useDynamicColor,
                        hapticsEnabled = hapticsEnabled,
                        onSelectThemeMode = onSelectThemeMode,
                        onSetUseDynamicColor = onSetUseDynamicColor,
                        onSetHapticsEnabled = onSetHapticsEnabled,
                        onShowHint = showHint,
                        onBack = handleBack,
                    )
                }

                SettingsPage.MEDIA_QUALITY -> {
                    SettingsMediaQualityPage(
                        config = mediaQualityConfig,
                        networkType = currentNetworkType,
                        onSelectFeedImageQuality = onSelectFeedImageQuality,
                        onSelectVideoQuality = onSelectVideoQuality,
                        onSelectVideoAutoPlay = onSelectVideoAutoPlay,
                        onSelectDefaultPlaybackSpeed = onSelectDefaultPlaybackSpeed,
                        onBack = handleBack,
                    )
                }

                SettingsPage.AI_ASSISTANT -> {
                    AiSettingsScreen(
                        state = aiPreferencesState,
                        aiPreferences = aiPreferences,
                        aiHealthChecker = aiHealthChecker,
                        onToggleAiEnabled = onSetAiEnabled,
                        onSelectEngineMode = onSetAiEngineMode,
                        onToggleIncludeTopComments = onSetAiIncludeTopComments,
                        onShowHint = showHint,
                        onBack = handleBack,
                    )
                }

                SettingsPage.FEED_GROUPS -> {
                    FeedGroupManageScreen(
                        feedRepository = feedRepository,
                        onShowHint = showHint,
                        onBack = handleBack,
                    )
                }

                SettingsPage.BACKUP -> {
                    BackupRestoreScreen(
                        backupRepository = backupRepository,
                        onShowHint = showHint,
                        onBack = handleBack,
                    )
                }

                SettingsPage.DEVELOPER -> {
                    SettingsDeveloperPage(
                        cacheConfig = cacheConfig,
                        onSelectAutoCleanDays = onSelectAutoCleanDays,
                        onSelectTimelineMaxCount = onSelectTimelineMaxCount,
                        onSelectMediaDiskCacheLimit = onSelectMediaDiskCacheLimit,
                        onShowHint = showHint,
                        onBack = handleBack,
                    )
                }

                SettingsPage.ABOUT -> {
                    AboutAndHelpScreen(
                        updateConfig = updateConfig,
                        updateManager = updateManager,
                        onSetAutoCheckUpdate = onSetAutoCheckUpdate,
                        onSetUseMirror = onSetUseMirror,
                        onSetSelectedMirror = onSetSelectedMirror,
                        onSetCustomMirrorPrefix = onSetCustomMirrorPrefix,
                        onShowHint = showHint,
                        onBack = handleBack,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadYouSettingsHeader(
    title: String,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .padding(top = 6.dp, bottom = 14.dp),
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.padding(start = 10.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = "返回",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = title,
            fontSize = 30.sp,
            lineHeight = 36.sp,
            fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
    }
}

@Composable
private fun SettingsMainPage(
    onBack: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
            .verticalScroll(rememberScrollState()),
    ) {
        ReadYouSettingsHeader(title = "设置", onBack = onBack)

        SettingsCategoryRow(
            icon = Icons.Outlined.Palette,
            title = "外观与主题",
            subtitle = "深浅色模式、梦幻紫双色板说明",
            onClick = { onOpenPage(SettingsPage.APPEARANCE) },
        )

        SettingsCategoryRow(
            icon = Icons.Outlined.PlayCircleOutline,
            title = "媒体与清晰度",
            subtitle = "WiFi / 流量画质分流与信息流视频自动播放",
            onClick = { onOpenPage(SettingsPage.MEDIA_QUALITY) },
        )

        SettingsCategoryRow(
            icon = Icons.Outlined.AutoAwesome,
            title = "AI 助手设置",
            subtitle = "系统 AI / 自定义 API 切换与解析偏好",
            onClick = { onOpenPage(SettingsPage.AI_ASSISTANT) },
        )

        SettingsCategoryRow(
            icon = Icons.Outlined.Tune,
            title = "关注分组管理",
            subtitle = "自定义主页显示的关注分组与顺序",
            onClick = { onOpenPage(SettingsPage.FEED_GROUPS) },
        )

        SettingsCategoryRow(
            icon = Icons.Outlined.CloudSync,
            title = "备份与恢复",
            subtitle = "本地 JSON 导入导出、WebDAV 云同步与可选密码加密",
            onClick = { onOpenPage(SettingsPage.BACKUP) },
        )

        SettingsCategoryRow(
            icon = Icons.Outlined.Code,
            title = "开发者选项",
            subtitle = "缓存策略与统计、运行与崩溃日志排障",
            onClick = { onOpenPage(SettingsPage.DEVELOPER) },
        )

        SettingsCategoryRow(
            icon = Icons.Outlined.HelpOutline,
            title = "帮助与关于",
            subtitle = "检查更新、镜像源加速、更新日志与默认打开链接",
            onClick = { onOpenPage(SettingsPage.ABOUT) },
        )
    }
}

@Composable
private fun SettingsCategoryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 17.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        Spacer(modifier = Modifier.width(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsAppearancePage(
    themeMode: ThemeMode,
    useDynamicColor: Boolean,
    hapticsEnabled: Boolean,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSetUseDynamicColor: (Boolean) -> Unit,
    onSetHapticsEnabled: (Boolean) -> Unit,
    onShowHint: (String) -> Unit,
    onBack: () -> Unit,
) {
    val supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        ReadYouSettingsHeader(title = "外观与主题", onBack = onBack)

        SettingsSectionLabel(text = "主题模式")

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ThemeMode.entries.forEach { mode ->
                val selected = mode == themeMode
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelectThemeMode(mode) },
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = when (mode) {
                                ThemeMode.SYSTEM -> "随系统"
                                ThemeMode.LIGHT -> "浅色"
                                ThemeMode.DARK -> "深色"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }

        ReadYouSettingItem(
            title = "当前配色方案",
            subtitle = if (useDynamicColor && supportsDynamicColor) {
                "${themeMode.label} · 跟随系统壁纸动态取色"
            } else {
                "${themeMode.label} · 梦幻紫双色板（${themeMode.subtitle}）"
            },
            onClick = {
                val next = when (themeMode) {
                    ThemeMode.SYSTEM -> ThemeMode.LIGHT
                    ThemeMode.LIGHT -> ThemeMode.DARK
                    ThemeMode.DARK -> ThemeMode.SYSTEM
                }
                onSelectThemeMode(next)
            },
        )

        ReadYouSwitchSettingItem(
            title = "动态取色",
            subtitle = if (supportsDynamicColor) {
                "开启后跟随系统壁纸生成配色（仅影响应用内配色，不影响水墨桌面图标）"
            } else {
                "仅 Android 12 及以上系统支持，当前保持默认梦幻紫配色"
            },
            checked = useDynamicColor && supportsDynamicColor,
            enabled = supportsDynamicColor,
            onCheckedChange = { enabled ->
                if (supportsDynamicColor) {
                    onSetUseDynamicColor(enabled)
                } else {
                    onShowHint("当前系统版本低于 Android 12，不支持动态取色")
                }
            },
        )

        Spacer(modifier = Modifier.height(10.dp))
        SettingsSectionLabel(text = "交互反馈")

        ReadYouSwitchSettingItem(
            title = "触觉反馈",
            subtitle = "长按互动、下拉刷新越阈与手势操作时的轻震反馈，关闭后全局静默",
            checked = hapticsEnabled,
            enabled = true,
            onCheckedChange = onSetHapticsEnabled,
        )
    }
}

@Composable
private fun ReadYouSwitchSettingItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.45f),
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.45f),
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun SettingsMediaQualityPage(
    config: MediaQualityConfig,
    networkType: OjoNetworkType,
    onSelectFeedImageQuality: (FeedImageQualityPolicy) -> Unit,
    onSelectVideoQuality: (VideoQualityPolicy) -> Unit,
    onSelectVideoAutoPlay: (VideoAutoPlayPolicy) -> Unit,
    onSelectDefaultPlaybackSpeed: (Float) -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        ReadYouSettingsHeader(title = "媒体与清晰度", onBack = onBack)

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 6.dp),
        ) {
            Text(
                text = "当前网络环境：${networkType.label}（以下策略实时生效；全屏看图与保存原图始终优先拉取 large 原图）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        SettingsSectionLabel(text = "信息流图片清晰度")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FeedImageQualityPolicy.entries.forEach { policy ->
                val selected = policy == config.feedImageQuality
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelectFeedImageQuality(policy) },
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = policy.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Text(
            text = config.feedImageQuality.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        )

        Spacer(modifier = Modifier.height(12.dp))
        SettingsSectionLabel(text = "视频清晰度策略")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VideoQualityPolicy.entries.forEach { policy ->
                val selected = policy == config.videoQuality
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelectVideoQuality(policy) },
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = policy.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Text(
            text = config.videoQuality.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        )

        Spacer(modifier = Modifier.height(12.dp))
        SettingsSectionLabel(text = "信息流视频自动播放")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VideoAutoPlayPolicy.entries.forEach { policy ->
                val selected = policy == config.videoAutoPlay
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onSelectVideoAutoPlay(policy) },
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = policy.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Text(
            text = config.videoAutoPlay.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        )

        Spacer(modifier = Modifier.height(12.dp))
        SettingsSectionLabel(text = "默认播放速度")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MediaQualityManager.PLAYBACK_SPEED_OPTIONS.chunked(3).forEach { rowSpeeds ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowSpeeds.forEach { speed ->
                        val selected = kotlin.math.abs(speed - config.defaultPlaybackSpeed) < 0.01f
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelectDefaultPlaybackSpeed(speed) },
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = MediaQualityManager.formatPlaybackSpeed(speed),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
        Text(
            text = "当前默认 ${MediaQualityManager.formatPlaybackSpeed(config.defaultPlaybackSpeed)}（全屏内点按或长按滑选仅对当前视频生效，切换视频自动恢复默认倍速）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun SettingsDeveloperPage(
    cacheConfig: CacheConfig,
    onSelectAutoCleanDays: (AutoCleanDays) -> Unit,
    onSelectTimelineMaxCount: (TimelineMaxCount) -> Unit,
    onSelectMediaDiskCacheLimit: (MediaDiskCacheLimit) -> Unit,
    onShowHint: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val logs by OjoAppLogger.logs.collectAsStateWithLifecycle()
    val lastCrash by OjoAppLogger.lastCrash.collectAsStateWithLifecycle()
    var stats by remember { mutableStateOf(CacheStatsSnapshot()) }
    var isScanning by remember { mutableStateOf(false) }
    var crashExpanded by remember { mutableStateOf(false) }
    var selectedLogFilter by remember { mutableStateOf(LogFilterCategory.ALL) }

    val filteredLogs = remember(logs, selectedLogFilter) {
        if (selectedLogFilter == LogFilterCategory.ALL) {
            logs
        } else {
            logs.filter { it.matches(selectedLogFilter) }
        }
    }

    val exportSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { targetUri ->
        if (targetUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val content = OjoAppLogger.buildMergedDiskExportText(
                cacheConfigSummary = cacheConfig.toSummaryLine(),
                cacheStatsSummary = stats.toSummaryText(),
            )
            OjoAppLogger.writeTextToUri(context, targetUri, content)
                .onSuccess {
                    OjoAppLogger.i("Diagnostics", "已通过 SAF 导出完整滚动日志 (${content.length} 字符)")
                    onShowHint("已导出完整诊断日志")
                }
                .onFailure { err ->
                    OjoAppLogger.e("Diagnostics", "SAF 导出日志失败", err)
                    onShowHint("导出失败：${err.message ?: "未知错误"}")
                }
        }
    }

    val refreshStats: () -> Unit = {
        scope.launch {
            isScanning = true
            stats = OjoCacheManager.scanStats(context, cacheConfig)
            isScanning = false
        }
    }

    LaunchedEffect(cacheConfig) {
        stats = OjoCacheManager.scanStats(context, cacheConfig)
        OjoAppLogger.refreshLastCrash()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp),
    ) {
        ReadYouSettingsHeader(title = "开发者选项", onBack = onBack)

        // ==================== Upper Half: Cache Stats & Configurable Limits ====================
        SettingsSectionLabel(text = "媒体与时间线缓存统计")

        CacheStatsCard(
            stats = stats,
            isScanning = isScanning,
            onRefresh = {
                OjoAppLogger.d("CacheManager", "手动刷新缓存统计")
                refreshStats()
            },
        )

        Spacer(modifier = Modifier.height(16.dp))

        SettingsSectionLabel(text = "自动清理周期（留新清旧）")
        CapsuleSingleChoiceRow(
            options = AutoCleanDays.entries,
            selected = cacheConfig.autoCleanDays,
            labelOf = { it.label },
            onSelect = onSelectAutoCleanDays,
        )

        Spacer(modifier = Modifier.height(10.dp))

        SettingsSectionLabel(text = "时间线保留条数上限")
        CapsuleSingleChoiceRow(
            options = TimelineMaxCount.entries,
            selected = cacheConfig.timelineMaxCount,
            labelOf = { it.label },
            onSelect = onSelectTimelineMaxCount,
        )

        Spacer(modifier = Modifier.height(10.dp))

        SettingsSectionLabel(text = "媒体磁盘缓存上限（图片与视频缓存池）")
        CapsuleSingleChoiceRow(
            options = MediaDiskCacheLimit.entries,
            selected = cacheConfig.mediaDiskCacheLimit,
            labelOf = { it.label },
            onSelect = onSelectMediaDiskCacheLimit,
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Dual cache cleanup capsule buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalButton(
                onClick = {
                    scope.launch {
                        OjoCacheManager.clearMediaCache(context)
                        stats = OjoCacheManager.scanStats(context, cacheConfig)
                        onShowHint("已清空媒体缓存与临时文件")
                    }
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text("清空媒体缓存")
            }

            Button(
                onClick = {
                    scope.launch {
                        OjoCacheManager.clearTimelineCache(context)
                        stats = OjoCacheManager.scanStats(context, cacheConfig)
                        onShowHint("已清空时间线缓存")
                    }
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text("清空时间线缓存")
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 24.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        Spacer(modifier = Modifier.height(16.dp))

        // ==================== Lower Half: Runtime & Crash Logs ====================
        SettingsSectionLabel(text = "运行与崩溃日志（调试排障）")

        val crashStatusText = lastCrash?.let { "有（${it.timestampShort}）" } ?: "无"
        Text(
            text = "运行日志 ${logs.size}/${OjoAppLogger.MAX_LOG_ENTRIES} 条（滚动上限 2MB，已自动脱敏） | 崩溃：$crashStatusText",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )

        if (lastCrash != null) {
            Spacer(modifier = Modifier.height(8.dp))
            CrashSummaryCard(
                crash = lastCrash!!,
                expanded = crashExpanded,
                onToggleExpand = { crashExpanded = !crashExpanded },
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Screen-internal lightweight browse filter chips (does NOT affect copying recent 200 logs)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LogFilterCategory.entries.forEach { filter ->
                val selected = filter == selectedLogFilter
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable { selectedLogFilter = filter },
                ) {
                    Text(
                        text = filter.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Fixed ~10-line height (230.dp) independently scrollable monospace log viewer
        // Fully swallows boundary overscroll & residual fling so outer settings page never scrolls
        val logScrollBoundaryBlocker = remember {
            object : NestedScrollConnection {
                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset = Offset(0f, available.y)

                override suspend fun onPostFling(
                    consumed: Velocity,
                    available: Velocity,
                ): Velocity = Velocity(0f, available.y)
            }
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .height(230.dp)
                .nestedScroll(logScrollBoundaryBlocker),
        ) {
            if (filteredLogs.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (logs.isEmpty()) "暂无运行日志" else "当前筛选下暂无匹配日志",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(items = filteredLogs, key = { it.id }) { entry ->
                        Text(
                            text = entry.formatted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = when (entry.level) {
                                LogLevel.ERROR -> MaterialTheme.colorScheme.error
                                LogLevel.WARN -> MaterialTheme.colorScheme.tertiary
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Primary row: Copy latest 200 full chronological logs (unaffected by filter) + Clear
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalButton(
                onClick = {
                    val payload = OjoAppLogger.buildClipboardPayload()
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("OJO 调试日志", payload))
                    OjoAppLogger.i("Diagnostics", "已复制最近 200 条完整调试日志 (${payload.length} 字符)")
                    onShowHint("已复制最近 200 条完整日志")
                },
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier.weight(1.6f),
            ) {
                Text(
                    text = "复制最近 200 条",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 13.sp,
                )
            }

            OutlinedButton(
                onClick = {
                    OjoAppLogger.clearAllLogs()
                    crashExpanded = false
                    selectedLogFilter = LogFilterCategory.ALL
                    onShowHint("已清空运行日志与崩溃记录")
                },
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.weight(0.9f),
            ) {
                Text(
                    text = "清空",
                    maxLines = 1,
                    fontSize = 13.sp,
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Secondary row: SAF export merging ojo_prev.log + ojo_current.log
        OutlinedButton(
            onClick = {
                exportSafLauncher.launch(OjoAppLogger.suggestedExportFileName())
            },
            shape = RoundedCornerShape(999.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
        ) {
            Text(
                text = "导出完整日志 (.txt)",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun CacheStatsCard(
    stats: CacheStatsSnapshot,
    isScanning: Boolean,
    onRefresh: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "存储空间与条目统计",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                IconButton(
                    onClick = onRefresh,
                    enabled = !isScanning,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "刷新缓存统计",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "已用 ${OjoCacheManager.formatBytes(stats.totalUsedBytes)} / 上限 ${OjoCacheManager.formatBytes(stats.totalLimitBytes)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(modifier = Modifier.height(8.dp))

            LinearProgressIndicator(
                progress = { stats.usageFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                strokeCap = StrokeCap.Round,
            )

            Spacer(modifier = Modifier.height(12.dp))

            StatMetricRow(
                label = "时间线数据库",
                value = "${stats.timelineItemCount} 条 · ${OjoCacheManager.formatBytes(stats.timelineDbBytes)} (${stats.timelineTimeRange})",
            )
            StatMetricRow(
                label = "图片磁盘缓存",
                value = "${OjoCacheManager.formatBytes(stats.imageCacheBytes)} / ${OjoCacheManager.formatBytes(stats.imageCacheLimitBytes)} (${stats.imageCacheFileCount} 文件)",
            )
            StatMetricRow(
                label = "视频磁盘缓存",
                value = "${OjoCacheManager.formatBytes(stats.videoCacheBytes)} / ${OjoCacheManager.formatBytes(stats.videoCacheLimitBytes)} (${stats.videoCacheFileCount} 文件)",
            )
            StatMetricRow(
                label = "待清理临时文件",
                value = "${stats.tempFileCount} 个 (${OjoCacheManager.formatBytes(stats.tempFileBytes)})",
            )
            StatMetricRow(
                label = "上次自动清理",
                value = stats.formatLastAutoCleanLabel(),
            )

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "本次运行缓存命中统计",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.height(6.dp))

            StatMetricRow(
                label = "缓存命中",
                value = "内存 ${stats.memoryHits} 次 · 磁盘 ${stats.diskHits} 次",
            )
            StatMetricRow(
                label = "网络加载",
                value = "成功 ${stats.networkSuccess} 次 · 失败 ${stats.networkFailure} 次",
            )
            StatMetricRow(
                label = "当前内存缓存占用",
                value = OjoCacheManager.formatBytes(stats.memoryCacheUsedBytes),
            )
        }
    }
}

@Composable
private fun StatMetricRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun <T> CapsuleSingleChoiceRow(
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onSelect(option) },
            ) {
                Box(
                    modifier = Modifier.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labelOf(option),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun CrashSummaryCard(
    crash: CrashReportInfo,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onToggleExpand),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "检测到最近一次崩溃（${crash.timestampShort}）",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = crash.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "折叠堆栈" else "展开堆栈",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
            }

            if (expanded) {
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.25f),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = crash.fullText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

@Composable
private fun ReadYouSettingItem(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
