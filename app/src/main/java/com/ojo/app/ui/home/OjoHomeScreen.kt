package com.ojo.app.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.ojo.app.data.cache.AutoCleanDays
import com.ojo.app.data.cache.CacheConfig
import com.ojo.app.data.cache.MediaDiskCacheLimit
import com.ojo.app.data.cache.TimelineMaxCount
import com.ojo.app.data.db.entity.BlockRuleEntity
import com.ojo.app.data.db.entity.BlockRuleType
import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.preferences.FeedPreferencesRepository
import com.ojo.app.data.preferences.ThemeMode
import com.ojo.app.data.session.WeiboSession
import com.ojo.app.data.update.AppUpdateManager
import com.ojo.app.data.update.ReleaseInfo
import com.ojo.app.data.update.UpdateConfig
import com.ojo.app.data.update.UpdateMirrorOption
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.AppUpdateDialog
import com.ojo.app.ui.components.FeedGapItem
import com.ojo.app.ui.components.FeedPostItem
import com.ojo.app.ui.components.OjoDrawerContent
import com.ojo.app.ui.components.OjoModalBottomSheet
import com.ojo.app.ui.components.OjoParallaxDrawerLayout
import com.ojo.app.ui.components.rememberOjoParallaxDrawerState
import com.ojo.app.ui.settings.OjoSettingsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class HomeNavTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    FEED("关注", Icons.Rounded.Home, Icons.Outlined.Home),
    DISCOVER("发现", Icons.Rounded.Explore, Icons.Outlined.Explore),
    MESSAGES("消息", Icons.Rounded.Notifications, Icons.Outlined.Notifications),
}

private data class PendingAnchorCompensation(
    val anchorPostId: String,
    val anchorScrollOffset: Int,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OjoHomeScreen(
    session: WeiboSession,
    feedRepository: FeedRepository,
    feedPreferences: FeedPreferencesRepository,
    themeMode: ThemeMode,
    cacheConfig: CacheConfig,
    updateConfig: UpdateConfig,
    updateManager: AppUpdateManager,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectAutoCleanDays: (AutoCleanDays) -> Unit,
    onSelectTimelineMaxCount: (TimelineMaxCount) -> Unit,
    onSelectMediaDiskCacheLimit: (MediaDiskCacheLimit) -> Unit,
    onSetAutoCheckUpdate: (Boolean) -> Unit,
    onSetUseMirror: (Boolean) -> Unit,
    onSetSelectedMirror: (UpdateMirrorOption) -> Unit,
    onSetCustomMirrorPrefix: (String) -> Unit,
    onSignOutSafely: () -> Unit,
) {
    val drawerState = rememberOjoParallaxDrawerState()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val density = LocalDensity.current

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    var selectedGroupId by rememberSaveable { mutableStateOf(PostEntity.GROUP_ALL_FOLLOWING) }
    var initialGroupLoaded by remember { mutableStateOf(false) }
    var initialGroupBarScrolled by remember { mutableStateOf(false) }

    var isRefreshing by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var loadingGapId by remember { mutableStateOf<String?>(null) }
    var refreshBannerText by remember { mutableStateOf<String?>(null) }
    var pendingCompensation by remember { mutableStateOf<PendingAnchorCompensation?>(null) }
    var anchorRestoredForGroup by remember { mutableStateOf<String?>(null) }

    var moreSheetPost by remember { mutableStateOf<PostEntity?>(null) }
    var showKeywordBlockDialog by remember { mutableStateOf(false) }
    var keywordBlockInput by remember { mutableStateOf("") }
    var startupUpdateRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var startupUpdateChecked by rememberSaveable { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val groupListState = rememberLazyListState()
    val pullToRefreshState = rememberPullToRefreshState()

    val feedGroups by feedRepository.observeFeedGroups().collectAsStateWithLifecycle(
        initialValue = emptyList(),
    )
    val effectiveGroups = remember(feedGroups) {
        if (feedGroups.isEmpty()) listOf(FeedGroupEntity.defaultAllGroup()) else feedGroups
    }

    val posts by remember(selectedGroupId) {
        feedRepository.observeGroupFeed(selectedGroupId)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val latestPosts by rememberUpdatedState(posts)

    // Restore persisted lastSelectedGroupId once on startup
    LaunchedEffect(Unit) {
        val savedGroupId = runCatching { feedPreferences.getLastSelectedGroupId() }
            .getOrDefault(PostEntity.GROUP_ALL_FOLLOWING)
        selectedGroupId = savedGroupId
        initialGroupLoaded = true
        OjoAppLogger.d("FeedGroup", "恢复上次选中的关注分组: $savedGroupId")
    }

    // Fallback to "全部关注" if selected group is hidden or removed, and auto-scroll group bar on startup
    LaunchedEffect(initialGroupLoaded, feedGroups, selectedGroupId) {
        if (!initialGroupLoaded || feedGroups.isEmpty()) return@LaunchedEffect
        val selectedIndex = feedGroups.indexOfFirst { it.gid == selectedGroupId }
        if (selectedIndex < 0) {
            selectedGroupId = PostEntity.GROUP_ALL_FOLLOWING
            feedPreferences.setLastSelectedGroupId(PostEntity.GROUP_ALL_FOLLOWING)
            groupListState.scrollToItem(0)
            OjoAppLogger.i("FeedGroup", "上次选中的分组已隐藏或不存在，回退至全部关注")
        } else if (!initialGroupBarScrolled) {
            initialGroupBarScrolled = true
            val visibleInfo = groupListState.layoutInfo
            val targetItem = visibleInfo.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
            val isFullyVisible = targetItem != null &&
                targetItem.offset >= visibleInfo.viewportStartOffset &&
                (targetItem.offset + targetItem.size) <= visibleInfo.viewportEndOffset
            if (!isFullyVisible) {
                groupListState.scrollToItem(selectedIndex)
            }
        }
    }

    // Sync custom following groups in background on startup (preserves user visibility & sortOrder)
    LaunchedEffect(session.userProfile.uid) {
        runCatching { feedRepository.syncFeedGroups() }
            .onFailure { t -> OjoAppLogger.w("Feed", "同步关注分组失败: ${t.message}") }
    }

    // Silent update check 2500ms after entering Home so first-screen network is never contended
    LaunchedEffect(Unit) {
        if (startupUpdateChecked) return@LaunchedEffect
        delay(2_500L)
        startupUpdateChecked = true
        if (!updateConfig.autoCheckUpdate) return@LaunchedEffect
        updateManager.checkLatestRelease(updateConfig)
            .onSuccess { check ->
                if (check.hasNewVersion) {
                    startupUpdateRelease = check.latestRelease
                }
            }
            .onFailure { t ->
                OjoAppLogger.d("Update", "启动静默检查更新未命中: ${t.message}")
            }
    }

    LaunchedEffect(showSettings, selectedTabIndex) {
        if (!showSettings) {
            val tabRoute = when (HomeNavTab.entries[selectedTabIndex]) {
                HomeNavTab.FEED -> "home/feed"
                HomeNavTab.DISCOVER -> "home/discover"
                HomeNavTab.MESSAGES -> "home/messages"
            }
            OjoAppLogger.setCurrentRoute(tabRoute)
        }
    }

    // Reset anchor restoration gate whenever selected group changes; fetch only if local cache is empty
    LaunchedEffect(initialGroupLoaded, selectedGroupId) {
        if (!initialGroupLoaded) return@LaunchedEffect
        anchorRestoredForGroup = null
        val cachedPosts = feedRepository.observeGroupFeed(selectedGroupId).first()
        if (cachedPosts.isEmpty() && !isRefreshing) {
            isRefreshing = true
            runCatching { feedRepository.refreshGroupFeed(selectedGroupId) }
                .onFailure { t ->
                    OjoAppLogger.w("Feed", "首次拉取分组($selectedGroupId)失败: ${t.message}")
                    snackbarHostState.showSnackbar(t.message ?: "刷新失败，请稍后重试")
                }
            isRefreshing = false
        }
    }

    // Restore reading anchor ONLY AFTER Room posts for the selected group have been composed non-empty
    LaunchedEffect(initialGroupLoaded, selectedGroupId, posts.isNotEmpty()) {
        if (!initialGroupLoaded || anchorRestoredForGroup == selectedGroupId || posts.isEmpty()) {
            return@LaunchedEffect
        }
        val anchor = feedRepository.getReadingAnchor(selectedGroupId)
        if (anchor != null) {
            val targetIdx = posts.indexOfFirst { it.id == anchor.anchorPostId }
                .takeIf { it >= 0 }
                ?: anchor.firstVisibleItemIndex.coerceIn(0, posts.lastIndex)
            listState.scrollToItem(targetIdx, anchor.firstVisibleItemScrollOffset)
            OjoAppLogger.i(
                "Anchor",
                "已恢复分组($selectedGroupId)阅读锚点 idx=$targetIdx offset=${anchor.firstVisibleItemScrollOffset} id=${anchor.anchorPostId}",
            )
        } else {
            listState.scrollToItem(0, 0)
        }
        anchorRestoredForGroup = selectedGroupId
    }

    // In-place anchored refresh compensation: keep exact top visible post locked after new items prepend
    LaunchedEffect(posts, pendingCompensation) {
        val comp = pendingCompensation ?: return@LaunchedEffect
        val newIndex = posts.indexOfFirst { it.id == comp.anchorPostId }
        if (newIndex >= 0) {
            listState.scrollToItem(newIndex, comp.anchorScrollOffset)
            pendingCompensation = null
        }
    }

    // Auto-dismiss refresh pill banner after 2 seconds
    LaunchedEffect(refreshBannerText) {
        if (refreshBannerText != null) {
            delay(2_000L)
            refreshBannerText = null
        }
    }

    // Persist reading anchor & trigger 4-valve LongTextPreloader whenever feed scrolling settles
    LaunchedEffect(selectedGroupId, listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .filter { !it }
            .collect {
                if (anchorRestoredForGroup != selectedGroupId) return@collect
                val visible = listState.layoutInfo.visibleItemsInfo
                val currentPosts = latestPosts
                if (visible.isEmpty() || currentPosts.isEmpty()) return@collect

                val firstRealIndex = visible
                    .map { it.index }
                    .firstOrNull { idx -> idx in currentPosts.indices && !currentPosts[idx].isGapMarker }
                if (firstRealIndex != null) {
                    val anchorPost = currentPosts[firstRealIndex]
                    feedRepository.saveReadingAnchor(
                        groupId = selectedGroupId,
                        anchorPostId = anchorPost.id,
                        firstVisibleItemIndex = listState.firstVisibleItemIndex,
                        firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                    )
                }

                val minIdx = (visible.first().index - 1).coerceAtLeast(0)
                val maxIdx = (visible.last().index + 2).coerceAtMost(currentPosts.lastIndex)
                val windowPosts = currentPosts.subList(minIdx, maxIdx + 1)
                feedRepository.longTextPreloader.onVisiblePostsChanged(windowPosts)
            }
    }

    // Load older posts automatically when nearing the bottom of the list
    LaunchedEffect(selectedGroupId, listState, posts.size) {
        snapshotFlow {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible to posts.size
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                if (total >= 6 && lastVisible >= total - 3 && !isLoadingMore && !isRefreshing) {
                    isLoadingMore = true
                    runCatching { feedRepository.loadMoreOlder(selectedGroupId) }
                        .onFailure { t -> OjoAppLogger.w("Feed", "加载历史微博失败: ${t.message}") }
                    isLoadingMore = false
                }
            }
    }

    // Unified collapsible top header (status bar space + CenterAlignedTopAppBar + FeedGroupBar)
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    var headerOffsetPx by remember { mutableFloatStateOf(0f) }

    // Bottom navigation hide-on-scroll state
    var bottomBarVisible by remember { mutableStateOf(true) }
    var bottomBarHeightPx by remember { mutableFloatStateOf(0f) }

    val backgroundColor = MaterialTheme.colorScheme.background
    val barSurfaceColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)

    val statusBarScrimBrush = remember(backgroundColor) {
        Brush.verticalGradient(
            0.0f to backgroundColor.copy(alpha = 0.92f),
            0.35f to backgroundColor.copy(alpha = 0.68f),
            0.70f to backgroundColor.copy(alpha = 0.36f),
            1.0f to Color.Transparent,
        )
    }

    val bottomBarTriggerThresholdPx = remember(density) { with(density) { 16.dp.toPx() } }

    // Zero-interception NestedScrollConnection (locked 120Hz)
    val feedChromeScrollConnection = remember(bottomBarTriggerThresholdPx) {
        object : NestedScrollConnection {
            private var accumulatedDy = 0f

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val dy = consumed.y
                if (dy != 0f) {
                    if (headerHeightPx > 0f) {
                        headerOffsetPx = (headerOffsetPx + dy).coerceIn(-headerHeightPx, 0f)
                    }

                    if ((dy > 0f && accumulatedDy < 0f) || (dy < 0f && accumulatedDy > 0f)) {
                        accumulatedDy = dy
                    } else {
                        accumulatedDy += dy
                    }

                    if (accumulatedDy <= -bottomBarTriggerThresholdPx && bottomBarVisible) {
                        bottomBarVisible = false
                        accumulatedDy = 0f
                    } else if (accumulatedDy >= bottomBarTriggerThresholdPx && !bottomBarVisible) {
                        bottomBarVisible = true
                        accumulatedDy = 0f
                    }
                }
                return Offset.Zero
            }
        }
    }

    val bottomBarTranslationY by animateFloatAsState(
        targetValue = if (bottomBarVisible) 0f else bottomBarHeightPx,
        animationSpec = tween(
            durationMillis = 180,
            easing = FastOutSlowInEasing,
        ),
        label = "bottomBarTranslationY",
    )

    val showHint: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    val triggerAnchoredRefresh: () -> Unit = {
        if (!isRefreshing) {
            isRefreshing = true
            val currentTopIndex = listState.firstVisibleItemIndex
            val currentTopOffset = listState.firstVisibleItemScrollOffset
            val anchorPostBeforeRefresh = posts
                .drop(currentTopIndex)
                .firstOrNull { !it.isGapMarker }

            scope.launch {
                val outcome = runCatching {
                    feedRepository.refreshGroupFeed(selectedGroupId)
                }
                isRefreshing = false
                outcome.onSuccess { result ->
                    if (result.newInsertedCount > 0 && anchorPostBeforeRefresh != null) {
                        pendingCompensation = PendingAnchorCompensation(
                            anchorPostId = anchorPostBeforeRefresh.id,
                            anchorScrollOffset = currentTopOffset,
                        )
                        refreshBannerText = "↑ 获取了 ${result.newInsertedCount} 条新微博"
                    } else if (result.newInsertedCount > 0) {
                        refreshBannerText = "↑ 获取了 ${result.newInsertedCount} 条新微博"
                    } else {
                        refreshBannerText = "已是最新关注动态"
                    }
                }.onFailure { throwable ->
                    showHint(throwable.message ?: "刷新失败，请检查网络")
                }
            }
        }
    }

    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val headerHeightDp = with(density) { headerHeightPx.toDp() }
    val bottomBarHeightDp = with(density) { bottomBarHeightPx.toDp() }
    val feedTopPadding = if (headerHeightPx > 0f) headerHeightDp else statusBarTopDp + 104.dp
    val feedBottomPadding = if (bottomBarHeightPx > 0f) bottomBarHeightDp + 12.dp else 88.dp

    Box(modifier = Modifier.fillMaxSize()) {
        OjoParallaxDrawerLayout(
            drawerState = drawerState,
            gesturesEnabled = !showSettings,
            drawerContent = {
                OjoDrawerContent(
                    userProfile = session.userProfile,
                    onMenuClick = { msg ->
                        scope.launch { drawerState.close() }
                        showHint(msg)
                    },
                    onSettingsClick = {
                        showSettings = true
                        scope.launch { drawerState.close() }
                    },
                    onSignOutClick = {
                        scope.launch { drawerState.close() }
                        onSignOutSafely()
                    },
                )
            },
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.navigationBarsPadding(),
                    )
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .nestedScroll(feedChromeScrollConnection),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(backgroundColor),
                    ) {
                        when (HomeNavTab.entries[selectedTabIndex]) {
                            HomeNavTab.FEED -> {
                                PullToRefreshBox(
                                    isRefreshing = isRefreshing,
                                    onRefresh = triggerAnchoredRefresh,
                                    state = pullToRefreshState,
                                    modifier = Modifier.fillMaxSize(),
                                    indicator = {
                                        PullToRefreshDefaults.Indicator(
                                            state = pullToRefreshState,
                                            isRefreshing = isRefreshing,
                                            modifier = Modifier
                                                .align(Alignment.TopCenter)
                                                .padding(top = feedTopPadding),
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    },
                                ) {
                                    if (posts.isEmpty() && !isRefreshing) {
                                        EmptyFeedPlaceholder(
                                            topPadding = feedTopPadding,
                                            bottomPadding = feedBottomPadding,
                                            onRetry = triggerAnchoredRefresh,
                                        )
                                    } else {
                                        LazyColumn(
                                            state = listState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(
                                                top = feedTopPadding,
                                                bottom = feedBottomPadding,
                                            ),
                                        ) {
                                            items(
                                                items = posts,
                                                key = { "${it.groupId}_${it.id}" },
                                                contentType = { if (it.isGapMarker) "gap" else "post" },
                                            ) { post ->
                                                if (post.isGapMarker) {
                                                    FeedGapItem(
                                                        isLoading = loadingGapId == post.id,
                                                        onClick = {
                                                            if (loadingGapId == null) {
                                                                loadingGapId = post.id
                                                                scope.launch {
                                                                    runCatching {
                                                                        feedRepository.loadGap(selectedGroupId, post)
                                                                    }.onFailure { t ->
                                                                        showHint(t.message ?: "补齐断层失败")
                                                                    }
                                                                    loadingGapId = null
                                                                }
                                                            }
                                                        },
                                                    )
                                                } else {
                                                    FeedPostItem(
                                                        post = post,
                                                        onPostClick = { showHint("微博正文详情页 · Phase 2 接入") },
                                                        onActionClick = showHint,
                                                        onRequestLongText = { postId ->
                                                            feedRepository.longTextPreloader.enqueuePostIds(listOf(postId))
                                                        },
                                                        onMoreClick = { moreSheetPost = post },
                                                    )
                                                }
                                            }

                                            if (isLoadingMore) {
                                                item(key = "loading_more_footer") {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(vertical = 18.dp),
                                                        horizontalArrangement = Arrangement.Center,
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(16.dp),
                                                            strokeWidth = 2.dp,
                                                            color = MaterialTheme.colorScheme.primary,
                                                        )
                                                        Spacer(modifier = Modifier.width(8.dp))
                                                        Text(
                                                            text = "正在加载更早的关注动态…",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Morphing refresh result pill below top header (stays 2s then fades out)
                                    AnimatedVisibility(
                                        visible = refreshBannerText != null,
                                        enter = fadeIn(tween(180)),
                                        exit = fadeOut(tween(240)),
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .padding(top = feedTopPadding + 10.dp),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(20.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.96f),
                                            tonalElevation = 2.dp,
                                            modifier = Modifier
                                                .animateContentSize()
                                                .clip(RoundedCornerShape(20.dp))
                                                .clickable {
                                                    refreshBannerText = null
                                                    headerOffsetPx = 0f
                                                    bottomBarVisible = true
                                                    scope.launch { listState.animateScrollToItem(0) }
                                                },
                                        ) {
                                            Text(
                                                text = refreshBannerText.orEmpty(),
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            HomeNavTab.DISCOVER -> {
                                PlaceholderTabContent(
                                    title = "热搜发现与原生搜索",
                                    subtitle = "搜索入口统一收口于此；Phase 3 接入总榜/分榜纯文字高密度排行与搜索过滤。",
                                    topPadding = feedTopPadding,
                                    bottomPadding = feedBottomPadding,
                                )
                            }

                            HomeNavTab.MESSAGES -> {
                                PlaceholderTabContent(
                                    title = "个人消息中心",
                                    subtitle = "Phase 3 按「评论 → 赞 → 私信 → @我」优先级接入运行期轻轮询。",
                                    topPadding = feedTopPadding,
                                    bottomPadding = feedBottomPadding,
                                )
                            }
                        }
                    }

                    // Single rigid collapsible top header (statusBarsPadding + 56.dp OJO bar + group bar)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .onSizeChanged { size ->
                                val nextHeight = size.height.toFloat()
                                headerHeightPx = nextHeight
                                headerOffsetPx = headerOffsetPx.coerceIn(-nextHeight, 0f)
                            }
                            .graphicsLayer {
                                translationY = headerOffsetPx
                            }
                            .background(barSurfaceColor)
                            .statusBarsPadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .padding(horizontal = 4.dp),
                        ) {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier.align(Alignment.CenterStart),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (session.userProfile.avatarUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = session.userProfile.avatarUrl,
                                            contentDescription = "个人菜单",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Text(
                                            text = session.userProfile.screenName.firstOrNull()?.toString() ?: "眼",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }

                            val currentTab = HomeNavTab.entries[selectedTabIndex]
                            Text(
                                text = when (currentTab) {
                                    HomeNavTab.FEED -> "OJO"
                                    HomeNavTab.DISCOVER -> "发现"
                                    HomeNavTab.MESSAGES -> "消息"
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = if (currentTab == HomeNavTab.FEED) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.SemiBold
                                },
                                letterSpacing = if (currentTab == HomeNavTab.FEED) 1.sp else 0.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        if (HomeNavTab.entries[selectedTabIndex] == HomeNavTab.FEED) {
                            FeedGroupBar(
                                groups = effectiveGroups,
                                selectedGroupId = selectedGroupId,
                                listState = groupListState,
                                onSelectGroup = { group, index ->
                                    if (group.gid != selectedGroupId) {
                                        selectedGroupId = group.gid
                                        headerOffsetPx = 0f
                                        bottomBarVisible = true
                                        scope.launch {
                                            feedPreferences.setLastSelectedGroupId(group.gid)
                                        }
                                    } else {
                                        scope.launch { listState.animateScrollToItem(0) }
                                    }
                                    // Smoothly reveal selected group pill if partially clipped at viewport edge
                                    val layoutInfo = groupListState.layoutInfo
                                    val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                                    val fullyVisible = itemInfo != null &&
                                        itemInfo.offset >= layoutInfo.viewportStartOffset &&
                                        (itemInfo.offset + itemInfo.size) <= layoutInfo.viewportEndOffset
                                    if (!fullyVisible) {
                                        scope.launch { groupListState.animateScrollToItem(index) }
                                    }
                                },
                            )
                        }
                    }

                    // Persistent top status bar vertical gradient scrim
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(statusBarTopDp)
                            .align(Alignment.TopCenter)
                            .background(statusBarScrimBrush),
                    )

                    // Unified translucent bottom navigation bar
                    OjoBottomNavigationBar(
                        selectedTabIndex = selectedTabIndex,
                        onSelectTab = { index ->
                            selectedTabIndex = index
                            headerOffsetPx = 0f
                            bottomBarVisible = true
                        },
                        containerColor = barSurfaceColor,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .onSizeChanged { size ->
                                bottomBarHeightPx = size.height.toFloat()
                            }
                            .graphicsLayer {
                                translationY = bottomBarTranslationY
                            },
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showSettings,
            enter = slideInHorizontally(initialOffsetX = { it / 3 }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it / 3 }) + fadeOut(),
        ) {
            OjoSettingsScreen(
                feedRepository = feedRepository,
                themeMode = themeMode,
                cacheConfig = cacheConfig,
                updateConfig = updateConfig,
                updateManager = updateManager,
                onSelectThemeMode = onSelectThemeMode,
                onSelectAutoCleanDays = onSelectAutoCleanDays,
                onSelectTimelineMaxCount = onSelectTimelineMaxCount,
                onSelectMediaDiskCacheLimit = onSelectMediaDiskCacheLimit,
                onSetAutoCheckUpdate = onSetAutoCheckUpdate,
                onSetUseMirror = onSetUseMirror,
                onSetSelectedMirror = onSetSelectedMirror,
                onSetCustomMirrorPrefix = onSetCustomMirrorPrefix,
                onBack = { showSettings = false },
            )
        }
    }

    // Hardware-corner-aligned ModalBottomSheet for post overflow actions
    val activePost = moreSheetPost
    if (activePost != null) {
        OjoModalBottomSheet(
            onDismissRequest = { moreSheetPost = null },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
            ) {
                Text(
                    text = activePost.authorName,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                )
                SheetActionRow(
                    icon = Icons.Outlined.Download,
                    title = "保存全部原图",
                    subtitle = "导出至 Download/OJO/Images",
                    onClick = {
                        moreSheetPost = null
                        showHint("保存全部原图 · Phase 2 接入")
                    },
                )
                SheetActionRow(
                    icon = Icons.Outlined.Block,
                    title = "屏蔽博主 @${activePost.authorName}",
                    subtitle = "加入本地用户黑名单，立即从关注流隐藏",
                    onClick = {
                        val targetUid = activePost.authorId
                        val targetName = activePost.authorName
                        moreSheetPost = null
                        scope.launch {
                            if (targetUid.isNotBlank()) {
                                feedRepository.addBlockRule(
                                    BlockRuleEntity(
                                        type = BlockRuleType.USER_UID,
                                        value = targetUid,
                                    ),
                                )
                            } else if (targetName.isNotBlank()) {
                                feedRepository.addBlockRule(
                                    BlockRuleEntity(
                                        type = BlockRuleType.USER_NAME,
                                        value = targetName,
                                    ),
                                )
                            }
                            showHint("已屏蔽 @$targetName")
                        }
                    },
                )
                SheetActionRow(
                    icon = Icons.Outlined.FilterAlt,
                    title = "添加关键词屏蔽",
                    subtitle = "在入库与渲染前前置降噪过滤",
                    onClick = {
                        moreSheetPost = null
                        keywordBlockInput = ""
                        showKeywordBlockDialog = true
                    },
                )
            }
        }
    }

    if (showKeywordBlockDialog) {
        AlertDialog(
            onDismissRequest = { showKeywordBlockDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("添加本地屏蔽关键词") },
            text = {
                OutlinedTextField(
                    value = keywordBlockInput,
                    onValueChange = { keywordBlockInput = it },
                    label = { Text("关键词") },
                    placeholder = { Text("例如：抽奖、广告词") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = keywordBlockInput.trim().isNotEmpty(),
                    onClick = {
                        val kw = keywordBlockInput.trim()
                        showKeywordBlockDialog = false
                        scope.launch {
                            feedRepository.addBlockRule(
                                BlockRuleEntity(
                                    type = BlockRuleType.KEYWORD,
                                    value = kw,
                                ),
                            )
                            showHint("已添加屏蔽词：$kw")
                        }
                    },
                ) {
                    Text("确定屏蔽")
                }
            },
            dismissButton = {
                TextButton(onClick = { showKeywordBlockDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    val autoDetectedRelease = startupUpdateRelease
    if (autoDetectedRelease != null) {
        AppUpdateDialog(
            release = autoDetectedRelease,
            updateConfig = updateConfig,
            updateManager = updateManager,
            onDismiss = { startupUpdateRelease = null },
        )
    }
}

@Composable
private fun EmptyFeedPlaceholder(
    topPadding: Dp,
    bottomPadding: Dp,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topPadding, start = 32.dp, end = 32.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "暂无关注动态",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "下拉或点击下方按钮拉取最新微博关注时间线",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(16.dp))
        TextButton(onClick = onRetry) {
            Text("立即刷新")
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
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
        Spacer(modifier = Modifier.width(16.dp))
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
    }
}

@Composable
private fun FeedGroupBar(
    groups: List<FeedGroupEntity>,
    selectedGroupId: String,
    listState: LazyListState,
    onSelectGroup: (FeedGroupEntity, Int) -> Unit,
) {
    LazyRow(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(groups, key = { _, item -> item.gid }) { index, group ->
            val selected = group.gid == selectedGroupId
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.72f)
                },
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { onSelectGroup(group, index) },
            ) {
                Text(
                    text = group.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun OjoBottomNavigationBar(
    selectedTabIndex: Int,
    onSelectTab: (Int) -> Unit,
    containerColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = containerColor,
        tonalElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(58.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HomeNavTab.entries.forEachIndexed { index, tab ->
                val selected = index == selectedTabIndex
                val tint = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectTab(index) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                        contentDescription = tab.label,
                        tint = tint,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = tint,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceholderTabContent(
    title: String,
    subtitle: String,
    topPadding: Dp,
    bottomPadding: Dp,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topPadding, start = 32.dp, end = 32.dp, bottom = bottomPadding),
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
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
