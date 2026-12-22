package com.ojo.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ojo.app.BuildConfig
import com.ojo.app.data.cache.OjoCacheManager
import com.ojo.app.data.update.AppUpdateManager
import com.ojo.app.data.update.DownloadProgress
import com.ojo.app.data.update.ReleaseInfo
import com.ojo.app.data.update.UpdateConfig
import com.ojo.app.ui.theme.OjoMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Shared Dreamy Purple dialog shell for cold-start update prompt, manual update check prompt,
 * and "帮助与关于 → 当前版本" release notes dialog.
 */
@Composable
fun OjoReleaseNotesDialog(
    title: String,
    versionBadge: String,
    metaLine: String?,
    markdown: String,
    onDismissRequest: () -> Unit,
    extraContent: @Composable () -> Unit = {},
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        shape = OjoDialogTokens.DialogShape,
        tonalElevation = OjoDialogTokens.DialogTonalElevation,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = versionBadge,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    if (!metaLine.isNullOrBlank()) {
                        Text(
                            text = metaLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        width = 0.8.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 80.dp, max = 260.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        OjoMarkdownText(markdown = markdown)
                    }
                }
                extraContent()
            }
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}

@Composable
fun VersionNotesDialog(
    versionName: String = BuildConfig.VERSION_NAME,
    versionCode: Int = BuildConfig.VERSION_CODE,
    markdown: String,
    onDismiss: () -> Unit,
) {
    OjoReleaseNotesDialog(
        title = "版本更新说明",
        versionBadge = versionName,
        metaLine = "构建 #$versionCode",
        markdown = markdown,
        onDismissRequest = onDismiss,
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Text(
                    text = "我知道了",
                    fontWeight = FontWeight.Medium,
                )
            }
        },
    )
}

@Composable
fun AppUpdateDialog(
    release: ReleaseInfo,
    updateConfig: UpdateConfig,
    updateManager: AppUpdateManager,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isDownloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<DownloadProgress?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            downloadJob?.cancel()
            downloadJob = null
        }
    }

    val sizeLabel = remember(release.apkSizeBytes) {
        if (release.apkSizeBytes > 0L) OjoCacheManager.formatBytes(release.apkSizeBytes) else null
    }
    val metaLine = remember(release.tagName, sizeLabel) {
        buildString {
            append("${BuildConfig.VERSION_NAME} → ${release.tagName}")
            if (!sizeLabel.isNullOrBlank()) {
                append(" · $sizeLabel")
            }
        }
    }
    val channelHint = remember(updateConfig) {
        if (updateConfig.useMirror) {
            "将通过 ${updateConfig.activeMirrorDisplayName()} 镜像加速下载"
        } else {
            "将通过 GitHub 直连下载"
        }
    }

    OjoReleaseNotesDialog(
        title = "发现新版本",
        versionBadge = release.tagName,
        metaLine = metaLine,
        markdown = release.releaseNotes,
        onDismissRequest = {
            if (!isDownloading) onDismiss()
        },
        extraContent = {
            AnimatedContent(
                targetState = isDownloading,
                transitionSpec = {
                    fadeIn(OjoMotion.microEnterFadeSpec()) togetherWith
                        fadeOut(OjoMotion.microExitFadeSpec())
                },
                label = "updateDialogFooterState",
            ) { downloading ->
                if (downloading) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                    ) {
                        val p = progress
                        if (p != null && p.fraction >= 0f) {
                            LinearProgressIndicator(
                                progress = { p.fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainer,
                                strokeCap = StrokeCap.Round,
                            )
                            Spacer(modifier = Modifier.height(7.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "通道：${p.sourceLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "${OjoCacheManager.formatBytes(p.downloadedBytes)} / ${OjoCacheManager.formatBytes(p.totalBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainer,
                                strokeCap = StrokeCap.Round,
                            )
                            Spacer(modifier = Modifier.height(7.dp))
                            Text(
                                text = "正在连接加速通道…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                    ) {
                        Text(
                            text = channelHint,
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        )
                        if (!errorMessage.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = errorMessage.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (isDownloading) {
                TextButton(
                    onClick = {
                        downloadJob?.cancel()
                        downloadJob = null
                        isDownloading = false
                        progress = null
                        errorMessage = null
                    },
                ) {
                    Text(
                        text = "取消下载",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Button(
                    onClick = {
                        isDownloading = true
                        errorMessage = null
                        progress = null
                        downloadJob = scope.launch {
                            try {
                                val downloadResult = updateManager.downloadApk(
                                    context = context,
                                    release = release,
                                    config = updateConfig,
                                    onProgress = { progress = it },
                                )
                                isDownloading = false
                                downloadJob = null
                                downloadResult.onSuccess { apkFile ->
                                    val installRes = updateManager.launchApkInstaller(context, apkFile)
                                    if (installRes.isSuccess) {
                                        onDismiss()
                                    } else {
                                        errorMessage = installRes.exceptionOrNull()?.message ?: "无法拉起系统安装器"
                                    }
                                }.onFailure { t ->
                                    if (t !is CancellationException) {
                                        errorMessage = t.message ?: "下载失败，请检查网络或切换镜像源"
                                    }
                                }
                            } catch (_: CancellationException) {
                                isDownloading = false
                                downloadJob = null
                            }
                        }
                    },
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Text(
                        text = if (errorMessage != null) "重试下载" else "立即更新",
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        },
        dismissButton = if (isDownloading) {
            null
        } else {
            {
                TextButton(onClick = onDismiss) {
                    Text(
                        text = "稍后再说",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}
