package com.ojo.app.ui.message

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import com.ojo.app.ui.components.stableStatusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.message.DirectMessageItem
import com.ojo.app.data.message.MessagePollingManager
import com.ojo.app.data.message.MessageRepository
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoSnackbarHost
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-scoped in-memory draft store for direct messages (never persisted; cleared when App exits).
 */
private object DirectMessageDraftStore {
    private val drafts = ConcurrentHashMap<String, String>()

    fun get(peerUid: String): String =
        if (peerUid.isBlank()) "" else drafts[peerUid].orEmpty()

    fun put(peerUid: String, text: String) {
        if (peerUid.isBlank()) return
        if (text.isEmpty()) {
            drafts.remove(peerUid)
        } else {
            drafts[peerUid] = text
        }
    }

    fun clear(peerUid: String) {
        if (peerUid.isNotBlank()) drafts.remove(peerUid)
    }
}

private const val TIME_GROUP_GAP_MS = 5 * 60_000L
private val ChatTimeSameDayFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
private val ChatTimeMonthDayFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())
private val ChatTimeFullFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

/**
 * Point-to-point direct message conversation screen.
 *
 * - Top bar: `← @peerName` (tapping avatar/name opens [UserProfileScreen]).
 * - Natural right/left bubble layout with subtle dreamy purple outgoing bubbles and 5-min time groups.
 * - Upward scroll-to-top loads older history (`since_id`) and anchors the user's current reading position.
 * - Bottom minimal text composer with `imePadding()` + `navigationBarsPadding()`.
 */
@Composable
fun DirectMessageScreen(
    peerUid: String,
    peerName: String,
    peerAvatarUrl: String,
    repository: MessageRepository,
    pollingManager: MessagePollingManager,
    onBack: () -> Unit,
    onOpenUserProfile: (String) -> Unit,
    onOpenImageViewer: (images: List<PostMediaItem>, initialIndex: Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    var displayPeerName by remember(peerUid) { mutableStateOf(peerName.ifBlank { "私信对话" }) }
    var messages by remember(peerUid) { mutableStateOf<List<DirectMessageItem>>(emptyList()) }
    var oldestSinceId by remember(peerUid) { mutableStateOf<String?>(null) }
    var hasMoreOlder by remember(peerUid) { mutableStateOf(false) }
    var isLoadingInitial by remember(peerUid) { mutableStateOf(true) }
    var isLoadingOlder by remember(peerUid) { mutableStateOf(false) }
    var errorMessage by remember(peerUid) { mutableStateOf<String?>(null) }
    var inputText by remember(peerUid) { mutableStateOf(DirectMessageDraftStore.get(peerUid)) }
    val latestInputText by rememberUpdatedState(inputText)
    var isSending by remember(peerUid) { mutableStateOf(false) }
    var initialScrollDone by remember(peerUid) { mutableStateOf(false) }

    fun showHint(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    fun loadInitialHistory() {
        isLoadingInitial = true
        errorMessage = null
        scope.launch {
            repository.fetchChatHistory(targetUid = peerUid, count = 20, sinceId = null)
                .onSuccess { res ->
                    messages = res.messages
                    oldestSinceId = res.oldestSinceId
                    hasMoreOlder = res.hasMore
                    if (displayPeerName == "私信对话" && res.peerTitle.isNotBlank()) {
                        displayPeerName = res.peerTitle
                    }
                    isLoadingInitial = false
                }
                .onFailure { err ->
                    isLoadingInitial = false
                    errorMessage = err.message?.takeIf { it.isNotBlank() } ?: "聊天记录加载失败"
                }
        }
    }

    fun loadOlderHistory() {
        val cursor = oldestSinceId ?: return
        if (isLoadingOlder || !hasMoreOlder || isLoadingInitial) return
        isLoadingOlder = true

        val anchorIndex = listState.firstVisibleItemIndex
        val anchorOffset = listState.firstVisibleItemScrollOffset
        val anchorMessageId = messages.getOrNull(anchorIndex)?.id

        scope.launch {
            repository.fetchChatHistory(targetUid = peerUid, count = 20, sinceId = cursor)
                .onSuccess { res ->
                    val existingIds = messages.map { it.id }.toHashSet()
                    val olderUnique = res.messages.filter { it.id !in existingIds }
                    if (olderUnique.isNotEmpty()) {
                        val merged = (olderUnique + messages).sortedWith(
                            compareBy<DirectMessageItem> { it.createdAtMillis }
                                .thenBy { it.id.toLongOrNull() ?: 0L },
                        )
                        messages = merged
                        // Anchor reading position so prepended older messages never jump the viewport
                        if (anchorMessageId != null) {
                            val newIndex = merged.indexOfFirst { it.id == anchorMessageId }
                            if (newIndex >= 0) {
                                listState.scrollToItem(newIndex, anchorOffset)
                            }
                        }
                    }
                    val nextCursor = res.oldestSinceId
                    hasMoreOlder = res.hasMore && olderUnique.isNotEmpty() && nextCursor != cursor
                    oldestSinceId = nextCursor ?: oldestSinceId
                    isLoadingOlder = false
                }
                .onFailure { err ->
                    isLoadingOlder = false
                    showHint(err.message ?: "加载更早记录失败")
                }
        }
    }

    fun sendCurrentMessage() {
        val text = inputText.trim()
        if (text.isEmpty() || isSending) return
        val tempId = "pending_${System.currentTimeMillis()}"
        val optimistic = DirectMessageItem(
            id = tempId,
            senderUid = "",
            senderName = "我",
            text = text,
            createdAtMillis = System.currentTimeMillis(),
            isOutgoing = true,
            isSending = true,
        )
        inputText = ""
        DirectMessageDraftStore.clear(peerUid)
        isSending = true
        messages = messages + optimistic
        scope.launch {
            listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
            repository.sendDirectMessage(targetUid = peerUid, content = text)
                .onSuccess { confirmed ->
                    messages = messages.map { item ->
                        if (item.id == tempId) confirmed.copy(isOutgoing = true, isSending = false) else item
                    }
                    isSending = false
                }
                .onFailure { err ->
                    messages = messages.filterNot { it.id == tempId }
                    if (inputText.isBlank()) {
                        inputText = text
                        DirectMessageDraftStore.put(peerUid, text)
                    }
                    isSending = false
                    showHint(err.message ?: "发送失败，请重试")
                }
        }
    }

    DisposableEffect(peerUid) {
        pollingManager.setViewingChatPeer(peerUid)
        pollingManager.syncDmReadAnchorAsync()
        OjoAppLogger.setCurrentRoute("messages/chat/$peerUid")
        onDispose {
            DirectMessageDraftStore.put(peerUid, latestInputText)
            pollingManager.setViewingChatPeer(null)
            pollingManager.syncDmReadAnchorAsync()
        }
    }

    LaunchedEffect(peerUid) {
        loadInitialHistory()
    }

    // Jump to latest message once initial history finishes loading
    LaunchedEffect(isLoadingInitial, messages.size) {
        if (!isLoadingInitial && !initialScrollDone && messages.isNotEmpty()) {
            initialScrollDone = true
            listState.scrollToItem(messages.lastIndex)
        }
    }

    // Trigger older-history loading when scrolling near the top
    LaunchedEffect(listState, initialScrollDone, hasMoreOlder) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.isScrollInProgress }
            .distinctUntilChanged()
            .filter { (firstIdx, scrolling) -> initialScrollDone && hasMoreOlder && !scrolling && firstIdx <= 1 }
            .collect {
                loadOlderHistory()
            }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            OjoSnackbarHost(hostState = snackbarHostState)
        },
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                tonalElevation = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .stableStatusBarsPadding()
                        .height(56.dp)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                if (peerUid.isNotBlank()) onOpenUserProfile(peerUid)
                            }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MessageAvatar(
                            avatarUrl = peerAvatarUrl,
                            name = displayPeerName,
                            size = 30.dp,
                            onClick = { if (peerUid.isNotBlank()) onOpenUserProfile(peerUid) },
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "@$displayPeerName",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                }
            }
        },
        bottomBar = {
            ChatComposerBar(
                text = inputText,
                isSending = isSending,
                onTextChange = { next ->
                    inputText = next
                    DirectMessageDraftStore.put(peerUid, next)
                },
                onSend = ::sendCurrentMessage,
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                isLoadingInitial -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        OjoDangoWaveLoadingIndicator()
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "正在加载聊天记录…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                errorMessage != null && messages.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        TextButton(onClick = ::loadInitialHistory) {
                            Text("点击重试")
                        }
                    }
                }

                messages.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "打个招呼吧",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (isLoadingOlder) {
                            item(key = "dm_older_loading") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    OjoDangoWaveLoadingIndicator(compact = true)
                                }
                            }
                        }

                        itemsIndexed(
                            items = messages,
                            key = { _, msg -> msg.id },
                        ) { index, msg ->
                            val previous = messages.getOrNull(index - 1)
                            val showTimeHeader = previous == null ||
                                (msg.createdAtMillis - previous.createdAtMillis) >= TIME_GROUP_GAP_MS

                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (showTimeHeader) {
                                    Text(
                                        text = formatChatTimeGroup(msg.createdAtMillis),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                        modifier = Modifier
                                            .align(Alignment.CenterHorizontally)
                                            .padding(top = 6.dp, bottom = 10.dp),
                                    )
                                }

                                ChatMessageBubbleRow(
                                    message = msg,
                                    peerAvatarUrl = peerAvatarUrl,
                                    peerName = displayPeerName,
                                    onPeerAvatarClick = {
                                        if (peerUid.isNotBlank()) onOpenUserProfile(peerUid)
                                    },
                                    onImageClick = { url ->
                                        onOpenImageViewer(
                                            listOf(
                                                PostMediaItem(
                                                    type = MediaType.IMAGE,
                                                    thumbnailUrl = url,
                                                    bmiddleUrl = url,
                                                    largeUrl = url,
                                                ),
                                            ),
                                            0,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageBubbleRow(
    message: DirectMessageItem,
    peerAvatarUrl: String,
    peerName: String,
    onPeerAvatarClick: () -> Unit,
    onImageClick: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!message.isOutgoing) {
            MessageAvatar(
                avatarUrl = peerAvatarUrl,
                name = peerName,
                size = 34.dp,
                onClick = onPeerAvatarClick,
            )
            Spacer(modifier = Modifier.width(8.dp))
        }

        if (message.isOutgoing && message.isSending) {
            CircularProgressIndicator(
                strokeWidth = 1.6.dp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(end = 8.dp, bottom = 8.dp)
                    .size(14.dp),
            )
        }

        val bubbleColor = if (message.isOutgoing) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
        val textColor = if (message.isOutgoing) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
        val bubbleShape = if (message.isOutgoing) {
            RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 5.dp)
        } else {
            RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 5.dp, bottomEnd = 18.dp)
        }

        Surface(
            color = bubbleColor,
            shape = bubbleShape,
            modifier = Modifier.widthIn(max = 264.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                if (message.imageUrl.isNotBlank()) {
                    AsyncImage(
                        model = message.imageUrl,
                        contentDescription = "私信图片",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .widthIn(min = 120.dp, max = 210.dp)
                            .heightIn(min = 90.dp, max = 220.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .clickable { onImageClick(message.imageUrl) },
                    )
                    if (message.text.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }
                if (message.text.isNotBlank()) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = 14.5.sp,
                        lineHeight = 20.5.sp,
                        color = textColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatComposerBar(
    text: String,
    isSending: Boolean,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp, max = 120.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(
                            text = "发条私信…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = onTextChange,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.5.sp,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                        ),
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            val canSend = text.trim().isNotEmpty() && !isSending
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(
                        if (canSend) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                    )
                    .clickable(enabled = canSend, onClick = onSend),
                contentAlignment = Alignment.Center,
            ) {
                if (isSending) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "发送私信",
                        tint = if (canSend) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                        },
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}

private fun formatChatTimeGroup(millis: Long): String {
    if (millis <= 0L) return ""
    val instant = Instant.ofEpochMilli(millis)
    val zone = ZoneId.systemDefault()
    val date = instant.atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when {
        date == today -> ChatTimeSameDayFormatter.format(instant)
        date == today.minusDays(1) -> "昨天 ${ChatTimeSameDayFormatter.format(instant)}"
        date.year == today.year -> ChatTimeMonthDayFormatter.format(instant)
        else -> ChatTimeFullFormatter.format(instant)
    }
}
