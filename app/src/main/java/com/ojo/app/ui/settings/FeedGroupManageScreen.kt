package com.ojo.app.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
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
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoDialogTokens
import kotlinx.coroutines.launch

private const val DRAG_LONG_PRESS_THRESHOLD_MS = 300L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedGroupManageScreen(
    feedRepository: FeedRepository,
    onShowHint: (String) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val lazyListState = rememberLazyListState()

    var isSyncing by remember { mutableStateOf(false) }
    var pendingDeleteGroup by remember { mutableStateOf<FeedGroupEntity?>(null) }
    var deletingGroupId by remember { mutableStateOf<String?>(null) }

    val roomGroups by feedRepository.observeAllFeedGroups().collectAsStateWithLifecycle(
        initialValue = listOf(FeedGroupEntity.defaultAllGroup()),
    )

    // In-memory working list for zero-jank native drag reordering
    var displayGroups by remember { mutableStateOf(roomGroups) }
    var draggingGroupId by remember { mutableStateOf<String?>(null) }
    var draggingOffsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(roomGroups, draggingGroupId) {
        if (draggingGroupId == null) {
            displayGroups = roomGroups
        }
    }

    fun swapItemsAndCompensate(fromIndex: Int, toIndex: Int, offsetDelta: Float) {
        val mutable = displayGroups.toMutableList()
        if (fromIndex !in mutable.indices || toIndex !in mutable.indices) return
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        displayGroups = mutable
        draggingOffsetY += offsetDelta
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun finishDraggingAndPersist() {
        if (draggingGroupId == null) return
        val snapshot = displayGroups.toList()
        draggingGroupId = null
        draggingOffsetY = 0f
        scope.launch {
            feedRepository.saveGroupOrder(snapshot)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
    ) {
        TopAppBar(
            title = {
                Text(
                    text = "关注分组管理",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                    )
                }
            },
            actions = {
                IconButton(
                    enabled = !isSyncing && draggingGroupId == null,
                    onClick = {
                        isSyncing = true
                        scope.launch {
                            runCatching { feedRepository.syncFeedGroups() }
                                .onSuccess { synced ->
                                    val visibleCount = synced.count { it.isVisible }
                                    onShowHint("已同步 ${synced.size} 个关注分组（当前显示 $visibleCount 个）")
                                }
                                .onFailure { t ->
                                    onShowHint(t.message ?: "同步最新分组失败")
                                }
                            isSyncing = false
                        }
                    },
                ) {
                    if (isSyncing) {
                        OjoDangoWaveLoadingIndicator(compact = true)
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "同步最新分组",
                        )
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        )

        Text(
            text = "长按左侧 ≡ 手柄约 0.3 秒震动抓起后即可上下拖拽排序，右侧开关控制是否在主页顶栏显示。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
        )

        Spacer(modifier = Modifier.height(6.dp))

        LazyColumn(
            state = lazyListState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp),
        ) {
            itemsIndexed(
                items = displayGroups,
                key = { _, item -> item.gid },
            ) { _, group ->
                val isDragging = draggingGroupId == group.gid
                val itemScale by animateFloatAsState(
                    targetValue = if (isDragging) 1.03f else 1f,
                    animationSpec = tween(durationMillis = 140),
                    label = "dragItemScale",
                )
                val itemElevation by animateDpAsState(
                    targetValue = if (isDragging) 8.dp else 0.dp,
                    animationSpec = tween(durationMillis = 140),
                    label = "dragItemElevation",
                )
                val containerColor by animateColorAsState(
                    targetValue = if (isDragging) {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    } else {
                        MaterialTheme.colorScheme.background
                    },
                    animationSpec = tween(durationMillis = 140),
                    label = "dragItemColor",
                )

                val itemModifier = if (isDragging) {
                    Modifier
                        .fillMaxWidth()
                        .zIndex(1f)
                        .graphicsLayer {
                            translationY = draggingOffsetY
                            scaleX = itemScale
                            scaleY = itemScale
                        }
                } else {
                    Modifier
                        .fillMaxWidth()
                        .animateItem()
                        .zIndex(0f)
                }

                val dragHandleModifier = if (!group.isDefault) {
                    Modifier.pointerInput(group.gid) {
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var abortedBeforeLongPress = false

                            // Wait up to 300ms without consuming events so normal LazyColumn scrolling passes straight through
                            val earlyEvent = withTimeoutOrNull(DRAG_LONG_PRESS_THRESHOLD_MS) {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed || change.isConsumed) {
                                        abortedBeforeLongPress = true
                                        return@withTimeoutOrNull true
                                    }
                                    val distance = (change.position - down.position).getDistance()
                                    if (distance > touchSlop) {
                                        abortedBeforeLongPress = true
                                        return@withTimeoutOrNull true
                                    }
                                }
                            }

                            if (earlyEvent != null || abortedBeforeLongPress) {
                                return@awaitEachGesture
                            }

                            // 300ms long-press threshold reached: engage drag mode with distinct LongPress haptic
                            draggingGroupId = group.gid
                            draggingOffsetY = 0f
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)

                            try {
                                drag(down.id) { change ->
                                    val dy = change.positionChange().y
                                    change.consume()
                                    if (dy == 0f) return@drag
                                    draggingOffsetY += dy

                                    val currentIdx = displayGroups.indexOfFirst { it.gid == group.gid }
                                    if (currentIdx <= 0) return@drag

                                    val visibleItems = lazyListState.layoutInfo.visibleItemsInfo
                                    val draggedInfo = visibleItems.firstOrNull { it.key == group.gid }
                                        ?: return@drag
                                    val draggedCenterY = draggedInfo.offset + draggingOffsetY + (draggedInfo.size / 2f)

                                    if (draggingOffsetY < 0f && currentIdx > 1) {
                                        val prevItem = displayGroups[currentIdx - 1]
                                        val prevInfo = visibleItems.firstOrNull { it.key == prevItem.gid }
                                        if (prevInfo != null) {
                                            val prevMidY = prevInfo.offset + (prevInfo.size / 2f)
                                            if (draggedCenterY < prevMidY) {
                                                swapItemsAndCompensate(
                                                    fromIndex = currentIdx,
                                                    toIndex = currentIdx - 1,
                                                    offsetDelta = prevInfo.size.toFloat(),
                                                )
                                            }
                                        }
                                    } else if (draggingOffsetY > 0f && currentIdx < displayGroups.lastIndex) {
                                        val nextItem = displayGroups[currentIdx + 1]
                                        val nextInfo = visibleItems.firstOrNull { it.key == nextItem.gid }
                                        if (nextInfo != null) {
                                            val nextMidY = nextInfo.offset + (nextInfo.size / 2f)
                                            if (draggedCenterY > nextMidY) {
                                                swapItemsAndCompensate(
                                                    fromIndex = currentIdx,
                                                    toIndex = currentIdx + 1,
                                                    offsetDelta = -nextInfo.size.toFloat(),
                                                )
                                            }
                                        }
                                    }
                                }
                            } finally {
                                finishDraggingAndPersist()
                            }
                        }
                    }
                } else {
                    Modifier
                }

                Column(modifier = itemModifier) {
                    Surface(
                        color = containerColor,
                        shadowElevation = itemElevation,
                        shape = if (isDragging) RoundedCornerShape(14.dp) else RoundedCornerShape(0.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (isDragging) 8.dp else 0.dp),
                    ) {
                        FeedGroupManageRow(
                            group = group,
                            isDeleting = deletingGroupId == group.gid,
                            dragHandleModifier = dragHandleModifier,
                            onToggleVisibility = { checked ->
                                scope.launch {
                                    feedRepository.setGroupVisibility(group.gid, checked)
                                }
                            },
                            onDeleteClick = {
                                if (deletingGroupId == null) {
                                    pendingDeleteGroup = group
                                }
                            },
                        )
                    }
                    if (!isDragging) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 24.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }
            }
        }
    }

    val groupToDelete = pendingDeleteGroup
    if (groupToDelete != null) {
        AlertDialog(
            onDismissRequest = {
                if (deletingGroupId == null) {
                    pendingDeleteGroup = null
                }
            },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("删除分组") },
            text = {
                Text(
                    text = "确定删除分组“${groupToDelete.title}”？仅删除分组本身，不会取消关注其中的博主。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            dismissButton = {
                TextButton(
                    enabled = deletingGroupId == null,
                    onClick = { pendingDeleteGroup = null },
                ) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = deletingGroupId == null,
                    onClick = {
                        val target = groupToDelete
                        deletingGroupId = target.gid
                        scope.launch {
                            feedRepository.destroyUserGroup(target.gid)
                                .onSuccess {
                                    pendingDeleteGroup = null
                                    onShowHint("已删除分组“${target.title}”")
                                }
                                .onFailure { t ->
                                    pendingDeleteGroup = null
                                    onShowHint(t.message ?: "删除分组失败")
                                }
                            deletingGroupId = null
                        }
                    },
                ) {
                    Text(
                        text = if (deletingGroupId == groupToDelete.gid) "删除中…" else "删除",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }
}

@Composable
private fun FeedGroupManageRow(
    group: FeedGroupEntity,
    isDeleting: Boolean,
    dragHandleModifier: Modifier,
    onToggleVisibility: (Boolean) -> Unit,
    onDeleteClick: () -> Unit,
) {
    val categoryLabel = when {
        group.isDefault -> "系统分组 · 锁定显示"
        group.isCustom -> "自定义分组"
        else -> "系统分组"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 20.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = dragHandleModifier
                .size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (group.isDefault) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = "锁定不可拖动",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.DragHandle,
                    contentDescription = "按住拖拽排序",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = group.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = categoryLabel,
                style = MaterialTheme.typography.bodySmall,
                color = if (group.isCustom) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        if (!group.isDefault && group.isCustom) {
            IconButton(
                enabled = !isDeleting,
                onClick = onDeleteClick,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = "删除分组",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                        alpha = if (isDeleting) 0.32f else 0.72f,
                    ),
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
        }

        Switch(
            checked = if (group.isDefault) true else group.isVisible,
            onCheckedChange = if (group.isDefault) null else onToggleVisibility,
            enabled = !group.isDefault && !isDeleting,
        )
    }
}
