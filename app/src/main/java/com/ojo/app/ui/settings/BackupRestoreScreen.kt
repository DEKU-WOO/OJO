package com.ojo.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ojo.app.data.backup.BackupRepository
import com.ojo.app.data.backup.BackupSettingsState
import com.ojo.app.data.backup.ParsedBackupEnvelope
import com.ojo.app.data.backup.RestoreMode
import com.ojo.app.data.backup.WebDavConfig
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoDialogTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class PendingRestoreRequest(
    val parsed: ParsedBackupEnvelope,
    val fromWebDav: Boolean,
    val sourceLabel: String,
)

private data class WebDavDiagnosisBanner(
    val isSuccess: Boolean,
    val message: String,
)

@Composable
fun BackupRestoreScreen(
    backupRepository: BackupRepository,
    onShowHint: (String) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // Keep nullable initial state so we NEVER hydrate form fields with empty defaults before DataStore emits
    val persistedSettings by backupRepository.settingsState.collectAsStateWithLifecycle(
        initialValue = null,
    )
    val settings = persistedSettings ?: BackupSettingsState()

    // WebDAV draft form state (hydrated exactly once after persisted DataStore payload arrives)
    var serverUrl by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var appPassword by remember { mutableStateOf("") }
    var remoteDir by remember { mutableStateOf(WebDavConfig.DEFAULT_REMOTE_DIR) }
    var hasHydratedForm by remember { mutableStateOf(false) }
    var showWebDavPassword by remember { mutableStateOf(false) }

    val isConfigReady = persistedSettings != null && hasHydratedForm

    val serverUrlRequester = remember { BringIntoViewRequester() }
    val usernameRequester = remember { BringIntoViewRequester() }
    val appPasswordRequester = remember { BringIntoViewRequester() }
    val remoteDirRequester = remember { BringIntoViewRequester() }

    LaunchedEffect(persistedSettings) {
        val loaded = persistedSettings ?: return@LaunchedEffect
        if (!hasHydratedForm) {
            serverUrl = loaded.webDavConfig.serverUrl
            username = loaded.webDavConfig.username
            appPassword = loaded.webDavConfig.appPassword
            remoteDir = loaded.webDavConfig.remoteDir
            hasHydratedForm = true
        }
    }

    var isBusy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var webDavBanner by remember { mutableStateOf<WebDavDiagnosisBanner?>(null) }

    // Encryption password setup dialog state
    var showSetPasswordDialog by remember { mutableStateOf(false) }
    var enableAfterPasswordSave by remember { mutableStateOf(false) }

    // Restore confirmation dialog state (shared by local SAF & WebDAV)
    var pendingRestore by remember { mutableStateOf<PendingRestoreRequest?>(null) }
    var restoreErrorText by remember { mutableStateOf<String?>(null) }

    fun currentFormWebDavConfig(): WebDavConfig = WebDavConfig(
        serverUrl = serverUrl,
        username = username,
        appPassword = appPassword,
        remoteDir = remoteDir.ifBlank { WebDavConfig.DEFAULT_REMOTE_DIR },
    )

    // SAF CreateDocument launcher (local export)
    val exportSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { targetUri ->
        if (targetUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            busyLabel = "正在导出备份…"
            backupRepository.exportToSafUri(targetUri)
                .onSuccess { msg -> onShowHint(msg) }
                .onFailure { err -> onShowHint("导出失败：${err.message ?: "未知错误"}") }
            isBusy = false
            busyLabel = ""
        }
    }

    // SAF OpenDocument launcher (local import)
    val importSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { sourceUri ->
        if (sourceUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            busyLabel = "正在解析备份…"
            backupRepository.readAndParseSafUri(sourceUri)
                .onSuccess { parsed ->
                    restoreErrorText = null
                    pendingRestore = PendingRestoreRequest(
                        parsed = parsed,
                        fromWebDav = false,
                        sourceLabel = "本地备份文件",
                    )
                }
                .onFailure { err ->
                    onShowHint(err.message ?: "读取备份文件失败")
                }
            isBusy = false
            busyLabel = ""
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp),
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "备份与恢复",
                    fontSize = 30.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                AnimatedVisibility(visible = isBusy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OjoDangoWaveLoadingIndicator(compact = true)
                    }
                }
            }
            if (isBusy && busyLabel.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = busyLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
        }

        // ==================== Section 1: Encryption Protection ====================
        BackupSectionLabel("加密保护")

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "备份加密",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (settings.encryptionEnabled) {
                                "已开启 AES-256-GCM 密码加密"
                            } else {
                                "默认明文 JSON，开启后需密码解密"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = settings.encryptionEnabled,
                        enabled = isConfigReady && !isBusy,
                        onCheckedChange = { checked ->
                            if (!isConfigReady) return@Switch
                            if (checked && !settings.hasEncryptionPassword) {
                                enableAfterPasswordSave = true
                                showSetPasswordDialog = true
                            } else {
                                scope.launch {
                                    backupRepository.setEncryptionEnabled(checked)
                                    onShowHint(if (checked) "已开启备份加密" else "已关闭备份加密")
                                }
                            }
                        },
                    )
                }

                AnimatedVisibility(visible = settings.encryptionEnabled || settings.hasEncryptionPassword) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (settings.hasEncryptionPassword) {
                                    "加密密码已安全保存"
                                } else {
                                    "尚未设置加密密码"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = {
                                enableAfterPasswordSave = false
                                showSetPasswordDialog = true
                            },
                            enabled = !isBusy,
                        ) {
                            Text(if (settings.hasEncryptionPassword) "修改密码" else "设置密码")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "隐私提示：加密后导入与云恢复需输入相同密码；备份文件永远不包含微博登录 Cookie、会话凭证或 st 令牌。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp,
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // ==================== Section 2: Local SAF Backup ====================
        BackupSectionLabel("本地备份")

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Text(
                    text = "通过系统文件选择器单文件导入/导出（免存储权限），包含屏蔽词库、关注分组排序、主题与缓存偏好及自定义 AI 节点与路由偏好。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp,
                )
                if (settings.lastLocalExportAtMillis > 0L) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "上次导出：${BackupRepository.formatTimestamp(settings.lastLocalExportAtMillis)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = {
                            if (settings.encryptionEnabled && !settings.hasEncryptionPassword) {
                                enableAfterPasswordSave = true
                                showSetPasswordDialog = true
                                onShowHint("请先设置备份加密密码")
                            } else {
                                exportSafLauncher.launch(BackupRepository.suggestedBackupFileName())
                            }
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FileUpload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "导出到本地文件",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 13.sp,
                        )
                    }

                    FilledTonalButton(
                        onClick = {
                            importSafLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FileDownload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "从本地文件恢复",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // ==================== Section 3: WebDAV Cloud Sync ====================
        BackupSectionLabel("WebDAV 云同步")

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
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
                        text = if (settings.webDavConfig.isConfigured) "已配置 WebDAV" else "尚未配置 WebDAV",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (settings.webDavConfig.isConfigured) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    Text(
                        text = if (settings.lastWebDavSyncAtMillis > 0L) {
                            "上次同步：${BackupRepository.formatTimestamp(settings.lastWebDavSyncAtMillis)}"
                        } else {
                            "尚未同步"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("服务器地址 URL") },
                    placeholder = { Text("https://dav.jianguoyun.com/dav/") },
                    singleLine = true,
                    enabled = isConfigReady && !isBusy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus(scope, serverUrlRequester),
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("账号") },
                    placeholder = { Text("邮箱或用户名") },
                    singleLine = true,
                    enabled = isConfigReady && !isBusy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus(scope, usernameRequester),
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = appPassword,
                    onValueChange = { appPassword = it },
                    label = { Text("应用密码") },
                    placeholder = { Text("坚果云需使用独立应用密码") },
                    singleLine = true,
                    enabled = isConfigReady && !isBusy,
                    visualTransformation = if (showWebDavPassword) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showWebDavPassword = !showWebDavPassword }) {
                            Icon(
                                imageVector = if (showWebDavPassword) {
                                    Icons.Outlined.VisibilityOff
                                } else {
                                    Icons.Outlined.Visibility
                                },
                                contentDescription = if (showWebDavPassword) "隐藏密码" else "显示密码",
                            )
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus(scope, appPasswordRequester),
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = remoteDir,
                    onValueChange = { remoteDir = it },
                    label = { Text("远端目录") },
                    placeholder = { Text("/OJO/") },
                    singleLine = true,
                    enabled = isConfigReady && !isBusy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewOnFocus(scope, remoteDirRequester),
                )

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "应用密码将通过 Android Keystore 硬件密钥加密存储，绝不明文落盘。备份固定写入 ${WebDavConfig.BACKUP_FILE_NAME}。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 17.sp,
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            if (!isConfigReady) return@OutlinedButton
                            scope.launch {
                                val cfg = currentFormWebDavConfig()
                                backupRepository.saveWebDavConfig(cfg)
                                onShowHint("已保存 WebDAV 配置")
                            }
                        },
                        enabled = isConfigReady && !isBusy,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("保存配置", maxLines = 1, fontSize = 13.sp)
                    }

                    FilledTonalButton(
                        onClick = {
                            if (!isConfigReady) return@FilledTonalButton
                            scope.launch {
                                isBusy = true
                                busyLabel = "正在测试 WebDAV 连接…"
                                webDavBanner = null
                                val cfg = currentFormWebDavConfig()
                                backupRepository.webDavClient.testConnection(cfg)
                                    .onSuccess { msg ->
                                        backupRepository.saveWebDavConfig(cfg)
                                        webDavBanner = WebDavDiagnosisBanner(isSuccess = true, message = msg)
                                    }
                                    .onFailure { err ->
                                        webDavBanner = WebDavDiagnosisBanner(
                                            isSuccess = false,
                                            message = err.message ?: "连接失败，请检查配置",
                                        )
                                    }
                                isBusy = false
                                busyLabel = ""
                            }
                        },
                        enabled = isConfigReady && !isBusy,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("测试连接", maxLines = 1, fontSize = 13.sp)
                    }
                }

                AnimatedVisibility(visible = webDavBanner != null) {
                    val banner = webDavBanner
                    if (banner != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (banner.isSuccess) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                        ) {
                            Text(
                                text = banner.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (banner.isSuccess) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = {
                            if (!isConfigReady) return@Button
                            if (settings.encryptionEnabled && !settings.hasEncryptionPassword) {
                                enableAfterPasswordSave = true
                                showSetPasswordDialog = true
                                onShowHint("请先设置备份加密密码")
                                return@Button
                            }
                            scope.launch {
                                isBusy = true
                                busyLabel = "正在上传至 WebDAV…"
                                webDavBanner = null
                                val cfg = currentFormWebDavConfig()
                                backupRepository.uploadToWebDav(cfg)
                                    .onSuccess { msg ->
                                        webDavBanner = WebDavDiagnosisBanner(isSuccess = true, message = msg)
                                        onShowHint("WebDAV 上传备份成功")
                                    }
                                    .onFailure { err ->
                                        val msg = err.message ?: "上传失败"
                                        webDavBanner = WebDavDiagnosisBanner(isSuccess = false, message = msg)
                                        onShowHint(msg)
                                    }
                                isBusy = false
                                busyLabel = ""
                            }
                        },
                        enabled = isConfigReady && !isBusy,
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudUpload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "手动上传备份",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 13.sp,
                        )
                    }

                    FilledTonalButton(
                        onClick = {
                            if (!isConfigReady) return@FilledTonalButton
                            scope.launch {
                                isBusy = true
                                busyLabel = "正在从 WebDAV 拉取备份…"
                                webDavBanner = null
                                val cfg = currentFormWebDavConfig()
                                backupRepository.downloadAndParseFromWebDav(cfg)
                                    .onSuccess { parsed ->
                                        restoreErrorText = null
                                        pendingRestore = PendingRestoreRequest(
                                            parsed = parsed,
                                            fromWebDav = true,
                                            sourceLabel = "WebDAV 云端备份",
                                        )
                                    }
                                    .onFailure { err ->
                                        val msg = err.message ?: "云端备份下载失败"
                                        webDavBanner = WebDavDiagnosisBanner(isSuccess = false, message = msg)
                                        onShowHint(msg)
                                    }
                                isBusy = false
                                busyLabel = ""
                            }
                        },
                        enabled = isConfigReady && !isBusy,
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "从 WebDAV 恢复",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }

    // ==================== Dialog: Set/Edit Backup Encryption Password ====================
    if (showSetPasswordDialog) {
        SetEncryptionPasswordDialog(
            hasExisting = settings.hasEncryptionPassword,
            onDismiss = {
                showSetPasswordDialog = false
                enableAfterPasswordSave = false
            },
            onConfirm = { newPwd ->
                showSetPasswordDialog = false
                scope.launch {
                    backupRepository.saveEncryptionPassword(newPwd)
                    if (enableAfterPasswordSave) {
                        backupRepository.setEncryptionEnabled(true)
                        onShowHint("已设置密码并开启备份加密")
                    } else {
                        onShowHint("已更新备份加密密码")
                    }
                    enableAfterPasswordSave = false
                }
            },
        )
    }

    // ==================== Dialog: Restore Confirmation & Password Prompt ====================
    val activeRestore = pendingRestore
    if (activeRestore != null) {
        RestoreConfirmDialog(
            request = activeRestore,
            initialPassword = if (activeRestore.parsed.isEncrypted) settings.encryptionPassword else "",
            errorMessage = restoreErrorText,
            isRestoring = isBusy,
            onDismiss = {
                if (!isBusy) {
                    pendingRestore = null
                    restoreErrorText = null
                }
            },
            onConfirm = { mode, password ->
                scope.launch {
                    isBusy = true
                    busyLabel = "正在恢复配置…"
                    restoreErrorText = null
                    backupRepository.restoreFromEnvelope(
                        parsed = activeRestore.parsed,
                        mode = mode,
                        decryptionPassword = if (activeRestore.parsed.isEncrypted) password else null,
                        fromWebDav = activeRestore.fromWebDav,
                    )
                        .onSuccess { summary ->
                            pendingRestore = null
                            restoreErrorText = null
                            val msg = summary.toUserMessage()
                            if (activeRestore.fromWebDav) {
                                webDavBanner = WebDavDiagnosisBanner(isSuccess = true, message = msg)
                            }
                            onShowHint(msg)
                        }
                        .onFailure { err ->
                            restoreErrorText = err.message ?: "密码错误或备份文件已损坏"
                        }
                    isBusy = false
                    busyLabel = ""
                }
            },
        )
    }
}

private fun Modifier.bringIntoViewOnFocus(
    scope: CoroutineScope,
    requester: BringIntoViewRequester,
): Modifier = this
    .bringIntoViewRequester(requester)
    .onFocusChanged { focusState ->
        if (focusState.isFocused) {
            scope.launch {
                delay(220)
                requester.bringIntoView()
            }
        }
    }

@Composable
private fun BackupSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

@Composable
private fun SetEncryptionPasswordDialog(
    hasExisting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var pwd by remember { mutableStateOf("") }
    var confirmPwd by remember { mutableStateOf("") }
    var showPwd by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = OjoDialogTokens.DialogShape,
        tonalElevation = OjoDialogTokens.DialogTonalElevation,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = {
            Text(if (hasExisting) "修改备份加密密码" else "设置备份加密密码")
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "采用 PBKDF2-SHA256 (10 万次) + AES-256-GCM 加密。请妥善牢记此密码，遗忘后无法找回已加密备份。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = pwd,
                    onValueChange = {
                        pwd = it
                        errorMsg = null
                    },
                    label = { Text("输入密码（至少 4 位）") },
                    singleLine = true,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showPwd = !showPwd }) {
                            Icon(
                                imageVector = if (showPwd) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showPwd) "隐藏密码" else "显示密码",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = confirmPwd,
                    onValueChange = {
                        confirmPwd = it
                        errorMsg = null
                    },
                    label = { Text("再次确认密码") },
                    singleLine = true,
                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorMsg != null) {
                    Text(
                        text = errorMsg!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        pwd.length < 4 -> errorMsg = "密码长度至少需要 4 位"
                        pwd != confirmPwd -> errorMsg = "两次输入的密码不一致"
                        else -> onConfirm(pwd)
                    }
                },
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun RestoreConfirmDialog(
    request: PendingRestoreRequest,
    initialPassword: String,
    errorMessage: String?,
    isRestoring: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (RestoreMode, String) -> Unit,
) {
    var selectedMode by remember { mutableStateOf(RestoreMode.MERGE) }
    var decryptPwd by remember(request) { mutableStateOf(initialPassword) }
    var showPwd by remember { mutableStateOf(false) }

    val envelope = request.parsed.envelope
    val exportedText = BackupRepository.formatTimestamp(envelope.exportedAt)

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = OjoDialogTokens.DialogShape,
        tonalElevation = OjoDialogTokens.DialogTonalElevation,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = {
            Text("恢复${request.sourceLabel}")
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "格式 v${envelope.schemaVersion} · ${envelope.appVersion} · $exportedText\n" +
                        "不会触碰微博登录 Cookie 与当前阅读锚点。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp,
                )

                RestoreMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !isRestoring) { selectedMode = mode }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        RadioButton(
                            selected = selectedMode == mode,
                            onClick = { if (!isRestoring) selectedMode = mode },
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f).padding(top = 8.dp)) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = mode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                }

                if (envelope.encrypted) {
                    OutlinedTextField(
                        value = decryptPwd,
                        onValueChange = { decryptPwd = it },
                        label = { Text("输入备份解密密码") },
                        singleLine = true,
                        enabled = !isRestoring,
                        visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showPwd = !showPwd }) {
                                Icon(
                                    imageVector = if (showPwd) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showPwd) "隐藏密码" else "显示密码",
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (isRestoring) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        OjoDangoWaveLoadingIndicator(compact = true)
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedMode, decryptPwd) },
                enabled = !isRestoring && (!envelope.encrypted || decryptPwd.isNotBlank()),
            ) {
                Text("开始恢复")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isRestoring) {
                Text("取消")
            }
        },
    )
}
