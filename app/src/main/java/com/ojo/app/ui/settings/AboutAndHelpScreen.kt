package com.ojo.app.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ojo.app.BuildConfig
import com.ojo.app.data.update.AppUpdateManager
import com.ojo.app.data.update.ReleaseInfo
import com.ojo.app.data.update.UpdateConfig
import com.ojo.app.data.update.UpdateMirrorOption
import com.ojo.app.ui.components.AppUpdateDialog
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoDialogTokens
import com.ojo.app.ui.components.OjoMarkdownText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun AboutAndHelpScreen(
    updateConfig: UpdateConfig,
    updateManager: AppUpdateManager,
    onSetAutoCheckUpdate: (Boolean) -> Unit,
    onSetUseMirror: (Boolean) -> Unit,
    onSetSelectedMirror: (UpdateMirrorOption) -> Unit,
    onSetCustomMirrorPrefix: (String) -> Unit,
    onShowHint: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isCheckingUpdate by remember { mutableStateOf(false) }
    var pendingRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var showVersionNotesDialog by remember { mutableStateOf(false) }
    var showMirrorPickerDialog by remember { mutableStateOf(false) }
    var customPrefixDraft by remember(updateConfig.customMirrorPrefix) {
        mutableStateOf(updateConfig.customMirrorPrefix)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
            .verticalScroll(rememberScrollState()),
    ) {
        // Read You large header
        Column(
            modifier = Modifier
                .fillMaxWidth()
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
                text = "帮助与关于",
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }

        // Section 1: Version & Updates
        SectionHeaderLabel("版本与更新")

        AboutActionRow(
            icon = Icons.Outlined.Info,
            title = "当前版本",
            subtitle = "点击查看当前版本更新说明",
            trailing = {
                Text(
                    text = BuildConfig.VERSION_NAME,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
            },
            onClick = { showVersionNotesDialog = true },
        )

        AboutActionRow(
            icon = Icons.Outlined.SystemUpdate,
            title = "检查更新",
            subtitle = if (isCheckingUpdate) {
                "正在连接 GitHub Releases 检查最新版本…"
            } else {
                "检测最新构建并通过镜像加速覆盖安装"
            },
            trailing = {
                if (isCheckingUpdate) {
                    OjoDangoWaveLoadingIndicator(compact = true)
                }
            },
            onClick = {
                if (!isCheckingUpdate) {
                    isCheckingUpdate = true
                    scope.launch {
                        val res = updateManager.checkLatestRelease(updateConfig)
                        isCheckingUpdate = false
                        res.onSuccess { check ->
                            if (check.hasNewVersion) {
                                pendingRelease = check.latestRelease
                            } else {
                                onShowHint("当前已是最新版本 (${BuildConfig.VERSION_NAME})")
                            }
                        }.onFailure { t ->
                            onShowHint("检查更新失败：${t.message ?: "请检查网络连接"}")
                        }
                    }
                }
            },
        )

        AboutSwitchRow(
            title = "自动检查更新",
            subtitle = "冷启动进入主页后静默检查新版本",
            checked = updateConfig.autoCheckUpdate,
            onCheckedChange = onSetAutoCheckUpdate,
        )

        AboutSwitchRow(
            title = "使用镜像源",
            subtitle = "优先通过镜像加速下载更新，失败时自动回退直连",
            checked = updateConfig.useMirror,
            onCheckedChange = onSetUseMirror,
        )

        AboutActionRow(
            icon = Icons.Outlined.Language,
            title = "镜像源",
            subtitle = updateConfig.activeMirrorDisplayName(),
            onClick = { showMirrorPickerDialog = true },
        )

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 24.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
        Spacer(modifier = Modifier.height(10.dp))

        // Section 2: Links & System integration
        SectionHeaderLabel("链接与系统集成")

        AboutActionRow(
            icon = Icons.Outlined.Link,
            title = "默认打开链接",
            subtitle = "用大眼仔打开微博链接",
            onClick = {
                val opened = openAppByDefaultSettings(context)
                if (!opened) {
                    onShowHint("无法直接打开系统默认链接设置，请在应用信息中手动配置")
                }
            },
        )

        Spacer(modifier = Modifier.height(24.dp))
    }

    val releaseToInstall = pendingRelease
    if (releaseToInstall != null) {
        AppUpdateDialog(
            release = releaseToInstall,
            updateConfig = updateConfig,
            updateManager = updateManager,
            onDismiss = { pendingRelease = null },
        )
    }

    if (showVersionNotesDialog) {
        val currentVersionMarkdown = remember {
            """
            ### 构建信息
            - 当前版本：`${BuildConfig.VERSION_NAME}`（构建号 `#${BuildConfig.VERSION_CODE}`）
            #### 核心特性
            - **登录与安全**：双域名 WebView 登录与 Android Keystore `AES-GCM` 加密会话、全局风控滑块协调器。
            - **顺序阅读闭环**：记住上次关注分组与横向分组栏自动露头、切分组自动原地锚定刷新、M3 Expressive 下拉刷新对称接力与长文四道安全阀预加载。
            - **卡片与互动**：五等分操作栏接通真实微博收藏闭环、月饼花边大 V 徽章、团子 AI 矢量图标、转发大图画廊与视频/外链卡片。
            - **自动更新**：支持 GitHub Releases 自动发布、国内镜像源加速下载与无缝覆盖安装。
            """.trimIndent()
        }
        AlertDialog(
            onDismissRequest = { showVersionNotesDialog = false },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("大眼仔 OJO ${BuildConfig.VERSION_NAME}") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    OjoMarkdownText(markdown = currentVersionMarkdown)
                }
            },
            confirmButton = {
                TextButton(onClick = { showVersionNotesDialog = false }) {
                    Text("知道了")
                }
            },
        )
    }

    if (showMirrorPickerDialog) {
        var tempSelected by remember(updateConfig.selectedMirror) {
            mutableStateOf(updateConfig.selectedMirror)
        }
        val customMirrorRequester = remember { BringIntoViewRequester() }
        AlertDialog(
            onDismissRequest = { showMirrorPickerDialog = false },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("选择更新镜像源") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    UpdateMirrorOption.entries.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { tempSelected = option }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = tempSelected == option,
                                onClick = { tempSelected = option },
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (option.defaultPrefix.isNotBlank()) {
                                    Text(
                                        text = option.defaultPrefix,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    if (tempSelected == UpdateMirrorOption.CUSTOM) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = customPrefixDraft,
                            onValueChange = { customPrefixDraft = it },
                            label = { Text("自定义加速前缀 URL") },
                            placeholder = { Text("例如：https://ghfast.top/") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .bringIntoViewRequester(customMirrorRequester)
                                .onFocusChanged { focusState ->
                                    if (focusState.isFocused) {
                                        scope.launch {
                                            delay(220)
                                            customMirrorRequester.bringIntoView()
                                        }
                                    }
                                },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSetSelectedMirror(tempSelected)
                        if (tempSelected == UpdateMirrorOption.CUSTOM) {
                            onSetCustomMirrorPrefix(customPrefixDraft)
                        }
                        showMirrorPickerDialog = false
                    },
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showMirrorPickerDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun SectionHeaderLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

@Composable
private fun AboutActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(18.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
private fun AboutSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(start = 64.dp, end = 24.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

private fun openAppByDefaultSettings(context: Context): Boolean {
    val pkgUri = Uri.parse("package:${context.packageName}")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val openByDefaultIntent = Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, pkgUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(openByDefaultIntent) }.isSuccess) {
            return true
        }
    }
    val fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching { context.startActivity(fallbackIntent) }.isSuccess
}
