package com.ojo.app.ui.message

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ojo.app.data.detail.DetailTab
import com.ojo.app.data.message.DirectMessageConversation
import com.ojo.app.data.message.MessageCategory
import com.ojo.app.data.message.MessageNotificationItem
import com.ojo.app.data.message.MessagePollingManager
import com.ojo.app.data.message.MessagePostSummary
import com.ojo.app.data.message.MessageRepository
import com.ojo.app.data.message.MessageUnreadSummary
import com.ojo.app.data.message.computeDmAnchor
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoVerifiedBadge
import com.ojo.app.ui.components.smoothScrollToTop
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.roundToInt

private const val MESSAGE_PAGER_SETTLE_DEBOUNCE_MS = 140L

data class NotificationTabBucket(
    val items: List<MessageNotificationItem> = emptyList(),
    val page: Int = 0,
    val hasMore: Boolean = true,
    val loaded: Boolean = false,
    val isLoading: Boolean = false,
    val isPullRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
)

data class DmTabBucket(
    val items: List<DirectMessageConversation> = emptyList(),
    val loaded: Boolean = false,
    val isLoading: Boolean = false,
    val isPullRefreshing: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Home-scoped persistent state holder for [MessageScreen].
 * Keeps selected tab, all 4 category `LazyListState`s, fetched lists, and pagination cursors
 * intact across sub-route push/pop (`DirectMessageScreen`, `PostDetailScreen`, `UserProfileScreen`)
 * and bottom-bar tab switches.
 */
@Stable
class MessageUiStateHolder {
    var currentTabIndex by mutableIntStateOf(0)
    val notifBuckets = mutableStateMapOf<MessageCategory, NotificationTabBucket>()
    var dmBucket by mutableStateOf(DmTabBucket())
    var lastHandledDoubleTapTick by mutableIntStateOf(0)
    private val notifListStates = mutableMapOf<MessageCategory, LazyListState>()
    val dmListState = LazyListState()

    fun notifListStateFor(category: MessageCategory): LazyListState =
        notifListStates.getOrPut(category) { LazyListState() }
}

/**
 * Personal Message Center with fixed 4-category priority ordering:
 * **评论 -> 赞 -> 私信 -> @我** (default landing tab: **评论**).
 *
 * - HorizontalPager synced 1:1 with continuous sliding purple indicator.
 * - Numeric badges on 评论 / 私信 / @我; subtle red dot only on 赞.
 * - Automatically marks the active category read in Room upon successful page-1 load.
 * - Read You wide breathing-room layout with zero heavy borders or horizontal dividers.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageScreen(
    topPadding: Dp,
    bottomPadding: Dp,
    repository: MessageRepository,
    pollingManager: MessagePollingManager,
    unreadSummary: MessageUnreadSummary,
    requestedInitialTab: MessageCategory?,
    stateHolder: MessageUiStateHolder = remember { MessageUiStateHolder() },
    pagerState: PagerState = rememberPagerState(
        initialPage = stateHolder.currentTabIndex.coerceIn(0, MessageCategory.entries.lastIndex),
        pageCount = { MessageCategory.entries.size },
    ),
    doubleTapRefreshTick: Int = 0,
    onInitialTabConsumed: () -> Unit,
    onOpenPost: (postId: String, initialTab: DetailTab) -> Unit,
    onOpenUserProfile: (uid: String) -> Unit,
    onOpenDirectMessage: (peerUid: String, peerName: String, peerAvatarUrl: String) -> Unit,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val categories = MessageCategory.entries // COMMENT, LIKE, DM, MENTION

    val notifBuckets = stateHolder.notifBuckets
    val dmBucket = stateHolder.dmBucket
    val latestUnreadSummary by rememberUpdatedState(unreadSummary)

    fun markNotificationReadIfLoaded(category: MessageCategory, items: List<MessageNotificationItem>) {
        val top = items.firstOrNull()
        scope.launch {
            pollingManager.markCategoryRead(
                category = category,
                latestId = top?.id.orEmpty(),
                latestTimestamp = top?.createdAtMillis ?: 0L,
            )
        }
    }

    fun markDmReadIfLoaded(items: List<DirectMessageConversation>) {
        val anchor = computeDmAnchor(items)
        val topTs = items.firstOrNull()?.updatedAtMillis ?: 0L
        val serverUnreadSum = items.sumOf { it.unreadCount }
        scope.launch {
            pollingManager.markCategoryRead(
                category = MessageCategory.DM,
                latestId = anchor,
                latestTimestamp = topTs,
                dmServerUnreadCount = serverUnreadSum,
            )
        }
    }

    fun loadNotificationCategory(
        category: MessageCategory,
        append: Boolean,
        fromPullRefresh: Boolean = false,
        markReadOnSuccess: Boolean = false,
    ) {
        val current = notifBuckets[category] ?: NotificationTabBucket()
        if (append && (!current.hasMore || current.isLoading || current.isLoadingMore || current.isPullRefreshing)) return
        if (!append && (current.isLoading || current.isPullRefreshing)) return

        val nextPage = if (append) current.page + 1 else 1
        notifBuckets[category] = when {
            append -> current.copy(isLoadingMore = true, errorMessage = null)
            fromPullRefresh -> current.copy(isPullRefreshing = true, errorMessage = null)
            else -> current.copy(isLoading = true, errorMessage = null)
        }

        scope.launch {
            val result = when (category) {
                MessageCategory.COMMENT -> repository.fetchComments(nextPage)
                MessageCategory.LIKE -> repository.fetchLikes(nextPage)
                MessageCategory.MENTION -> repository.fetchMentions(nextPage)
                MessageCategory.DM -> return@launch
            }
            result.onSuccess { page ->
                val merged = if (append) {
                    (current.items + page.items).distinctBy { it.id }
                } else {
                    page.items.distinctBy { it.id }
                }
                notifBuckets[category] = NotificationTabBucket(
                    items = merged,
                    page = nextPage,
                    hasMore = page.hasMore,
                    loaded = true,
                    isLoading = false,
                    isPullRefreshing = false,
                    isLoadingMore = false,
                    errorMessage = null,
                )
                if (!append && markReadOnSuccess) {
                    markNotificationReadIfLoaded(category, merged)
                }
            }.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "${category.label}加载失败，请稍后重试"
                notifBuckets[category] = current.copy(
                    loaded = true,
                    isLoading = false,
                    isPullRefreshing = false,
                    isLoadingMore = false,
                    errorMessage = if (append) null else msg,
                )
                if (append || current.items.isNotEmpty()) {
                    onMessage(msg)
                }
            }
        }
    }

    fun loadDmConversations(
        fromPullRefresh: Boolean = false,
        markReadOnSuccess: Boolean = false,
    ) {
        val currentDm = stateHolder.dmBucket
        if (currentDm.isLoading || currentDm.isPullRefreshing) return
        stateHolder.dmBucket = if (fromPullRefresh) {
            currentDm.copy(isPullRefreshing = true, errorMessage = null)
        } else {
            currentDm.copy(isLoading = true, errorMessage = null)
        }

        scope.launch {
            repository.fetchConversations(page = 1)
                .onSuccess { page ->
                    stateHolder.dmBucket = DmTabBucket(
                        items = page.items,
                        loaded = true,
                        isLoading = false,
                        isPullRefreshing = false,
                        errorMessage = null,
                    )
                    if (markReadOnSuccess) {
                        markDmReadIfLoaded(page.items)
                    }
                }
                .onFailure { err ->
                    val latestDm = stateHolder.dmBucket
                    val msg = err.message?.takeIf { it.isNotBlank() } ?: "私信列表加载失败，请稍后重试"
                    stateHolder.dmBucket = latestDm.copy(
                        loaded = true,
                        isLoading = false,
                        isPullRefreshing = false,
                        errorMessage = msg,
                    )
                    if (latestDm.items.isNotEmpty()) {
                        onMessage(msg)
                    }
                }
        }
    }

    // Handle explicit deep-link from top floating message banner
    LaunchedEffect(requestedInitialTab) {
        val target = requestedInitialTab ?: return@LaunchedEffect
        val targetIndex = categories.indexOf(target).coerceAtLeast(0)
        stateHolder.currentTabIndex = targetIndex
        if (pagerState.currentPage != targetIndex) {
            pagerState.animateScrollToPage(targetIndex)
        }
        if (target == MessageCategory.DM) {
            loadDmConversations(fromPullRefresh = false, markReadOnSuccess = true)
        } else {
            loadNotificationCategory(target, append = false, markReadOnSuccess = true)
        }
        onInitialTabConsumed()
    }

    // Register active message tab with polling manager to avoid redundant banner popups
    DisposableEffect(Unit) {
        onDispose {
            pollingManager.setViewingMessageScreen(active = false, activeTab = null)
        }
    }

    // Only trigger load/read-mark once pager settles (debounced after initial entry) so swiping past intermediate tabs never fires extra requests
    LaunchedEffect(pagerState) {
        var initialHandled = false
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { (settledIdx, scrolling) ->
                if (scrolling) return@collect
                if (initialHandled) {
                    delay(MESSAGE_PAGER_SETTLE_DEBOUNCE_MS)
                    if (pagerState.isScrollInProgress || pagerState.settledPage != settledIdx) return@collect
                }
                initialHandled = true
                stateHolder.currentTabIndex = settledIdx
                val activeCategory = categories.getOrNull(settledIdx) ?: return@collect
                pollingManager.setViewingMessageScreen(active = true, activeTab = activeCategory)
                OjoAppLogger.setCurrentRoute("messages/${activeCategory.dbKey.lowercase()}")

                if (activeCategory == MessageCategory.DM) {
                    val currentDm = stateHolder.dmBucket
                    if (!currentDm.loaded && !currentDm.isLoading) {
                        loadDmConversations(markReadOnSuccess = true)
                    } else if (currentDm.loaded && latestUnreadSummary.dmUnread > 0) {
                        loadDmConversations(fromPullRefresh = false, markReadOnSuccess = true)
                    }
                } else {
                    val bucket = notifBuckets[activeCategory]
                    val hasUnread = latestUnreadSummary.unreadFor(activeCategory) > 0
                    if (bucket == null || (!bucket.loaded && !bucket.isLoading)) {
                        loadNotificationCategory(activeCategory, append = false, markReadOnSuccess = true)
                    } else if (hasUnread) {
                        loadNotificationCategory(activeCategory, append = false, markReadOnSuccess = true)
                    }
                }
            }
    }

    LaunchedEffect(doubleTapRefreshTick) {
        if (doubleTapRefreshTick <= stateHolder.lastHandledDoubleTapTick) return@LaunchedEffect
        stateHolder.lastHandledDoubleTapTick = doubleTapRefreshTick
        val category = categories[pagerState.currentPage]
        if (category == MessageCategory.DM) {
            stateHolder.dmListState.smoothScrollToTop()
            loadDmConversations(fromPullRefresh = true, markReadOnSuccess = true)
        } else {
            stateHolder.notifListStateFor(category).smoothScrollToTop()
            loadNotificationCategory(
                category = category,
                append = false,
                fromPullRefresh = true,
                markReadOnSuccess = true,
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(top = topPadding),
    ) {
        MessageCategoryTabBar(
            categories = categories,
            currentPage = pagerState.currentPage,
            currentPageOffsetFraction = pagerState.currentPageOffsetFraction,
            unreadSummary = unreadSummary,
            density = density,
            onSelectTab = { index ->
                scope.launch { pagerState.animateScrollToPage(index) }
            },
        )

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { pageIndex ->
            val category = categories[pageIndex]
            if (category == MessageCategory.DM) {
                DirectMessageListPage(
                    bucket = dmBucket,
                    listState = stateHolder.dmListState,
                    bottomPadding = bottomPadding,
                    onRefresh = { loadDmConversations(fromPullRefresh = true, markReadOnSuccess = true) },
                    onRetry = { loadDmConversations(fromPullRefresh = false, markReadOnSuccess = true) },
                    onConversationClick = { conv ->
                        // Optimistically clear this conversation's unread count locally & sync anchor
                        val updatedList = stateHolder.dmBucket.items.map {
                            if (it.peerUid == conv.peerUid) it.copy(unreadCount = 0) else it
                        }
                        stateHolder.dmBucket = stateHolder.dmBucket.copy(items = updatedList)
                        markDmReadIfLoaded(updatedList)
                        onOpenDirectMessage(conv.peerUid, conv.peerName, conv.peerAvatarUrl)
                    },
                    onAvatarClick = { uid ->
                        if (uid.isNotBlank()) onOpenUserProfile(uid)
                    },
                )
            } else {
                val bucket = notifBuckets[category] ?: NotificationTabBucket()
                NotificationCategoryPage(
                    category = category,
                    bucket = bucket,
                    listState = stateHolder.notifListStateFor(category),
                    bottomPadding = bottomPadding,
                    onRefresh = {
                        loadNotificationCategory(
                            category = category,
                            append = false,
                            fromPullRefresh = true,
                            markReadOnSuccess = true,
                        )
                    },
                    onRetry = {
                        loadNotificationCategory(
                            category = category,
                            append = false,
                            fromPullRefresh = false,
                            markReadOnSuccess = true,
                        )
                    },
                    onLoadMore = {
                        loadNotificationCategory(category = category, append = true)
                    },
                    onActorClick = { uid ->
                        if (uid.isNotBlank()) onOpenUserProfile(uid)
                    },
                    onOpenPost = { postId ->
                        if (postId.isNotBlank()) {
                            onOpenPost(postId, DetailTab.COMMENTS)
                        } else {
                            onMessage("原微博已删除或不可见")
                        }
                    },
                    onDeletedPostTip = {
                        onMessage("原微博已删除或不可见")
                    },
                )
            }
        }
    }
}

@Composable
private fun MessageCategoryTabBar(
    categories: List<MessageCategory>,
    currentPage: Int,
    currentPageOffsetFraction: Float,
    unreadSummary: MessageUnreadSummary,
    density: androidx.compose.ui.unit.Density,
    onSelectTab: (Int) -> Unit,
) {
    var rowWidthPx by remember { mutableIntStateOf(0) }
    val indicatorWidthDp = 28.dp
    val indicatorWidthPx = with(density) { indicatorWidthDp.toPx() }
    val pageProgress = (currentPage + currentPageOffsetFraction)
        .coerceIn(0f, (categories.size - 1).toFloat())

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
            .onSizeChanged { rowWidthPx = it.width },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            categories.forEachIndexed { index, category ->
                val selected = index == currentPage
                val textColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = tween(durationMillis = 160),
                    label = "msgTabTextColor",
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSelectTab(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = category.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontSize = 14.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = textColor,
                            maxLines = 1,
                        )

                        if (category == MessageCategory.LIKE) {
                            if (unreadSummary.hasNewLike) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 8.dp, y = (-2).dp)
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error),
                                )
                            }
                        } else {
                            val count = unreadSummary.unreadFor(category)
                            if (count > 0) {
                                UnreadCountBadge(
                                    count = count,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 16.dp, y = (-6).dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp),
        ) {
            if (rowWidthPx > 0) {
                val tabWidthPx = rowWidthPx.toFloat() / categories.size
                val offsetX = (pageProgress * tabWidthPx + (tabWidthPx - indicatorWidthPx) / 2f).roundToInt()
                Box(
                    modifier = Modifier
                        .offset { IntOffset(offsetX, 0) }
                        .width(indicatorWidthDp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}

@Composable
private fun NotificationCategoryPage(
    category: MessageCategory,
    bucket: NotificationTabBucket,
    listState: LazyListState,
    bottomPadding: Dp,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onActorClick: (String) -> Unit,
    onOpenPost: (String) -> Unit,
    onDeletedPostTip: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    val maxPullOffsetPx = remember(density) { with(density) { 88.dp.toPx() } }
    val triggerThresholdPx = remember(density) { with(density) { 60.dp.toPx() } }
    var rawPullPx by remember { mutableFloatStateOf(0f) }
    var thresholdHapticFired by remember { mutableStateOf(false) }
    val pullOffset = remember { Animatable(0f) }

    val pullConnection = remember(listState, bucket.isPullRefreshing, bucket.isLoading) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && pullOffset.value > 0f) {
                    rawPullPx = (rawPullPx + available.y).coerceAtLeast(0f)
                    val damped = maxPullOffsetPx * (1f - exp((-rawPullPx / (maxPullOffsetPx * 1.4f)).toDouble()).toFloat())
                    thresholdHapticFired = damped >= triggerThresholdPx
                    scope.launch { pullOffset.snapTo(damped) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                if (source == NestedScrollSource.UserInput &&
                    available.y > 0f &&
                    atTop &&
                    !bucket.isPullRefreshing &&
                    !bucket.isLoading
                ) {
                    rawPullPx += available.y
                    val damped = maxPullOffsetPx * (1f - exp((-rawPullPx / (maxPullOffsetPx * 1.4f)).toDouble()).toFloat())
                    if (damped >= triggerThresholdPx && !thresholdHapticFired) {
                        thresholdHapticFired = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    scope.launch { pullOffset.snapTo(damped) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pullOffset.value > 0f) {
                    val trigger = pullOffset.value >= triggerThresholdPx && !bucket.isPullRefreshing && !bucket.isLoading
                    rawPullPx = 0f
                    thresholdHapticFired = false
                    if (trigger) onRefresh()
                    pullOffset.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    )
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    val shouldLoadMore by remember(bucket.items.size, bucket.hasMore) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            bucket.items.isNotEmpty() && bucket.hasMore && last >= info.totalItemsCount - 3
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) onLoadMore()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(pullConnection)
            .clipToBounds(),
    ) {
        when {
            bucket.isLoading && bucket.items.isEmpty() && !bucket.isPullRefreshing -> {
                MessageCenteredLoading(
                    text = "正在加载${category.label}…",
                    bottomPadding = bottomPadding,
                )
            }

            bucket.errorMessage != null && bucket.items.isEmpty() -> {
                MessageEmptyOrError(
                    title = "加载失败",
                    subtitle = bucket.errorMessage,
                    actionLabel = "点击重试",
                    bottomPadding = bottomPadding,
                    onAction = onRetry,
                )
            }

            bucket.items.isEmpty() && bucket.loaded -> {
                val emptyText = when (category) {
                    MessageCategory.COMMENT -> "还没有收到新的评论"
                    MessageCategory.LIKE -> "还没有收到新的点赞"
                    MessageCategory.MENTION -> "还没有人 @ 你"
                    MessageCategory.DM -> "暂无私信"
                }
                MessageEmptyOrError(
                    title = emptyText,
                    subtitle = "下拉刷新查看最新动态",
                    actionLabel = "立即刷新",
                    bottomPadding = bottomPadding,
                    onAction = onRetry,
                )
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationY = pullOffset.value },
                    contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding + 16.dp),
                ) {
                    items(
                        items = bucket.items,
                        key = { it.id },
                    ) { item ->
                        NotificationItemRow(
                            item = item,
                            onActorClick = { onActorClick(item.actor.uid) },
                            onCardClick = {
                                val ownId = item.ownPostId
                                val ref = item.targetPost
                                when {
                                    ownId.isNotBlank() -> onOpenPost(ownId)
                                    ref != null && ref.isDeletedOrInvisible -> onDeletedPostTip()
                                    ref != null && ref.postId.isNotBlank() -> onOpenPost(ref.postId)
                                    else -> onDeletedPostTip()
                                }
                            },
                            onReferencePostClick = { summary ->
                                if (summary.isDeletedOrInvisible || summary.postId.isBlank()) {
                                    onDeletedPostTip()
                                } else {
                                    onOpenPost(summary.postId)
                                }
                            },
                        )
                    }

                    if (bucket.isLoadingMore) {
                        item(key = "msg_loading_more_${category.dbKey}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 18.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OjoDangoWaveLoadingIndicator(compact = true)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "正在加载更多…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Pull-to-refresh wave indicator (mutually exclusive with empty-list first-load indicator)
        if (bucket.isPullRefreshing || pullOffset.value > 8f) {
            val progress = (pullOffset.value / triggerThresholdPx).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .align(Alignment.TopCenter),
                contentAlignment = Alignment.Center,
            ) {
                if (bucket.isPullRefreshing) {
                    OjoDangoWaveLoadingIndicator(compact = true)
                } else {
                    OjoDangoWaveLoadingIndicator(progress = progress, compact = true)
                }
            }
        }
    }
}

@Composable
private fun DirectMessageListPage(
    bucket: DmTabBucket,
    listState: LazyListState,
    bottomPadding: Dp,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onConversationClick: (DirectMessageConversation) -> Unit,
    onAvatarClick: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    val maxPullOffsetPx = remember(density) { with(density) { 88.dp.toPx() } }
    val triggerThresholdPx = remember(density) { with(density) { 60.dp.toPx() } }
    var rawPullPx by remember { mutableFloatStateOf(0f) }
    var thresholdHapticFired by remember { mutableStateOf(false) }
    val pullOffset = remember { Animatable(0f) }

    val pullConnection = remember(listState, bucket.isPullRefreshing, bucket.isLoading) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && pullOffset.value > 0f) {
                    rawPullPx = (rawPullPx + available.y).coerceAtLeast(0f)
                    val damped = maxPullOffsetPx * (1f - exp((-rawPullPx / (maxPullOffsetPx * 1.4f)).toDouble()).toFloat())
                    thresholdHapticFired = damped >= triggerThresholdPx
                    scope.launch { pullOffset.snapTo(damped) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                if (source == NestedScrollSource.UserInput &&
                    available.y > 0f &&
                    atTop &&
                    !bucket.isPullRefreshing &&
                    !bucket.isLoading
                ) {
                    rawPullPx += available.y
                    val damped = maxPullOffsetPx * (1f - exp((-rawPullPx / (maxPullOffsetPx * 1.4f)).toDouble()).toFloat())
                    if (damped >= triggerThresholdPx && !thresholdHapticFired) {
                        thresholdHapticFired = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    scope.launch { pullOffset.snapTo(damped) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pullOffset.value > 0f) {
                    val trigger = pullOffset.value >= triggerThresholdPx && !bucket.isPullRefreshing && !bucket.isLoading
                    rawPullPx = 0f
                    thresholdHapticFired = false
                    if (trigger) onRefresh()
                    pullOffset.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    )
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(pullConnection)
            .clipToBounds(),
    ) {
        when {
            bucket.isLoading && bucket.items.isEmpty() && !bucket.isPullRefreshing -> {
                MessageCenteredLoading(
                    text = "正在加载私信会话…",
                    bottomPadding = bottomPadding,
                )
            }

            bucket.errorMessage != null && bucket.items.isEmpty() -> {
                MessageEmptyOrError(
                    title = "私信加载失败",
                    subtitle = bucket.errorMessage,
                    actionLabel = "点击重试",
                    bottomPadding = bottomPadding,
                    onAction = onRetry,
                )
            }

            bucket.items.isEmpty() && bucket.loaded -> {
                MessageEmptyOrError(
                    title = "暂无私信会话",
                    subtitle = "前往好友主页点击「私信」即可开启对话",
                    actionLabel = "刷新会话",
                    bottomPadding = bottomPadding,
                    onAction = onRetry,
                )
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationY = pullOffset.value },
                    contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding + 16.dp),
                ) {
                    items(
                        items = bucket.items,
                        key = { "dm_${it.peerUid}" },
                    ) { conv ->
                        ConversationRow(
                            conversation = conv,
                            onClick = { onConversationClick(conv) },
                            onAvatarClick = { onAvatarClick(conv.peerUid) },
                        )
                    }
                }
            }
        }

        if (bucket.isPullRefreshing || pullOffset.value > 8f) {
            val progress = (pullOffset.value / triggerThresholdPx).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .align(Alignment.TopCenter),
                contentAlignment = Alignment.Center,
            ) {
                if (bucket.isPullRefreshing) {
                    OjoDangoWaveLoadingIndicator(compact = true)
                } else {
                    OjoDangoWaveLoadingIndicator(progress = progress, compact = true)
                }
            }
        }
    }
}

@Composable
private fun NotificationItemRow(
    item: MessageNotificationItem,
    onActorClick: () -> Unit,
    onCardClick: () -> Unit,
    onReferencePostClick: (MessagePostSummary) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCardClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MessageAvatar(
                avatarUrl = item.actor.avatarUrl,
                name = item.actor.screenName,
                size = 40.dp,
                onClick = onActorClick,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable(onClick = onActorClick),
                ) {
                    Text(
                        text = item.actor.screenName,
                        style = MaterialTheme.typography.titleSmall,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.actor.verified) {
                        Spacer(modifier = Modifier.width(4.dp))
                        OjoVerifiedBadge(size = 13.dp)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = item.contextText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.createdAtDisplay,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                )
            }
        }

        val bodyModifier = Modifier
            .fillMaxWidth()
            .padding(start = 50.dp)

        if (item.contentText.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = item.contentText,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 14.5.sp,
                lineHeight = 21.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = bodyModifier,
            )
        }

        if (item.replyContext.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = item.replyContext,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = bodyModifier,
            )
        }

        val target = item.targetPost
        if (target != null) {
            Spacer(modifier = Modifier.height(8.dp))
            TargetPostSummaryCard(
                summary = target,
                onClick = { onReferencePostClick(target) },
                modifier = bodyModifier,
            )
        }
    }
}

@Composable
private fun TargetPostSummaryCard(
    summary: MessagePostSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDeleted = summary.isDeletedOrInvisible
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (!isDeleted && summary.authorName.isNotBlank()) {
                    Text(
                        text = "@${summary.authorName}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                }
                Text(
                    text = summary.textSnippet,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = if (isDeleted) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!isDeleted && summary.thumbnailUrl.isNotBlank()) {
                Spacer(modifier = Modifier.width(10.dp))
                AsyncImage(
                    model = summary.thumbnailUrl,
                    contentDescription = "原博配图",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
            }
        }
    }
}

@Composable
private fun ConversationRow(
    conversation: DirectMessageConversation,
    onClick: () -> Unit,
    onAvatarClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MessageAvatar(
            avatarUrl = conversation.peerAvatarUrl,
            name = conversation.peerName,
            size = 44.dp,
            onClick = onAvatarClick,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = conversation.peerName,
                    style = MaterialTheme.typography.titleSmall,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (conversation.peerVerified) {
                    Spacer(modifier = Modifier.width(4.dp))
                    OjoVerifiedBadge(size = 13.dp)
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = conversation.updatedAtDisplay,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = conversation.lastMessageText,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 13.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (conversation.unreadCount > 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    UnreadCountBadge(count = conversation.unreadCount)
                }
            }
        }
    }
}

@Composable
internal fun MessageAvatar(
    avatarUrl: String,
    name: String,
    size: Dp,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (avatarUrl.isNotBlank()) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = name.firstOrNull()?.toString() ?: "眼",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
internal fun UnreadCountBadge(
    count: Int,
    modifier: Modifier = Modifier,
) {
    val label = if (count > 99) "99+" else count.toString()
    Box(
        modifier = modifier
            .height(16.dp)
            .background(
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(8.dp),
            )
            .padding(horizontal = if (label.length == 1) 5.dp else 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
    }
}

@Composable
private fun MessageCenteredLoading(
    text: String,
    bottomPadding: Dp,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(bottom = bottomPadding),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        OjoDangoWaveLoadingIndicator()
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MessageEmptyOrError(
    title: String,
    subtitle: String,
    actionLabel: String,
    bottomPadding: Dp,
    onAction: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp)
            .padding(bottom = bottomPadding),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(14.dp))
        TextButton(onClick = onAction) {
            Text(actionLabel)
        }
    }
}
