package com.ojo.app.ui.discover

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Stable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ojo.app.data.discover.DiscoverRepository
import com.ojo.app.data.discover.HotSearchCategory
import com.ojo.app.data.discover.HotSearchItem
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.isolateHorizontalScroll
import com.ojo.app.ui.components.smoothScrollToTop
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.exp

private const val DISCOVER_PAGER_SETTLE_DEBOUNCE_MS = 140L

data class HotBoardBucket(
    val items: List<HotSearchItem> = emptyList(),
    val loaded: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Home-scoped persistent state holder for [DiscoverScreen].
 * Survives sub-route push/pop (`SearchScreen` / `PostDetailScreen`) and bottom-bar tab switches.
 */
@Stable
class DiscoverUiStateHolder {
    var activeCategory by mutableStateOf(HotSearchCategory.REALTIME)
    val buckets = mutableStateMapOf<HotSearchCategory, HotBoardBucket>()
    val categoryListState = LazyListState()
    var lastHandledDoubleTapTick by mutableIntStateOf(0)
    var lastHandledReselectTick by mutableIntStateOf(0)
    private val boardListStates = mutableMapOf<HotSearchCategory, LazyListState>()

    fun listStateFor(category: HotSearchCategory): LazyListState =
        boardListStates.getOrPut(category) { LazyListState() }
}

/**
 * Rigid header section for Discover tab (search bar + horizontal 7-board category pills).
 * Mounted inside Home's collapsible top bar so category pills stay pinned during HorizontalPager swipes
 * and never leak horizontal scroll into page swiping or the parallax drawer.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DiscoverHeaderBar(
    pagerState: PagerState,
    categoryListState: LazyListState,
    onOpenSearch: () -> Unit,
    onSelectCategory: (HotSearchCategory, Int) -> Unit,
) {
    val categories = HotSearchCategory.entries
    val visualCategory = categories.getOrNull(pagerState.currentPage) ?: HotSearchCategory.REALTIME

    LaunchedEffect(pagerState.currentPage) {
        val idx = pagerState.currentPage.coerceIn(0, categories.lastIndex)
        val layoutInfo = categoryListState.layoutInfo
        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == idx }
        val fullyVisible = itemInfo != null &&
            itemInfo.offset >= layoutInfo.viewportStartOffset &&
            (itemInfo.offset + itemInfo.size) <= layoutInfo.viewportEndOffset
        if (!fullyVisible) {
            categoryListState.animateScrollToItem(idx)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(modifier = Modifier.height(6.dp))
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .height(44.dp)
                .clip(RoundedCornerShape(24.dp))
                .clickable(onClick = onOpenSearch),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = "搜索",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "搜索微博、话题或用户",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .isolateHorizontalScroll(),
        ) {
            LazyRow(
                state = categoryListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = categories,
                    key = { _, item -> item.name },
                ) { index, category ->
                    val selected = category == visualCategory
                    val chipBg by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.72f)
                        },
                        animationSpec = tween(durationMillis = 160),
                        label = "hotCategoryBg",
                    )
                    val chipText by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(durationMillis = 160),
                        label = "hotCategoryText",
                    )
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = chipBg,
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { onSelectCategory(category, index) },
                    ) {
                        Text(
                            text = category.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = chipText,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Minimal high-density hot search discovery tab:
 * - HorizontalPager across 7 boards with settled-page debounced loading
 * - Pure text ranked hot search rows with subtle label tags (no banners, no ads)
 * - Tray-less 4-dango pull-to-refresh strictly mutually exclusive with empty-state loader
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DiscoverScreen(
    repository: DiscoverRepository,
    topPadding: Dp,
    bottomPadding: Dp,
    stateHolder: DiscoverUiStateHolder = remember { DiscoverUiStateHolder() },
    pagerState: PagerState = rememberPagerState(
        initialPage = HotSearchCategory.entries.indexOf(stateHolder.activeCategory).coerceAtLeast(0),
        pageCount = { HotSearchCategory.entries.size },
    ),
    doubleTapRefreshTick: Int = 0,
    reselectCategoryTick: Int = 0,
    onOpenTopic: (String) -> Unit,
    onMessage: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val categories = HotSearchCategory.entries

    val activeCategory = stateHolder.activeCategory
    val buckets = stateHolder.buckets
    val currentBucket = buckets[activeCategory] ?: HotBoardBucket()
    val listState = stateHolder.listStateFor(activeCategory)

    var isPullRefreshing by remember { mutableStateOf(false) }
    val maxPullOffsetPx = remember(density) { with(density) { 88.dp.toPx() } }
    val triggerThresholdPx = remember(density) { with(density) { 60.dp.toPx() } }
    var rawPullAccumulatorPx by remember { mutableFloatStateOf(0f) }
    var thresholdHapticFired by remember { mutableStateOf(false) }
    val pullOffsetAnimatable = remember { Animatable(0f) }

    fun loadCategory(category: HotSearchCategory, fromPullRefresh: Boolean = false) {
        val existing = buckets[category] ?: HotBoardBucket()
        if (existing.isLoading || (fromPullRefresh && isPullRefreshing)) return
        if (fromPullRefresh) {
            isPullRefreshing = true
        }
        buckets[category] = existing.copy(isLoading = true, errorMessage = null)
        scope.launch {
            val result = repository.fetchHotSearch(category)
            if (fromPullRefresh) {
                isPullRefreshing = false
            }
            result.onSuccess { list ->
                buckets[category] = HotBoardBucket(
                    items = list,
                    loaded = true,
                    isLoading = false,
                    errorMessage = null,
                )
            }.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "热搜加载失败，请稍后重试"
                buckets[category] = existing.copy(
                    loaded = true,
                    isLoading = false,
                    errorMessage = msg,
                )
                if (existing.items.isNotEmpty()) {
                    onMessage(msg)
                }
            }
        }
    }

    // Only commit activeCategory after pager settles + light debounce so passing intermediate tabs never triggers fetches
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { (settledIdx, scrolling) ->
                if (scrolling) return@collect
                val target = categories.getOrNull(settledIdx) ?: return@collect
                if (stateHolder.activeCategory != target) {
                    delay(DISCOVER_PAGER_SETTLE_DEBOUNCE_MS)
                    if (pagerState.isScrollInProgress || pagerState.settledPage != settledIdx) return@collect
                    stateHolder.activeCategory = target
                }
            }
    }

    LaunchedEffect(activeCategory) {
        val bucket = buckets[activeCategory]
        if (bucket == null || (!bucket.loaded && !bucket.isLoading)) {
            loadCategory(activeCategory, fromPullRefresh = false)
        }
    }

    LaunchedEffect(doubleTapRefreshTick) {
        if (doubleTapRefreshTick <= stateHolder.lastHandledDoubleTapTick) return@LaunchedEffect
        stateHolder.lastHandledDoubleTapTick = doubleTapRefreshTick
        val category = stateHolder.activeCategory
        stateHolder.listStateFor(category).smoothScrollToTop()
        loadCategory(category, fromPullRefresh = true)
    }

    LaunchedEffect(reselectCategoryTick) {
        if (reselectCategoryTick <= stateHolder.lastHandledReselectTick) return@LaunchedEffect
        stateHolder.lastHandledReselectTick = reselectCategoryTick
        val category = categories.getOrNull(pagerState.currentPage) ?: stateHolder.activeCategory
        loadCategory(category, fromPullRefresh = true)
    }

    val pullNestedScroll = remember(listState, activeCategory, maxPullOffsetPx, triggerThresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && pullOffsetAnimatable.value > 0f) {
                    val nextRaw = (rawPullAccumulatorPx + available.y).coerceAtLeast(0f)
                    val consumedY = if (nextRaw == 0f) -pullOffsetAnimatable.value else available.y
                    rawPullAccumulatorPx = nextRaw
                    val damped = maxPullOffsetPx * (1f - exp((-nextRaw / (maxPullOffsetPx * 1.4f)).toDouble()).toFloat())
                    if (damped < triggerThresholdPx) thresholdHapticFired = false
                    scope.launch { pullOffsetAnimatable.snapTo(damped) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                if (source == NestedScrollSource.UserInput &&
                    available.y > 0f &&
                    atTop &&
                    !isPullRefreshing &&
                    !(buckets[activeCategory]?.isLoading == true)
                ) {
                    rawPullAccumulatorPx += available.y
                    val damped = maxPullOffsetPx *
                        (1f - exp((-rawPullAccumulatorPx / (maxPullOffsetPx * 1.4f)).toDouble()).toFloat())
                    if (damped >= triggerThresholdPx && !thresholdHapticFired) {
                        thresholdHapticFired = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    scope.launch { pullOffsetAnimatable.snapTo(damped) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pullOffsetAnimatable.value > 0f) {
                    val shouldRefresh = pullOffsetAnimatable.value >= triggerThresholdPx
                    rawPullAccumulatorPx = 0f
                    thresholdHapticFired = false
                    if (shouldRefresh) {
                        loadCategory(activeCategory, fromPullRefresh = true)
                    }
                    pullOffsetAnimatable.animateTo(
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
            .background(MaterialTheme.colorScheme.background)
            .nestedScroll(pullNestedScroll),
    ) {
        val showTopRefreshIndicator = isPullRefreshing ||
            (pullOffsetAnimatable.value > 8f && currentBucket.items.isNotEmpty())

        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { pageIndex ->
            val pageCategory = categories.getOrNull(pageIndex) ?: return@HorizontalPager
            val pageBucket = buckets[pageCategory] ?: HotBoardBucket()
            val pageListState = stateHolder.listStateFor(pageCategory)
            val isPageActive = pageCategory == activeCategory
            val showEmptyCenterLoader = pageBucket.isLoading &&
                pageBucket.items.isEmpty() &&
                !(isPageActive && showTopRefreshIndicator)

            LazyColumn(
                state = pageListState,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = if (isPageActive) pullOffsetAnimatable.value else 0f
                    },
                contentPadding = PaddingValues(
                    top = topPadding + 4.dp,
                    bottom = bottomPadding + 16.dp,
                ),
            ) {
                when {
                    showEmptyCenterLoader -> {
                        item(key = "discover_loading_${pageCategory.name}") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 84.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                OjoDangoWaveLoadingIndicator()
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "正在获取${pageCategory.label}…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    pageBucket.errorMessage != null && pageBucket.items.isEmpty() -> {
                        item(key = "discover_error_${pageCategory.name}") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 32.dp, vertical = 80.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = pageBucket.errorMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                TextButton(onClick = { loadCategory(pageCategory) }) {
                                    Text("点击重试")
                                }
                            }
                        }
                    }

                    pageBucket.loaded && pageBucket.items.isEmpty() -> {
                        item(key = "discover_empty_${pageCategory.name}") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 32.dp, vertical = 80.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = "当前分榜暂无可用词条",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "微博接口可能暂时受限或返回为空，可稍后重试或切换热搜总榜。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                TextButton(onClick = { loadCategory(pageCategory) }) {
                                    Text("重新加载")
                                }
                            }
                        }
                    }

                    else -> {
                        items(
                            items = pageBucket.items,
                            key = { "${pageCategory.name}_${it.rank}_${it.word}" },
                            contentType = { "hot_row" },
                        ) { item ->
                            HotSearchRow(
                                item = item,
                                onClick = { onOpenTopic(item.word) },
                            )
                        }
                    }
                }
            }
        }

        // Clipped top pull-refresh track (only visible when pulling or pull-refreshing)
        if (showTopRefreshIndicator) {
            val pullProgress = (pullOffsetAnimatable.value / triggerThresholdPx).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = topPadding + 4.dp)
                    .height(52.dp)
                    .align(Alignment.TopCenter)
                    .clipToBounds(),
                contentAlignment = Alignment.Center,
            ) {
                if (isPullRefreshing) {
                    OjoDangoWaveLoadingIndicator(compact = true)
                } else {
                    OjoDangoWaveLoadingIndicator(progress = pullProgress, compact = true)
                }
            }
        }
    }
}

@Composable
private fun HotSearchRow(
    item: HotSearchItem,
    onClick: () -> Unit,
) {
    val isTopThree = item.rank in 1..3
    val rankColor = if (isTopThree) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = item.rank.toString(),
            fontFamily = FontFamily.Monospace,
            fontSize = 14.5.sp,
            fontWeight = if (isTopThree) FontWeight.Bold else FontWeight.Medium,
            color = rankColor,
            modifier = Modifier.width(30.dp),
        )

        Text(
            text = item.word,
            fontSize = 14.5.sp,
            lineHeight = 20.sp,
            fontWeight = if (isTopThree) FontWeight.Medium else FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        Spacer(modifier = Modifier.width(10.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (item.hotValue > 0L) {
                Text(
                    text = formatCompactHot(item.hotValue),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                )
            }
            if (item.label.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(
                        alpha = if (item.label == "爆" || item.label == "沸") 0.82f else 0.50f,
                    ),
                ) {
                    Text(
                        text = item.label,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.88f),
                        modifier = Modifier.padding(horizontal = 4.5.dp, vertical = 1.5.dp),
                    )
                }
            }
        }
    }
}

private fun formatCompactHot(value: Long): String = when {
    value >= 100_000_000L -> String.format(Locale.US, "%.1f亿", value / 100_000_000.0)
    value >= 10_000L -> String.format(Locale.US, "%.1f万", value / 10_000.0)
    else -> value.toString()
}
