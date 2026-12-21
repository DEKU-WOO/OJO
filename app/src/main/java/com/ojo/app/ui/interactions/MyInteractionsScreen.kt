package com.ojo.app.ui.interactions

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.feed.MyCommentItem
import com.ojo.app.data.session.UserProfile
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.FeedPostItem
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoDialogTokens
import com.ojo.app.ui.components.OjoSnackbarHost
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val InteractionTabs = listOf("我的评论", "我的点赞", "我的收藏")
private val CommentDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyInteractionsScreen(
    initialTabIndex: Int,
    userProfile: UserProfile,
    feedRepository: FeedRepository,
    onBack: () -> Unit,
    isTopVisible: Boolean = true,
    onPostClick: (PostEntity) -> Unit = {},
    onOpenImageViewer: (images: List<PostMediaItem>, initialIndex: Int) -> Unit = { _, _ -> },
    onDownloadImage: (media: PostMediaItem) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val pagerState = rememberPagerState(
        initialPage = initialTabIndex.coerceIn(0, InteractionTabs.lastIndex),
        pageCount = { InteractionTabs.size },
    )

    BackHandler(enabled = isTopVisible, onBack = onBack)

    LaunchedEffect(pagerState.currentPage, isTopVisible) {
        if (!isTopVisible) return@LaunchedEffect
        val sub = when (pagerState.currentPage) {
            0 -> "interactions/comments"
            1 -> "interactions/likes"
            else -> "interactions/favorites"
        }
        OjoAppLogger.setCurrentRoute(sub)
    }

    val showHint: (String) -> Unit = { msg ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            OjoSnackbarHost(hostState = snackbarHostState)
        },
        topBar = {
            Column(modifier = Modifier.background(MaterialTheme.colorScheme.background)) {
                TopAppBar(
                    title = {
                        Text(
                            text = "我的互动",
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
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                )

                // Continuous sliding 3-tab bar synced 1:1 with HorizontalPager progress
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val tabWidthPx = constraints.maxWidth.toFloat() / InteractionTabs.size
                    val indicatorWidthDp = 34.dp
                    val pageProgress = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                        .coerceIn(0f, (InteractionTabs.size - 1).toFloat())

                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            InteractionTabs.forEachIndexed { index, title ->
                                val selected = pagerState.currentPage == index
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            scope.launch { pagerState.animateScrollToPage(index) }
                                        }
                                        .padding(vertical = 11.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                        ) {
                            val density = androidx.compose.ui.platform.LocalDensity.current
                            val indicatorWidthPx = with(density) { indicatorWidthDp.toPx() }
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

                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            beyondViewportPageCount = 1,
        ) { page ->
            when (page) {
                0 -> MyCommentsTab(
                    userProfile = userProfile,
                    feedRepository = feedRepository,
                    onShowHint = showHint,
                    onPostClick = onPostClick,
                )

                1 -> MyArchivePostsTab(
                    mode = ArchivePostMode.LIKES,
                    feedRepository = feedRepository,
                    onShowHint = showHint,
                    onPostClick = onPostClick,
                    onOpenImageViewer = onOpenImageViewer,
                    onDownloadImage = onDownloadImage,
                )

                else -> MyArchivePostsTab(
                    mode = ArchivePostMode.FAVORITES,
                    feedRepository = feedRepository,
                    onShowHint = showHint,
                    onPostClick = onPostClick,
                    onOpenImageViewer = onOpenImageViewer,
                    onDownloadImage = onDownloadImage,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MyCommentsTab(
    userProfile: UserProfile,
    feedRepository: FeedRepository,
    onShowHint: (String) -> Unit,
    onPostClick: (PostEntity) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val listState = rememberLazyListState()

    var comments by remember { mutableStateOf<List<MyCommentItem>>(emptyList()) }
    var currentPage by remember { mutableIntStateOf(0) }
    var hasMore by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var pendingDeleteComment by remember { mutableStateOf<MyCommentItem?>(null) }

    fun loadPage(page: Int, reset: Boolean) {
        if (reset) {
            if (isRefreshing) return
            isRefreshing = true
        } else {
            if (isLoadingMore || !hasMore) return
            isLoadingMore = true
        }
        scope.launch {
            feedRepository.fetchMyComments(page)
                .onSuccess { fetched ->
                    if (reset) {
                        comments = fetched
                        currentPage = 1
                        hasMore = fetched.isNotEmpty()
                    } else {
                        val merged = (comments + fetched).distinctBy { it.id }
                        hasMore = fetched.isNotEmpty() && merged.size > comments.size
                        comments = merged
                        currentPage = page
                    }
                }
                .onFailure { t ->
                    onShowHint(t.message ?: "加载我的评论失败")
                }
            isRefreshing = false
            isLoadingMore = false
        }
    }

    LaunchedEffect(Unit) {
        if (comments.isEmpty()) {
            loadPage(1, reset = true)
        }
    }

    LaunchedEffect(listState, comments.size, hasMore) {
        snapshotFlow {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible to comments.size
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                if (total >= 6 && lastVisible >= total - 3 && hasMore && !isLoadingMore && !isRefreshing) {
                    loadPage(currentPage + 1, reset = false)
                }
            }
    }

    val pullState = rememberPullToRefreshState()
    val showTopPullIndicator = isRefreshing && comments.isNotEmpty()
    PullToRefreshBox(
        state = pullState,
        isRefreshing = showTopPullIndicator,
        onRefresh = { loadPage(1, reset = true) },
        modifier = Modifier.fillMaxSize(),
        indicator = {
            if (showTopPullIndicator || (comments.isNotEmpty() && pullState.distanceFraction > 0.04f)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 14.dp),
                ) {
                    OjoDangoWaveLoadingIndicator(
                        progress = if (showTopPullIndicator) null else pullState.distanceFraction.coerceIn(0f, 1f),
                    )
                }
            }
        },
    ) {
        if (comments.isEmpty() && isRefreshing) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                OjoDangoWaveLoadingIndicator()
            }
        } else if (comments.isEmpty()) {
            EmptyArchiveState(
                title = "暂无评论记录",
                subtitle = "下拉刷新拉取你发出过的微博评论",
                isLoading = isRefreshing,
                onRetry = { loadPage(1, reset = true) },
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
                items(
                    items = comments,
                    key = { it.id },
                    contentType = { "my_comment" },
                ) { item ->
                    MyCommentCard(
                        item = item,
                        fallbackUserProfile = userProfile,
                        onDeleteClick = { pendingDeleteComment = item },
                        onOpenOriginalPost = {
                            val targetId = item.statusId.trim()
                                .ifBlank { item.statusMid.trim() }
                                .ifBlank { extractPostIdFromWebUrl(item.statusWebUrl) }
                            val isDeletedPlaceholder = item.statusSummary.contains("已不可见") ||
                                item.statusSummary.contains("已删除") ||
                                item.statusSummary.contains("不存在")
                            if (targetId.isBlank() || isDeletedPlaceholder) {
                                onShowHint("原微博已删除或不可见")
                            } else {
                                onPostClick(
                                    PostEntity(
                                        id = targetId,
                                        mid = item.statusMid.ifBlank { targetId },
                                        groupId = "interactions_comment",
                                        authorId = "",
                                        authorName = item.statusAuthorName.ifBlank { "微博用户" },
                                        authorAvatarUrl = "",
                                        authorVerified = false,
                                        createdAtMillis = item.createdAtMillis,
                                        createdAtRaw = item.createdAtRaw,
                                        source = "",
                                        textHtml = item.statusSummary,
                                        textPlain = item.statusSummary,
                                        webUrl = item.statusWebUrl.ifBlank {
                                            "https://m.weibo.cn/detail/$targetId"
                                        },
                                    ),
                                )
                            }
                        },
                    )
                }

                if (isLoadingMore) {
                    item(key = "comments_footer_loading") {
                        PagingLoadingFooter()
                    }
                }
            }
        }
    }

    val toDelete = pendingDeleteComment
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteComment = null },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("删除这条评论？") },
            text = {
                Text(
                    text = "删除后将同步从微博移除，且无法恢复。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteComment = null
                        scope.launch {
                            feedRepository.deleteMyComment(toDelete.id)
                                .onSuccess {
                                    comments = comments.filterNot { it.id == toDelete.id }
                                    onShowHint("已删除评论")
                                }
                                .onFailure { t ->
                                    onShowHint(t.message ?: "删除评论失败")
                                }
                        }
                    },
                ) {
                    Text("确认删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteComment = null }) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
    }
}

@Composable
private fun MyCommentCard(
    item: MyCommentItem,
    fallbackUserProfile: UserProfile,
    onDeleteClick: () -> Unit,
    onOpenOriginalPost: () -> Unit,
) {
    val avatarUrl = item.authorAvatarUrl.ifBlank { fallbackUserProfile.avatarUrl }
    val displayName = item.authorName.ifBlank { fallbackUserProfile.screenName.ifBlank { "我" } }
    val timeLabel = remember(item.createdAtMillis, item.createdAtRaw) {
        formatCommentRelativeTime(item.createdAtMillis, item.createdAtRaw)
    }
    val accentColor = MaterialTheme.colorScheme.primary
    val commentBody = remember(item.replyToUserName, item.textPlain, accentColor) {
        buildAnnotatedString {
            if (item.replyToUserName.isNotBlank() && !item.textPlain.startsWith("回复@")) {
                append("回复 ")
                pushStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Medium))
                append("@${item.replyToUserName}")
                pop()
                append("：")
            }
            append(item.textPlain)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        // Header row: user avatar, name, time, lightweight linear Delete button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (avatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = displayName.firstOrNull()?.toString() ?: "我",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayName,
                    fontSize = 14.5.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = timeLabel,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onDeleteClick)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "删除评论",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "删除",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = commentBody,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Embedded original post quote card (surfaceContainerLow + 12.dp corners)
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpenOriginalPost),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (item.statusFirstImageUrl.isNotBlank()) {
                    AsyncImage(
                        model = item.statusFirstImageUrl,
                        contentDescription = "原博缩略图",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer),
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "@${item.statusAuthorName}",
                        fontSize = 13.5.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = item.statusSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

private enum class ArchivePostMode {
    LIKES,
    FAVORITES,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MyArchivePostsTab(
    mode: ArchivePostMode,
    feedRepository: FeedRepository,
    onShowHint: (String) -> Unit,
    onPostClick: (PostEntity) -> Unit,
    onOpenImageViewer: (images: List<PostMediaItem>, initialIndex: Int) -> Unit,
    onDownloadImage: (media: PostMediaItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var posts by remember { mutableStateOf<List<PostEntity>>(emptyList()) }
    var currentPage by remember { mutableIntStateOf(0) }
    var hasMore by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }

    fun loadPage(page: Int, reset: Boolean) {
        if (reset) {
            if (isRefreshing) return
            isRefreshing = true
        } else {
            if (isLoadingMore || !hasMore) return
            isLoadingMore = true
        }
        scope.launch {
            val result = when (mode) {
                ArchivePostMode.LIKES -> feedRepository.fetchMyLikes(page)
                ArchivePostMode.FAVORITES -> feedRepository.fetchMyFavorites(page)
            }
            result.onSuccess { fetched ->
                if (reset) {
                    posts = fetched
                    currentPage = 1
                    hasMore = fetched.isNotEmpty()
                } else {
                    val merged = (posts + fetched).distinctBy { it.id }
                    hasMore = fetched.isNotEmpty() && merged.size > posts.size
                    posts = merged
                    currentPage = page
                }
            }.onFailure { t ->
                onShowHint(t.message ?: "加载失败，请稍后重试")
            }
            isRefreshing = false
            isLoadingMore = false
        }
    }

    LaunchedEffect(mode) {
        if (posts.isEmpty()) {
            loadPage(1, reset = true)
        }
    }

    LaunchedEffect(listState, posts.size, hasMore) {
        snapshotFlow {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible to posts.size
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                if (total >= 6 && lastVisible >= total - 3 && hasMore && !isLoadingMore && !isRefreshing) {
                    loadPage(currentPage + 1, reset = false)
                }
            }
    }

    val pullState = rememberPullToRefreshState()
    val showTopPullIndicator = isRefreshing && posts.isNotEmpty()
    PullToRefreshBox(
        state = pullState,
        isRefreshing = showTopPullIndicator,
        onRefresh = { loadPage(1, reset = true) },
        modifier = Modifier.fillMaxSize(),
        indicator = {
            if (showTopPullIndicator || (posts.isNotEmpty() && pullState.distanceFraction > 0.04f)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 14.dp),
                ) {
                    OjoDangoWaveLoadingIndicator(
                        progress = if (showTopPullIndicator) null else pullState.distanceFraction.coerceIn(0f, 1f),
                    )
                }
            }
        },
    ) {
        if (posts.isEmpty() && isRefreshing) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                OjoDangoWaveLoadingIndicator()
            }
        } else if (posts.isEmpty()) {
            EmptyArchiveState(
                title = if (mode == ArchivePostMode.LIKES) "暂无点赞记录" else "暂无收藏微博",
                subtitle = if (mode == ArchivePostMode.LIKES) {
                    "下拉刷新拉取你赞过的微博"
                } else {
                    "下拉刷新拉取你收藏的微博"
                },
                isLoading = isRefreshing,
                onRetry = { loadPage(1, reset = true) },
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
                items(
                    items = posts,
                    key = { "${mode.name}_${it.id}" },
                    contentType = { "post" },
                ) { post ->
                    FeedPostItem(
                        post = post,
                        onPostClick = { onPostClick(post) },
                        onActionClick = onShowHint,
                        onLikeClick = if (mode == ArchivePostMode.LIKES) {
                            {
                                scope.launch {
                                    feedRepository.cancelLike(post)
                                        .onSuccess {
                                            posts = posts.filterNot { it.id == post.id }
                                            onShowHint("已取消点赞")
                                        }
                                        .onFailure { t ->
                                            onShowHint(t.message ?: "取消点赞失败")
                                        }
                                }
                            }
                        } else {
                            null
                        },
                        onFavoriteClick = {
                            scope.launch {
                                feedRepository.toggleFavorite(post)
                                    .onSuccess { favorited ->
                                        if (mode == ArchivePostMode.FAVORITES && !favorited) {
                                            posts = posts.filterNot { it.id == post.id }
                                            onShowHint("已取消收藏")
                                        } else {
                                            posts = posts.map {
                                                if (it.id == post.id) it.copy(favorited = favorited) else it
                                            }
                                            onShowHint(if (favorited) "已收藏" else "已取消收藏")
                                        }
                                    }
                                    .onFailure { t ->
                                        onShowHint(t.message ?: "收藏操作失败")
                                    }
                            }
                        },
                        onRequestLongText = { postId ->
                            scope.launch {
                                feedRepository.fetchLongTextDirect(postId).onSuccess { full ->
                                    posts = posts.map {
                                        if (it.id == postId) it.copy(longText = full) else it
                                    }
                                }
                            }
                        },
                        onFetchRetweetLongText = { rtId ->
                            feedRepository.fetchLongTextDirect(rtId)
                        },
                        onImageClick = onOpenImageViewer,
                        onDownloadImageClick = onDownloadImage,
                        onMoreClick = { onShowHint("更多操作可在关注流卡片使用") },
                    )
                }

                if (isLoadingMore) {
                    item(key = "${mode.name}_footer_loading") {
                        PagingLoadingFooter()
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyArchiveState(
    title: String,
    subtitle: String,
    isLoading: Boolean,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(14.dp))
        TextButton(
            enabled = !isLoading,
            onClick = onRetry,
        ) {
            if (isLoading) {
                OjoDangoWaveLoadingIndicator(compact = true)
            } else {
                Text("刷新重试")
            }
        }
    }
}

@Composable
private fun PagingLoadingFooter() {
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

private fun extractPostIdFromWebUrl(url: String): String {
    if (url.isBlank()) return ""
    val detailMatch = Regex("""(?:detail|status)/([A-Za-z0-9]+)""").find(url)
    return detailMatch?.groupValues?.getOrNull(1).orEmpty()
}

private fun formatCommentRelativeTime(createdAtMillis: Long, rawFallback: String): String {
    if (createdAtMillis <= 0L) return rawFallback.ifBlank { "刚刚" }
    val diffSec = (System.currentTimeMillis() - createdAtMillis) / 1000L
    return when {
        diffSec < 60L -> "刚刚"
        diffSec < 3_600L -> "${diffSec / 60L}分钟前"
        diffSec < 86_400L -> "${diffSec / 3_600L}小时前"
        else -> CommentDateFormatter.format(Instant.ofEpochMilli(createdAtMillis))
    }
}
