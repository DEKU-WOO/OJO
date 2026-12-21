package com.ojo.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ojo.app.BuildConfig
import com.ojo.app.data.cache.OjoCacheManager
import com.ojo.app.data.update.AppUpdateManager
import com.ojo.app.data.update.DownloadProgress
import com.ojo.app.data.update.ReleaseInfo
import com.ojo.app.data.update.UpdateConfig
import kotlinx.coroutines.launch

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

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        shape = OjoDialogTokens.DialogShape,
        tonalElevation = OjoDialogTokens.DialogTonalElevation,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = {
            Column {
                Text(
                    text = "发现新版本 ${release.tagName}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "当前 ${BuildConfig.VERSION_NAME} · 加速源：${updateConfig.activeMirrorDisplayName()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    OjoMarkdownText(
                        markdown = release.releaseNotes,
                    )
                }

                if (isDownloading) {
                    Spacer(modifier = Modifier.height(14.dp))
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
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "通道：${p.sourceLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "${OjoCacheManager.formatBytes(p.downloadedBytes)} / ${OjoCacheManager.formatBytes(p.totalBytes)}",
                                style = MaterialTheme.typography.labelSmall,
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
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "正在连接镜像加速通道…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isDownloading,
                onClick = {
                    isDownloading = true
                    errorMessage = null
                    progress = null
                    scope.launch {
                        val downloadResult = updateManager.downloadApk(
                            context = context,
                            release = release,
                            config = updateConfig,
                            onProgress = { progress = it },
                        )
                        isDownloading = false
                        downloadResult.onSuccess { apkFile ->
                            val installRes = updateManager.launchApkInstaller(context, apkFile)
                            if (installRes.isSuccess) {
                                onDismiss()
                            } else {
                                errorMessage = installRes.exceptionOrNull()?.message ?: "无法拉起系统安装器"
                            }
                        }.onFailure { t ->
                            errorMessage = t.message ?: "下载失败，请检查网络或切换镜像源"
                        }
                    }
                },
            ) {
                Text(if (isDownloading) "下载中…" else if (errorMessage != null) "重试下载" else "立即更新")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isDownloading,
                onClick = onDismiss,
            ) {
                Text("稍后再说")
            }
        },
    )
}
