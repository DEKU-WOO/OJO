package com.ojo.app.ui.profile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.discover.DiscoverRepository
import com.ojo.app.data.discover.RelationType
import com.ojo.app.data.discover.WeiboUserSummary
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoModalBottomSheet
import com.ojo.app.ui.search.UserSummaryRow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private data class RelationBucket(
    val items: List<WeiboUserSummary> = emptyList(),
    val page: Int = 0,
    val nextCursor: String? = null,
    val hasMore: Boolean = true,
    val loaded: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Relationship management page with dual `关注 / 粉丝` HorizontalPager:
 * - Accurate mutual-follow state labels (`互相关注 / 已关注 / 关注`)
 * - Unfollow confirmation dialog to prevent accidental taps
 * - Group assignment bottom sheet when managing one's own following list
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun RelationListScreen(
    uid: String,
    screenName: String,
    initialType: RelationType,
    isSelf: Boolean,
    repository: DiscoverRepository,
    onBack: () -> Unit,
    onOpenUserProfile: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val density = LocalDensity.current
    val backgroundColor = MaterialTheme.colorScheme.background

    val tabs = RelationType.entries
    val initialPage = tabs.indexOf(initialType).coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { tabs.size })

    val buckets = remember(uid) { mutableStateMapOf<RelationType, RelationBucket>() }
    val updatingFollowUids = remember { mutableStateMapOf<String, Boolean>() }
    var pendingUnfollowUser by remember { mutableStateOf<WeiboUserSummary?>(null) }

    val allGroups by repository.observeAssignableGroups().collectAsStateWithLifecycle(
        initialValue = emptyList(),
    )
    var extraCreatedGroups by remember { mutableStateOf<List<FeedGroupEntity>>(emptyList()) }
    val assignableGroups = remember(allGroups, extraCreatedGroups) {
        (allGroups + extraCreatedGroups)
            .filter { WeiboFeedParser.isAssignableFollowingGroup(it) }
            .distinctBy { it.gid }
            .sortedWith(
                compareByDescending<FeedGroupEntity> {
                    WeiboFeedParser.isSpecialFollowingGroup(it.title, it.gid)
                }.thenBy { it.sortOrder },
            )
    }
    val specialGroupGid = remember(assignableGroups) {
        assignableGroups.firstOrNull { WeiboFeedParser.isSpecialFollowingGroup(it.title, it.gid) }?.gid
    }

    var groupTargetUser by remember { mutableStateOf<WeiboUserSummary?>(null) }
    var initialUserGroupIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedGroupIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isLoadingUserGroups by remember { mutableStateOf(false) }
    var isSavingUserGroups by remember { mutableStateOf(false) }
    var sheetErrorMessage by remember { mutableStateOf<String?>(null) }
    var sheetNoticeMessage by remember { mutableStateOf<String?>(null) }

    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var newGroupNameInput by remember { mutableStateOf("") }
    var isCreatingGroup by remember { mutableStateOf(false) }
    var createGroupError by remember { mutableStateOf<String?>(null) }

    fun showMessage(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    fun loadTab(type: RelationType, append: Boolean) {
        val current = buckets[type] ?: RelationBucket()
        if (append && (!current.hasMore || current.isLoading || current.isLoadingMore)) return
        if (!append && current.isLoading) return

        val nextPage = if (append) current.page + 1 else 1
        val cursor = if (append) current.nextCursor else null
        buckets[type] = if (append) {
            current.copy(isLoadingMore = true, errorMessage = null)
        } else {
            current.copy(isLoading = true, errorMessage = null)
        }

        scope.launch {
            repository.fetchRelations(
                uid = uid,
                type = type,
                page = nextPage,
                cursor = cursor,
            ).onSuccess { result ->
                val merged = if (append) {
                    (current.items + result.users).distinctBy { it.uid }
                } else {
                    result.users.distinctBy { it.uid }
                }
                buckets[type] = RelationBucket(
                    items = merged,
                    page = nextPage,
                    nextCursor = result.nextCursor,
                    hasMore = result.hasMore,
                    loaded = true,
                    isLoading = false,
                    isLoadingMore = false,
                    errorMessage = null,
                )
            }.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "${type.label}列表加载失败"
                buckets[type] = current.copy(
                    loaded = true,
                    isLoading = false,
                    isLoadingMore = false,
                    errorMessage = if (append) null else msg,
                )
                if (append || current.items.isNotEmpty()) {
                    showMessage(msg)
                }
            }
        }
    }

    fun updateFollowLocally(targetUid: String, following: Boolean) {
        RelationType.entries.forEach { type ->
            val b = buckets[type] ?: return@forEach
            if (b.items.any { it.uid == targetUid }) {
                buckets[type] = b.copy(
                    items = b.items.map {
                        if (it.uid == targetUid) it.copy(following = following) else it
                    },
                )
            }
        }
    }

    fun performFollowToggle(user: WeiboUserSummary, wantFollow: Boolean) {
        if (updatingFollowUids[user.uid] == true) return
        updatingFollowUids[user.uid] = true
        updateFollowLocally(user.uid, wantFollow)
        scope.launch {
            val res = if (wantFollow) repository.followUser(user.uid) else repository.unfollowUser(user.uid)
            updatingFollowUids.remove(user.uid)
            res.onSuccess {
                showMessage(if (wantFollow) "已关注 @${user.screenName}" else "已取消关注 @${user.screenName}")
            }.onFailure { err ->
                updateFollowLocally(user.uid, !wantFollow)
                showMessage(err.message ?: if (wantFollow) "关注失败" else "取消关注失败")
            }
        }
    }

    fun openGroupSheet(user: WeiboUserSummary) {
        groupTargetUser = user
        initialUserGroupIds = user.groupIds
        selectedGroupIds = user.groupIds
        sheetErrorMessage = null
        sheetNoticeMessage = null
        isLoadingUserGroups = true
        scope.launch {
            if (assignableGroups.isEmpty()) {
                runCatching { repository.syncFeedGroups() }
            }
            val currentSpecialGid = (allGroups + extraCreatedGroups)
                .firstOrNull { WeiboFeedParser.isSpecialFollowingGroup(it.title, it.gid) }
                ?.gid
            repository.fetchUserBelongGroupIds(
                uid = user.uid,
                fallbackGroupIds = user.groupIds,
                specialGroupGid = currentSpecialGid,
            )
                .onSuccess { remoteIds ->
                    initialUserGroupIds = remoteIds
                    selectedGroupIds = remoteIds
                }
                .onFailure { err ->
                    OjoAppLogger.w("Relation", "读取用户所属分组失败 uid=${user.uid}: ${err.message}")
                    sheetNoticeMessage = "未能自动读取已有分组，请手动确认后保存"
                }
            isLoadingUserGroups = false
        }
    }

    LaunchedEffect(Unit) {
        OjoAppLogger.setCurrentRoute("profile/relations")
    }

    LaunchedEffect(pagerState.currentPage, uid) {
        val type = tabs[pagerState.currentPage]
        val b = buckets[type]
        if (b == null || (!b.loaded && !b.isLoading)) {
            loadTab(type, append = false)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor),
        containerColor = backgroundColor,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding(),
            )
        },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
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
                    Text(
                        text = if (screenName.isNotBlank()) "@$screenName" else "关系列表",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 16.dp),
                    )
                }

                // Dual tab bar with continuous sliding indicator
                var rowWidthPx by remember { mutableIntStateOf(0) }
                val indicatorWidthDp = 28.dp
                val indicatorWidthPx = with(density) { indicatorWidthDp.toPx() }
                val tabWidthPx = rowWidthPx.toFloat() / tabs.size
                val visualPos = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                    .coerceIn(0f, (tabs.size - 1).toFloat())
                val indicatorOffsetX = (tabWidthPx * visualPos + (tabWidthPx - indicatorWidthPx) / 2f).roundToInt()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { rowWidthPx = it.width },
                ) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        tabs.forEachIndexed { idx, type ->
                            val selected = idx == pagerState.currentPage
                            val textColor by animateColorAsState(
                                targetValue = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                animationSpec = tween(durationMillis = 150),
                                label = "relationTabColor",
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        scope.launch { pagerState.animateScrollToPage(idx) }
                                    }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = type.label,
                                    fontSize = 14.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = textColor,
                                )
                            }
                        }
                    }
                    if (rowWidthPx > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset(indicatorOffsetX, 0) }
                                    .width(indicatorWidthDp)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
        ) { pageIndex ->
            val type = tabs[pageIndex]
            val bucket = buckets[type] ?: RelationBucket(isLoading = true)
            val listState = rememberLazyListState()

            val shouldLoadMore by remember(bucket.items.size, bucket.hasMore, bucket.isLoadingMore) {
                derivedStateOf {
                    val total = listState.layoutInfo.totalItemsCount
                    val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    total >= 8 && last >= total - 3 && bucket.hasMore && !bucket.isLoadingMore && !bucket.isLoading
                }
            }
            LaunchedEffect(shouldLoadMore) {
                if (shouldLoadMore) {
                    loadTab(type, append = true)
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                when {
                    bucket.isLoading && bucket.items.isEmpty() -> {
                        item(key = "rel_loading_${type.name}") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 76.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                OjoDangoWaveLoadingIndicator()
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "正在加载${type.label}列表…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    bucket.errorMessage != null && bucket.items.isEmpty() -> {
                        item(key = "rel_error_${type.name}") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 32.dp, vertical = 72.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = bucket.errorMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                TextButton(onClick = { loadTab(type, append = false) }) {
                                    Text("点击重试")
                                }
                            }
                        }
                    }

                    bucket.items.isEmpty() -> {
                        item(key = "rel_empty_${type.name}") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 76.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "暂无${type.label}用户",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    else -> {
                        items(
                            items = bucket.items,
                            key = { "rel_${type.name}_${it.uid}" },
                            contentType = { "user_row" },
                        ) { user ->
                            UserSummaryRow(
                                user = user,
                                isUpdatingFollow = updatingFollowUids[user.uid] == true,
                                onClick = { onOpenUserProfile(user.uid) },
                                onFollowClick = {
                                    if (user.following) {
                                        pendingUnfollowUser = user
                                    } else {
                                        performFollowToggle(user, wantFollow = true)
                                    }
                                },
                                showGroupButton = isSelf && type == RelationType.FOLLOWING,
                                onGroupClick = { openGroupSheet(user) },
                            )
                        }
                        if (bucket.isLoadingMore) {
                            item(key = "rel_loading_more_${type.name}") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 18.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    OjoDangoWaveLoadingIndicator(compact = true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Unfollow confirmation dialog
    val unfollowTarget = pendingUnfollowUser
    if (unfollowTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingUnfollowUser = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("确认取消关注？") },
            text = {
                Text(
                    text = "确定不再关注 @${unfollowTarget.screenName} 吗？",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingUnfollowUser = null
                        performFollowToggle(unfollowTarget, wantFollow = false)
                    },
                ) {
                    Text("取消关注")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUnfollowUser = null }) {
                    Text("再想想")
                }
            },
        )
    }

    // 3-section group assignment bottom sheet (own following list)
    val targetGroupUser = groupTargetUser
    if (targetGroupUser != null) {
        OjoModalBottomSheet(
            onDismissRequest = {
                if (!isSavingUserGroups && !isCreatingGroup) groupTargetUser = null
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 16.dp),
            ) {
                // Section 1: Fixed header with title + "+ 新增分组" button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "设置 @${targetGroupUser.screenName} 的关注分组",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                    )
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(enabled = !isSavingUserGroups) {
                                newGroupNameInput = ""
                                createGroupError = null
                                showCreateGroupDialog = true
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "新增分组",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "新增分组",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "勾选或取消后点击「保存」生效；留空则仅保留在「全部关注」中。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))

                // Section 2: Scrollable assignable group checkboxes (strict maxHeight prevents button clipping)
                if (isLoadingUserGroups) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            OjoDangoWaveLoadingIndicator(compact = true)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "正在读取已有分组…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else if (assignableGroups.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无可分配分组，点击右上角「+ 新增分组」创建",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(
                            items = assignableGroups,
                            key = { it.gid },
                        ) { group: FeedGroupEntity ->
                            val checked = group.gid in selectedGroupIds
                            val isSpecial = WeiboFeedParser.isSpecialFollowingGroup(group.title, group.gid)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = !isSavingUserGroups) {
                                        sheetErrorMessage = null
                                        selectedGroupIds = if (checked) {
                                            selectedGroupIds - group.gid
                                        } else {
                                            selectedGroupIds + group.gid
                                        }
                                    }
                                    .padding(vertical = 3.dp, horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    enabled = !isSavingUserGroups,
                                    onCheckedChange = { isChecked ->
                                        sheetErrorMessage = null
                                        selectedGroupIds = if (isChecked) {
                                            selectedGroupIds + group.gid
                                        } else {
                                            selectedGroupIds - group.gid
                                        }
                                    },
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = group.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSpecial) FontWeight.Medium else FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isSpecial) {
                                    Text(
                                        text = "置顶提醒",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                        modifier = Modifier.padding(end = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Inline feedback banner inside sheet window (never obscured by ModalBottomSheet)
                val activeError = sheetErrorMessage
                val activeNotice = sheetNoticeMessage
                if (!activeError.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = activeError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                } else if (!activeNotice.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = activeNotice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }

                // Section 3: Fixed bottom action bar
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        enabled = !isSavingUserGroups,
                        onClick = { groupTargetUser = null },
                    ) {
                        Text("取消")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        enabled = !isSavingUserGroups && !isLoadingUserGroups,
                        shape = RoundedCornerShape(20.dp),
                        onClick = {
                            isSavingUserGroups = true
                            sheetErrorMessage = null
                            val uidToUpdate = targetGroupUser.uid
                            val targetName = targetGroupUser.screenName
                            val nextGids = selectedGroupIds
                            val prevGids = initialUserGroupIds
                            scope.launch {
                                repository.updateUserGroups(
                                    uid = uidToUpdate,
                                    selectedGroupIds = nextGids,
                                    previousGroupIds = prevGids,
                                    specialGroupGid = specialGroupGid,
                                ).onSuccess {
                                    RelationType.entries.forEach { t ->
                                        val b = buckets[t] ?: return@forEach
                                        if (b.items.any { it.uid == uidToUpdate }) {
                                            buckets[t] = b.copy(
                                                items = b.items.map {
                                                    if (it.uid == uidToUpdate) it.copy(groupIds = nextGids) else it
                                                },
                                            )
                                        }
                                    }
                                    groupTargetUser = null
                                    showMessage("已保存 @$targetName 的分组设置")
                                }.onFailure { err ->
                                    sheetErrorMessage = err.message ?: "保存分组失败，请稍后重试"
                                }
                                isSavingUserGroups = false
                            }
                        },
                    ) {
                        Text(if (isSavingUserGroups) "保存中…" else "保存")
                    }
                }
            }
        }
    }

    if (showCreateGroupDialog) {
        val submitCreate: () -> Unit = {
            val cleanName = newGroupNameInput.trim()
            if (cleanName.isBlank()) {
                createGroupError = "请输入分组名称"
            } else if (!isCreatingGroup) {
                isCreatingGroup = true
                createGroupError = null
                scope.launch {
                    repository.createUserGroup(cleanName)
                        .onSuccess { createdGroup ->
                            if (allGroups.none { it.gid == createdGroup.gid }) {
                                extraCreatedGroups = (extraCreatedGroups + createdGroup).distinctBy { it.gid }
                            }
                            selectedGroupIds = selectedGroupIds + createdGroup.gid
                            sheetErrorMessage = null
                            sheetNoticeMessage = "已创建「${createdGroup.title}」并自动勾选，点击「保存」生效"
                            showCreateGroupDialog = false
                        }
                        .onFailure { err ->
                            createGroupError = err.message ?: "创建分组失败，请稍后重试"
                        }
                    isCreatingGroup = false
                }
            }
        }

        AlertDialog(
            onDismissRequest = { if (!isCreatingGroup) showCreateGroupDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("新建关注分组") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newGroupNameInput,
                        onValueChange = {
                            newGroupNameInput = it
                            createGroupError = null
                        },
                        label = { Text("分组名称") },
                        placeholder = { Text("例如：科技资讯、摄影好友") },
                        singleLine = true,
                        enabled = !isCreatingGroup,
                        isError = !createGroupError.isNullOrBlank(),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submitCreate() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!createGroupError.isNullOrBlank()) {
                        Text(
                            text = createGroupError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isCreatingGroup && newGroupNameInput.trim().isNotEmpty(),
                    onClick = submitCreate,
                ) {
                    Text(if (isCreatingGroup) "创建中…" else "创建")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isCreatingGroup,
                    onClick = { showCreateGroupDialog = false },
                ) {
                    Text("取消")
                }
            },
        )
    }
}
