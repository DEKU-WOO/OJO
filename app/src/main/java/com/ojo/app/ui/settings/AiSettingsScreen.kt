package com.ojo.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ojo.app.data.ai.AiEngineMode
import com.ojo.app.data.ai.AiHealthCheckResult
import com.ojo.app.data.ai.AiHealthChecker
import com.ojo.app.data.ai.AiHealthStatus
import com.ojo.app.data.ai.AiHttpClient
import com.ojo.app.data.ai.AiPreferencesRepository
import com.ojo.app.data.ai.AiPreferencesState
import com.ojo.app.data.ai.AiProviderConfig
import com.ojo.app.data.ai.AiProviderPreset
import com.ojo.app.data.ai.AiProviderPresets
import com.ojo.app.data.ai.AiQuickPrompt
import com.ojo.app.data.ai.AiRoutingEngine
import com.ojo.app.data.ai.AiRoutingMode
import com.ojo.app.data.ai.SystemAiDispatcher
import com.ojo.app.data.ai.SystemAiDispatcherRegistry
import com.ojo.app.data.ai.XiaoAiIconLoader
import com.ojo.app.ui.components.OjoDangoAiIcon
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoDialogTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Read You spacious secondary settings page for AI Assistant configuration.
 */
@Composable
fun AiSettingsScreen(
    state: AiPreferencesState,
    aiPreferences: AiPreferencesRepository,
    aiHealthChecker: AiHealthChecker,
    onToggleAiEnabled: (Boolean) -> Unit,
    onSelectEngineMode: (AiEngineMode) -> Unit,
    onToggleIncludeTopComments: (Boolean) -> Unit,
    onShowHint: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var detectedDispatcher by remember { mutableStateOf<SystemAiDispatcher?>(null) }
    var probeCompleted by remember { mutableStateOf(false) }
    var xiaoAiIcon by remember { mutableStateOf<ImageBitmap?>(null) }

    val isCheckingAll by aiHealthChecker.isCheckingAll.collectAsStateWithLifecycle()
    val checkingNodeIds by aiHealthChecker.checkingNodeIds.collectAsStateWithLifecycle()

    // Dialog states
    var editingNode by remember { mutableStateOf<AiProviderConfig?>(null) }
    var showNodeDialog by remember { mutableStateOf(false) }
    var nodeToDelete by remember { mutableStateOf<AiProviderConfig?>(null) }

    var showGuideDialog by remember { mutableStateOf(false) }
    var guideRequiresCountdown by remember { mutableStateOf(false) }
    var autoGuideTriggeredThisVisit by remember { mutableStateOf(false) }

    var editingQuickPrompt by remember { mutableStateOf<AiQuickPrompt?>(null) }
    var showQuickPromptDialog by remember { mutableStateOf(false) }

    var showAllTextOnlyExitDialog by remember { mutableStateOf(false) }

    val shouldWarnAllTextOnly = AiRoutingEngine.isAllEnabledTextOnly(state)
    val handleBackAttempt: () -> Unit = {
        if (shouldWarnAllTextOnly) {
            showAllTextOnlyExitDialog = true
        } else {
            onBack()
        }
    }

    // Intercept system back gesture/button when all enabled custom nodes are text-only
    BackHandler(enabled = shouldWarnAllTextOnly) {
        showAllTextOnlyExitDialog = true
    }

    LaunchedEffect(Unit) {
        val resolved = SystemAiDispatcherRegistry.resolve(context)
        detectedDispatcher = resolved
        probeCompleted = true
        if (resolved != null) {
            xiaoAiIcon = XiaoAiIconLoader.loadIcon(context)
        }
    }

    // First-time guide: auto-popup with 3s mandatory countdown when switching to CUSTOM_API with empty nodes
    LaunchedEffect(
        state.isHydrated,
        state.aiEnabled,
        state.aiEngineMode,
        state.customApiNodes.isEmpty(),
        state.hasSeenCustomApiGuide,
    ) {
        if (state.isHydrated &&
            state.aiEnabled &&
            state.aiEngineMode == AiEngineMode.CUSTOM_API &&
            state.customApiNodes.isEmpty() &&
            !state.hasSeenCustomApiGuide &&
            !autoGuideTriggeredThisVisit
        ) {
            autoGuideTriggeredThisVisit = true
            guideRequiresCountdown = true
            showGuideDialog = true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp),
    ) {
        // Read You header
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                .padding(top = 6.dp, bottom = 14.dp),
        ) {
            IconButton(
                onClick = handleBackAttempt,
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
                text = "AI 助手设置",
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
        }

        // Top master switch
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleAiEnabled(!state.aiEnabled) }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "启用 AI 助手",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "控制信息流卡片、详情页与全屏看图器的团子 AI 入口显隐",
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = state.aiEnabled,
                    onCheckedChange = onToggleAiEnabled,
                )
            }
        }

        AnimatedVisibility(
            visible = state.aiEnabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.height(22.dp))

                // Engine mode section label
                Text(
                    text = "AI 引擎模式",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                )

                // Two-option segmented control
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AiEngineMode.entries.forEach { mode ->
                            val selected = state.aiEngineMode == mode
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onSelectEngineMode(mode) },
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 11.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = mode.label,
                                        fontSize = 14.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Mode-specific panel (System AI strictly hides ALL custom API items)
                if (state.aiEngineMode == AiEngineMode.SYSTEM_AI) {
                    SystemAiStatusCard(
                        dispatcher = detectedDispatcher,
                        probeCompleted = probeCompleted,
                        xiaoAiIcon = xiaoAiIcon,
                    )
                } else {
                    CustomApiManagementPanel(
                        state = state,
                        isCheckingAll = isCheckingAll,
                        checkingNodeIds = checkingNodeIds,
                        onSelectRoutingMode = { mode ->
                            scope.launch { aiPreferences.setRoutingMode(mode) }
                        },
                        onSelectLockedNode = { nodeId ->
                            scope.launch { aiPreferences.setLockedNodeId(nodeId) }
                        },
                        onToggleNodeEnabled = { nodeId, enabled ->
                            scope.launch { aiPreferences.toggleNodeEnabled(nodeId, enabled) }
                        },
                        onToggleNodeVision = { nodeId ->
                            scope.launch {
                                aiPreferences.toggleNodeVision(nodeId)
                                onShowHint("已手动切换模态识别结果")
                            }
                        },
                        onCheckNode = { node ->
                            scope.launch {
                                val res = aiHealthChecker.checkNode(node, persistResult = true)
                                onShowHint(formatProbeResultToast(node.name, res))
                            }
                        },
                        onCheckAll = {
                            if (state.customApiNodes.isEmpty()) {
                                onShowHint("请先添加至少一个自定义 API 节点")
                            } else {
                                scope.launch {
                                    val results = aiHealthChecker.checkAllNodes(onlyEnabled = false)
                                    val green = results.count { it.status == AiHealthStatus.GREEN }
                                    val yellow = results.count { it.status == AiHealthStatus.YELLOW }
                                    val red = results.count { it.status == AiHealthStatus.RED }
                                    onShowHint("体检完成：畅通 $green / 高延迟 $yellow / 异常 $red")
                                }
                            }
                        },
                        onOpenGuide = {
                            guideRequiresCountdown = false
                            showGuideDialog = true
                        },
                        onAddNode = {
                            editingNode = null
                            showNodeDialog = true
                        },
                        onEditNode = { node ->
                            editingNode = node
                            showNodeDialog = true
                        },
                        onDeleteNode = { node ->
                            nodeToDelete = node
                        },
                        onMoveNode = { nodeId, moveUp ->
                            scope.launch { aiPreferences.moveNode(nodeId, moveUp) }
                        },
                    )
                }

                Spacer(modifier = Modifier.height(22.dp))

                // Shared parsing preference label
                Text(
                    text = "通用解析偏好",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                )

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleIncludeTopComments(!state.includeTopComments) }
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "解析时附带前 5 条高赞评论",
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "双模式共用：打包微博上下文时自动提取前 5 条热评（超时不阻塞）",
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = state.includeTopComments,
                            onCheckedChange = onToggleIncludeTopComments,
                        )
                    }
                }

                // Quick prompt templates section (shown when Custom API mode is selected)
                if (state.aiEngineMode == AiEngineMode.CUSTOM_API) {
                    Spacer(modifier = Modifier.height(22.dp))
                    QuickPromptsManagementSection(
                        prompts = state.quickPrompts,
                        onAddPrompt = {
                            editingQuickPrompt = null
                            showQuickPromptDialog = true
                        },
                        onEditPrompt = { prompt ->
                            editingQuickPrompt = prompt
                            showQuickPromptDialog = true
                        },
                        onDeletePrompt = { prompt ->
                            scope.launch {
                                aiPreferences.deleteQuickPrompt(prompt.id)
                                onShowHint("已删除快捷指令「${prompt.label}」")
                            }
                        },
                        onResetDefaults = {
                            scope.launch {
                                aiPreferences.resetQuickPromptsToDefault()
                                onShowHint("已恢复默认 4 条快捷指令")
                            }
                        },
                    )
                }
            }
        }
    }

    // Add / Edit Quick Prompt Dialog
    if (showQuickPromptDialog) {
        AiQuickPromptEditorDialog(
            initialPrompt = editingQuickPrompt,
            onDismiss = { showQuickPromptDialog = false },
            onSave = { saved ->
                scope.launch {
                    aiPreferences.upsertQuickPrompt(saved)
                    showQuickPromptDialog = false
                    onShowHint("已保存快捷指令「${saved.label}」")
                }
            },
        )
    }

    // Add / Edit Node Dialog
    if (showNodeDialog) {
        AiNodeEditorDialog(
            initialNode = editingNode,
            aiHealthChecker = aiHealthChecker,
            onDismiss = { showNodeDialog = false },
            onSaveNode = { node, toastMsg ->
                scope.launch {
                    aiPreferences.upsertNode(node)
                    showNodeDialog = false
                    onShowHint(toastMsg)
                }
            },
        )
    }

    // Delete Node Confirmation Dialog
    val deletingNode = nodeToDelete
    if (deletingNode != null) {
        AlertDialog(
            onDismissRequest = { nodeToDelete = null },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("删除节点") },
            text = {
                Text("确定删除自定义 API 节点「${deletingNode.name.ifBlank { deletingNode.modelName }}」吗？")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            aiPreferences.deleteNode(deletingNode.id)
                            nodeToDelete = null
                            onShowHint("已删除节点")
                        }
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { nodeToDelete = null }) {
                    Text("取消")
                }
            },
        )
    }

    // First-time / Help Guide Dialog
    if (showGuideDialog) {
        CustomApiGuideDialog(
            requireCountdown = guideRequiresCountdown,
            onConfirm = {
                val shouldMarkSeen = guideRequiresCountdown
                showGuideDialog = false
                if (shouldMarkSeen) {
                    scope.launch { aiPreferences.setHasSeenCustomApiGuide(true) }
                }
            },
            onDismissRequest = {
                if (!guideRequiresCountdown) {
                    showGuideDialog = false
                }
            },
        )
    }

    // Exit Warning Dialog (all enabled custom nodes are text-only)
    if (showAllTextOnlyExitDialog) {
        AlertDialog(
            onDismissRequest = { showAllTextOnlyExitDialog = false },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("未启用多模态识图模型") },
            text = {
                Text("当前未启用支持识图的多模态模型，含图或视频微博将无法使用 AI 识图。")
            },
            confirmButton = {
                TextButton(onClick = { showAllTextOnlyExitDialog = false }) {
                    Text("留下来配置", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showAllTextOnlyExitDialog = false
                        onBack()
                    },
                ) {
                    Text("继续退出")
                }
            },
        )
    }
}

@Composable
private fun SystemAiStatusCard(
    dispatcher: SystemAiDispatcher?,
    probeCompleted: Boolean,
    xiaoAiIcon: ImageBitmap?,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(38.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (xiaoAiIcon != null) {
                    Image(
                        bitmap = xiaoAiIcon,
                        contentDescription = dispatcher?.displayName ?: "超级小爱",
                        contentScale = ContentScale.Fit,
                        colorFilter = null,
                        modifier = Modifier.size(38.dp),
                    )
                } else {
                    OjoDangoAiIcon(
                        onClick = {},
                        iconSize = 30.dp,
                        touchTargetSize = 38.dp,
                    )
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = when {
                            dispatcher != null -> dispatcher.displayName
                            !probeCompleted -> "正在探测系统 AI…"
                            else -> "未检测到系统 AI"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (probeCompleted) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = if (dispatcher != null) "已就绪" else "未检测到",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = when {
                        dispatcher != null -> "澎湃 OS 零配置直达 · 支持多图拼图"
                        !probeCompleted -> "正在扫描本机系统 AI 接收通道…"
                        else -> "可切换「自定义 API」配置 OpenAI 兼容节点"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CustomApiManagementPanel(
    state: AiPreferencesState,
    isCheckingAll: Boolean,
    checkingNodeIds: Set<String>,
    onSelectRoutingMode: (AiRoutingMode) -> Unit,
    onSelectLockedNode: (String) -> Unit,
    onToggleNodeEnabled: (String, Boolean) -> Unit,
    onToggleNodeVision: (String) -> Unit,
    onCheckNode: (AiProviderConfig) -> Unit,
    onCheckAll: () -> Unit,
    onOpenGuide: () -> Unit,
    onAddNode: () -> Unit,
    onEditNode: (AiProviderConfig) -> Unit,
    onDeleteNode: (AiProviderConfig) -> Unit,
    onMoveNode: (String, Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Top control strip: Routing mode 3-way segmented control
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "路由策略",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onOpenGuide,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.HelpOutline,
                            contentDescription = "查看自定义 API 说明",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(enabled = !isCheckingAll, onClick = onCheckAll),
                    ) {
                        Box(
                            modifier = Modifier
                                .height(32.dp)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isCheckingAll) {
                                OjoDangoWaveLoadingIndicator(compact = true)
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = "全部体检",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        AiRoutingMode.entries.forEach { mode ->
                            val selected = state.routingMode == mode
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    Color.Transparent
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelectRoutingMode(mode) },
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = mode.shortLabel,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = state.routingMode.description,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Node section header + Add button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "API 节点 (${state.customApiNodes.size})",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (state.lastHealthCheckDate.isNotBlank()) {
                Text(
                    text = "上次复测 ${state.lastHealthCheckDate}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(end = 10.dp),
                )
            }
            FilledTonalButton(
                onClick = onAddNode,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.height(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "添加节点",
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        // Node cards or empty placeholder
        if (state.customApiNodes.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "尚未配置自定义 API 节点",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "支持 DeepSeek、智谱 GLM、通义、硅基流动、Gemini、Kimi 等任意 OpenAI 兼容接口",
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(onClick = onAddNode) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("添加第一个节点")
                    }
                }
            }
        } else {
            val isManualLock = state.routingMode == AiRoutingMode.MANUAL_LOCK
            state.customApiNodes.forEachIndexed { index, node ->
                val isLocked = isManualLock && (
                    state.lockedNodeId == node.id ||
                        (state.lockedNodeId == null && index == 0)
                    )
                AiNodeCard(
                    node = node,
                    index = index,
                    totalCount = state.customApiNodes.size,
                    isManualLockMode = isManualLock,
                    isLocked = isLocked,
                    isChecking = checkingNodeIds.contains(node.id),
                    onSelectLocked = { onSelectLockedNode(node.id) },
                    onToggleEnabled = { enabled -> onToggleNodeEnabled(node.id, enabled) },
                    onToggleVision = { onToggleNodeVision(node.id) },
                    onCheck = { onCheckNode(node) },
                    onEdit = { onEditNode(node) },
                    onDelete = { onDeleteNode(node) },
                    onMoveUp = { onMoveNode(node.id, true) },
                    onMoveDown = { onMoveNode(node.id, false) },
                )
            }
        }
    }
}

@Composable
private fun AiNodeCard(
    node: AiProviderConfig,
    index: Int,
    totalCount: Int,
    isManualLockMode: Boolean,
    isLocked: Boolean,
    isChecking: Boolean,
    onSelectLocked: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleVision: () -> Unit,
    onCheck: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val statusColor = Color(node.healthStatus.colorHex)
    val cardBorder = if (isLocked) {
        BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary)
    } else {
        null
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = cardBorder,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            // Row 1: status dot + remark name + latency/error + switch/radio
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(statusColor),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = node.name.ifBlank { node.modelName.ifBlank { "未命名节点" } },
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        val statusText = when {
                            isChecking -> "检测中…"
                            node.healthStatus == AiHealthStatus.RED -> "异常"
                            node.latencyMs != null -> "${node.latencyMs}ms"
                            else -> "未检测"
                        }
                        Text(
                            text = statusText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = when {
                                isChecking -> MaterialTheme.colorScheme.primary
                                node.healthStatus == AiHealthStatus.RED -> statusColor
                                node.healthStatus == AiHealthStatus.GREEN ||
                                    node.healthStatus == AiHealthStatus.YELLOW -> statusColor
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = node.modelName.ifBlank { "未填写模型名" },
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!isChecking && node.healthStatus == AiHealthStatus.RED && !node.lastError.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = node.lastError,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            color = statusColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))
                if (isManualLockMode) {
                    RadioButton(
                        selected = isLocked,
                        onClick = onSelectLocked,
                    )
                } else {
                    Switch(
                        checked = node.isEnabled,
                        onCheckedChange = onToggleEnabled,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Row 2: clickable modality badge + compact actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Clickable modality override badge
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (node.supportsVision) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onToggleVision),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (node.supportsVision) "🖼️ 多模态" else "📝 纯文字",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (node.supportsVision) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                if (isChecking) {
                    OjoDangoWaveLoadingIndicator(
                        compact = true,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                } else {
                    TextButton(
                        onClick = onCheck,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Text("测速", fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                }

                TextButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    Text("编辑", fontSize = 12.sp, maxLines = 1, softWrap = false)
                }

                IconButton(
                    onClick = onMoveUp,
                    enabled = index > 0,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ExpandLess,
                        contentDescription = "上移",
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = index < totalCount - 1,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ExpandMore,
                        contentDescription = "下移",
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "删除",
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AiNodeEditorDialog(
    initialNode: AiProviderConfig?,
    aiHealthChecker: AiHealthChecker,
    onDismiss: () -> Unit,
    onSaveNode: (AiProviderConfig, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val isEditing = initialNode != null

    var selectedPresetId by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf(initialNode?.name.orEmpty()) }
    var baseUrl by remember { mutableStateOf(initialNode?.baseUrl.orEmpty()) }
    var apiKey by remember { mutableStateOf(initialNode?.apiKey.orEmpty()) }
    var modelName by remember { mutableStateOf(initialNode?.modelName.orEmpty()) }
    var supportsVision by remember { mutableStateOf(initialNode?.supportsVision ?: false) }
    var visionManuallyEdited by remember { mutableStateOf(initialNode?.visionManuallySet ?: false) }
    var showApiKey by remember { mutableStateOf(false) }

    var isTesting by remember { mutableStateOf(false) }
    var testFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val normalizedPreview = remember(baseUrl) {
        AiHttpClient.normalizeChatCompletionsUrl(baseUrl)
    }

    val buildDraftNode: () -> AiProviderConfig = {
        val base = initialNode ?: AiProviderConfig()
        base.copy(
            name = name.trim().ifBlank { modelName.trim().ifBlank { "未命名节点" } },
            baseUrl = baseUrl.trim(),
            apiKey = apiKey.trim(),
            modelName = modelName.trim(),
            supportsVision = supportsVision,
            visionManuallySet = visionManuallyEdited,
        )
    }

    val applyPreset: (AiProviderPreset) -> Unit = { preset ->
        selectedPresetId = preset.id
        validationError = null
        testFeedback = null
        if (preset.id == "custom") {
            if (!isEditing) {
                baseUrl = ""
                modelName = ""
            }
        } else {
            val prevPreset = AiProviderPresets.all.firstOrNull { p -> p.displayName == name }
            if (name.isBlank() || prevPreset != null) {
                name = preset.displayName
            }
            baseUrl = preset.baseUrl
            modelName = preset.defaultModel
            if (!visionManuallyEdited) {
                supportsVision = preset.supportsVisionHint
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isTesting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .heightIn(max = 720.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp, bottom = 14.dp),
            ) {
                // Title bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isEditing) "编辑 API 节点" else "新增 API 节点",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = onDismiss,
                        enabled = !isTesting,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "关闭",
                        )
                    }
                }

                // Scrollable body
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 8.dp),
                ) {
                    Text(
                        text = "快捷服务商模板",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(AiProviderPresets.all, key = { it.id }) { preset ->
                            FilterChip(
                                selected = selectedPresetId == preset.id,
                                onClick = { applyPreset(preset) },
                                label = {
                                    Text(
                                        text = preset.displayName,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("节点备注名") },
                            placeholder = { Text("如：DeepSeek 主力 / Gemini 识图") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = {
                                baseUrl = it
                                validationError = null
                                testFeedback = null
                            },
                            label = { Text("Base URL") },
                            placeholder = { Text("https://api.deepseek.com/v1") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            supportingText = if (normalizedPreview.isNotBlank()) {
                                {
                                    Text(
                                        text = "请求端点：$normalizedPreview",
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        fontSize = 11.sp,
                                    )
                                }
                            } else {
                                null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = {
                                apiKey = it
                                validationError = null
                                testFeedback = null
                            },
                            label = { Text("API Key") },
                            placeholder = { Text("sk-...") },
                            singleLine = true,
                            visualTransformation = if (showApiKey) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                IconButton(onClick = { showApiKey = !showApiKey }) {
                                    Icon(
                                        imageVector = if (showApiKey) {
                                            Icons.Outlined.VisibilityOff
                                        } else {
                                            Icons.Outlined.Visibility
                                        },
                                        contentDescription = if (showApiKey) "隐藏密钥" else "显示密钥",
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        OutlinedTextField(
                            value = modelName,
                            onValueChange = {
                                modelName = it
                                validationError = null
                                testFeedback = null
                            },
                            label = { Text("模型名称 (Model Name)") },
                            placeholder = { Text("如：deepseek-chat / gemini-2.5-flash") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        supportsVision = !supportsVision
                                        visionManuallyEdited = true
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (supportsVision) "🖼️ 支持识图（多模态）" else "📝 仅纯文字模型",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = if (visionManuallyEdited) {
                                            "已手动锁定，测试时不自动覆盖"
                                        } else {
                                            "测试并保存时将自动发送 1×1 探针识别"
                                        },
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = supportsVision,
                                    onCheckedChange = { checked ->
                                        supportsVision = checked
                                        visionManuallyEdited = true
                                    },
                                )
                            }
                        }

                        if (validationError != null) {
                            Text(
                                text = validationError.orEmpty(),
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 12.5.sp,
                            )
                        }

                        if (isTesting) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    OjoDangoWaveLoadingIndicator(compact = true)
                                    Text(
                                        text = "正在执行 1×1 像素多模态探针体检…",
                                        fontSize = 12.5.sp,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                        }

                        val feedback = testFeedback
                        if (feedback != null && !isTesting) {
                            val (ok, message) = feedback
                            val toneColor = if (ok) Color(0xFF22C55E) else Color(0xFFEF4444)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = toneColor.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = message,
                                    fontSize = 12.5.sp,
                                    color = if (ok) MaterialTheme.colorScheme.onSurface else toneColor,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Spacer(modifier = Modifier.height(10.dp))

                // Bottom action row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isTesting,
                    ) {
                        Text("取消")
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    OutlinedButton(
                        enabled = !isTesting,
                        onClick = {
                            if (baseUrl.isBlank() || modelName.isBlank()) {
                                validationError = "请填写 Base URL 和模型名称"
                                return@OutlinedButton
                            }
                            val draft = buildDraftNode()
                            val endpointChanged = initialNode != null && (
                                !initialNode.baseUrl.equals(draft.baseUrl, ignoreCase = true) ||
                                    !initialNode.modelName.equals(draft.modelName, ignoreCase = true) ||
                                    initialNode.apiKey != draft.apiKey
                                )
                            val nodeToSave = if (endpointChanged) {
                                draft.copy(
                                    healthStatus = AiHealthStatus.UNTESTED,
                                    latencyMs = null,
                                    lastError = null,
                                    lastCheckedAt = null,
                                )
                            } else {
                                draft
                            }
                            onSaveNode(nodeToSave, "已保存节点「${nodeToSave.name}」")
                        },
                    ) {
                        Text("仅保存")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        enabled = !isTesting,
                        onClick = {
                            if (baseUrl.isBlank() || apiKey.isBlank() || modelName.isBlank()) {
                                validationError = "测试并保存需填写 Base URL、API Key 与模型名称"
                                return@Button
                            }
                            validationError = null
                            testFeedback = null
                            isTesting = true
                            val draft = buildDraftNode()
                            scope.launch {
                                val res = aiHealthChecker.checkNode(draft, persistResult = false)
                                isTesting = false
                                if (res.status == AiHealthStatus.GREEN || res.status == AiHealthStatus.YELLOW) {
                                    val resolvedVision = if (!visionManuallyEdited && res.detectedVision != null) {
                                        res.detectedVision
                                    } else {
                                        draft.supportsVision
                                    }
                                    val saved = draft.copy(
                                        supportsVision = resolvedVision,
                                        healthStatus = res.status,
                                        latencyMs = res.latencyMs,
                                        lastError = null,
                                        lastCheckedAt = res.checkedAt,
                                    )
                                    val modalityText = if (resolvedVision) "多模态" else "纯文字"
                                    val dot = if (res.status == AiHealthStatus.GREEN) "🟢" else "🟡"
                                    onSaveNode(
                                        saved,
                                        "测试通过并已保存：$dot ${res.latencyMs ?: 0}ms · $modalityText",
                                    )
                                } else {
                                    testFeedback = false to (
                                        "连接测试失败：${res.errorMessage ?: "未知错误"}。可修正配置后重试，或点「仅保存」。"
                                        )
                                }
                            }
                        },
                    ) {
                        Text("测试并保存", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomApiGuideDialog(
    requireCountdown: Boolean,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    var remainingSeconds by remember(requireCountdown) {
        mutableIntStateOf(if (requireCountdown) 3 else 0)
    }

    LaunchedEffect(requireCountdown) {
        if (!requireCountdown) return@LaunchedEffect
        while (remainingSeconds > 0) {
            delay(1_000L)
            remainingSeconds -= 1
        }
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        shape = OjoDialogTokens.DialogShape,
        tonalElevation = OjoDialogTokens.DialogTonalElevation,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        properties = DialogProperties(
            dismissOnBackPress = !requireCountdown || remainingSeconds == 0,
            dismissOnClickOutside = !requireCountdown || remainingSeconds == 0,
        ),
        title = { Text("自定义 API 配置说明") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "OJO 兼容所有 OpenAI 格式接口，只需填写三要素即可接入：",
                    fontSize = 13.5.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "1. Base URL：服务商接口地址（如 https://api.deepseek.com/v1），OJO 会自动补全 /chat/completions。",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "2. API Key：您的访问密钥，本地通过 Android Keystore 加密存储，绝不写入明文或日志。",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "3. Model Name：具体模型标识；添加后自动发送 1×1 像素探针识别是否支持识图（多模态）。",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "网络提示：OJO 不内置代理。国内服务商（DeepSeek / 智谱 / 通义 / 硅基流动 / Kimi）可直连；访问 Gemini 等境外接口请通过外部 V2RayNG 分流。",
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = remainingSeconds == 0,
                onClick = onConfirm,
            ) {
                Text(
                    text = if (remainingSeconds > 0) "我知道了 (${remainingSeconds}s)" else "我知道了",
                    maxLines = 1,
                    softWrap = false,
                )
            }
        },
    )
}

private fun formatProbeResultToast(nodeName: String, result: AiHealthCheckResult): String {
    val label = nodeName.ifBlank { "节点" }
    return when (result.status) {
        AiHealthStatus.GREEN -> {
            val modality = when (result.detectedVision) {
                true -> " · 多模态"
                false -> " · 纯文字"
                null -> ""
            }
            "$label 畅通 (${result.latencyMs ?: 0}ms$modality)"
        }
        AiHealthStatus.YELLOW -> {
            val modality = when (result.detectedVision) {
                true -> " · 多模态"
                false -> " · 纯文字"
                null -> ""
            }
            "$label 高延迟 (${result.latencyMs ?: 0}ms$modality)"
        }
        AiHealthStatus.RED -> "$label 异常：${result.errorMessage ?: "连接失败"}"
        AiHealthStatus.UNTESTED -> "$label 尚未检测"
    }
}

@Composable
private fun QuickPromptsManagementSection(
    prompts: List<AiQuickPrompt>,
    onAddPrompt: () -> Unit,
    onEditPrompt: (AiQuickPrompt) -> Unit,
    onDeletePrompt: (AiQuickPrompt) -> Unit,
    onResetDefaults: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "快捷指令 (${prompts.size})",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onResetDefaults,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Text("恢复默认", fontSize = 12.sp, maxLines = 1, softWrap = false)
            }
            FilledTonalButton(
                onClick = onAddPrompt,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("新增", fontSize = 12.sp, maxLines = 1, softWrap = false)
            }
        }

        if (prompts.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "暂无快捷指令，点击右上角「新增」或「恢复默认」。",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
        } else {
            prompts.forEach { item ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onEditPrompt(item) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.label,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = item.prompt,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { onDeletePrompt(item) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = "删除快捷指令",
                                tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiQuickPromptEditorDialog(
    initialPrompt: AiQuickPrompt?,
    onDismiss: () -> Unit,
    onSave: (AiQuickPrompt) -> Unit,
) {
    var label by remember(initialPrompt?.id) { mutableStateOf(initialPrompt?.label.orEmpty()) }
    var prompt by remember(initialPrompt?.id) { mutableStateOf(initialPrompt?.prompt.orEmpty()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = OjoDialogTokens.DialogShape,
        tonalElevation = OjoDialogTokens.DialogTonalElevation,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text(if (initialPrompt != null) "编辑快捷指令" else "新增快捷指令") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = {
                        label = it
                        errorMsg = null
                    },
                    label = { Text("胶囊标题") },
                    placeholder = { Text("如：📝 总结吃瓜") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = {
                        prompt = it
                        errorMsg = null
                    },
                    label = { Text("提示词内容") },
                    placeholder = { Text("输入发送给模型的指令…") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorMsg != null) {
                    Text(
                        text = errorMsg.orEmpty(),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (label.isBlank() || prompt.isBlank()) {
                        errorMsg = "请填写胶囊标题与提示词内容"
                        return@Button
                    }
                    onSave(
                        (initialPrompt ?: AiQuickPrompt()).copy(
                            label = label.trim(),
                            prompt = prompt.trim(),
                        ),
                    )
                },
            ) {
                Text("保存")
            }
        },
    )
}
