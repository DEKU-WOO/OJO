package com.ojo.app.ui.home

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ojo.app.data.cache.AutoCleanDays
import com.ojo.app.data.cache.CacheConfig
import com.ojo.app.data.cache.MediaDiskCacheLimit
import com.ojo.app.data.cache.TimelineMaxCount
import com.ojo.app.data.preferences.ThemeMode
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.FeedPostItem
import com.ojo.app.ui.components.OjoDrawerContent
import com.ojo.app.ui.components.OjoModalBottomSheet
import com.ojo.app.ui.components.OjoParallaxDrawerLayout
import com.ojo.app.ui.components.rememberOjoParallaxDrawerState
import com.ojo.app.ui.mock.MockWeiboData
import com.ojo.app.ui.mock.MockWeiboPost
import com.ojo.app.ui.settings.OjoSettingsScreen
import kotlinx.coroutines.delay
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OjoHomeScreen(
    themeMode: ThemeMode,
    cacheConfig: CacheConfig,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectAutoCleanDays: (AutoCleanDays) -> Unit,
    onSelectTimelineMaxCount: (TimelineMaxCount) -> Unit,
    onSelectMediaDiskCacheLimit: (MediaDiskCacheLimit) -> Unit,
) {
    val drawerState = rememberOjoParallaxDrawerState()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val density = LocalDensity.current

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    var selectedGroup by rememberSaveable { mutableStateOf(MockWeiboData.feedGroups.first()) }
    var isRefreshing by remember { mutableStateOf(false) }
    var moreSheetPost by remember { mutableStateOf<MockWeiboPost?>(null) }

    val listState = rememberLazyListState()
    val pullToRefreshState = rememberPullToRefreshState()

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

    // Unified collapsible top header (status bar space + CenterAlignedTopAppBar + FeedGroupBar + divider)
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    var headerOffsetPx by remember { mutableFloatStateOf(0f) }

    // Bottom navigation hide-on-scroll state
    var bottomBarVisible by remember { mutableStateOf(true) }
    var bottomBarHeightPx by remember { mutableFloatStateOf(0f) }

    // Unified translucent purple surface shared by top and bottom bars (borderless, zero flicker, 120Hz)
    val backgroundColor = MaterialTheme.colorScheme.background
    val barSurfaceColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)

    // Persistent top status bar smooth 3-segment gradient scrim (exact statusBars height, 0.92f -> 0.68f -> 0.36f -> Transparent)
    val statusBarScrimBrush = remember(backgroundColor) {
        Brush.verticalGradient(
            0.0f to backgroundColor.copy(alpha = 0.92f),
            0.35f to backgroundColor.copy(alpha = 0.68f),
            0.70f to backgroundColor.copy(alpha = 0.36f),
            1.0f to Color.Transparent,
        )
    }

    val bottomBarTriggerThresholdPx = remember(density) { with(density) { 16.dp.toPx() } }

    // Zero-interception NestedScrollConnection:
    // onPreScroll is intentionally untouched so upward scrolling (dy < 0) goes straight to LazyColumn
    // from pixel 1 with zero touchSlop swallowing.
    // Top header tracks consumed.y 1:1; bottom bar uses a 16.dp directional accumulation threshold.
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

    val filteredPosts = remember(selectedGroup) {
        if (selectedGroup == MockWeiboData.feedGroups.first()) {
            MockWeiboData.posts
        } else {
            MockWeiboData.posts.filter { it.group == selectedGroup }
        }
    }

    val showHint: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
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
                    onMenuClick = { msg ->
                        scope.launch { drawerState.close() }
                        showHint(msg)
                    },
                    onSettingsClick = {
                        showSettings = true
                        scope.launch { drawerState.close() }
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
                    // Full-bleed feed content passing behind translucent top & bottom bars
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(backgroundColor),
                    ) {
                        when (HomeNavTab.entries[selectedTabIndex]) {
                            HomeNavTab.FEED -> {
                                PullToRefreshBox(
                                    isRefreshing = isRefreshing,
                                    onRefresh = {
                                        if (!isRefreshing) {
                                            isRefreshing = true
                                            scope.launch {
                                                delay(900L)
                                                isRefreshing = false
                                                showHint("原地锚定刷新 · Phase 1 接入真实关注流")
                                            }
                                        }
                                    },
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
                                    LazyColumn(
                                        state = listState,
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = PaddingValues(
                                            top = feedTopPadding,
                                            bottom = feedBottomPadding,
                                        ),
                                    ) {
                                        items(
                                            items = filteredPosts,
                                            key = { it.id },
                                        ) { post ->
                                            FeedPostItem(
                                                post = post,
                                                onPostClick = { showHint("微博正文详情页 · Phase 2 接入") },
                                                onActionClick = showHint,
                                                onMoreClick = { moreSheetPost = post },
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

                    // Single rigid collapsible top header (statusBarsPadding + 56.dp OJO bar + group bar + divider).
                    // Moves as one indivisible rigid body via lightweight GPU graphicsLayer translationY (1:1).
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
                        // Fixed-height centered OJO bar (56.dp)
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
                                    Text(
                                        text = "眼",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        fontWeight = FontWeight.Bold,
                                    )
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
                                groups = MockWeiboData.feedGroups,
                                selectedGroup = selectedGroup,
                                onSelectGroup = { group ->
                                    selectedGroup = group
                                    headerOffsetPx = 0f
                                    bottomBarVisible = true
                                    scope.launch { listState.scrollToItem(0) }
                                },
                            )
                        }
                    }

                    // Persistent top status bar vertical gradient scrim aligned strictly to WindowInsets.statusBars
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(statusBarTopDp)
                            .align(Alignment.TopCenter)
                            .background(statusBarScrimBrush),
                    )

                    // Unified translucent bottom navigation bar with lightweight GPU graphicsLayer translationY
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

        // Standalone Settings secondary page overlaid cleanly while preserving feed scroll state
        AnimatedVisibility(
            visible = showSettings,
            enter = slideInHorizontally(initialOffsetX = { it / 3 }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it / 3 }) + fadeOut(),
        ) {
            OjoSettingsScreen(
                themeMode = themeMode,
                cacheConfig = cacheConfig,
                onSelectThemeMode = onSelectThemeMode,
                onSelectAutoCleanDays = onSelectAutoCleanDays,
                onSelectTimelineMaxCount = onSelectTimelineMaxCount,
                onSelectMediaDiskCacheLimit = onSelectMediaDiskCacheLimit,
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
                        moreSheetPost = null
                        showHint("本地屏蔽博主 · Phase 1 接入")
                    },
                )
                SheetActionRow(
                    icon = Icons.Outlined.FilterAlt,
                    title = "添加关键词屏蔽",
                    subtitle = "在入库与渲染前前置降噪过滤",
                    onClick = {
                        moreSheetPost = null
                        showHint("关键词屏蔽词库 · Phase 1 接入")
                    },
                )
            }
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
    groups: List<String>,
    selectedGroup: String,
    onSelectGroup: (String) -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(groups, key = { it }) { group ->
            val selected = group == selectedGroup
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.72f)
                },
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { onSelectGroup(group) },
            ) {
                Text(
                    text = group,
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
                        if (tab == HomeNavTab.MESSAGES) {
                            BadgedBox(
                                badge = {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                    ) {
                                        Text("3")
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.label,
                                    tint = tint,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        } else {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label,
                                tint = tint,
                                modifier = Modifier.size(22.dp),
                            )
                        }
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
