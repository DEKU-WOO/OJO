package com.ojo.app.ui.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ojo.app.data.ai.AiChatEngine
import com.ojo.app.data.ai.AiChatRole
import com.ojo.app.data.ai.AiHealthStatus
import com.ojo.app.data.ai.AiPreferencesState
import com.ojo.app.data.ai.AiProviderConfig
import com.ojo.app.data.ai.AiQuickPrompt
import com.ojo.app.data.ai.AiWireMessage
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoMarkdownText
import com.ojo.app.ui.components.rememberDisplayCornerRadius
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Launch payload for [AiAssistantBottomSheet].
 */
data class AiSheetSession(
    val id: Long,
    val targetPost: PostEntity?,
    val contextSummary: String,
    val systemPrompt: String,
    val initialUserPrompt: String,
    val initialDisplayLabel: String,
    val imageFile: File? = null,
    val requiresVision: Boolean = false,
)

private data class AiUiMessage(
    val id: Long,
    val isUser: Boolean,
    val displayText: String,
    val wireText: String,
    val reasoningText: String = "",
    val isStreaming: Boolean = false,
    val errorText: String? = null,
    val nodeLabel: String = "",
)

/**
 * Custom OpenAI-compatible SSE streaming assistant ModalBottomSheet (Phase 4C).
 *
 * Features:
 * - Dynamic physical screen R-corners, `skipPartiallyExpanded = true`, ~84% screen height
 * - In-sheet node switcher pill (temporary session override + instant regeneration)
 * - Collapsible `reasoning_content` block for thinking models (DeepSeek-R1 / Gemini thinking)
 * - Structured `【神评推荐】` extraction with one-tap「复制」and「填入评论」
 * - Horizontal quick-prompt capsules + free multi-turn follow-up + Stop (■) button
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAssistantBottomSheet(
    session: AiSheetSession,
    aiPreferencesState: AiPreferencesState,
    aiChatEngine: AiChatEngine,
    onFillComment: (post: PostEntity, commentText: String) -> Unit,
    onShowHint: (String) -> Unit,
    onOpenAiSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val displayCornerRadius = rememberDisplayCornerRadius()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()

    val messages = remember(session.id) { mutableStateListOf<AiUiMessage>() }
    var nextMsgId by remember(session.id) { mutableLongStateOf(1L) }

    var inputText by remember(session.id) { mutableStateOf("") }
    var encodedImageDataUri by remember(session.id) { mutableStateOf<String?>(null) }
    var imagePrepared by remember(session.id) { mutableStateOf(session.imageFile == null) }

    var activeNode by remember(session.id) { mutableStateOf<AiProviderConfig?>(null) }
    var overrideNodeId by remember(session.id) { mutableStateOf<String?>(null) }
    var showNodeMenu by remember(session.id) { mutableStateOf(false) }
    var failoverNotice by remember(session.id) { mutableStateOf<String?>(null) }

    var streamJob by remember(session.id) { mutableStateOf<Job?>(null) }
    var isStreaming by remember(session.id) { mutableStateOf(false) }

    val enabledNodes = remember(aiPreferencesState.customApiNodes) {
        aiPreferencesState.customApiNodes.filter { it.isEnabled }
    }

    fun stopStreaming() {
        streamJob?.cancel()
        streamJob = null
        isStreaming = false
        val lastIdx = messages.lastIndex
        if (lastIdx >= 0 && !messages[lastIdx].isUser && messages[lastIdx].isStreaming) {
            messages[lastIdx] = messages[lastIdx].copy(isStreaming = false)
        }
    }

    fun launchAssistantReplyForCurrentHistory(forcedOverrideNodeId: String? = overrideNodeId) {
        streamJob?.cancel()
        failoverNotice = null

        val assistantId = nextMsgId++
        messages.add(
            AiUiMessage(
                id = assistantId,
                isUser = false,
                displayText = "",
                wireText = "",
                reasoningText = "",
                isStreaming = true,
                nodeLabel = "",
            ),
        )
        isStreaming = true

        // Build wire conversation history up to the last user message
        val historySnapshot = messages
            .filter { it.id != assistantId && it.errorText == null }
            .filter { it.isUser || it.wireText.isNotBlank() }
        val firstUserIdx = historySnapshot.indexOfFirst { it.isUser }
        val wireMessages = buildList {
            add(AiWireMessage(role = AiChatRole.SYSTEM, text = session.systemPrompt))
            historySnapshot.forEachIndexed { idx, msg ->
                if (msg.isUser) {
                    add(
                        AiWireMessage(
                            role = AiChatRole.USER,
                            text = msg.wireText,
                            imageDataUri = if (idx == firstUserIdx) encodedImageDataUri else null,
                        ),
                    )
                } else {
                    add(
                        AiWireMessage(
                            role = AiChatRole.ASSISTANT,
                            text = msg.wireText,
                        ),
                    )
                }
            }
        }

        streamJob = scope.launch {
            try {
                // Ensure local image file is encoded to Base64 before sending (never Sina URL!)
                if (!imagePrepared && session.imageFile != null) {
                    encodedImageDataUri = aiChatEngine.encodeImageFileToDataUri(session.imageFile)
                    imagePrepared = true
                }
                val finalWire = wireMessages.mapIndexed { idx, msg ->
                    if (idx == 1 && msg.role == AiChatRole.USER && msg.imageDataUri == null && encodedImageDataUri != null) {
                        msg.copy(imageDataUri = encodedImageDataUri)
                    } else {
                        msg
                    }
                }

                val candidates = aiChatEngine.resolveCandidates(
                    requiresVision = session.requiresVision,
                    overrideNodeId = forcedOverrideNodeId,
                    allNodes = aiPreferencesState.customApiNodes,
                )
                if (candidates.isEmpty()) {
                    val idx = messages.indexOfFirst { it.id == assistantId }
                    if (idx >= 0) {
                        messages[idx] = messages[idx].copy(
                            isStreaming = false,
                            errorText = if (session.requiresVision) {
                                "当前没有支持识图（多模态）的已启用节点，请点右上角关闭或前往 AI 设置开启多模态模型。"
                            } else {
                                "当前没有已启用的自定义 API 节点，请前往 AI 助手设置添加并启用。"
                            },
                        )
                    }
                    isStreaming = false
                    return@launch
                }

                aiChatEngine.streamChat(
                    candidates = candidates,
                    messages = finalWire,
                    onNodeSelected = { node ->
                        withContext(Dispatchers.Main) {
                            activeNode = node
                            val idx = messages.indexOfFirst { it.id == assistantId }
                            if (idx >= 0) {
                                messages[idx] = messages[idx].copy(
                                    nodeLabel = node.name.ifBlank { node.modelName },
                                )
                            }
                        }
                    },
                    onFailover = { from, to, reason ->
                        withContext(Dispatchers.Main) {
                            failoverNotice = "${from.name.ifBlank { from.modelName }} $reason，已自动切换至 ${to.name.ifBlank { to.modelName }}"
                        }
                    },
                    onReasoningDelta = { chunk ->
                        withContext(Dispatchers.Main) {
                            val idx = messages.indexOfFirst { it.id == assistantId }
                            if (idx >= 0) {
                                val curr = messages[idx]
                                messages[idx] = curr.copy(reasoningText = curr.reasoningText + chunk)
                            }
                        }
                    },
                    onContentDelta = { chunk ->
                        withContext(Dispatchers.Main) {
                            val idx = messages.indexOfFirst { it.id == assistantId }
                            if (idx >= 0) {
                                val curr = messages[idx]
                                val next = curr.wireText + chunk
                                messages[idx] = curr.copy(
                                    displayText = next,
                                    wireText = next,
                                )
                            }
                        }
                    },
                    onCompleted = { node ->
                        withContext(Dispatchers.Main) {
                            val idx = messages.indexOfFirst { it.id == assistantId }
                            if (idx >= 0) {
                                messages[idx] = messages[idx].copy(
                                    isStreaming = false,
                                    nodeLabel = node.name.ifBlank { node.modelName },
                                )
                            }
                            isStreaming = false
                        }
                    },
                    onError = { message, _ ->
                        withContext(Dispatchers.Main) {
                            val idx = messages.indexOfFirst { it.id == assistantId }
                            if (idx >= 0) {
                                messages[idx] = messages[idx].copy(
                                    isStreaming = false,
                                    errorText = message,
                                )
                            }
                            isStreaming = false
                        }
                    },
                )
            } catch (_: CancellationException) {
                val idx = messages.indexOfFirst { it.id == assistantId }
                if (idx >= 0) {
                    messages[idx] = messages[idx].copy(isStreaming = false)
                }
                isStreaming = false
            }
        }
    }

    fun sendFollowUp(displayLabel: String, wirePrompt: String) {
        val cleanWire = wirePrompt.trim()
        if (cleanWire.isBlank()) return
        if (isStreaming) return
        messages.add(
            AiUiMessage(
                id = nextMsgId++,
                isUser = true,
                displayText = displayLabel.trim().ifBlank { cleanWire },
                wireText = cleanWire,
            ),
        )
        inputText = ""
        launchAssistantReplyForCurrentHistory()
    }

    fun regenerateLatestReply(withNodeId: String? = overrideNodeId) {
        stopStreaming()
        // Drop trailing assistant messages so we regenerate cleanly from the last user prompt
        while (messages.isNotEmpty() && !messages.last().isUser) {
            messages.removeAt(messages.lastIndex)
        }
        if (messages.isEmpty()) return
        launchAssistantReplyForCurrentHistory(forcedOverrideNodeId = withNodeId)
    }

    // Cancel active stream on dismissal
    DisposableEffect(session.id) {
        onDispose {
            streamJob?.cancel()
            streamJob = null
        }
    }

    // Trigger initial automatic analysis once per session
    LaunchedEffect(session.id) {
        if (messages.isEmpty()) {
            messages.add(
                AiUiMessage(
                    id = nextMsgId++,
                    isUser = true,
                    displayText = session.initialDisplayLabel,
                    wireText = session.initialUserPrompt,
                ),
            )
            launchAssistantReplyForCurrentHistory()
        }
    }

    // Auto-scroll smoothly as new messages or tokens stream in
    LaunchedEffect(messages.size, messages.lastOrNull()?.displayText?.length, messages.lastOrNull()?.reasoningText?.length) {
        if (messages.isNotEmpty()) {
            val lastIdx = messages.lastIndex
            if (listState.firstVisibleItemIndex >= (lastIdx - 2).coerceAtLeast(0)) {
                runCatching { listState.scrollToItem(lastIdx) }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            stopStreaming()
            onDismiss()
        },
        sheetState = sheetState,
        shape = RoundedCornerShape(
            topStart = displayCornerRadius,
            topEnd = displayCornerRadius,
        ),
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Subtle drag handle pill
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)),
                )
            }

            // Header: active node switcher pill + close button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    val shownNode = activeNode
                        ?: enabledNodes.firstOrNull { it.id == overrideNodeId }
                        ?: enabledNodes.firstOrNull { !session.requiresVision || it.supportsVision }
                        ?: enabledNodes.firstOrNull()
                    val dotColor = Color(shownNode?.healthStatus?.colorHex ?: AiHealthStatus.UNTESTED.colorHex)
                    val labelText = shownNode?.let { it.name.ifBlank { it.modelName } } ?: "未选择节点"

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(enabled = enabledNodes.isNotEmpty()) {
                                showNodeMenu = true
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                            Text(
                                text = labelText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "▾",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showNodeMenu,
                        onDismissRequest = { showNodeMenu = false },
                    ) {
                        enabledNodes.forEach { candidate ->
                            val isSelected = candidate.id == (overrideNodeId ?: activeNode?.id)
                            val nodeDot = Color(candidate.healthStatus.colorHex)
                            val visionWarning = session.requiresVision && !candidate.supportsVision
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(nodeDot),
                                        )
                                        Column(modifier = Modifier.weight(1f, fill = false)) {
                                            Text(
                                                text = candidate.name.ifBlank { candidate.modelName },
                                                fontSize = 13.5.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (isSelected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurface
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = buildString {
                                                    append(candidate.modelName)
                                                    if (candidate.latencyMs != null) append(" · ${candidate.latencyMs}ms")
                                                    if (visionWarning) append(" · 纯文字")
                                                },
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = if (candidate.supportsVision) "🖼️" else "📝",
                                            fontSize = 12.sp,
                                        )
                                    }
                                },
                                onClick = {
                                    showNodeMenu = false
                                    overrideNodeId = candidate.id
                                    activeNode = candidate
                                    regenerateLatestReply(withNodeId = candidate.id)
                                },
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                IconButton(
                    onClick = {
                        stopStreaming()
                        onDismiss()
                    },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "关闭",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Context summary pill + optional failover notice
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                ) {
                    Text(
                        text = session.contextSummary,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
                val notice = failoverNotice
                if (!notice.isNullOrBlank()) {
                    Text(
                        text = notice,
                        fontSize = 11.sp,
                        color = Color(0xFFF59E0B),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

            // Conversation stream
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(messages, key = { it.id }) { msg ->
                    if (msg.isUser) {
                        UserPromptBubble(text = msg.displayText)
                    } else {
                        val isLatestAssistant = msg.id == messages.lastOrNull { !it.isUser }?.id
                        AssistantReplyBubble(
                            message = msg,
                            targetPost = session.targetPost,
                            onCopyText = { text, label ->
                                copyPlainText(context, label, text)
                                onShowHint("已复制$label")
                            },
                            onFillComment = { commentText ->
                                val post = session.targetPost
                                if (post != null) {
                                    stopStreaming()
                                    onDismiss()
                                    onFillComment(post, commentText)
                                }
                            },
                            onRetry = if (isLatestAssistant && !isStreaming) {
                                { regenerateLatestReply() }
                            } else {
                                null
                            },
                            onOpenSettings = if (msg.errorText?.contains("前往 AI") == true) {
                                {
                                    stopStreaming()
                                    onDismiss()
                                    onOpenAiSettings()
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
            }

            // Bottom quick-prompt capsule row + input bar
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

            val quickPrompts = aiPreferencesState.quickPrompts
            if (quickPrompts.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(quickPrompts, key = { it.id }) { quick ->
                        QuickPromptChip(
                            prompt = quick,
                            enabled = !isStreaming,
                            onClick = {
                                sendFollowUp(
                                    displayLabel = quick.label,
                                    wirePrompt = quick.prompt,
                                )
                            },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            text = "继续追问…",
                            fontSize = 14.sp,
                        )
                    },
                    maxLines = 3,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.weight(1f),
                )

                if (isStreaming) {
                    // Square stop button during active SSE generation
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = ::stopStreaming),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "停止生成",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                } else {
                    val canSend = inputText.isNotBlank()
                    Surface(
                        shape = CircleShape,
                        color = if (canSend) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canSend) {
                                sendFollowUp(
                                    displayLabel = inputText,
                                    wirePrompt = inputText,
                                )
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "发送",
                                tint = if (canSend) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UserPromptBubble(text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp, 4.dp, 18.dp, 18.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(0.84f),
        ) {
            Text(
                text = text,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun AssistantReplyBubble(
    message: AiUiMessage,
    targetPost: PostEntity?,
    onCopyText: (text: String, label: String) -> Unit,
    onFillComment: (commentText: String) -> Unit,
    onRetry: (() -> Unit)?,
    onOpenSettings: (() -> Unit)?,
) {
    var reasoningExpanded by remember(message.id) { mutableStateOf(false) }
    val parsed = remember(message.displayText) {
        AiChatEngine.parseReplyWithComments(message.displayText)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Collapsible reasoning_content section for thinking models
        if (message.reasoningText.isNotBlank()) {
            val thinkingNow = message.isStreaming && message.displayText.isBlank()
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { reasoningExpanded = !reasoningExpanded },
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (thinkingNow) {
                            OjoDangoWaveLoadingIndicator(compact = true)
                        }
                        Text(
                            text = if (thinkingNow) "正在深度思考…" else "已深度思考",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = if (reasoningExpanded) {
                                Icons.Outlined.ExpandLess
                            } else {
                                Icons.Outlined.ExpandMore
                            },
                            contentDescription = if (reasoningExpanded) "收起思考" else "展开思考",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    AnimatedVisibility(visible = reasoningExpanded) {
                        Text(
                            text = message.reasoningText.trim(),
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }

        // Loading indicator before first byte arrives
        if (message.isStreaming && message.displayText.isBlank() && message.reasoningText.isBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(vertical = 4.dp),
            ) {
                OjoDangoWaveLoadingIndicator(compact = true)
                Text(
                    text = if (message.nodeLabel.isNotBlank()) {
                        "正在连接 ${message.nodeLabel}…"
                    } else {
                        "正在思考…"
                    },
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Main markdown body
        if (parsed.bodyText.isNotBlank()) {
            OjoMarkdownText(
                markdown = parsed.bodyText,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Structured recommended comment candidates with Copy & Fill Comment pills
        if (parsed.recommendedComments.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "神评推荐",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    parsed.recommendedComments.forEachIndexed { idx, candidate ->
                        if (idx > 0) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = candidate,
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onCopyText(candidate, "神评") },
                                ) {
                                    Text(
                                        text = "复制",
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    )
                                }
                                if (targetPost != null) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable { onFillComment(candidate) },
                                    ) {
                                        Text(
                                            text = "填入评论",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Error card
        val err = message.errorText
        if (!err.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = err,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                    if (onOpenSettings != null) {
                        TextButton(
                            onClick = onOpenSettings,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text("前往 AI 助手设置", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Footer actions (Copy & Retry)
        if (!message.isStreaming && (message.displayText.isNotBlank() || onRetry != null)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (message.displayText.isNotBlank()) {
                    TextButton(
                        onClick = { onCopyText(message.displayText, "回复内容") },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("复制", fontSize = 11.5.sp)
                    }
                }
                if (onRetry != null) {
                    TextButton(
                        onClick = onRetry,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("重试", fontSize = 11.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickPromptChip(
    prompt: AiQuickPrompt,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (enabled) 1f else 0.5f),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Text(
            text = prompt.label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.5f),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

private fun copyPlainText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("OJO $label", text))
}
